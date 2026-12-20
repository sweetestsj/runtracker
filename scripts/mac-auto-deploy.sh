#!/usr/bin/env bash
set -euo pipefail

export PATH="/opt/homebrew/bin:/usr/local/bin:/usr/bin:/bin:/usr/sbin:/sbin:${PATH:-}"

REPO_DIR="${RUNTRACKER_REPO_DIR:-$HOME/projects/runtracker}"
BRANCH="${RUNTRACKER_BRANCH-main}"
LOCK_DIR="${RUNTRACKER_LOCK_DIR-/tmp/runtracker-autodeploy-$(id -u).lock}"
STALE_LOCK_SECONDS="${RUNTRACKER_STALE_LOCK_SECONDS:-300}"
STATE_FILE_OVERRIDE="${RUNTRACKER_STATE_FILE:-}"

log_utc() {
    printf '[%s] %s\n' "$(date -u '+%Y-%m-%dT%H:%M:%SZ')" "$1"
}

resolve_abs_path() {
    local p="$1"
    if [ -z "$p" ]; then
        return 1
    fi
    if [ "$p" = "/" ]; then
        printf '/\n'
        return 0
    fi
    # Strip trailing slashes (safe on Bash 3.2+).
    while [ "${p%/}" != "$p" ]; do
        p="${p%/}"
        if [ -z "$p" ]; then
            printf '/\n'
            return 0
        fi
    done
    local dir base abs_dir
    dir="$(dirname -- "$p")"
    base="$(basename -- "$p")"
    if [ -d "$dir" ]; then
        abs_dir="$(CDPATH= cd -- "$dir" && pwd -P)"
    else
        case "$p" in
            /*)
                printf '%s\n' "$p"
                return 0
                ;;
            *)
                printf '%s/%s\n' "$(pwd -P)" "$p"
                return 0
                ;;
        esac
    fi
    if [ "$abs_dir" = "/" ]; then
        printf '/%s\n' "$base"
    else
        printf '%s/%s\n' "$abs_dir" "$base"
    fi
}

# Validate branch name (fail closed on empty, option-like, or invalid git refs).
if [ -z "$BRANCH" ] \
    || [[ ! "$BRANCH" =~ ^[A-Za-z0-9._/-]+$ ]] \
    || [[ "$BRANCH" == -* ]] \
    || [[ "$BRANCH" == .* ]] \
    || [[ "$BRANCH" == /* ]] \
    || [[ "$BRANCH" == *. ]] \
    || [[ "$BRANCH" == *.lock ]] \
    || [[ "$BRANCH" == */ ]] \
    || [[ "$BRANCH" == *".."* ]] \
    || [[ "$BRANCH" == *"//"* ]] \
    || [[ "$BRANCH" == *"@{"* ]] \
    || [[ "$BRANCH" == *"/."* ]] \
    || [[ "$BRANCH" == *".lock/"* ]]; then
    log_utc "Invalid branch name: $BRANCH" >&2
    exit 1
fi

if [[ ! "$STALE_LOCK_SECONDS" =~ ^[0-9]+$ ]]; then
    log_utc "Invalid RUNTRACKER_STALE_LOCK_SECONDS: $STALE_LOCK_SECONDS" >&2
    exit 1
fi

if ! LOCK_DIR="$(resolve_abs_path "$LOCK_DIR")" || [ "$LOCK_DIR" = "/" ]; then
    log_utc "Invalid RUNTRACKER_LOCK_DIR: $LOCK_DIR" >&2
    exit 1
fi

if [ -n "$STATE_FILE_OVERRIDE" ]; then
    if ! STATE_FILE="$(resolve_abs_path "$STATE_FILE_OVERRIDE")" || [ "$STATE_FILE" = "/" ]; then
        log_utc "Invalid RUNTRACKER_STATE_FILE: $STATE_FILE_OVERRIDE" >&2
        exit 1
    fi
else
    STATE_FILE=""
fi

# Exit gracefully if repo directory doesn't exist or isn't a git checkout.
if [ ! -d "$REPO_DIR" ]; then
    exit 0
fi
REPO_DIR="$(CDPATH= cd -- "$REPO_DIR" && pwd -P)"
if [ ! -d "$REPO_DIR/.git" ] && [ ! -f "$REPO_DIR/.git" ]; then
    exit 0
fi
if ! git -C "$REPO_DIR" rev-parse --is-inside-work-tree >/dev/null 2>&1; then
    exit 0
fi

# Exit gracefully if Docker / Colima isn't ready yet (e.g., right after reboot).
if ! docker info >/dev/null 2>&1; then
    exit 0
fi

if [ -z "$STATE_FILE" ]; then
    GIT_DIR_PATH="$(git -C "$REPO_DIR" rev-parse --git-dir)"
    case "$GIT_DIR_PATH" in
        /*) STATE_FILE="${GIT_DIR_PATH}/runtracker-autodeploy-sha" ;;
        *) STATE_FILE="${REPO_DIR}/${GIT_DIR_PATH}/runtracker-autodeploy-sha" ;;
    esac
fi

RECLAIM_LOCK="${LOCK_DIR}.reclaim"
LOCK_ACQUIRED=0
RECLAIM_LOCK_ACQUIRED=0

release_dir_lock() {
    local target="$1"
    local owner_pid
    owner_pid="$(cat -- "${target}/pid" 2>/dev/null || true)"
    if [ -z "$owner_pid" ] || [ "$owner_pid" = "$$" ]; then
        rm -f -- "${target}/pid" "${target}/pid.$$" 2>/dev/null || true
        rmdir -- "$target" 2>/dev/null || true
    fi
}

cleanup() {
    if [ "$RECLAIM_LOCK_ACQUIRED" -eq 1 ]; then
        release_dir_lock "$RECLAIM_LOCK"
        RECLAIM_LOCK_ACQUIRED=0
    fi
    if [ "$LOCK_ACQUIRED" -eq 1 ]; then
        release_dir_lock "$LOCK_DIR"
        LOCK_ACQUIRED=0
    fi
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

is_pid_alive() {
    local pid="$1"
    local kill_err=""
    if kill_err="$(kill -0 "$pid" 2>&1)"; then
        return 0
    fi
    # EPERM means the process exists and belongs to another user (e.g., PID 1).
    case "$kill_err" in
        *[Pp]ermit*|*EPERM*)
            return 0
            ;;
    esac
    if command -v ps >/dev/null 2>&1 && ps -p "$pid" >/dev/null 2>&1; then
        return 0
    fi
    return 1
}

path_mtime_epoch() {
    local target="$1"
    local mtime=""
    # Try GNU stat (-c %Y) before BSD/macOS stat (-f %m, which prints fs info on GNU).
    if mtime="$(stat -c %Y -- "$target" 2>/dev/null)" && [[ "$mtime" =~ ^[0-9]+$ ]]; then
        printf '%s\n' "$mtime"
        return 0
    fi
    if mtime="$(stat -f %m -- "$target" 2>/dev/null)" && [[ "$mtime" =~ ^[0-9]+$ ]]; then
        printf '%s\n' "$mtime"
        return 0
    fi
    return 1
}

is_dir_lock_stale() {
    local target="$1"
    if [ -f "${target}/pid" ]; then
        local existing_pid
        existing_pid="$(cat -- "${target}/pid" 2>/dev/null || true)"
        if [[ "$existing_pid" =~ ^[1-9][0-9]*$ ]]; then
            if is_pid_alive "$existing_pid"; then
                return 1
            fi
            return 0
        fi
    fi

    # Missing, empty, or corrupt pid file: reclaim only once lock age >= STALE_LOCK_SECONDS.
    local now mtime
    now="$(date +%s)"
    if mtime="$(path_mtime_epoch "$target")"; then
        if [ $((now - mtime)) -ge "$STALE_LOCK_SECONDS" ]; then
            return 0
        fi
    fi
    return 1
}

reclaim_stale_dir() {
    local target="$1"
    local stale_path="${target}.stale.$$"
    local idx=0
    while [ -e "$stale_path" ]; do
        idx=$((idx + 1))
        stale_path="${target}.stale.$$.${idx}"
    done
    # Atomically rename before deleting so competing processes cannot delete a live lock.
    if mv -- "$target" "$stale_path" 2>/dev/null; then
        rm -rf -- "$stale_path" 2>/dev/null || true
        return 0
    fi
    return 1
}

write_dir_pid() {
    local target="$1"
    printf '%s\n' "$$" > "${target}/pid.$$"
    mv -f -- "${target}/pid.$$" "${target}/pid"
}

acquire_reclaim_lock() {
    if mkdir -- "$RECLAIM_LOCK" 2>/dev/null; then
        RECLAIM_LOCK_ACQUIRED=1
        write_dir_pid "$RECLAIM_LOCK"
        return 0
    fi

    if is_dir_lock_stale "$RECLAIM_LOCK" && reclaim_stale_dir "$RECLAIM_LOCK"; then
        if mkdir -- "$RECLAIM_LOCK" 2>/dev/null; then
            RECLAIM_LOCK_ACQUIRED=1
            write_dir_pid "$RECLAIM_LOCK"
            return 0
        fi
    fi

    return 1
}

release_reclaim_lock() {
    if [ "$RECLAIM_LOCK_ACQUIRED" -eq 1 ]; then
        release_dir_lock "$RECLAIM_LOCK"
        RECLAIM_LOCK_ACQUIRED=0
    fi
}

acquire_lock() {
    if mkdir -- "$LOCK_DIR" 2>/dev/null; then
        LOCK_ACQUIRED=1
        write_dir_pid "$LOCK_DIR"
        return 0
    fi

    # Serialize stale-lock check + reclaim + re-acquire + PID write with RECLAIM_LOCK
    # so two processes seeing the same dead PID can never delete each other's live lock.
    if ! acquire_reclaim_lock; then
        return 1
    fi

    if mkdir -- "$LOCK_DIR" 2>/dev/null; then
        LOCK_ACQUIRED=1
        write_dir_pid "$LOCK_DIR"
        release_reclaim_lock
        return 0
    fi

    if is_dir_lock_stale "$LOCK_DIR" && reclaim_stale_dir "$LOCK_DIR"; then
        if mkdir -- "$LOCK_DIR" 2>/dev/null; then
            LOCK_ACQUIRED=1
            write_dir_pid "$LOCK_DIR"
            release_reclaim_lock
            return 0
        fi
    fi

    release_reclaim_lock
    return 1
}

write_state_sha() {
    local value="$1"
    local state_dir tmp_state
    state_dir="$(dirname -- "$STATE_FILE")"
    mkdir -p -- "$state_dir"
    tmp_state="$(mktemp "${state_dir}/.runtracker-autodeploy-sha.XXXXXX")"
    printf '%s\n' "$value" > "$tmp_state"
    mv -f -- "$tmp_state" "$STATE_FILE"
}

if ! acquire_lock; then
    exit 0
fi

CDPATH= cd -- "$REPO_DIR"

git fetch --quiet origin -- "refs/heads/${BRANCH}:refs/remotes/origin/${BRANCH}"

LOCAL_SHA="$(git rev-parse --verify "HEAD^{commit}")"
REMOTE_SHA="$(git rev-parse --verify "refs/remotes/origin/${BRANCH}^{commit}")"
HAS_STATE=0
LAST_DEPLOYED_SHA=""
if [ -f "$STATE_FILE" ]; then
    HAS_STATE=1
    LAST_DEPLOYED_SHA="$(cat -- "$STATE_FILE" 2>/dev/null || true)"
fi

if [ "$LOCAL_SHA" = "$REMOTE_SHA" ]; then
    # On initial run without a state file, avoid needlessly recreating a running container.
    if [ "$HAS_STATE" -eq 0 ] || [ "$LAST_DEPLOYED_SHA" = "$REMOTE_SHA" ]; then
        exit 0
    fi
    REMOTE_SHORT="$(git rev-parse --short "$REMOTE_SHA")"
    LAST_SHORT="none"
    if [ -n "$LAST_DEPLOYED_SHA" ]; then
        LAST_SHORT="${LAST_DEPLOYED_SHA:0:7}"
    fi
    log_utc "Retrying $BRANCH deploy: ${REMOTE_SHORT} (last deployed: ${LAST_SHORT})"
else
    LOCAL_SHORT="$(git rev-parse --short "$LOCAL_SHA")"
    REMOTE_SHORT="$(git rev-parse --short "$REMOTE_SHA")"
    log_utc "Updating $BRANCH: ${LOCAL_SHORT} -> ${REMOTE_SHORT}"

    git merge --ff-only "refs/remotes/origin/${BRANCH}"

    # Persist pre-deploy SHA before compose up so failed deploys retry automatically next tick.
    if [ "$HAS_STATE" -eq 0 ] || [ "$LAST_DEPLOYED_SHA" = "$REMOTE_SHA" ]; then
        write_state_sha "$LOCAL_SHA"
    fi
fi

BUILD_SHA="$(git rev-parse --short HEAD)"
DEPLOYED_SHA="$(git rev-parse --verify "HEAD^{commit}")"
export BUILD_SHA
docker compose up -d --build --force-recreate

write_state_sha "$DEPLOYED_SHA"
log_utc "Deployed BUILD_SHA=${BUILD_SHA}"
