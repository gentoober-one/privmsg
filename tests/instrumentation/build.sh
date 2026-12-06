#!/bin/sh
# Build a separate test-only application, never the production package.
set -eu
cd "$(dirname "$0")/../.."
ROOT=$(pwd)
CACHE=${PRIVMSG_ANDROID_CACHE:-/tmp/privmsg-android-build}
SDK="$CACHE/sdk/android-35/android.jar"
TOOLS="$CACHE/sdk/android-15"
[ -f "$SDK" ] && [ -f "$CACHE/ecj.jar" ] && [ -f "$CACHE/r8.jar" ] && [ -f "$CACHE/tor.aar" ] && [ -f "$CACHE/localbroadcast.aar" ] || { echo 'Execute ./build.sh antes deste teste.' >&2; exit 1; }
KEYSTORE=${PRIVMSG_INSTRUMENT_KEYSTORE:-"$ROOT/build/debug.keystore"}
[ -f "$KEYSTORE" ] || { echo 'Chave de teste indisponível.' >&2; exit 1; }
./prepare-gpg.sh
WORK=$(mktemp -d /tmp/privmsg-instrument-build-XXXXXXXX)
trap 'rm -rf "$WORK"' EXIT HUP INT TERM
mkdir -p "$WORK/classes" "$WORK/dex" "$WORK/lib/arm64-v8a" "$WORK/backend-src/one/gentoober/privmsg" "$ROOT/dist"
BACKEND_SOURCE=${PRIVMSG_INSTRUMENT_BACKEND_SOURCE:-"$ROOT/app/src/main/java/one/gentoober/privmsg/AndroidBackend.java"}
cp "$BACKEND_SOURCE" "$WORK/backend-src/one/gentoober/privmsg/AndroidBackend.java"
cp app/src/main/jniLibs/arm64-v8a/*.so "$WORK/lib/arm64-v8a/"
AUTH=${PRIVMSG_ONION_AUTH_BIN:-"$ROOT/build/arti-android/libonion-auth.so"}
test -f "$AUTH" || { echo 'Compile o helper X25519 antes do teste.' >&2; exit 1; }
cp "$AUTH" "$WORK/lib/arm64-v8a/libonion-auth.so"
ARTI=${PRIVMSG_ARTI_ANDROID_BIN:-"$ROOT/build/arti-android/libarti.so"}
test -f "$ARTI" && test -f "$ROOT/build/arti-android/libarti-supervisor.so" || { echo 'Compile Arti e supervisor antes do teste.' >&2; exit 1; }
cp "$ARTI" "$WORK/lib/arm64-v8a/libarti.so"
cp "$ROOT/build/arti-android/libarti-supervisor.so" "$WORK/lib/arm64-v8a/libarti-supervisor.so"
unzip -p "$CACHE/tor.aar" classes.jar > "$WORK/tor.jar"
unzip -p "$CACHE/localbroadcast.aar" classes.jar > "$WORK/localbroadcast.jar"
unzip -p "$CACHE/tor.aar" jni/arm64-v8a/libtor.so > "$WORK/lib/arm64-v8a/libtor.so"
java -jar "$CACHE/ecj.jar" -1.8 -encoding UTF-8 -classpath "$SDK:$WORK/tor.jar:$WORK/localbroadcast.jar" -d "$WORK/classes" \
 app/src/main/java/one/gentoober/privmsg/PrivmsgBackend.java app/src/main/java/one/gentoober/privmsg/InviteInput.java app/src/main/java/one/gentoober/privmsg/RelationNickname.java app/src/main/java/one/gentoober/privmsg/AudioFormats.java tests/common/src/one/gentoober/privmsg/MessageNotifications.java app/src/main/java/one/gentoober/privmsg/MailboxTransport.java "$WORK/backend-src/one/gentoober/privmsg/AndroidBackend.java" \
 app/src/main/java/one/gentoober/privmsg/OpenPgp.java app/src/main/java/one/gentoober/privmsg/GpgEngine.java \
 app/src/main/java/one/gentoober/privmsg/SecureStore.java app/src/main/java/one/gentoober/privmsg/OnionAddress.java app/src/main/java/one/gentoober/privmsg/TorBackend.java app/src/main/java/one/gentoober/privmsg/ArtiBackend.java app/src/main/java/one/gentoober/privmsg/NostrBackend.java \
 app/src/main/java/one/gentoober/privmsg/AttachmentStore.java app/src/main/java/one/gentoober/privmsg/AttachmentFiles.java app/src/main/java/one/gentoober/privmsg/DirectorySync.java app/src/main/java/one/gentoober/privmsg/SocketFailureClassifier.java \
 app/src/main/java/one/gentoober/privmsg/VoiceRecording.java \
 tests/instrumentation/src/one/gentoober/privmsg/InstrumentProbe.java tests/instrumentation/src/one/gentoober/privmsg/FixtureProvider.java
(cd "$WORK/classes" && zip -qr "$WORK/classes.jar" .)
java -cp "$CACHE/r8.jar" com.android.tools.r8.D8 --min-api 29 --lib "$SDK" --output "$WORK/dex" "$WORK/classes.jar" "$WORK/tor.jar" "$WORK/localbroadcast.jar"
"$TOOLS/aapt" package -f -M tests/instrumentation/AndroidManifest.xml -I "$SDK" -A app/src/main/assets -F "$WORK/unsigned.apk"
(cd "$WORK/dex" && zip -q -u "$WORK/unsigned.apk" classes.dex)
(cd "$WORK" && zip -q -r "$WORK/unsigned.apk" lib)
"$TOOLS/zipalign" -f -p 4 "$WORK/unsigned.apk" "$WORK/aligned.apk"
"$TOOLS/apksigner" sign --ks "$KEYSTORE" --ks-key-alias privmsg-debug --ks-pass pass:android --key-pass pass:android --out "$ROOT/dist/instrumentation-test-only.apk" "$WORK/aligned.apk"
"$TOOLS/apksigner" verify "$ROOT/dist/instrumentation-test-only.apk"
"$TOOLS/aapt" dump badging "$ROOT/dist/instrumentation-test-only.apk" | sed -n '1,4p'
printf '%s\n' 'Sonda isolada compilada; nenhuma instalação ou execução foi realizada.'
