#!/data/data/com.termux/files/usr/bin/sh
# Termux:Boot hook — start OpenChamber in tmux and keep the CPU awake.
APP=/data/data/com.termux/files/home/acode/apps/openchamber
cd "$APP" || exit 1
[ ! -e "$APP/.data/manual-stop" ] || exit 0
termux-wake-lock

tmux has-session -t openchamber 2>/dev/null || \
  tmux new-session -d -s openchamber -c "$APP" \
    "./start.sh 2>&1 | tee -a .data/logs/tmux.log"

for attempt in $(seq 1 30); do
  if sh "$APP/lifecycle-notification.sh" running 2>/dev/null; then
    exit 0
  fi
  sleep 1
done
