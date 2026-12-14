# AccessDroid + amctl — Direct App Control from Termux

Control apps on your Android device **directly from Termux** (no wireless ADB,
no USB cable, no root) using an AccessibilityService + `termux-am`.

> **Fork notice — this is the maintained build for the Termux bridge.**
> This repository is a fork of
> [yashas-13/accessdroid-termux](https://github.com/yashas-13/accessdroid-termux),
> the original project and source of AccessDroid and `amctl`.
> The changes described below (authenticated loopback bridge, UI-tree XML over
> IPC, `PackageInstaller` installs, `amctl install/status/pair`, copyable
> pairing key, `build-local.sh`) exist **only in this fork**, starting at
> version `1.0.7`. They are not part of upstream `v1.0.4`. Bug reports and
> patches for these changes belong here; the original design and app credit
> belong upstream. Both are MIT licensed — see [LICENSE](LICENSE).

**Changes in this fork**

- `TermuxBridge`: authenticated loopback (`127.0.0.1:48723`) bridge with an
  HMAC-SHA256 handshake; returns the active window's accessibility XML.
- `amctl tree` prints that XML directly (no logcat scraping).
- `amctl install <apk>` installs or updates an APK through Android's
  `PackageInstaller`; `amctl status` reports the result.
- Silent updates where Android permits them (installer of record or
  self-update, recent target SDK, `UPDATE_PACKAGES_WITHOUT_USER_ACTION`);
  Android's confirmation dialog is shown when the platform mandates it.
- Copyable pairing key in the app; `build-local.sh` builds with Termux
  packages only and keeps Termux paired with the built APK.

> 📺 **Newer/complete: for on-screen input (clicks, scrolls, typing into
> fields) Android REQUIRES an AccessibilityService.** `termux-am` alone can
> manage apps (start/stop/grant-perms) but **cannot** inject gestures — see the
> table below.

## What it is
- **AccessDroid** — a minimal Android app exposing an
  `AccessibilityService` that accepts broadcast commands from Termux and turns
  them into real taps / swipes / scrolls / long-presses / key events /
  type-into-field actions.
- **amctl** — a Termux CLI (`/data/data/com.termux/files/home/bin/amctl`)
  that sends those commands and wraps `termux-am` for app lifecycle tasks.

## Capabilities

| Need | Method | Command |
|---|---|---|
| Launch an app | `termux-am` (ActivityManager) | `amctl launch <name\|pkg>` |
| Force-stop / clear data | `termux-am pm` | `amctl stop\|clear <pkg>` |
| Grant/revoke permission | `termux-am pm` | `amctl grant\|revoke <pkg> <perm>` |
| List apps | `termux-am pm` | `amctl list [q]` / `amctl find <name>` |
| **Tap at X,Y** | AccessDroid gesture | `amctl tap 540 960` |
| **Long-press** | AccessDroid gesture | `amctl longpress 540 960` |
| **Swipe / drag** | AccessDroid gesture | `amctl swipe x1 y1 x2 y2` |
| **Scroll up/down** | AccessDroid gesture | `amctl scroll up\|down` |
| **Type into focused field** | AccessDroid node action | `amctl type "hello world"` |
| **Click UI element by text** | AccessDroid node action | `amctl click "Login"` |
| **Click element by resource-id** | AccessDroid node action | `amctl clickid com.app:id/btn` |
| **Scroll-to text** | AccessDroid node action | `amctl scrollto "Sign in"` |
| **Back / Home / Recents** | global action | `amctl back\|home\|recents` |
| **Screenshot** (live monitor) | `takeScreenshot` API | `amctl screenshot` |
| **Inspect UI tree** | AccessibilityService over loopback | `amctl tree` → XML |
| **Install / update an APK** | `PackageInstaller` session | `amctl install <apk>` |
| **Last install result** | session status broadcast | `amctl status` |
| **Pair Termux with AccessDroid** | HMAC key shown in app | `amctl pair` |

## Compatibility
- Minimum Android: **7.0** (API 24 / `minSdkVersion 24`)
- Target Android: **16** (API 36 / `targetSdkVersion 36`)
- CPU architecture: **arm64-v8a** (aarch64). No native code — pure Java/Kotlin
  DEX, so it runs on any ABI.
- Screen sizes: **phone + tablet** (small/normal/large/**xlarge**) — verified
  installable on POCO tablets (e.g. `24074PCD2I`, Android 16).
- No root, no USB cable, no wireless debugging.
- AccessibilityService must be **manually enabled** in system Settings (one-time).
- For app-lifecycle commands (`launch`, `stop`, `perms`…), enable the
  **termux-am socket** in *Termux → Settings → Termux:API*.

## Install (one-step)
```sh
bash <(curl -sL https://raw.githubusercontent.com/yashas-13/accessdroid-termux/master/accessdroid/install.sh)
```
The script builds (or reuses) the APK, installs it via `termux-open`, opens
Accessibility settings, enables the termux-am socket, and runs a quick test.

## Install & Enable (one-time)

### 1. Build the APK (inside Termux)
```sh
cd ~/acode/accessdroid-termux/accessdroid
./build-local.sh
# → produces accessdroid/build/local/AccessDroid.apk
```
`build-local.sh` uses the Termux `aapt2`, `openjdk` and `apksigner` packages plus
R8 downloaded into `~/.cache/accessdroid-build/`; no Android SDK is required.
Each build also writes the pairing key to `~/.config/accessdroid/bridge.key`
so `amctl` is paired with that APK. Pass `--rotate-key` to start a new key.

The older `./build.sh` expects a full Android SDK under `~/android-sdk/`.

### 2. Install the APK
```sh
# Opens the Android package installer
termux-open ~/bin/accessdroid/build/AccessDroid.apk
```
(Or `adb install -r …` if you have ADB.)

### 3. Enable the AccessibilityService
- **Settings → Accessibility → Downloaded services → AccessDroid → ON**
- (Required once per boot.)

### 4. Enable termux-am socket (for app lifecycle commands only)
- **Termux app → ⋮ → Settings → Termux:API → “Allow am command socket” → ON**
- Restart Termux.

## Verify

```sh
amctl help          # show all commands
amctl list          # list 3rd-party apps
amctl launch chrome # launch an app
amctl tap 540 960   # tap center screen
amctl type "hi"     # type into a focused field
amctl screenshot    # capture screen
amctl tree          # print the active window's accessibility XML
```

## Termux bridge (v1.0.7+)

While the AccessibilityService is connected it listens on `127.0.0.1:48723`.
Termux authenticates with the pairing key shown under **AccessDroid → Show
Termux pairing key → Copy key**, then sends a one-byte opcode:

| Opcode | Command | Reply |
|---|---|---|
| `1` | `amctl tree` | accessibility XML of the active window |
| `2` | `amctl install <apk>` | APK bytes (uint32 length + data), JSON status |
| `3` | `amctl status` | JSON status of the last install |

The handshake proves the key in both directions with HMAC-SHA256 over nonces,
so the key itself is never sent. The listener closes when the service is
disabled. There is no foreground or extra background service.

`amctl install` writes the APK to a `PackageInstaller` session and commits it
with `USER_ACTION_NOT_REQUIRED`. Android silently applies the update only when
all platform conditions hold: AccessDroid is the app's installer of record or
updating itself, the target app targets a recent enough API, and
`UPDATE_PACKAGES_WITHOUT_USER_ACTION` is declared. Otherwise Android sends
`STATUS_PENDING_USER_ACTION` and the confirmation screen opens; there is no
way around it without root, ADB, Shizuku, or device-owner status. Allow
AccessDroid under **Settings → Apps → Special access → Install unknown apps**
so first installs can proceed.

## Live screen monitoring
`amctl screenshot` triggers `AccessibilityService.takeScreenshot()` (API 33+).
For **continuous** live monitoring, run alongside a foreground loop:

```sh
# monitor.sh — capture 1 frame/sec for N seconds
for i in $(seq 1 10); do
    amctl screenshot
    sleep 1
done
```
(Frames are produced asynchronously inside the service; watch the result via
`logcat -s AccessDroid`.)

## Security
- The loopback bridge requires an HMAC-SHA256 handshake with a per-build
  pairing key; either side proves possession, and the key is not transmitted.
  The bridge only binds `127.0.0.1`, so it is not reachable over Wi-Fi.
- The older broadcast commands still require the shared secret
  (`termux-accessdroid-2025`) and are sent explicitly to
  `com.accessdroid.termux`, not to every app.
- The pairing key grants access to screen contents and to APK installation.
  Treat it as a password: it lives in `~/.config/accessdroid/bridge.key`
  (mode 600) and `~/.cache/accessdroid-build/pairing.key`, never in this repo.
- The Settings dialog that shows the key is marked `FLAG_SECURE`.

## Onboarding & Status (Settings UI)
Since v1.0.3, AccessDroid ships an **on-device onboarding app** (a launcher
activity). Tap the **AccessDroid icon** in your app drawer to open
`SettingsActivity`, which provides:

- **Status dashboard** — live indicators for:
  - AccessibilityService (ENABLED / DISABLED)
  - Termux `am` socket (ENABLED / DISABLED)
  - VLM config (CONFIGURED / NOT CONFIGURED)
- **Run Onboarding Setup** button — jumps to
  `Settings → Accessibility` so you can flip the service toggle.
- **VLM Provider** fields — save an API endpoint, key, and model for the VLM
  agent (persisted in app prefs).

> The UI is built programmatically (no XML layouts) so it compiles with the
> minimal `aapt2`+`javac` chain in `build.sh` — no Android Studio needed.

## VLM Vision Agent (v1.0.3+)
AccessDroid can now act as a **visual (VLM) agent** — the AI reads the screen
like a human and clicks at the exact pixels, using the AccessibilityService
(instead of ADB) for both silent capture and input injection.

**Pipeline (mirrors OmniParser / Pix2Struct / SeeClick style loops):**

```
[Screen Snapshot] → [takeScreenshot API] → [VLM inference]
       ▲                                            │
       │                                            ▼
[Wait for UI Render] ← [dispatchGesture(X,Y)] ← [parse {action, coordinates}]
```

### How it works
1. **Silent screen capture** — `AccessibilityService.takeScreenshot(Display.DEFAULT_DISPLAY…)`
   (API 33+) captures the screen with **no permission popup**.
2. **VLM prompt** — the screenshot (base64) is sent to your configured
   OpenAI-compatible chat-completions endpoint with a system prompt forcing
   JSON output.
3. **Coordinate mapping** — the model returns normalized `[0..1000]`
   coordinates, which `vlmClick()` maps back to physical pixels and injects
   via `dispatchGesture()`.

### Configure the VLM provider
1. Open the **AccessDroid** app → **VLM Provider**.
2. Enter:
   - **API Endpoint** — e.g. `https://api.openai.com/v1/chat/completions`
   - **API Key** — your key (e.g. `sk-...`)
   - **Model** — a vision model, e.g. `gpt-4o`, `qwen2.5-vl-72b`.
3. Tap **Save Config**.

> The same config is readable from the app (via `SharedPreferences`) and can
> be driven headlessly from Termux once you add a launch action to `amctl`.

### Drive from the VLM Agent screen
Tap the **AccessDroid VLM Agent** tile (or launch `.VlmAgentActivity`):

| Button | Action |
|---|---|
| **Screenshot** | Capture + show capture info (no VLM call) |
| **Run 1 step** | Capture → VLM → dispatch action |
| **Auto-loop** | Run 5 sequential VLM agent steps (~2.5s apart) |

Enter a task like `Click the search bar and type 'weather'` and tap **Run 1
step**. The model returns `{action, coordinates, text, reason}` and AccessDroid
performs the gesture. Auto-loop chains steps for multi-step automation.

### VLM action schema
```json
{
  "action": "CLICK|TYPE|SCROLL|BACK|HOME",
  "coordinates": [500, 800],        // normalized 0..1000
  "text": "...",                    // only for TYPE
  "reason": "why this action"
}
```

> ⚠️ VLM calls require a network connection and a valid API key. For an
> on-device SLM, point the endpoint at a local server (e.g. Ollama)
> exposing a compatible `/v1/chat/completions` route.

## Attribution and license

- Original project: [yashas-13/accessdroid-termux](https://github.com/yashas-13/accessdroid-termux) —
  AccessDroid app, AccessibilityService design, `amctl`, and the VLM agent.
- This fork: [devsanthoshmk/accessdroid-termux](https://github.com/devsanthoshmk/accessdroid-termux) —
  adds the Termux bridge, UI-tree XML IPC, `PackageInstaller` installs, and the
  `build-local.sh` toolchain described above.
- Both are distributed under the [MIT License](LICENSE),
  Copyright (c) 2025 yashas-13. This fork keeps the same license and adds no
  different terms. The original copyright notice is retained.

If you use or modify this work, keep the upstream copyright notice and link the
original project.

## Releases
Latest APK is the **[latest release](https://github.com/yashas-13/accessdroid-termux/releases/latest)** (`v1.0.3`).

```
# SHA256  3caf05e5373c68542d58520d181fba2b7bde0c79cce54975e29aab41bf838829
```
```sh
curl -L https://github.com/yashas-13/accessdroid-termux/releases/latest/download/AccessDroid.apk -o AccessDroid.apk
```

## Troubleshooting

### AccessDroid not visible in Accessibility settings
1. **Uninstall first** if you previously installed an older version:
   ```sh
   am uninstall com.accessdroid.termux
   ```
2. Install the **latest APK** (v1.0.2+ uses `android.permission.BIND_ACCESSIBILITY_SERVICE`):
   ```sh
   termux-open ~/bin/accessdroid/build/AccessDroid.apk
   ```
3. Open Accessibility settings:
   ```sh
   am start -a android.settings.ACCESSIBILITY_SETTINGS
   ```
4. Look under **Downloaded services** (or **Installed services**).
   - On Android 11+ it may be under **Installed apps** → **Downloaded apps**.
   - If you don't see it, force-stop Termux and try again:
     ```sh
     am force-stop com.termux && am start -n com.termux/.app.TermuxActivity
     ```

### `amctl tap/swipe` returns "Is AccessDroid's accessibility service enabled?"
- The AccessibilityService is **not running**. Re-enable:
  ```sh
  am start -a android.settings.ACCESSIBILITY_SETTINGS
  ```
  Toggle **AccessDroid** OFF → wait 2s → toggle ON again.

### `amctl` commands fail with "Could not connect to socket"
- The termux-am socket is disabled. Enable it:
  ```sh
  sed -i 's/run-termux-am-socket-server=false/run-termux-am-socket-server=true/' ~/.termux/termux.properties
  termux-reload-settings
  ```
- If still not working, force-stop Termux and reopen.

### Service crashes or stops after app kill
- Android can kill AccessibilityServices under memory pressure.
- Enable **Ignore battery optimizations** for Termux:
  ```sh
  am start -a android.settings.IGNORE_BATTERY_OPTIMIZATION_SETTINGS
  ```
  Find Termux → toggle **Allow**.

### Verify service is running
```sh
settings get secure enabled_accessibility_services | grep accessdroid
```
If empty, the service is not enabled.

## Files
| File | Purpose |
|---|---|
| `accessdroid/AccessibilityServiceImpl.java` | AccessibilityService source |
| `accessdroid/src/TermuxBridge.java` | Loopback bridge: HMAC, UI tree, install, status |
| `accessdroid/src/InstallCoordinator.java` | `PackageInstaller` sessions |
| `accessdroid/src/InstallResultReceiver.java` | Session results, confirmation handoff |
| `accessdroid/src/SettingsActivity.java` | Onboarding + settings + status UI |
| `accessdroid/src/VlmAgentActivity.java` | Visual (VLM) agent loop |
| `accessdroid/build-local.sh` | builds a signed APK with Termux packages |
| `accessdroid/build.sh` | legacy build path that expects `~/android-sdk` |
| `accessdroid/build/local/AccessDroid.apk` | compiled APK |
| `amctl` | Termux CLI control script |
| `AGENTS.md` | repository guide for coding agents |

## Termux lifecycle recovery

The lifecycle endpoint uses the existing authenticated AccessDroid TCP
bridge. Opcode 4 takes a four-byte unsigned big-endian length followed by
UTF-8 JSON (up to 1024 bytes). Replies are JSON and the connection closes
after the reply.

- `{"action":"arm","service":"example"}` records explicit startup intent.
- `{"action":"status","service":"example"}` reports that intent (`armed`).
- `{"action":"disarm","service":"example"}` records explicit shutdown intent.
- `{"action":"termux-exit"}` disarms all registered services.
- `{"action":"register","service":"example","port":3010,"healthPath":"/health"}`
  arms the loopback watchdog for a service.

The Python client is also a CLI for shell and non-Python consumers:
`python3 termux_lifecycle.py status example`. In AccessDroid, grant **Allow
Termux recovery**, and in Termux enable `allow-external-apps`. Place the
idempotent shell launcher at `~/.config/accessdroid/lifecycle/example.sh`.
Call `Lifecycle("example").register(3010)` on explicit startup. A recovery
start must keep the existing registration and must not arm a stopped
service. The watchdog checks registered endpoints about once a minute
when Android permits, and dispatches unhealthy services through Termux
`RUN_COMMAND`. This is recovery, not a process survival guarantee.

A custom Stop notification should persist a local stop marker, disarm
the registration, then stop the process. The launcher must honor that
marker even when a recovery request is already queued. Explicit Start
clears the marker and registers the service again. Stock Termux's built-in
Exit is unchanged.

The reusable Termux-side framework lives in the global skill at
`~/.agents/skills/termux-lifecycle-supervisor/` (`termux_lifecycle.py`,
`lifecycle-hook.sh`, and `doctor`). It installs the named recovery hook for
any service and handles the marker, registration, notifications, and
diagnostics. Install the current library as
`~/.config/accessdroid/termux_lifecycle.py` for OpenChamber and other
consumers.
