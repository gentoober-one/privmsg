#!/bin/sh
# Build only: independent test APK, never installs or accesses an existing profile.
set -eu
cd "$(dirname "$0")/../.."
ROOT=$(pwd)
CACHE=${PRIVMSG_ANDROID_CACHE:-/tmp/privmsg-android-build}
SDK="$CACHE/sdk/android-35/android.jar"
TOOLS="$CACHE/sdk/android-15"
WORK=${PRIVMSG_VOICE_PROBE_WORK:-"$ROOT/build/device-voice-probe"}
[ -f "$SDK" ] && [ -f "$CACHE/ecj.jar" ] && [ -f "$CACHE/r8.jar" ] || { echo 'Execute ./build.sh antes desta sonda.' >&2; exit 1; }
mkdir -p "$WORK/classes" "$WORK/dex" "$WORK/dist"
java -jar "$CACHE/ecj.jar" -1.8 -encoding UTF-8 -classpath "$SDK" -d "$WORK/classes" \
  app/src/main/java/one/gentoober/privmsg/VoiceRecording.java tests/device_voice/src/one/gentoober/privmsg/VoiceProbe.java
(cd "$WORK/classes" && zip -qr "$WORK/classes.jar" .)
java -cp "$CACHE/r8.jar" com.android.tools.r8.D8 --min-api 29 --lib "$SDK" --output "$WORK/dex" "$WORK/classes.jar"
"$TOOLS/aapt" package -f -M tests/device_voice/AndroidManifest.xml -I "$SDK" -F "$WORK/unsigned.apk"
(cd "$WORK/dex" && zip -q -u "$WORK/unsigned.apk" classes.dex)
"$TOOLS/zipalign" -f -p 4 "$WORK/unsigned.apk" "$WORK/aligned.apk"
if [ ! -f "$WORK/probe.keystore" ]; then
  keytool -genkeypair -keystore "$WORK/probe.keystore" -storepass android -keypass android -alias probe -keyalg RSA -keysize 2048 -validity 30 -dname 'CN=Privmsg Voice Probe' -noprompt >/dev/null 2>&1
fi
"$TOOLS/apksigner" sign --ks "$WORK/probe.keystore" --ks-key-alias probe --ks-pass pass:android --key-pass pass:android --out "$WORK/dist/voice-probe.apk" "$WORK/aligned.apk"
"$TOOLS/apksigner" verify "$WORK/dist/voice-probe.apk"
printf 'APK de sonda isolada: %s\n' "$WORK/dist/voice-probe.apk"
