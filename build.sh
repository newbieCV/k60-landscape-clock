#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")" && pwd)"
ANDROID_HOME="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
PLATFORM_JAR="$ANDROID_HOME/platforms/android-34/android.jar"
BUILD_TOOLS_VERSION="$(ls "$ANDROID_HOME/build-tools" | sort | tail -n 1)"
BUILD_TOOLS_DIR="$ANDROID_HOME/build-tools/$BUILD_TOOLS_VERSION"

if [[ ! -f "$PLATFORM_JAR" ]]; then
  echo "Missing Android platform jar: $PLATFORM_JAR" >&2
  exit 1
fi

if [[ -z "$BUILD_TOOLS_DIR" ]]; then
  echo "Missing Android build-tools under: $ANDROID_HOME/build-tools" >&2
  exit 1
fi

AAPT2="$BUILD_TOOLS_DIR/aapt2"
D8="$BUILD_TOOLS_DIR/d8"
ZIPALIGN="$BUILD_TOOLS_DIR/zipalign"
APKSIGNER="$BUILD_TOOLS_DIR/apksigner"

OUT_DIR="$ROOT_DIR/build"
DIST_DIR="$ROOT_DIR/dist"
KEYSTORE="$OUT_DIR/debug.keystore"

mkdir -p "$OUT_DIR/gen" "$OUT_DIR/classes" "$OUT_DIR/dex" "$DIST_DIR"

"$AAPT2" compile --dir "$ROOT_DIR/app/src/main/res" -o "$OUT_DIR/compiled.zip"
"$AAPT2" link \
  -o "$OUT_DIR/unsigned.apk" \
  -I "$PLATFORM_JAR" \
  --manifest "$ROOT_DIR/app/src/main/AndroidManifest.xml" \
  "$OUT_DIR/compiled.zip" \
  --java "$OUT_DIR/gen"

find "$OUT_DIR/gen" "$ROOT_DIR/app/src/main/java" -name '*.java' -print > "$OUT_DIR/sources.list"
javac -source 8 -target 8 -bootclasspath "$PLATFORM_JAR" -d "$OUT_DIR/classes" @"$OUT_DIR/sources.list"
jar cf "$OUT_DIR/classes.jar" -C "$OUT_DIR/classes" .
"$D8" --min-api 23 --lib "$PLATFORM_JAR" --output "$OUT_DIR/dex" "$OUT_DIR/classes.jar"

cp "$OUT_DIR/unsigned.apk" "$OUT_DIR/unsigned-with-dex.apk"
(cd "$OUT_DIR/dex" && zip -q -g "$OUT_DIR/unsigned-with-dex.apk" classes.dex)
"$ZIPALIGN" -f 4 "$OUT_DIR/unsigned-with-dex.apk" "$OUT_DIR/aligned.apk"

if [[ ! -f "$KEYSTORE" ]]; then
  keytool -genkeypair \
    -keystore "$KEYSTORE" \
    -storepass android \
    -keypass android \
    -alias androiddebugkey \
    -keyalg RSA \
    -keysize 2048 \
    -validity 10000 \
    -dname "CN=Android Debug,O=Android,C=US"
fi

"$APKSIGNER" sign \
  --ks "$KEYSTORE" \
  --ks-pass pass:android \
  --key-pass pass:android \
  --out "$DIST_DIR/landscape-clock.apk" \
  "$OUT_DIR/aligned.apk"

"$APKSIGNER" verify --verbose "$DIST_DIR/landscape-clock.apk"
echo "Built: $DIST_DIR/landscape-clock.apk"
