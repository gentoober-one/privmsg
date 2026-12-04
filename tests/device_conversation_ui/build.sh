#!/bin/sh
# Compila MainActivity real com backend simulado em pacote independente.
set -eu
cd "$(dirname "$0")/../.."
CACHE=${PRIVMSG_ANDROID_CACHE:-/tmp/privmsg-android-build}
SDK="$CACHE/sdk/android-35/android.jar"
TOOLS="$CACHE/sdk/android-15"
ZXING_JAR=$(sh tools/zxing-jar.sh)
WORK=${PRIVMSG_CONVERSATION_UI_WORK:-/tmp/privmsg-conversation-ui-probe}
mkdir -p "$WORK/classes" "$WORK/dex" "$WORK/dist"
java -jar "$CACHE/ecj.jar" -1.8 -encoding UTF-8 -classpath "$SDK:$ZXING_JAR" -d "$WORK/classes" \
  app/src/main/java/one/gentoober/privmsg/PrivmsgBackend.java app/src/main/java/one/gentoober/privmsg/InviteInput.java app/src/main/java/one/gentoober/privmsg/InviteQrScanner.java app/src/main/java/one/gentoober/privmsg/InviteScanActivity.java app/src/main/java/one/gentoober/privmsg/InviteQr.java app/src/main/java/one/gentoober/privmsg/RelationNickname.java app/src/main/java/one/gentoober/privmsg/DisplayVisibility.java app/src/main/java/one/gentoober/privmsg/MainActivity.java app/src/main/java/one/gentoober/privmsg/VoiceRecording.java app/src/main/java/one/gentoober/privmsg/AttachmentAudioSource.java app/src/main/java/one/gentoober/privmsg/AudioFormats.java \
  app/src/main/java/one/gentoober/privmsg/VoiceWaveform.java app/src/main/java/one/gentoober/privmsg/ScreenCaptureSettings.java app/src/main/java/one/gentoober/privmsg/SettingsActivity.java app/src/main/java/one/gentoober/privmsg/AppLanguage.java app/src/main/java/one/gentoober/privmsg/MainTranslations.java app/src/main/java/one/gentoober/privmsg/MessageNotifications.java \
  tests/device_invite_ui/src/one/gentoober/privmsg/ConnectionService.java tests/device_conversation_ui/src/one/gentoober/privmsg/BackendProvider.java tests/device_conversation_ui/src/one/gentoober/privmsg/ConversationUiProbe.java tests/device_conversation_ui/src/one/gentoober/privmsg/ReadReceiptUiProbe.java tests/device_conversation_ui/src/one/gentoober/privmsg/MessageActionsUiProbe.java tests/device_conversation_ui/src/one/gentoober/privmsg/MessageProgressUiProbe.java tests/device_conversation_ui/src/one/gentoober/privmsg/InsetsUiProbe.java tests/device_conversation_ui/src/one/gentoober/privmsg/VoiceUiProbe.java
(cd "$WORK/classes" && zip -qr "$WORK/app.jar" .)
java -cp "$CACHE/r8.jar" com.android.tools.r8.D8 --min-api 29 --lib "$SDK" --output "$WORK/dex" "$WORK/app.jar" "$ZXING_JAR"
"$TOOLS/aapt" package -f -M tests/device_conversation_ui/AndroidManifest.xml -I "$SDK" -A tests/device_conversation_ui/assets -F "$WORK/unsigned.apk"
(cd "$WORK/dex" && zip -q -u "$WORK/unsigned.apk" classes.dex)
"$TOOLS/zipalign" -f -p 4 "$WORK/unsigned.apk" "$WORK/aligned.apk"
if [ ! -f "$WORK/probe.keystore" ]; then
  keytool -genkeypair -keystore "$WORK/probe.keystore" -storepass android -keypass android -alias probe -keyalg RSA -keysize 2048 -validity 3650 -dname 'CN=Privmsg Conversation UI Probe' -noprompt >/dev/null 2>&1
fi
"$TOOLS/apksigner" sign --ks "$WORK/probe.keystore" --ks-key-alias probe --ks-pass pass:android --key-pass pass:android --out "$WORK/dist/conversationuitest.apk" "$WORK/aligned.apk"
"$TOOLS/apksigner" verify "$WORK/dist/conversationuitest.apk"
printf 'APK sonda: %s\n' "$WORK/dist/conversationuitest.apk"
