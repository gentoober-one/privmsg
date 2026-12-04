#!/bin/sh
set -eu
cd "$(dirname "$0")/../.."
CACHE=${PRIVMSG_ANDROID_CACHE:-/tmp/privmsg-android-build}
SDK="$CACHE/sdk/android-35/android.jar"
TOOLS="$CACHE/sdk/android-15"
ZXING_JAR=$(sh tools/zxing-jar.sh)
WORK=${PRIVMSG_QR_PROBE_WORK:-/tmp/privmsg-qr-camera-probe}
mkdir -p "$WORK/classes" "$WORK/dex" "$WORK/dist"
java -jar "$CACHE/ecj.jar" -1.8 -encoding UTF-8 -classpath "$SDK:$ZXING_JAR" -d "$WORK/classes" \
  app/src/main/java/one/gentoober/privmsg/InviteInput.java app/src/main/java/one/gentoober/privmsg/InviteQrScanner.java app/src/main/java/one/gentoober/privmsg/InviteScanActivity.java app/src/main/java/one/gentoober/privmsg/ScreenCaptureSettings.java app/src/main/java/one/gentoober/privmsg/AppLanguage.java app/src/main/java/one/gentoober/privmsg/MainTranslations.java \
  tests/device_qr_scanner/src/one/gentoober/privmsg/QrCameraProbe.java tests/device_qr_scanner/src/one/gentoober/privmsg/QrProbeHost.java
(cd "$WORK/classes" && zip -qr "$WORK/app.jar" .)
java -cp "$CACHE/r8.jar" com.android.tools.r8.D8 --min-api 29 --lib "$SDK" --output "$WORK/dex" "$WORK/app.jar" "$ZXING_JAR"
"$TOOLS/aapt" package -f -M tests/device_qr_scanner/AndroidManifest.xml -I "$SDK" -F "$WORK/unsigned.apk"
(cd "$WORK/dex" && zip -q -u "$WORK/unsigned.apk" classes.dex)
"$TOOLS/zipalign" -f -p 4 "$WORK/unsigned.apk" "$WORK/aligned.apk"
if [ ! -f "$WORK/probe.keystore" ]; then
  keytool -genkeypair -keystore "$WORK/probe.keystore" -storepass android -keypass android -alias probe -keyalg RSA -keysize 2048 -validity 3650 -dname 'CN=Privmsg QR Probe' -noprompt >/dev/null 2>&1
fi
"$TOOLS/apksigner" sign --ks "$WORK/probe.keystore" --ks-key-alias probe --ks-pass pass:android --key-pass pass:android --out "$WORK/dist/qrscantest.apk" "$WORK/aligned.apk"
"$TOOLS/apksigner" verify "$WORK/dist/qrscantest.apk"
printf 'APK sonda: %s\n' "$WORK/dist/qrscantest.apk"
