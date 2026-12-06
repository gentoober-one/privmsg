#!/bin/sh
# Synthetic peers only; stdin/stdout are private JSONL pipes and may carry test secrets.
set -eu
cd "$(dirname "$0")/../.."
TEMP=$(mktemp -d /tmp/privmsg-device-peer-XXXXXX)
cleanup() {
  find "$TEMP" -type d -name 'gpg-*' -exec gpgconf --homedir '{}' --kill gpg-agent \; >/dev/null 2>&1 || true
  rm -rf -- "$TEMP"
}
trap cleanup EXIT HUP INT TERM
fetch() {
  curl -fsSL "$1" -o "$2"
  printf '%s  %s\n' "$3" "$2" | sha256sum -c - >/dev/null
}
fetch https://repo.maven.apache.org/maven2/org/json/json/20240303/json-20240303.jar "$TEMP/json.jar" 3cf6cd6892e32e2b4c1c39e0f52f5248a2f5b37646fdfbb79a66b46b618414ed
fetch https://repo.maven.apache.org/maven2/com/google/code/gson/gson/2.11.0/gson-2.11.0.jar "$TEMP/gson.jar" 57928d6e5a6edeb2abd3770a8f95ba44dce45f3b23b7a9dc2b309c581552a78b
ECJ=${PRIVMSG_ANDROID_CACHE:-/tmp/privmsg-android-build}/ecj.jar
test -f "$ECJ" || { fetch https://repo.maven.apache.org/maven2/org/eclipse/jdt/ecj/3.39.0/ecj-3.39.0.jar "$TEMP/ecj.jar" 01f5a92ac19bb2b3bf85e295a68f2c73c264369109158b566ce9b490af982948; ECJ="$TEMP/ecj.jar"; }
mkdir -p "$TEMP/classes"
java -jar "$ECJ" -17 -encoding UTF-8 -classpath "$TEMP/json.jar:$TEMP/gson.jar" -d "$TEMP/classes" \
 tests/openpgp/src/android/util/JsonToken.java tests/openpgp/src/android/util/JsonReader.java \
 tests/backend/src/android/util/Base64.java tests/backend/src/android/content/Context.java \
 tests/backend/src/one/gentoober/privmsg/GpgEngine.java tests/backend/src/one/gentoober/privmsg/SecureStore.java \
 tests/device_peer/src/one/gentoober/privmsg/TorBackend.java tests/device_peer/src/one/gentoober/privmsg/DevicePeer.java tests/device_peer/src/one/gentoober/privmsg/DropHarnessTest.java \
 app/src/main/java/one/gentoober/privmsg/PrivmsgBackend.java app/src/main/java/one/gentoober/privmsg/InviteInput.java app/src/main/java/one/gentoober/privmsg/OpenPgp.java \
 tests/common/src/one/gentoober/privmsg/ArtiBackend.java tests/common/src/one/gentoober/privmsg/NostrBackend.java tests/common/src/one/gentoober/privmsg/MessageNotifications.java tests/common/src/one/gentoober/privmsg/DirectorySync.java tests/common/src/one/gentoober/privmsg/AttachmentFiles.java app/src/main/java/one/gentoober/privmsg/AttachmentStore.java app/src/main/java/one/gentoober/privmsg/OnionAddress.java app/src/main/java/one/gentoober/privmsg/RelationNickname.java app/src/main/java/one/gentoober/privmsg/AudioFormats.java app/src/main/java/one/gentoober/privmsg/MailboxTransport.java app/src/main/java/one/gentoober/privmsg/AndroidBackend.java
if [ "${1:-}" = "--self-test" ]; then
  java -cp "$TEMP/classes:$TEMP/json.jar:$TEMP/gson.jar" one.gentoober.privmsg.DropHarnessTest "$TEMP"
else
  java -cp "$TEMP/classes:$TEMP/json.jar:$TEMP/gson.jar" one.gentoober.privmsg.DevicePeer "$TEMP"
fi
