#!/data/data/com.termux/files/usr/bin/sh
set -eu
cd "$(dirname "$0")"
APP=$PWD
STATE="$APP/.data/manual-stop"
HEALTH=http://127.0.0.1:3010/health
ID=openchamber-lifecycle
export OPENCHAMBER_DATA_DIR="$APP/.data"

case "${1:-}" in
    running)
        [ ! -e "$STATE" ] || exit 0
        curl -fsS --max-time 3 "$HEALTH" >/dev/null
        termux-notification --id "$ID" --ongoing \
            --title "OpenChamber running" --content "Local server · Tap Stop & disarm to shut it down" \
            --button1 "Stop & disarm" --button1-action "sh '$APP/lifecycle-notification.sh' stop"
        ;;
    stop)
        # Persist intent before touching the server. Boot and recovery honor this file.
        umask 077
        : > "$STATE"
        if ! python3 "$HOME/.config/accessdroid/termux_lifecycle.py" disarm openchamber; then
            echo "AccessDroid did not acknowledge disarm; the local stop marker still blocks recovery." >&2
        fi
        package="$APP/node_modules/@openchamber/web"
        if [ -f "$APP/releases/current/.verified" ] && [ "${OPENCHAMBER_TERMUX_STOCK:-0}" != 1 ]; then
            package="$APP/releases/current/node_modules/@openchamber/web"
        fi
        if curl -fsS --max-time 3 "$HEALTH" >/dev/null 2>&1 ||
            [ -f "$OPENCHAMBER_DATA_DIR/run/openchamber-3010.pid" ]; then
            if ! node "$package/build/bin/cli.js" stop -p 3010 ||
                curl -fsS --max-time 3 "$HEALTH" >/dev/null 2>&1; then
                termux-notification --id "$ID" --title "OpenChamber recovery paused" \
                    --content "The server could not be stopped. Tap to retry." \
                    --action "sh '$APP/lifecycle-notification.sh' stop"
                exit 1
            fi
        fi
        termux-notification --id "$ID" --title "OpenChamber stopped" \
            --content "Recovery paused until you start OpenChamber." \
            --button1 "Start" --button1-action "sh '$HOME/bin/openchamber-widget-start.sh'"
        ;;
    *)
        printf 'Usage: sh %s {running|stop}\n' "$0" >&2
        exit 2
        ;;
esac
