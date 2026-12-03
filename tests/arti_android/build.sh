#!/bin/sh
# Synthetic, isolated Android probe; never includes the app signing key or state.
set -eu
cd "$(dirname "$0")/../.."
ROOT=$(pwd)
CACHE=${PRIVMSG_ANDROID_CACHE:-/tmp/privmsg-android-build}
WORK=${PRIVMSG_ARTI_PROBE_WORK:-"${XDG_CACHE_HOME:-$HOME/.cache}/privmsg-arti-android/probe"}
ARTI=${PRIVMSG_ARTI_ANDROID_BIN:-"${XDG_CACHE_HOME:-$HOME/.cache}/privmsg-arti-android/install/bin/arti"}
NDK=${PRIVMSG_ANDROID_NDK:-"$HOME/krux-nativa-3.3/android-ndk-r30"}
STRIP=${PRIVMSG_ANDROID_STRIP:-"$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip"}
SDK="$CACHE/sdk/android-35/android.jar"
TOOLS="$CACHE/sdk/android-15"
test -f "$ARTI"
mkdir -p "$WORK/classes" "$WORK/dex" "$WORK/lib/arm64-v8a" "$WORK/dist"
cp "$ARTI" "$WORK/lib/arm64-v8a/libarti.so"
rm -f "$WORK/lib/arm64-v8a/libarti-supervisor.so"
if [ "${PRIVMSG_PROBE_SUPERVISOR:-0}" = 1 ]; then
 SUPERVISOR=${PRIVMSG_ARTI_SUPERVISOR:-"$ROOT/build/arti-android/libarti-supervisor.so"}
 test -f "$SUPERVISOR"
 cp "$SUPERVISOR" "$WORK/lib/arm64-v8a/libarti-supervisor.so"
fi
"$STRIP" --strip-debug "$WORK/lib/arm64-v8a/libarti.so"
java -jar "$CACHE/ecj.jar" -1.8 -encoding UTF-8 -classpath "$SDK" -d "$WORK/classes" tests/arti_android/src/one/gentoober/artiprobe/*.java
(cd "$WORK/classes" && zip -qr "$WORK/app.jar" .)
java -cp "$CACHE/r8.jar" com.android.tools.r8.D8 --min-api 29 --lib "$SDK" --output "$WORK/dex" "$WORK/app.jar"
"$TOOLS/aapt" package -f -M "$ROOT/tests/arti_android/AndroidManifest.xml" -I "$SDK" -F "$WORK/unsigned.apk"
(cd "$WORK/dex" && zip -q -u "$WORK/unsigned.apk" classes.dex)
(cd "$WORK" && zip -q -r "$WORK/unsigned.apk" lib)
"$TOOLS/zipalign" -f -p 4 "$WORK/unsigned.apk" "$WORK/aligned.apk"
if [ ! -f "$WORK/probe.keystore" ]; then
 keytool -genkeypair -keystore "$WORK/probe.keystore" -storepass android -keypass android -alias probe -keyalg RSA -keysize 2048 -validity 3650 -dname 'CN=Privmsg Arti Probe' -noprompt >/dev/null 2>&1
fi
"$TOOLS/apksigner" sign --ks "$WORK/probe.keystore" --ks-key-alias probe --ks-pass pass:android --key-pass pass:android --out "$WORK/dist/artiprobe.apk" "$WORK/aligned.apk"
"$TOOLS/apksigner" verify "$WORK/dist/artiprobe.apk"
printf 'APK sonda: %s\n' "$WORK/dist/artiprobe.apk"
