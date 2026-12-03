#!/bin/sh
# Build an isolated, synthetic-key probe. Does not install or touch the app.
set -eu
cd "$(dirname "$0")/../../.."
ROOT=$(pwd)
CACHE=${PRIVMSG_ANDROID_CACHE:-/tmp/privmsg-android-build}
SDK="$CACHE/sdk/android-35/android.jar"
TOOLS="$CACHE/sdk/android-15"
WORK=$(mktemp -d /tmp/privmsg-gpg-protection-XXXXXXXX)
trap 'rm -rf "$WORK"' EXIT HUP INT TERM
./prepare-gpg.sh
mkdir -p "$WORK/classes" "$WORK/dex" "$WORK/lib/arm64-v8a" dist
cp app/src/main/jniLibs/arm64-v8a/*.so "$WORK/lib/arm64-v8a/"
java -jar "$CACHE/ecj.jar" -1.8 -encoding UTF-8 -classpath "$SDK" -d "$WORK/classes" \
 app/src/main/java/one/gentoober/privmsg/GpgEngine.java \
 app/src/main/java/one/gentoober/privmsg/DirectorySync.java \
 app/src/main/java/one/gentoober/privmsg/SocketFailureClassifier.java \
 tests/device/gpg_protection/GpgPassProbe.java
(cd "$WORK/classes" && zip -qr "$WORK/classes.jar" .)
java -cp "$CACHE/r8.jar" com.android.tools.r8.D8 --min-api 29 --lib "$SDK" --output "$WORK/dex" "$WORK/classes.jar"
"$TOOLS/aapt" package -f -M tests/device/gpg_protection/AndroidManifest.xml -I "$SDK" -F "$WORK/unsigned.apk"
(cd "$WORK/dex" && zip -q -u "$WORK/unsigned.apk" classes.dex)
(cd "$WORK" && zip -q -r "$WORK/unsigned.apk" lib)
"$TOOLS/zipalign" -f -p 4 "$WORK/unsigned.apk" "$WORK/aligned.apk"
keytool -genkeypair -keystore "$WORK/test.keystore" -storepass android -keypass android -alias synthetic -keyalg RSA -keysize 2048 -validity 30 -dname 'CN=Synthetic probe' -noprompt >/dev/null 2>&1
"$TOOLS/apksigner" sign --ks "$WORK/test.keystore" --ks-key-alias synthetic --ks-pass pass:android --key-pass pass:android --out "$ROOT/dist/gpg-protection-test-only.apk" "$WORK/aligned.apk"
"$TOOLS/apksigner" verify "$ROOT/dist/gpg-protection-test-only.apk"
