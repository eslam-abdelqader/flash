#!/bin/bash
# Flash — Android build. No Gradle: aapt2 -> javac -> d8 -> apksigner.
set -e

ROOT="$(cd "$(dirname "$0")" && pwd)"
JAVA_HOME="${JAVA_HOME:-/workspace/toolchain/jdk-17.0.21.1+2}"
BT="${BT:-/workspace/toolchain/bt/android-14}"
ANDROID_JAR="${ANDROID_JAR:-/workspace/toolchain/android-33.jar}"
OUT="$ROOT/out"
VER="${VER:-1.0}"
VCODE="${VCODE:-1}"

export PATH="$JAVA_HOME/bin:$PATH"

rm -rf "$OUT"
mkdir -p "$OUT/res" "$OUT/gen" "$OUT/classes" "$OUT/dex"

echo "1/6 aapt2 compile"
"$BT/aapt2" compile --dir "$ROOT/app/res" -o "$OUT/res" 2>&1 | tail -5

echo "2/6 aapt2 link"
"$BT/aapt2" link \
  -o "$OUT/base.apk" \
  -I "$ANDROID_JAR" \
  --manifest "$ROOT/app/AndroidManifest.xml" \
  --min-sdk-version 26 \
  --target-sdk-version 33 \
  --version-code "$VCODE" \
  --version-name "$VER" \
  --java "$OUT/gen" \
  "$OUT/res"/*.flat

echo "3/6 javac"
find "$ROOT/core" "$ROOT/app/src" "$OUT/gen" -name '*.java' > "$OUT/sources.txt"
set +e
javac -encoding UTF-8 -source 8 -target 8 -nowarn -classpath "$ANDROID_JAR" -d "$OUT/classes" @"$OUT/sources.txt" > "$OUT/javac.log" 2>&1
JRC=$?
set -e
grep -v -e 'bootstrap class path' -e '^Note:' "$OUT/javac.log" | tail -30 || true
if [ $JRC -ne 0 ]; then echo "javac failed"; exit 1; fi

echo "4/6 d8"
find "$OUT/classes" -name '*.class' > "$OUT/classes.txt"
"$BT/d8" --min-api 26 --lib "$ANDROID_JAR" --output "$OUT/dex" @"$OUT/classes.txt" 2>&1 | tail -5

echo "5/6 package"
cd "$OUT/dex" && zip -q -X "$OUT/base.apk" classes.dex && cd "$ROOT"
"$BT/zipalign" -f -p 4 "$OUT/base.apk" "$OUT/aligned.apk"

echo "6/6 sign"
"$BT/apksigner" sign \
  --ks "$ROOT/keystore/flash.jks" \
  --ks-pass "pass:$(cat "$ROOT/keystore/pass.txt")" \
  --key-pass "pass:$(cat "$ROOT/keystore/pass.txt")" \
  --ks-key-alias flash \
  --min-sdk-version 26 \
  --out "$OUT/Flash-$VER.apk" "$OUT/aligned.apk"
"$BT/apksigner" verify --print-certs "$OUT/Flash-$VER.apk" | head -4

ls -la "$OUT/Flash-$VER.apk"
