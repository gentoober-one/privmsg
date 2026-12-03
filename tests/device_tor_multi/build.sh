#!/bin/sh
# Isolated, synthetic on-device Tor probe. build.sh must have populated the cache.
set -eu
cd "$(dirname "$0")/../.."
ROOT=$(pwd)
CACHE=${PRIVMSG_ANDROID_CACHE:-/tmp/privmsg-android-build}
WORK=${PRIVMSG_MULTITOR_PROBE_WORK:-/tmp/privmsg-multitor-device-probe}
mkdir -p "$WORK/classes" "$WORK/dex" "$WORK/lib/arm64-v8a" "$WORK/dist"
SDK="$CACHE/sdk/android-35/android.jar"
TOOLS="$CACHE/sdk/android-15"
unzip -p "$CACHE/tor.aar" classes.jar > "$WORK/tor.jar"
unzip -p "$CACHE/localbroadcast.aar" classes.jar > "$WORK/localbroadcast.jar"
unzip -p "$CACHE/tor.aar" jni/arm64-v8a/libtor.so > "$WORK/lib/arm64-v8a/libtor.so"
java -jar "$CACHE/ecj.jar" -1.8 -encoding UTF-8 -classpath "$SDK:$WORK/tor.jar:$WORK/localbroadcast.jar" -d "$WORK/classes" app/src/main/java/one/gentoober/privmsg/OnionAddress.java app/src/main/java/one/gentoober/privmsg/TorBackend.java tests/device_tor_multi/src/one/gentoober/privmsg/*.java
(cd "$WORK/classes" && zip -qr "$WORK/app.jar" .)
java -cp "$CACHE/r8.jar" com.android.tools.r8.D8 --min-api 29 --lib "$SDK" --output "$WORK/dex" "$WORK/app.jar" "$WORK/tor.jar" "$WORK/localbroadcast.jar"
"$TOOLS/aapt" package -f -M "$ROOT/tests/device_tor_multi/AndroidManifest.xml" -I "$SDK" -F "$WORK/unsigned.apk"
(cd "$WORK/dex" && zip -q -u "$WORK/unsigned.apk" classes.dex)
(cd "$WORK" && zip -q -r "$WORK/unsigned.apk" lib)
"$TOOLS/zipalign" -f -p 4 "$WORK/unsigned.apk" "$WORK/aligned.apk"
if [ ! -f "$WORK/probe.keystore" ]; then
 keytool -genkeypair -keystore "$WORK/probe.keystore" -storepass android -keypass android -alias probe -keyalg RSA -keysize 2048 -validity 3650 -dname 'CN=Privmsg Tor Probe' -noprompt >/dev/null 2>&1
fi
"$TOOLS/apksigner" sign --ks "$WORK/probe.keystore" --ks-key-alias probe --ks-pass pass:android --key-pass pass:android --out "$WORK/dist/multitorprobe.apk" "$WORK/aligned.apk"
"$TOOLS/apksigner" verify "$WORK/dist/multitorprobe.apk"
printf 'APK sonda: %s\n' "$WORK/dist/multitorprobe.apk"
