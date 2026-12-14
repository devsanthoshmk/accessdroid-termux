# OpenChamber consumer

This example assumes OpenChamber is already installed in Termux with a
headless boot launcher, a localhost health endpoint, and a custom start/stop
notification. Install `termux_lifecycle.py` in `~/.config/accessdroid/` and
install `recover.sh` as `~/.config/accessdroid/lifecycle/openchamber.sh`.

The explicit Start action removes its local stop marker, starts the server if
needed, waits for health, and runs:

```sh
python3 "$HOME/.config/accessdroid/termux_lifecycle.py" register openchamber --port 3010
```

The custom Stop & disarm action writes the stop marker first, then runs
`python3 "$HOME/.config/accessdroid/termux_lifecycle.py" disarm openchamber`
before stopping OpenChamber. The boot and recovery paths must refuse to start
while the marker exists. They do not call `register`. Stock Termux Exit does
not invoke this action.

Use `diagnostics openchamber` in place of `disarm openchamber` to see whether
AccessDroid has permission, when the alarm last checked the server, and
whether Android accepted the launch request. A successful request still needs
to be verified against the local health endpoint and the interrupted session.
