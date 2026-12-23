#!/bin/bash
# Flash — Android build. No Gradle: aapt2 -> javac -> d8 -> normalize -> zipalign -> apksigner.
# Reproducible: same source + same key + same pinned toolchain gives the same APK bytes.
set -e

ROOT="$(cd "$(dirname "$0")" && pwd)"
JAVA_HOME="${JAVA_HOME:-/workspace/toolchain/jdk-17.0.21.1+2}"
BT="${BT:-/workspace/toolchain/bt/android-14}"
ANDROID_JAR="${ANDROID_JAR:-/workspace/toolchain/android-35.jar}"
OUT="$ROOT/out"
TARGET_SDK="${TARGET_SDK:-35}"
VER="${VER:-1.0}"
VCODE="${VCODE:-1}"

export PATH="$JAVA_HOME/bin:$PATH"

# --- pinned toolchain ------------------------------------------------------
LOCK="$ROOT/toolchain.lock"
if [ -f "$LOCK" ]; then
  WANT_JAR="$(sed -n 's/^android_jar_sha256=//p' "$LOCK")"
  GOT_JAR="$(sha256sum "$ANDROID_JAR" | cut -d' ' -f1)"
  if [ "$WANT_JAR" != "$GOT_JAR" ]; then
    echo "toolchain mismatch: android.jar is $GOT_JAR, toolchain.lock pins $WANT_JAR" >&2
    echo "point ANDROID_JAR at the pinned platform jar, or update toolchain.lock on purpose" >&2
    exit 2
  fi
  TARGET_SDK="$(sed -n 's/^target_sdk=//p' "$LOCK")"
  WANT_BT="$(sed -n 's/^build_tools=//p' "$LOCK")"
  GOT_BT="$(sed -n 's/^Pkg.Revision=//p' "$BT/source.properties" 2>/dev/null | head -1)"
  if [ -n "$WANT_BT" ] && [ "$WANT_BT" != "$GOT_BT" ]; then
    echo "toolchain mismatch: build-tools $GOT_BT, toolchain.lock pins $WANT_BT" >&2
    exit 2
  fi
fi

rm -rf "$OUT"
mkdir -p "$OUT/res" "$OUT/gen" "$OUT/classes" "$OUT/dex"

echo "1/7 aapt2 compile"
"$BT/aapt2" compile --dir "$ROOT/app/res" -o "$OUT/res" 2>&1 | tail -5

echo "2/7 aapt2 link"
"$BT/aapt2" link \
  -o "$OUT/base.apk" \
  -I "$ANDROID_JAR" \
  --manifest "$ROOT/app/AndroidManifest.xml" \
  --min-sdk-version 26 \
  --target-sdk-version "$TARGET_SDK" \
  --version-code "$VCODE" \
  --version-name "$VER" \
  --java "$OUT/gen" \
  "$OUT/res"/*.flat

echo "3/7 javac"
find "$ROOT/core" "$ROOT/app/src" "$OUT/gen" -name '*.java' | LC_ALL=C sort > "$OUT/sources.txt"
set +e
javac -encoding UTF-8 -source 8 -target 8 -nowarn -classpath "$ANDROID_JAR" -d "$OUT/classes" @"$OUT/sources.txt" > "$OUT/javac.log" 2>&1
JRC=$?
set -e
grep -v -e 'bootstrap class path' -e '^Note:' "$OUT/javac.log" | tail -30 || true
if [ $JRC -ne 0 ]; then echo "javac failed"; exit 1; fi

echo "4/7 d8"
find "$OUT/classes" -name '*.class' | LC_ALL=C sort > "$OUT/classes.txt"
"$BT/d8" --min-api 26 --lib "$ANDROID_JAR" --output "$OUT/dex" @"$OUT/classes.txt" 2>&1 | tail -5

echo "5/7 package"
cd "$OUT/dex" && zip -q -X "$OUT/base.apk" classes.dex && cd "$ROOT"

echo "6/7 normalize timestamps + align"
python3 "$ROOT/tools/normalize_zip.py" "$OUT/base.apk" "$OUT/normalized.apk"
"$BT/zipalign" -f -p 4 "$OUT/normalized.apk" "$OUT/aligned.apk"

echo "7/7 sign"
"$BT/apksigner" sign \
  --ks "$ROOT/keystore/flash.jks" \
  --ks-pass "pass:$(cat "$ROOT/keystore/pass.txt")" \
  --key-pass "pass:$(cat "$ROOT/keystore/pass.txt")" \
  --ks-key-alias flash \
  --min-sdk-version 26 \
  --out "$OUT/Flash-$VER.apk" "$OUT/aligned.apk"
"$BT/apksigner" verify --print-certs "$OUT/Flash-$VER.apk" | head -4

ls -la "$OUT/Flash-$VER.apk"
sha256sum "$OUT/Flash-$VER.apk"
