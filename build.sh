#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "$0")" && pwd)"
SDK="${ANDROID_SDK_ROOT:-/opt/android-sdk}"
BT="$SDK/build-tools/35.0.0"
PLATFORM="$SDK/platforms/android-36/android.jar"
LIBXPOSED_JAR="$ROOT/libs/libxposed-api-102.jar"

BUILD="$ROOT/build"
OUT="$ROOT/dist"
KEYSTORE="$ROOT/.keystore/release.jks"
APK_NAME="HyperOS-WiFi7-Hotspot-v1.0.1.apk"

if [ ! -f "$LIBXPOSED_JAR" ]; then
  echo "[0/6] Downloading official io.github.libxposed:api:102.0.0..."
  mkdir -p "$ROOT/libs"
  curl -fsSL "https://repo1.maven.org/maven2/io/github/libxposed/api/102.0.0/api-102.0.0.aar" \
    -o "$ROOT/libs/api-102.0.0.aar"
  unzip -p "$ROOT/libs/api-102.0.0.aar" classes.jar > "$LIBXPOSED_JAR"
fi

rm -rf "$BUILD"
mkdir -p "$BUILD/res-flat" "$BUILD/gen" "$BUILD/app-cls" "$BUILD/dex" "$OUT" "$ROOT/.keystore"

echo "[1/6] Compiling resources with aapt2..."
"$BT/aapt2" compile --dir "$ROOT/res" -o "$BUILD/res-flat/res.zip"
"$BT/aapt2" link \
  -I "$PLATFORM" \
  --manifest "$ROOT/AndroidManifest.xml" \
  --java "$BUILD/gen" \
  --min-sdk-version 33 \
  --target-sdk-version 36 \
  -o "$BUILD/base.apk" \
  "$BUILD/res-flat/res.zip"

echo "[2/6] Compiling module sources against official libxposed API 102 (compileOnly)..."
find "$ROOT/src" "$BUILD/gen" -name '*.java' > "$BUILD/src.list"
javac --release 17 -Xlint:all,-serial -cp "$PLATFORM:$LIBXPOSED_JAR" \
  -d "$BUILD/app-cls" @"$BUILD/src.list"

echo "[3/6] Converting module classes to DEX (d8, excluding libxposed API)..."
find "$BUILD/app-cls" -name '*.class' > "$BUILD/cls.list"
"$BT/d8" --release --min-api 33 --lib "$PLATFORM" --classpath "$LIBXPOSED_JAR" \
  --output "$BUILD/dex" @"$BUILD/cls.list"

echo "[4/6] Packaging DEX + META-INF/xposed metadata & aligning APK..."
cp "$BUILD/base.apk" "$BUILD/unaligned.apk"
(cd "$BUILD/dex" && zip -q -u "$BUILD/unaligned.apk" classes.dex)
(cd "$ROOT/resources" && zip -q -r -u "$BUILD/unaligned.apk" META-INF/xposed)
"$BT/zipalign" -f -p 4 "$BUILD/unaligned.apk" "$BUILD/aligned.apk"

if [ ! -f "$KEYSTORE" ]; then
  echo "[*] Generating release keystore..."
  keytool -genkeypair -v \
    -keystore "$KEYSTORE" \
    -storepass "hyperoswifi7" \
    -keypass "hyperoswifi7" \
    -alias "release" \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Akenari011, OU=HyperOS, O=OpenSource, L=Tokyo, ST=Tokyo, C=JP" >/dev/null 2>&1
fi

echo "[5/6] Signing APK (v1+v2+v3)..."
"$BT/apksigner" sign \
  --ks "$KEYSTORE" \
  --ks-key-alias "release" \
  --ks-pass "pass:hyperoswifi7" \
  --key-pass "pass:hyperoswifi7" \
  --v1-signing-enabled true \
  --v2-signing-enabled true \
  --v3-signing-enabled true \
  --out "$OUT/$APK_NAME" \
  "$BUILD/aligned.apk"

echo "[6/6] Running strict APK static & signature audit..."
"$BT/apksigner" verify --verbose "$OUT/$APK_NAME"
"$BT/aapt2" dump badging "$OUT/$APK_NAME" | head -n 20
unzip -l "$OUT/$APK_NAME"

# Ensure META-INF/xposed files exist
for f in META-INF/xposed/module.prop META-INF/xposed/java_init.list META-INF/xposed/scope.list; do
  unzip -l "$OUT/$APK_NAME" | grep -q "$f" || { echo "FATAL: missing $f"; exit 1; }
done

# Ensure libxposed API classes are NOT bundled into classes.dex (compileOnly contract)
if "$BT/dexdump" -f "$BUILD/dex/classes.dex" | grep -E "Class descriptor.*Lio/github/libxposed/"; then
  echo "FATAL: libxposed API classes leaked into classes.dex!"
  exit 1
fi
if "$BT/dexdump" -f "$BUILD/dex/classes.dex" | grep -E "Class descriptor.*Lde/robv/android/xposed/"; then
  echo "FATAL: legacy Xposed API classes present!"
  exit 1
fi
echo "STATIC AUDIT PASSED: pure Modern libxposed API 102 APK ready!"
ls -lh "$OUT/$APK_NAME"
