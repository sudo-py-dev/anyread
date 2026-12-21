#!/usr/bin/env bash
# Release build for ClearRead (framework-only Kotlin, no Gradle/AndroidX).
# Re-runnable: reuses the saved signing keystore; generates it once if absent.
# The keystore password is never printed.
set -euo pipefail
umask 077

PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
VERSION_NAME="1.10.0"
APP_NAME="ClearRead"

export JAVA_HOME="${JAVA_HOME:?set JAVA_HOME to a JDK 17}"
export ANDROID_HOME="${ANDROID_HOME:?set ANDROID_HOME to an Android SDK with platform 35}"
export PATH="$JAVA_HOME/bin:$PATH"
BUILD_TOOLS="$ANDROID_HOME/build-tools/35.0.0"
PLATFORM_JAR="$ANDROID_HOME/platforms/android-35/android.jar"
KOTLINC="${KOTLINC:-kotlinc}"
KOTLIN_STDLIB="${KOTLIN_STDLIB:-$(dirname "$(command -v "$KOTLINC" 2>/dev/null || echo "$KOTLINC")")/../lib/kotlin-stdlib.jar}"
KEY_DIR="${KEY_DIR:-$HOME/.clearread-signing}"
KEYSTORE="${KEYSTORE:-$KEY_DIR/clearread.keystore}"
KEY_PASS_FILE="${KEY_PASS_FILE:-$KEY_DIR/keystore-password.txt}"
KEY_ALIAS="${KEY_ALIAS:-clearread}"
OUT_DIR="${OUT_DIR:-$PROJECT_DIR/out}"
OUT_APK="$OUT_DIR/$APP_NAME-v$VERSION_NAME.apk"
BUILD_DIR="$PROJECT_DIR/build"

for tool in "$JAVA_HOME/bin/keytool" "$BUILD_TOOLS/aapt2" "$BUILD_TOOLS/d8" \
        "$BUILD_TOOLS/zipalign" "$BUILD_TOOLS/apksigner" "$PLATFORM_JAR" \
        "$KOTLINC" "$KOTLIN_STDLIB"; do
    if [ ! -e "$tool" ]; then echo "Missing toolchain file: $tool" >&2; exit 1; fi
done

mkdir -p "$KEY_DIR"; chmod 700 "$KEY_DIR"
if [ ! -f "$KEYSTORE" ]; then
    if [ -f "$KEY_PASS_FILE" ]; then
        echo "Password file exists but keystore is missing; refusing to guess." >&2; exit 1
    fi
    python3 - "$KEY_PASS_FILE" <<'PY'
import secrets, sys, os
fd = os.open(sys.argv[1], os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
with os.fdopen(fd, "w") as f: f.write(secrets.token_urlsafe(36) + "\n")
PY
    chmod 600 "$KEY_PASS_FILE"
    "$JAVA_HOME/bin/keytool" -genkeypair -keystore "$KEYSTORE" -storetype PKCS12 \
        -storepass:file "$KEY_PASS_FILE" -keypass:file "$KEY_PASS_FILE" \
        -alias "$KEY_ALIAS" -keyalg RSA -keysize 4096 -validity 10000 \
        -dname "CN=sudo-py-dev, O=sudo-py-dev, C=IL" >/dev/null
    chmod 600 "$KEYSTORE"
    echo "Generated new signing keystore at $KEYSTORE"
else
    echo "Reusing existing signing keystore at $KEYSTORE"
fi
chmod 600 "$KEYSTORE" "$KEY_PASS_FILE"

rm -rf "$BUILD_DIR"
mkdir -p "$BUILD_DIR/gen" "$BUILD_DIR/classes" "$BUILD_DIR/dex" "$OUT_DIR"

"$BUILD_TOOLS/aapt2" compile --dir "$PROJECT_DIR/res" -o "$BUILD_DIR/res.zip"
"$BUILD_TOOLS/aapt2" link -o "$BUILD_DIR/unsigned.apk" -I "$PLATFORM_JAR" \
    --manifest "$PROJECT_DIR/AndroidManifest.xml" --java "$BUILD_DIR/gen" \
    "$BUILD_DIR/res.zip"

# Compile Kotlin against android.jar (JVM target 1.8 for d8)
find "$PROJECT_DIR/src" -name '*.kt' > "$BUILD_DIR/sources.txt"
"$KOTLINC" -classpath "$PLATFORM_JAR:$KOTLIN_STDLIB" -jvm-target 1.8 -no-stdlib \
    -d "$BUILD_DIR/classes" @"$BUILD_DIR/sources.txt"

find "$BUILD_DIR/classes" -name '*.class' > "$BUILD_DIR/classes.txt"
"$BUILD_TOOLS/d8" --release --min-api 26 --lib "$PLATFORM_JAR" \
    --output "$BUILD_DIR/dex" @"$BUILD_DIR/classes.txt" "$KOTLIN_STDLIB"

python3 - "$BUILD_DIR/unsigned.apk" "$BUILD_DIR/dex" <<'PY'
import sys, zipfile, os
apk, dexdir = sys.argv[1], sys.argv[2]
with zipfile.ZipFile(apk, "a", zipfile.ZIP_DEFLATED) as z:
    for name in sorted(os.listdir(dexdir)):
        if name.endswith(".dex"):
            z.write(os.path.join(dexdir, name), name)
PY

"$BUILD_TOOLS/zipalign" -f -p 4 "$BUILD_DIR/unsigned.apk" "$BUILD_DIR/aligned.apk"

SIGNING_PASSWORD="$(cat "$KEY_PASS_FILE")"
export SIGNING_PASSWORD
"$BUILD_TOOLS/apksigner" sign --ks "$KEYSTORE" --ks-key-alias "$KEY_ALIAS" \
    --ks-pass "env:SIGNING_PASSWORD" --key-pass "env:SIGNING_PASSWORD" \
    --v1-signing-enabled false --v2-signing-enabled true --v3-signing-enabled true \
    --out "$OUT_APK" "$BUILD_DIR/aligned.apk"
unset SIGNING_PASSWORD
chmod 644 "$OUT_APK"
rm -f "$OUT_APK.idsig"

echo "== apksigner verify =="
"$BUILD_TOOLS/apksigner" verify --verbose --print-certs "$OUT_APK"
echo "== badging =="
"$BUILD_TOOLS/aapt2" dump badging "$OUT_APK" | head -20
echo "== permissions =="
"$BUILD_TOOLS/aapt2" dump permissions "$OUT_APK" || true
ls -lh "$OUT_APK"; sha256sum "$OUT_APK"
echo "Built $OUT_APK"
