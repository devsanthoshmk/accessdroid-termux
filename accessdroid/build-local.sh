#!/data/data/com.termux/files/usr/bin/bash
# Builds AccessDroid in Termux with pkg aapt2 + openjdk + R8 (no Android SDK).
# Usage: ./build-local.sh [--rotate-key]
set -euo pipefail
cd "$(dirname "$0")"
REPO_ROOT="$(cd .. && pwd)"
CACHE="${XDG_CACHE_HOME:-$HOME/.cache}/accessdroid-build"
OUT=build/local
PLATFORM="$CACHE/android-36.jar"
R8="$CACHE/r8.jar"
KEY_FILE="$CACHE/pairing.key"
CLI_KEY="$HOME/.config/accessdroid/bridge.key"
KEYSTORE="$REPO_ROOT/.android/debug.keystore"

mkdir -p "$CACHE"
if [ ! -s "$PLATFORM" ]; then
    echo "Fetching android.jar for API 36"
    curl -fsSL --retry 2 https://dl.google.com/android/repository/platform-36_r02.zip -o "$CACHE/platform.zip"
    unzip -p "$CACHE/platform.zip" "$(unzip -Z1 "$CACHE/platform.zip" | grep '/android.jar$')" > "$PLATFORM"
    rm -f "$CACHE/platform.zip"
fi
if [ ! -s "$R8" ]; then
    echo "Fetching R8"
    curl -fsSL --retry 2 https://dl.google.com/dl/android/maven2/com/android/tools/r8/8.13.17/r8-8.13.17.jar -o "$R8"
fi

# The pairing key lives outside the repository and is reused by later builds,
# so rebuilding does not un-pair the app from Termux. --rotate-key makes a new one.
if [ "${1:-}" = "--rotate-key" ] || [ ! -s "$KEY_FILE" ]; then
    python3 -c 'import base64,secrets;print(base64.urlsafe_b64encode(secrets.token_bytes(32)).rstrip(b"=").decode())' > "$KEY_FILE"
    chmod 600 "$KEY_FILE"
fi
KEY="$(cat "$KEY_FILE")"
install -d -m 700 "$(dirname "$CLI_KEY")"
umask 077
printf '%s' "$KEY" > "$CLI_KEY"

rm -rf "$OUT"
mkdir -p "$OUT/gen" "$OUT/classes" "$OUT/dex"
cat > "$OUT/gen/BuildPairing.java" <<EOF
package com.accessdroid.termux;

final class BuildPairing {
    static final String KEY = "$KEY";

    private BuildPairing() { }
}
EOF

aapt2 compile --dir res -o "$OUT/res.zip"
aapt2 link -o "$OUT/unsigned.apk" --manifest AndroidManifest.xml -I "$PLATFORM" \
    --java "$OUT/gen-r" "$OUT/res.zip"

SRCS=()
while IFS= read -r file; do SRCS+=("$file"); done < <(find . -maxdepth 2 -name '*.java' -print)
while IFS= read -r file; do SRCS+=("$file"); done < <(find "$OUT/gen" "$OUT/gen-r" -name '*.java' -print)
javac -encoding UTF-8 --release 8 -cp "$PLATFORM" -d "$OUT/classes" "${SRCS[@]}"

jar cf "$OUT/classes.jar" -C "$OUT/classes" .
java -cp "$R8" com.android.tools.r8.D8 --output "$OUT/dex" --lib "$PLATFORM" \
    --min-api 24 "$OUT/classes.jar"
python3 - "$OUT" <<'PY'
import sys
from pathlib import Path
from zipfile import ZIP_DEFLATED, ZipFile
out = Path(sys.argv[1])
with ZipFile(out / "unsigned.apk", "a", compression=ZIP_DEFLATED) as apk:
    apk.write(out / "dex" / "classes.dex", "classes.dex")
PY

if [ ! -f "$KEYSTORE" ]; then
    mkdir -p "$(dirname "$KEYSTORE")"
    keytool -genkeypair -keystore "$KEYSTORE" -alias androiddebugkey -keyalg RSA \
        -keysize 2048 -validity 10000 -storepass android -keypass android \
        -dname "CN=AccessDroid Local Debug"
fi
apksigner sign --ks "$KEYSTORE" --ks-pass pass:android --key-pass pass:android \
    --out "$OUT/AccessDroid.apk" "$OUT/unsigned.apk"
apksigner verify --min-sdk-version 35 "$OUT/AccessDroid.apk"
aapt2 dump badging "$OUT/AccessDroid.apk" | head -1
echo "APK: $(pwd)/$OUT/AccessDroid.apk"
