# AGENTS.md — AccessDroid + amctl

Guide for coding agents working in this repository. Read it before changing the
Android app or `amctl`.

Upstream: <https://github.com/yashas-13/accessdroid-termux> (MIT). This fork adds
the Termux bridge and `PackageInstaller` installs from v1.0.7; keep the upstream
copyright notice and attribute the original work in docs.

## What this repo is

AccessDroid is a minimal Android app that exposes an `AccessibilityService`.
`amctl` is a Termux CLI that drives the service: gestures, text input, UI
inspection, APK installs. The app is built without Android Studio, in Termux.

## Layout

| Path | Purpose |
|---|---|
| `accessdroid/AccessibilityServiceImpl.java` | The service: broadcast commands, gesture dispatch, screenshot, starts the bridge |
| `accessdroid/src/TermuxBridge.java` | Authenticated loopback TCP server: UI tree XML, APK install, install status |
| `accessdroid/src/InstallCoordinator.java` | `PackageInstaller` session creation, APK copy, commit |
| `accessdroid/src/InstallResultReceiver.java` | Session result broadcast; opens Android's confirmation UI when required |
| `accessdroid/src/SettingsActivity.java` | On-device status/settings UI, pairing key dialog |
| `accessdroid/src/VlmAgentActivity.java` | VLM loop (screenshot → model → gesture) |
| `accessdroid/AndroidManifest.xml` | Components, permissions, `versionCode`/`versionName` |
| `accessdroid/build-local.sh` | Supported Termux build |
| `accessdroid/build.sh` | Legacy build that expects `~/android-sdk`; not used in Termux |
| `amctl` | Termux CLI (bash + inline Python for the bridge protocol) |

## Build (Termux, no SDK)

```sh
cd accessdroid
./build-local.sh              # add --rotate-key to change the pairing key
```

Requirements, all from `pkg`: `aapt2`, `openjdk-17` (or newer), `apksigner`.
`build-local.sh` downloads `android-36.jar` and R8 `8.13.17` into
`~/.cache/accessdroid-build/`. Use `javac --release 8` (not
`-source 1.8 -bootclasspath`, which fails on `LambdaMetafactory`); pass the
Android jar with `-cp`, and run D8 via R8.

`zip` is **not** installed in Termux; insert `classes.dex` with the Python
`zipfile` snippet already in the script. Keep the signing keystore
(`.android/debug.keystore`, git-ignored) stable: a different key cannot update
an installed build.

Every build compiles a generated `BuildPairing.KEY` and writes the same value
to `~/.config/accessdroid/bridge.key`.

## Pairing key rules

- The key is 32 random bytes, base64url without padding (43 chars).
- Sources: `~/.cache/accessdroid-build/pairing.key` (build input) and
  `~/.config/accessdroid/bridge.key` (CLI copy, mode 600).
- **Never** print the key in chat, logs, commits, or test output, and never
  copy it into the repo. When a test needs it, read the file inside the test.
- The app also shows and copies the key: Settings → *Show Termux pairing key*.
  That dialog is `FLAG_SECURE`.
- A new key requires reinstalling an APK built with it; rotate only with
  `build-local.sh --rotate-key`.

## Bridge protocol (`127.0.0.1:48723`)

The listener exists only while the AccessibilityService is connected. Both
sides prove the key; it is never transmitted.

1. Client sends 32 random bytes (`clientNonce`).
2. Server sends 32 bytes (`serverNonce`) then
   `HMAC-SHA256(key, "server" || clientNonce || serverNonce)`.
3. Client verifies and sends
   `HMAC-SHA256(key, "client" || clientNonce || serverNonce)`.
4. Client sends one opcode byte:
   - `1` → server replies with the active window's accessibility XML (UTF-8).
   - `2` → client sends `uint32` big-endian length + APK bytes (≤ 512 MB);
     server replies with one line of JSON.
   - `3` → server replies with the last install status JSON.
5. The server closes the connection after the reply. `amctl` reads until EOF.

Keep opcodes backward compatible: add new numbers, never repurpose them. JSON
states in use: `committed`, `awaiting_confirmation`, `confirmation_opened`,
`installed`, `failed`, `blocked`, `error`, `none`.

## APK installs and Android's limits

`InstallCoordinator` uses `PackageInstaller` sessions
(`MODE_FULL_INSTALL`, `USER_ACTION_NOT_REQUIRED`, `setPackageSource`). Android
silently applies an update only when **all** conditions hold (AOSP
`PackageInstallerSession.computeUserActionRequirement()`):

- `USER_ACTION_NOT_REQUIRED` is set and the app declares
  `UPDATE_PACKAGES_WITHOUT_USER_ACTION`;
- AccessDroid is the existing installer of record, the update owner, or is
  updating itself;
- the installed app meets the target-SDK floor for the OS version (Android 15:
  target API 33+);
- the silent-update throttle has not tripped.

Anything else yields `STATUS_PENDING_USER_ACTION`. There is no way to skip that
dialog on stock Android without root, ADB, Shizuku, device-owner, or a
signature permission — do not claim otherwise. The receiver starts the pending
intent; this works because the app has a bound accessibility service (background
activity start exemption). If `confirmation_blocked` appears, fix that
exemption path rather than adding a foreground service.

First installs also need **Install unknown apps** allowed for AccessDroid;
`createSession` throws `SecurityException` otherwise (`blocked` state).

## Security model

- Broadcast commands require the legacy shared secret and target the package
  explicitly.
- The bridge binds loopback only; it is not reachable from Wi-Fi.
- The UI tree omits text of password fields.
- XML attributes are capped at 512 chars; dump is capped at 1000 nodes / 32 deep.
- Do not add `android:debuggable`, do not log the key or screen text, and do not
  weaken the HMAC handshake.

## Testing checklist

```sh
cd accessdroid && ./build-local.sh
apksigner verify --min-sdk-version 35 build/local/AccessDroid.apk
cd .. && bash -n amctl
awk '/<<.PY.$/{f=1;next}/^PY$/{f=0}f' amctl > /tmp/amctl.py && python3 -m py_compile /tmp/amctl.py
amctl status          # bridge reachable and key matches
amctl tree | head -c 300
amctl install <apk>   # committed / confirmation_opened / installed
amctl status
```

Expected current behaviour on Android 15 (verified): self-update prompts the
first time, then succeeds silently once AccessDroid is the installer of record;
`amctl tree` returns the active app's XML while the service is enabled.

## Conventions

- Java 8 language level, no third-party dependencies, no AndroidX.
- UI is built programmatically; there are no XML layouts.
- Bump `android:versionCode` and `versionName` for every published APK.
- Keep `amctl` POSIX-safe bash and stdlib-only Python 3.
- Update `README.md` and this file when protocol, permissions, or build steps
  change.
