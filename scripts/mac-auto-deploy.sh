#!/usr/bin/env bash
set -euo pipefail

export PATH="/opt/homebrew/bin:/usr/local/bin:/usr/bin:/bin:/usr/sbin:/sbin:${PATH:-}"

REPO_DIR="${RUNTRACKER_REPO_DIR:-$HOME/projects/runtracker}"
BRANCH="${RUNTRACKER_BRANCH:-main}"
LOCK_DIR="${RUNTRACKER_LOCK_DIR:-/tmp/runtracker-autodeploy-$(id -u).lock}"

# Validate branch name (fail closed on empty or suspicious refs).
if [[ -z "$BRANCH" ]] || [[ ! "$BRANCH" =~ ^[A-Za-z0-9._/-]+$ ]] || [[ "$BRANCH" == *".."* ]]; then
    echo "[$(date -u '+%Y-%m-%dT%H:%M:%SZ')] Invalid branch name: $BRANCH" >&2
    exit 1
fi

# Exit gracefully if repo directory doesn't exist or isn't a git checkout.
if [ ! -d "$REPO_DIR" ]; then
    exit 0
fi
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

LOCK_ACQUIRED=0
cleanup() {
    if [ "$LOCK_ACQUIRED" -eq 1 ]; then
        rm -f "$LOCK_DIR/pid" 2>/dev/null || true
        rmdir "$LOCK_DIR" 2>/dev/null || true
    fi
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

acquire_lock() {
    if mkdir "$LOCK_DIR" 2>/dev/null; then
        LOCK_ACQUIRED=1
        printf '%s\n' "$$" > "$LOCK_DIR/pid"
        return 0
    fi

    # Reclaim stale lock only if its recorded PID is a positive integer and no longer alive.
    if [ -f "$LOCK_DIR/pid" ]; then
        local existing_pid
        existing_pid="$(cat "$LOCK_DIR/pid" 2>/dev/null || true)"
        if [[ "$existing_pid" =~ ^[1-9][0-9]*$ ]] && ! kill -0 "$existing_pid" 2>/dev/null; then
            rm -f "$LOCK_DIR/pid" 2>/dev/null || true
            rmdir "$LOCK_DIR" 2>/dev/null || true
            if mkdir "$LOCK_DIR" 2>/dev/null; then
                LOCK_ACQUIRED=1
                printf '%s\n' "$$" > "$LOCK_DIR/pid"
                return 0
            fi
        fi
    fi

    return 1
}

if ! acquire_lock; then
    exit 0
fi

cd "$REPO_DIR"

git fetch origin "$BRANCH" --quiet

LOCAL_SHA="$(git rev-parse HEAD)"
REMOTE_SHA="$(git rev-parse "origin/$BRANCH")"

if [ "$LOCAL_SHA" = "$REMOTE_SHA" ]; then
    exit 0
fi

LOCAL_SHORT="$(git rev-parse --short "$LOCAL_SHA")"
REMOTE_SHORT="$(git rev-parse --short "$REMOTE_SHA")"
echo "[$(date -u '+%Y-%m-%dT%H:%M:%SZ')] Updating $BRANCH: ${LOCAL_SHORT} -> ${REMOTE_SHORT}"

git pull --ff-only origin "$BRANCH"

BUILD_SHA="$(git rev-parse --short HEAD)"
export BUILD_SHA
docker compose up -d --build --force-recreate

echo "[$(date -u '+%Y-%m-%dT%H:%M:%SZ')] Deployed BUILD_SHA=${BUILD_SHA}"
