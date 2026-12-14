#!/data/data/com.termux/files/usr/bin/sh
set -eu
export PATH=/data/data/com.termux/files/usr/bin:$PATH

# This is the existing headless launcher for the Termux OpenChamber setup.
# It checks .data/manual-stop and only starts an absent tmux session.
exec sh "$HOME/.termux/boot/openchamber-boot"
