#!/data/data/com.termux/files/usr/bin/sh
# Termux:Widget shortcut — open OpenChamber, starting the server if needed.
PATH=/data/data/com.termux/files/usr/bin:$PATH

APP_DIR=/data/data/com.termux/files/home/acode/apps/openchamber
HEALTH=http://127.0.0.1:3010/health
ACTIVITY=com.openchamber.app/.MainActivity

rm -f "$APP_DIR/.data/manual-stop" || exit 1

open_app() {
  python3 "$HOME/.config/accessdroid/termux_lifecycle.py" register openchamber --port 3010 || true
  sh "$APP_DIR/lifecycle-notification.sh" running || true
  am start -a android.intent.action.MAIN -c android.intent.category.LAUNCHER \
    -n "$ACTIVITY"
}

if ! termux-wake-lock; then
  echo "WARNING: Could not acquire the Termux wake lock." >&2
fi

if curl -sf -m 2 "$HEALTH" >/dev/null 2>&1; then
  open_app
  exit 0
fi

cd "$APP_DIR" || exit 1

if ! tmux has-session -t openchamber 2>/dev/null; then
  tmux new-session -d -s openchamber -c "$APP_DIR" \
    "./start.sh 2>&1 | tee -a .data/logs/tmux.log"
fi

n=0
while [ "$n" -lt 45 ]; do
  if curl -sf -m 2 "$HEALTH" >/dev/null 2>&1; then
    open_app
    exit 0
  fi
  n=$((n + 1))
  sleep 1
done

echo "ERROR: OpenChamber server did not become healthy within 45 seconds."
termux-toast "OpenChamber server did not start" || true
exit 1
