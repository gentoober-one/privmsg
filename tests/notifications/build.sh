#!/bin/sh
# Build a separate, synthetic notification/foreground-service test APK; do not install.
set -eu
cd "$(dirname "$0")/../.."
ROOT=$(pwd)
CACHE=${PRIVMSG_ANDROID_CACHE:-/tmp/privmsg-android-build}
SDK="$CACHE/sdk/android-35/android.jar"
TOOLS="$CACHE/sdk/android-15"
ZXING_JAR=$(sh tools/zxing-jar.sh)
[ -f "$SDK" ] && [ -f "$CACHE/ecj.jar" ] && [ -f "$CACHE/r8.jar" ] || { echo 'Execute ./build.sh antes desta sonda.' >&2; exit 1; }
WORK=$(mktemp -d /tmp/privmsg-notification-probe-XXXXXXXX)
trap 'rm -rf "$WORK"' EXIT HUP INT TERM
mkdir -p "$WORK/classes" "$WORK/dex" "$ROOT/dist" "$ROOT/build"
java -jar "$CACHE/ecj.jar" -1.8 -encoding UTF-8 -classpath "$SDK:$ZXING_JAR" -d "$WORK/classes" \
  app/src/main/java/one/gentoober/privmsg/ConnectionService.java app/src/main/java/one/gentoober/privmsg/MessageNotifications.java \
  app/src/main/java/one/gentoober/privmsg/RelationNickname.java app/src/main/java/one/gentoober/privmsg/DisplayVisibility.java app/src/main/java/one/gentoober/privmsg/MainActivity.java app/src/main/java/one/gentoober/privmsg/VoiceRecording.java app/src/main/java/one/gentoober/privmsg/VoiceWaveform.java app/src/main/java/one/gentoober/privmsg/AttachmentAudioSource.java app/src/main/java/one/gentoober/privmsg/AudioFormats.java app/src/main/java/one/gentoober/privmsg/InviteInput.java app/src/main/java/one/gentoober/privmsg/InviteQrScanner.java app/src/main/java/one/gentoober/privmsg/InviteScanActivity.java app/src/main/java/one/gentoober/privmsg/InviteQr.java \
  app/src/main/java/one/gentoober/privmsg/ScreenCaptureSettings.java app/src/main/java/one/gentoober/privmsg/SettingsActivity.java app/src/main/java/one/gentoober/privmsg/AppLanguage.java app/src/main/java/one/gentoober/privmsg/MainTranslations.java \
  tests/notifications/src/one/gentoober/privmsg/*.java
(cd "$WORK/classes" && zip -qr "$WORK/classes.jar" .)
java -cp "$CACHE/r8.jar" com.android.tools.r8.D8 --min-api 29 --lib "$SDK" --output "$WORK/dex" "$WORK/classes.jar" "$ZXING_JAR"
"$TOOLS/aapt" package -f -M tests/notifications/AndroidManifest.xml -I "$SDK" -F "$WORK/unsigned.apk"
(cd "$WORK/dex" && zip -q -u "$WORK/unsigned.apk" classes.dex)
"$TOOLS/zipalign" -f -p 4 "$WORK/unsigned.apk" "$WORK/aligned.apk"
KEYSTORE="$ROOT/build/notification-probe.keystore"
if [ ! -f "$KEYSTORE" ]; then
  keytool -genkeypair -keystore "$KEYSTORE" -storepass android -keypass android -alias probe -keyalg RSA -keysize 2048 -validity 30 -dname 'CN=Privmsg notification probe' -noprompt >/dev/null 2>&1
fi
"$TOOLS/apksigner" sign --ks "$KEYSTORE" --ks-key-alias probe --ks-pass pass:android --key-pass pass:android --out "$ROOT/dist/notification-probe-test-only.apk" "$WORK/aligned.apk"
"$TOOLS/apksigner" verify "$ROOT/dist/notification-probe-test-only.apk"
printf '%s\n' 'Sonda isolada compilada; não instalada.'
