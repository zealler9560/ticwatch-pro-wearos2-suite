#!/usr/bin/env bash
# Manual APK build without Gradle: aapt2 + javac + d8 + zipalign + apksigner.
#
# Usage:
#   scripts/build-manual.sh <project-dir> <output.apk>
#
# Supported layouts:
#   <project>/AndroidManifest.xml + res/ + src/
#   <project>/app/src/main/AndroidManifest.xml + app/src/main/res + app/src/main/java
#
# Environment:
#   ANDROID_HOME / ANDROID_SDK_ROOT  Android SDK location (default: ~/android-sdk)
#   BUILD_TOOLS_VERSION              e.g. 35.0.0 (default: newest installed)
#   ANDROID_PLATFORM                 e.g. android-35 (default: newest installed)
#   JAVA_HOME                        JDK location (javac/keytool must be on PATH otherwise)
#   KEYSTORE                         signing keystore (default: build/debug.keystore, generated)
#   KEY_ALIAS / KEYSTORE_PASS / KEY_PASS
set -euo pipefail

if [ $# -ne 2 ]; then
  echo "usage: $0 <project-dir> <output.apk>" >&2
  exit 2
fi

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
PROJECT="$(cd "$1" && pwd)"
OUTPUT="$2"
case "$OUTPUT" in
  /*) ;;
  *) OUTPUT="$PWD/$OUTPUT" ;;
esac

SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/android-sdk}}"
if [ ! -d "$SDK" ]; then
  echo "Android SDK not found: $SDK (set ANDROID_HOME)" >&2
  exit 1
fi

if [ -n "${JAVA_HOME:-}" ]; then
  export PATH="$JAVA_HOME/bin:$PATH"
fi

BT_VERSION="${BUILD_TOOLS_VERSION:-$(ls "$SDK/build-tools" | sort -V | tail -n 1)}"
BT="$SDK/build-tools/$BT_VERSION"
PLATFORM="${ANDROID_PLATFORM:-$(ls "$SDK/platforms" | sort -V | tail -n 1)}"
ANDROID_JAR="$SDK/platforms/$PLATFORM/android.jar"
for f in "$BT/aapt2" "$BT/d8" "$BT/zipalign" "$BT/apksigner" "$ANDROID_JAR"; do
  if [ ! -e "$f" ]; then
    echo "missing build tool/file: $f" >&2
    exit 1
  fi
done

if [ -f "$PROJECT/app/src/main/AndroidManifest.xml" ]; then
  MANIFEST="$PROJECT/app/src/main/AndroidManifest.xml"
  RES_DIR="$PROJECT/app/src/main/res"
  SRC_DIR="$PROJECT/app/src/main/java"
else
  MANIFEST="$PROJECT/AndroidManifest.xml"
  RES_DIR="$PROJECT/res"
  SRC_DIR="$PROJECT/src"
fi

MIN_SDK="$(grep -o 'android:minSdkVersion="[0-9]*"' "$MANIFEST" | head -n1 | grep -o '[0-9]*' || true)"
TARGET_SDK="$(grep -o 'android:targetSdkVersion="[0-9]*"' "$MANIFEST" | head -n1 | grep -o '[0-9]*' || true)"
MIN_SDK="${MIN_SDK:-25}"
TARGET_SDK="${TARGET_SDK:-28}"

WORK="$ROOT/build/manual-$(basename "$PROJECT")"
rm -rf "$WORK"
mkdir -p "$WORK/compiled" "$WORK/classes" "$WORK/dex" "$(dirname "$OUTPUT")"

# Watch faces need the legacy wearable support library. Fetch the official
# AAR from Google Maven (not vendored in this repo) and dex only the
# android/support/wearable classes, which is all these projects load.
WEARABLE_CP=""
WEARABLE_DEX=""
if grep -Rqs 'CanvasWatchFaceService' "$SRC_DIR"; then
  CACHE="$ROOT/.cache/wearable-2.9.0"
  mkdir -p "$CACHE"
  if [ ! -f "$CACHE/classes.jar" ]; then
    AAR="$CACHE/wearable-2.9.0.aar"
    if [ ! -f "$AAR" ]; then
      curl -fL --retry 3 -o "$AAR" \
        "https://dl.google.com/dl/android/maven2/com/google/android/support/wearable/2.9.0/wearable-2.9.0.aar"
    fi
    (cd "$CACHE" && unzip -o -q wearable-2.9.0.aar classes.jar)
    python3 - "$CACHE/classes.jar" "$CACHE/wearable-slim.jar" <<'PY'
import sys, zipfile
src, dst = sys.argv[1], sys.argv[2]
with zipfile.ZipFile(src) as zin, zipfile.ZipFile(dst, "w", zipfile.ZIP_DEFLATED) as zout:
    for item in zin.infolist():
        if item.filename.startswith("android/support/wearable/"):
            zout.writestr(item, zin.read(item.filename))
PY
  fi
  WEARABLE_CP=":$CACHE/classes.jar"
  WEARABLE_DEX="$CACHE/wearable-slim.jar"
fi

mkdir -p "$WORK/gen"
"$BT/aapt2" compile --dir "$RES_DIR" -o "$WORK/compiled"
"$BT/aapt2" link -o "$WORK/base.apk" -I "$ANDROID_JAR" \
  --manifest "$MANIFEST" --java "$WORK/gen" \
  --min-sdk-version "$MIN_SDK" --target-sdk-version "$TARGET_SDK" \
  "$WORK"/compiled/*.flat

# shellcheck disable=SC2046
javac -source 8 -target 8 -nowarn \
  -cp "$ANDROID_JAR$WEARABLE_CP" \
  -d "$WORK/classes" \
  $(find "$SRC_DIR" "$WORK/gen" -name '*.java')

# shellcheck disable=SC2046
"$BT/d8" --min-api "$MIN_SDK" --lib "$ANDROID_JAR" --output "$WORK/dex" \
  $(find "$WORK/classes" -name '*.class') $WEARABLE_DEX

cp "$WORK/dex/classes.dex" "$WORK/classes.dex"
(cd "$WORK" && zip -q base.apk classes.dex)
# Some SDK installs ship zipalign without its libc++ in the same
# build-tools folder; fall back to any copy inside the SDK.
ZIPALIGN_LIB="$BT/lib64"
if [ ! -e "$ZIPALIGN_LIB/libc++.so" ]; then
  for cand in "$SDK"/build-tools/*/lib64 "$SDK/platform-tools/lib64"; do
    if [ -e "$cand/libc++.so" ]; then ZIPALIGN_LIB="$cand"; break; fi
  done
fi
LD_LIBRARY_PATH="$ZIPALIGN_LIB${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}" \
  "$BT/zipalign" -f 4 "$WORK/base.apk" "$WORK/aligned.apk"

KEYSTORE="${KEYSTORE:-$ROOT/build/debug.keystore}"
KEY_ALIAS="${KEY_ALIAS:-androiddebugkey}"
KEYSTORE_PASS="${KEYSTORE_PASS:-android}"
KEY_PASS="${KEY_PASS:-android}"
mkdir -p "$(dirname "$KEYSTORE")"
if [ ! -f "$KEYSTORE" ]; then
  keytool -genkeypair -keystore "$KEYSTORE" -alias "$KEY_ALIAS" \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass "$KEYSTORE_PASS" -keypass "$KEY_PASS" \
    -dname "CN=Android Debug,O=Android,C=US" >/dev/null 2>&1
fi

"$BT/apksigner" sign --ks "$KEYSTORE" --ks-key-alias "$KEY_ALIAS" \
  --ks-pass "pass:$KEYSTORE_PASS" --key-pass "pass:$KEY_PASS" \
  --out "$OUTPUT" "$WORK/aligned.apk"
"$BT/apksigner" verify "$OUTPUT"
echo "built: $OUTPUT"
