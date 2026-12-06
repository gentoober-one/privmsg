#!/bin/sh
# Build a separate test package; never sign, replace or instrument production.
set -eu
cd "$(dirname "$0")/../.."
ROOT=$(pwd)
CACHE=${PRIVMSG_ANDROID_CACHE:-/tmp/privmsg-android-build}
WORK=${PRIVMSG_NOSTR_DEVICE_WORK:-/tmp/privmsg-nostr-device}
SDK="$CACHE/sdk/android-35/android.jar"
TOOLS="$CACHE/sdk/android-15"
NOSTR=${PRIVMSG_NOSTR_ANDROID_BIN:-"$ROOT/build/nostr-android/libnostr-transport.so"}
ARTI=${PRIVMSG_ARTI_ANDROID_BIN:-"$ROOT/build/arti-android/libarti.so"}
AUTH=${PRIVMSG_ONION_AUTH_BIN:-"$ROOT/build/arti-android/libonion-auth.so"}
for required in "$SDK" "$CACHE/ecj.jar" "$CACHE/r8.jar" "$CACHE/tor.aar" "$CACHE/localbroadcast.aar" "$NOSTR" "$ARTI" "$AUTH" "$ROOT/build/arti-android/libarti-supervisor.so" "$ROOT/app/src/main/jniLibs/arm64-v8a/libgpg.so"; do
  [ -f "$required" ] || { printf 'Dependência de teste indisponível: %s\n' "$required" >&2; exit 1; }
done
# Use a new private output directory per run to avoid stale classes.
[ ! -e "$WORK" ] || { printf 'Escolha PRIVMSG_NOSTR_DEVICE_WORK ainda inexistente.\n' >&2; exit 1; }
mkdir -p "$WORK/classes" "$WORK/dex" "$WORK/lib/arm64-v8a" "$WORK/dist"
cp "$ROOT"/app/src/main/jniLibs/arm64-v8a/*.so "$WORK/lib/arm64-v8a/"
cp "$NOSTR" "$WORK/lib/arm64-v8a/libnostr-transport.so"
cp "$ARTI" "$WORK/lib/arm64-v8a/libarti.so"
cp "$AUTH" "$WORK/lib/arm64-v8a/libonion-auth.so"
cp "$ROOT/build/arti-android/libarti-supervisor.so" "$WORK/lib/arm64-v8a/libarti-supervisor.so"
unzip -p "$CACHE/tor.aar" classes.jar > "$WORK/tor.jar"
unzip -p "$CACHE/localbroadcast.aar" classes.jar > "$WORK/localbroadcast.jar"
unzip -p "$CACHE/tor.aar" jni/arm64-v8a/libtor.so > "$WORK/lib/arm64-v8a/libtor.so"
java -jar "$CACHE/ecj.jar" -1.8 -encoding UTF-8 -classpath "$SDK:$WORK/tor.jar:$WORK/localbroadcast.jar" -d "$WORK/classes" \
  app/src/main/java/one/gentoober/privmsg/PrivmsgBackend.java app/src/main/java/one/gentoober/privmsg/InviteInput.java app/src/main/java/one/gentoober/privmsg/RelationNickname.java tests/common/src/one/gentoober/privmsg/MessageNotifications.java app/src/main/java/one/gentoober/privmsg/AudioFormats.java app/src/main/java/one/gentoober/privmsg/MailboxTransport.java app/src/main/java/one/gentoober/privmsg/AndroidBackend.java \
  app/src/main/java/one/gentoober/privmsg/OpenPgp.java app/src/main/java/one/gentoober/privmsg/GpgEngine.java app/src/main/java/one/gentoober/privmsg/SecureStore.java app/src/main/java/one/gentoober/privmsg/OnionAddress.java tests/nostr_device/src/one/gentoober/privmsg/ArtiBackend.java app/src/main/java/one/gentoober/privmsg/NostrBackend.java \
  app/src/main/java/one/gentoober/privmsg/AttachmentStore.java app/src/main/java/one/gentoober/privmsg/AttachmentFiles.java app/src/main/java/one/gentoober/privmsg/DirectorySync.java app/src/main/java/one/gentoober/privmsg/SocketFailureClassifier.java \
  app/src/main/java/one/gentoober/privmsg/VoiceRecording.java app/src/main/java/one/gentoober/privmsg/AttachmentAudioSource.java \
  tests/nostr_device/src/one/gentoober/privmsg/NostrDeviceProbe.java
(cd "$WORK/classes" && zip -qr "$WORK/classes.jar" .)
java -cp "$CACHE/r8.jar" com.android.tools.r8.D8 --min-api 29 --lib "$SDK" --output "$WORK/dex" "$WORK/classes.jar" "$WORK/tor.jar" "$WORK/localbroadcast.jar"
"$TOOLS/aapt" package -f -M tests/nostr_device/AndroidManifest.xml -I "$SDK" -F "$WORK/unsigned.apk"
(cd "$WORK/dex" && zip -q -u "$WORK/unsigned.apk" classes.dex)
(cd "$WORK" && zip -q -r "$WORK/unsigned.apk" lib)
"$TOOLS/zipalign" -f -p 4 "$WORK/unsigned.apk" "$WORK/aligned.apk"
keytool -genkeypair -keystore "$WORK/probe.keystore" -storepass android -keypass android -alias probe -keyalg RSA -keysize 2048 -validity 30 -dname 'CN=Privmsg Nostr Device Test' -noprompt >/dev/null 2>&1
"$TOOLS/apksigner" sign --ks "$WORK/probe.keystore" --ks-key-alias probe --ks-pass pass:android --key-pass pass:android --out "$WORK/dist/nostr-device-probe.apk" "$WORK/aligned.apk"
"$TOOLS/apksigner" verify "$WORK/dist/nostr-device-probe.apk"
printf 'APK sonda Nostr: %s\n' "$WORK/dist/nostr-device-probe.apk"
