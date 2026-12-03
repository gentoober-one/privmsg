#!/bin/sh
set -eu
cd "$(dirname "$0")/../.."
CACHE=${PRIVMSG_ANDROID_CACHE:-/tmp/privmsg-android-build}
SDK="$CACHE/sdk/android-35/android.jar"
TOOLS="$CACHE/sdk/android-15"
WORK=${PRIVMSG_INPUT_PROBE_WORK:-/tmp/privmsg-input-device-probe}
test -f "$SDK" && test -f "$CACHE/ecj.jar" && test -f "$CACHE/r8.jar" || { echo 'Cache Android indisponível.' >&2; exit 1; }
mkdir -p "$WORK/classes" "$WORK/dex" "$WORK/dist"
java -jar "$CACHE/ecj.jar" -1.8 -encoding UTF-8 -classpath "$SDK" -d "$WORK/classes" tests/device_input/src/one/gentoober/inputprobe/InputProbeActivity.java
(cd "$WORK/classes" && zip -qr "$WORK/app.jar" .)
java -cp "$CACHE/r8.jar" com.android.tools.r8.D8 --min-api 29 --lib "$SDK" --output "$WORK/dex" "$WORK/app.jar"
"$TOOLS/aapt" package -f -M tests/device_input/AndroidManifest.xml -I "$SDK" -F "$WORK/unsigned.apk"
(cd "$WORK/dex" && zip -q -u "$WORK/unsigned.apk" classes.dex)
"$TOOLS/zipalign" -f -p 4 "$WORK/unsigned.apk" "$WORK/aligned.apk"
if [ ! -f "$WORK/probe.keystore" ]; then
  keytool -genkeypair -keystore "$WORK/probe.keystore" -storepass android -keypass android -alias probe -keyalg RSA -keysize 2048 -validity 3650 -dname 'CN=Privmsg Input Probe' -noprompt >/dev/null 2>&1
fi
"$TOOLS/apksigner" sign --ks "$WORK/probe.keystore" --ks-key-alias probe --ks-pass pass:android --key-pass pass:android --out "$WORK/dist/inputprobe.apk" "$WORK/aligned.apk"
"$TOOLS/apksigner" verify "$WORK/dist/inputprobe.apk"
printf 'APK sonda: %s\n' "$WORK/dist/inputprobe.apk"
