#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(CDPATH= cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
DEFAULT_REPO_DIR="$(CDPATH= cd -- "${SCRIPT_DIR}/.." && pwd)"

LABEL="com.runtracker.autodeploy"
LAUNCH_AGENTS_DIR="${RUNTRACKER_LAUNCH_AGENTS_DIR:-$HOME/Library/LaunchAgents}"
LOGS_DIR="${RUNTRACKER_LOGS_DIR:-$HOME/Library/Logs}"
REPO_DIR="${RUNTRACKER_REPO_DIR:-$DEFAULT_REPO_DIR}"
PLIST_PATH="${LAUNCH_AGENTS_DIR}/${LABEL}.plist"
LOG_PATH="${LOGS_DIR}/runtracker-autodeploy.log"
DEPLOY_SCRIPT="${REPO_DIR}/scripts/mac-auto-deploy.sh"

UNINSTALL=0
DRY_RUN=0
SKIP_LAUNCHCTL="${RUNTRACKER_SKIP_LAUNCHCTL:-0}"

usage() {
    cat <<EOF
Usage: $(basename -- "$0") [--uninstall] [--dry-run] [--help]

Installs (or removes) the RunTracker macOS LaunchAgent (${LABEL})
that polls origin/main every 60s via scripts/mac-auto-deploy.sh.

Options:
  --uninstall                   Unload and remove the LaunchAgent plist
  --dry-run                     Write/remove plist without calling launchctl (for Linux/CI)
  -h, --help                    Show this help message

Environment overrides:
  RUNTRACKER_REPO_DIR           Repo checkout path (default: repo root of this script)
  RUNTRACKER_LAUNCH_AGENTS_DIR  LaunchAgents dir (default: ~/Library/LaunchAgents)
  RUNTRACKER_LOGS_DIR           Logs dir (default: ~/Library/Logs)
  RUNTRACKER_SKIP_LAUNCHCTL=1   Write/remove plist without calling launchctl
EOF
}

# Use while loop rather than `for arg in "$@"` for macOS Bash 3.2 `set -u` compatibility.
while [ "$#" -gt 0 ]; do
    case "$1" in
        --uninstall)
            UNINSTALL=1
            ;;
        --dry-run)
            DRY_RUN=1
            SKIP_LAUNCHCTL=1
            ;;
        -h|--help)
            usage
            exit 0
            ;;
        *)
            echo "Error: unknown argument: $1" >&2
            usage >&2
            exit 1
            ;;
    esac
    shift
done

xml_escape() {
    local value="$1"
    local old_opts
    old_opts="$(shopt -p patsub_replacement 2>/dev/null || true)"
    shopt -u patsub_replacement 2>/dev/null || true
    value="${value//&/&amp;}"
    value="${value//</&lt;}"
    value="${value//>/&gt;}"
    value="${value//\"/&quot;}"
    value="${value//\'/&apos;}"
    if [ -n "$old_opts" ]; then
        eval "$old_opts"
    fi
    printf '%s' "$value"
}

DOMAIN="gui/$(id -u)"

if [ "$UNINSTALL" -eq 1 ]; then
    if [ "$SKIP_LAUNCHCTL" != "1" ] && command -v launchctl >/dev/null 2>&1; then
        launchctl bootout "$DOMAIN" "$PLIST_PATH" 2>/dev/null \
            || launchctl bootout "${DOMAIN}/${LABEL}" 2>/dev/null \
            || true
    fi
    rm -f -- "$PLIST_PATH"
    echo "Uninstalled ${LABEL} (${PLIST_PATH})"
    exit 0
fi

if [ "$SKIP_LAUNCHCTL" != "1" ] && ! command -v launchctl >/dev/null 2>&1; then
    echo "Error: launchctl not found. Run on macOS, or use --dry-run / RUNTRACKER_SKIP_LAUNCHCTL=1 for testing." >&2
    exit 1
fi

if [ ! -d "$REPO_DIR" ]; then
    echo "Error: repo directory not found at ${REPO_DIR}" >&2
    exit 1
fi
REPO_DIR="$(CDPATH= cd -- "$REPO_DIR" && pwd)"
DEPLOY_SCRIPT="${REPO_DIR}/scripts/mac-auto-deploy.sh"

if [ ! -f "$DEPLOY_SCRIPT" ]; then
    echo "Error: deploy script not found at ${DEPLOY_SCRIPT}" >&2
    exit 1
fi

mkdir -p -- "$LAUNCH_AGENTS_DIR" "$LOGS_DIR"
LAUNCH_AGENTS_DIR="$(CDPATH= cd -- "$LAUNCH_AGENTS_DIR" && pwd)"
LOGS_DIR="$(CDPATH= cd -- "$LOGS_DIR" && pwd)"
PLIST_PATH="${LAUNCH_AGENTS_DIR}/${LABEL}.plist"
LOG_PATH="${LOGS_DIR}/runtracker-autodeploy.log"

chmod +x -- "$DEPLOY_SCRIPT"

ESC_LABEL="$(xml_escape "$LABEL")"
ESC_DEPLOY_SCRIPT="$(xml_escape "$DEPLOY_SCRIPT")"
ESC_REPO_DIR="$(xml_escape "$REPO_DIR")"
ESC_LOG_PATH="$(xml_escape "$LOG_PATH")"

TMP_PLIST="$(mktemp "${LAUNCH_AGENTS_DIR}/${LABEL}.plist.XXXXXX")"
trap 'rm -f -- "$TMP_PLIST" 2>/dev/null || true' EXIT

cat > "$TMP_PLIST" <<EOF
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
    <key>Label</key>
    <string>${ESC_LABEL}</string>
    <key>ProgramArguments</key>
    <array>
        <string>/bin/bash</string>
        <string>${ESC_DEPLOY_SCRIPT}</string>
    </array>
    <key>WorkingDirectory</key>
    <string>${ESC_REPO_DIR}</string>
    <key>RunAtLoad</key>
    <true/>
    <key>StartInterval</key>
    <integer>60</integer>
    <key>StandardOutPath</key>
    <string>${ESC_LOG_PATH}</string>
    <key>StandardErrorPath</key>
    <string>${ESC_LOG_PATH}</string>
    <key>EnvironmentVariables</key>
    <dict>
        <key>PATH</key>
        <string>/opt/homebrew/bin:/usr/local/bin:/usr/bin:/bin:/usr/sbin:/sbin</string>
        <key>RUNTRACKER_REPO_DIR</key>
        <string>${ESC_REPO_DIR}</string>
    </dict>
</dict>
</plist>
EOF

chmod 644 -- "$TMP_PLIST"
mv -f -- "$TMP_PLIST" "$PLIST_PATH"
trap - EXIT

if [ "$SKIP_LAUNCHCTL" = "1" ]; then
    mode="skip-launchctl"
    if [ "$DRY_RUN" -eq 1 ]; then
        mode="dry-run/skip-launchctl"
    fi
    echo "Wrote ${PLIST_PATH} (${mode}); logs: ${LOG_PATH}; repo: ${REPO_DIR}"
    exit 0
fi

launchctl bootout "$DOMAIN" "$PLIST_PATH" 2>/dev/null || true
launchctl bootstrap "$DOMAIN" "$PLIST_PATH"

echo "Installed and started ${LABEL}"
echo "  Plist: ${PLIST_PATH}"
echo "  Logs:  ${LOG_PATH}"
echo "  Repo:  ${REPO_DIR}"
