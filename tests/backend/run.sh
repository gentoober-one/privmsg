#!/bin/sh
set -eu
cd "$(dirname "$0")/../.."
TEMP=$(mktemp -d /tmp/privmsg-backend-test-XXXXXX)
cleanup() {
  find "$TEMP" -type d -name 'gpg-*' -exec gpgconf --homedir '{}' --kill gpg-agent \; >/dev/null 2>&1 || true
  chmod -R u+rwX "$TEMP" 2>/dev/null || true
  rm -rf -- "$TEMP"
}
trap cleanup EXIT HUP INT TERM
fetch() {
  curl -fsSL "$1" -o "$2"
  printf '%s  %s\n' "$3" "$2" | sha256sum -c - >/dev/null
}
fetch https://repo.maven.apache.org/maven2/org/json/json/20240303/json-20240303.jar "$TEMP/json.jar" 3cf6cd6892e32e2b4c1c39e0f52f5248a2f5b37646fdfbb79a66b46b618414ed
fetch https://repo.maven.apache.org/maven2/com/google/code/gson/gson/2.11.0/gson-2.11.0.jar "$TEMP/gson.jar" 57928d6e5a6edeb2abd3770a8f95ba44dce45f3b23b7a9dc2b309c581552a78b
fetch https://repo.maven.apache.org/maven2/org/eclipse/jdt/ecj/3.39.0/ecj-3.39.0.jar "$TEMP/ecj.jar" 01f5a92ac19bb2b3bf85e295a68f2c73c264369109158b566ce9b490af982948
mkdir -p "$TEMP/classes"
# Compile the exact released v0.5 coordinator from commit 504e986 under a
# different class name. This works in source archives and shallow clones too.
printf '%s  %s\n' 37cedc8e7c243527beffb2bb9080c5e31f4a73b72b8a84067f6ee9fa1cdead10 tests/backend/fixtures/AndroidBackend-v0.5.java.txt | sha256sum -c - >/dev/null
sed 's/AndroidBackend/LegacyBackend/g' tests/backend/fixtures/AndroidBackend-v0.5.java.txt > "$TEMP/LegacyBackend.java"
java -jar "$TEMP/ecj.jar" -17 -encoding UTF-8 -classpath "$TEMP/json.jar:$TEMP/gson.jar" -d "$TEMP/classes" \
 tests/openpgp/src/android/util/JsonToken.java tests/openpgp/src/android/util/JsonReader.java \
 tests/backend/src/android/util/Base64.java tests/backend/src/android/content/Context.java \
 tests/backend/src/one/gentoober/privmsg/GpgEngine.java tests/backend/src/one/gentoober/privmsg/SecureStore.java \
 tests/backend/src/one/gentoober/privmsg/TorBackend.java tests/backend/src/one/gentoober/privmsg/BackendTest.java tests/backend/src/one/gentoober/privmsg/BackendV2Test.java tests/backend/src/one/gentoober/privmsg/BackendSchedulerTest.java tests/backend/src/one/gentoober/privmsg/BackendDeliveryBatchTest.java tests/backend/src/one/gentoober/privmsg/BackendDeliveryPhaseTest.java tests/backend/src/one/gentoober/privmsg/BackendAttachmentsTest.java tests/backend/src/one/gentoober/privmsg/BackendMultiContactTest.java tests/backend/src/one/gentoober/privmsg/BackendQueueFairnessTest.java tests/backend/src/one/gentoober/privmsg/BackendHistoryLimitTest.java tests/backend/src/one/gentoober/privmsg/BackendReplyTest.java tests/backend/src/one/gentoober/privmsg/BackendReplyLegacyTest.java tests/backend/src/one/gentoober/privmsg/BackendStartConcurrencyTest.java tests/backend/src/one/gentoober/privmsg/BackendProtectionConcurrencyTest.java tests/backend/src/one/gentoober/privmsg/BackendAcceptRecoveryTest.java "$TEMP/LegacyBackend.java" \
 tests/backend/src/one/gentoober/privmsg/BackendNicknameTest.java tests/backend/src/one/gentoober/privmsg/BackendNicknameMigrationTest.java tests/backend/src/one/gentoober/privmsg/BackendInviteErrorsTest.java tests/backend/src/one/gentoober/privmsg/BackendEditTest.java tests/backend/src/one/gentoober/privmsg/BackendReadTest.java tests/backend/src/one/gentoober/privmsg/BackendVoiceTest.java tests/backend/src/one/gentoober/privmsg/BackendNostrTest.java tests/backend/src/one/gentoober/privmsg/BackendAudioStreamTest.java \
 app/src/main/java/one/gentoober/privmsg/PrivmsgBackend.java app/src/main/java/one/gentoober/privmsg/InviteInput.java app/src/main/java/one/gentoober/privmsg/OpenPgp.java app/src/main/java/one/gentoober/privmsg/RelationNickname.java \
 tests/common/src/one/gentoober/privmsg/SyntheticOnions.java tests/common/src/one/gentoober/privmsg/ArtiBackend.java tests/common/src/one/gentoober/privmsg/NostrBackend.java tests/common/src/one/gentoober/privmsg/MessageNotifications.java tests/common/src/one/gentoober/privmsg/DirectorySync.java tests/common/src/one/gentoober/privmsg/AttachmentFiles.java app/src/main/java/one/gentoober/privmsg/AttachmentStore.java app/src/main/java/one/gentoober/privmsg/OnionAddress.java app/src/main/java/one/gentoober/privmsg/AudioFormats.java app/src/main/java/one/gentoober/privmsg/MailboxTransport.java app/src/main/java/one/gentoober/privmsg/AndroidBackend.java
if [ "${PRIVMSG_DELIVERY_PHASE_ONLY:-0}" = 1 ]; then
  java -cp "$TEMP/classes:$TEMP/json.jar:$TEMP/gson.jar" one.gentoober.privmsg.BackendDeliveryPhaseTest "$TEMP"
  exit
fi
if [ "${PRIVMSG_READ_ONLY:-0}" = 1 ]; then
  java -cp "$TEMP/classes:$TEMP/json.jar:$TEMP/gson.jar" one.gentoober.privmsg.BackendReadTest "$TEMP"
  exit
fi
if [ "${PRIVMSG_EDIT_ONLY:-0}" = 1 ]; then
  java -cp "$TEMP/classes:$TEMP/json.jar:$TEMP/gson.jar" one.gentoober.privmsg.BackendEditTest "$TEMP"
  exit
fi
if [ "${PRIVMSG_VOICE_ONLY:-0}" = 1 ]; then
  java -cp "$TEMP/classes:$TEMP/json.jar:$TEMP/gson.jar" one.gentoober.privmsg.BackendVoiceTest "$TEMP"
  exit
fi
if [ "${PRIVMSG_AUDIO_STREAM_ONLY:-0}" = 1 ]; then
  java -cp "$TEMP/classes:$TEMP/json.jar:$TEMP/gson.jar" one.gentoober.privmsg.BackendAudioStreamTest "$TEMP" tor
  java -cp "$TEMP/classes:$TEMP/json.jar:$TEMP/gson.jar" one.gentoober.privmsg.BackendAudioStreamTest "$TEMP" nostr
  exit
fi
if [ "${PRIVMSG_NOSTR_ONLY:-0}" = 1 ]; then
  java -cp "$TEMP/classes:$TEMP/json.jar:$TEMP/gson.jar" one.gentoober.privmsg.BackendNostrTest "$TEMP"
  exit
fi
if [ "${PRIVMSG_INVITE_ERRORS_ONLY:-0}" = 1 ]; then
  java -cp "$TEMP/classes:$TEMP/json.jar:$TEMP/gson.jar" one.gentoober.privmsg.BackendInviteErrorsTest "$TEMP"
  exit
fi
if [ "${PRIVMSG_INVITE_CLOCK_ONLY:-0}" = 1 ]; then
  java -cp "$TEMP/classes:$TEMP/json.jar:$TEMP/gson.jar" one.gentoober.privmsg.BackendInviteErrorsTest "$TEMP" clock-only
  exit
fi
if [ "${PRIVMSG_INVITE_MALFORMED_ONLY:-0}" = 1 ]; then
  java -cp "$TEMP/classes:$TEMP/json.jar:$TEMP/gson.jar" one.gentoober.privmsg.BackendInviteErrorsTest "$TEMP" malformed-only
  exit
fi
if [ "${PRIVMSG_V2_ONLY:-0}" = 1 ]; then
  java -cp "$TEMP/classes:$TEMP/json.jar:$TEMP/gson.jar" one.gentoober.privmsg.BackendV2Test "$TEMP"
  exit
fi
if [ "${PRIVMSG_ACCEPT_RECOVERY_ONLY:-0}" = 1 ]; then
  java -cp "$TEMP/classes:$TEMP/json.jar:$TEMP/gson.jar" one.gentoober.privmsg.BackendAcceptRecoveryTest "$TEMP"
  exit
fi
if [ "${PRIVMSG_NICKNAME_MIGRATION_ONLY:-0}" = 1 ]; then
  java -cp "$TEMP/classes:$TEMP/json.jar:$TEMP/gson.jar" one.gentoober.privmsg.BackendNicknameMigrationTest "$TEMP"
  exit
fi
if [ "${PRIVMSG_NICKNAME_ONLY:-0}" = 1 ]; then
  java -cp "$TEMP/classes:$TEMP/json.jar:$TEMP/gson.jar" one.gentoober.privmsg.BackendNicknameTest "$TEMP"
  exit
fi
if [ "${PRIVMSG_PROTECTION_ONLY:-0}" = 1 ]; then
  java -cp "$TEMP/classes:$TEMP/json.jar:$TEMP/gson.jar" one.gentoober.privmsg.BackendProtectionConcurrencyTest "$TEMP"
  exit
fi
if [ "${PRIVMSG_BATCH_ONLY:-0}" = 1 ]; then
  java -cp "$TEMP/classes:$TEMP/json.jar:$TEMP/gson.jar" one.gentoober.privmsg.BackendDeliveryBatchTest "$TEMP"
  exit
fi
if [ "${PRIVMSG_SCHEDULER_ONLY:-0}" = 1 ]; then
  java -cp "$TEMP/classes:$TEMP/json.jar:$TEMP/gson.jar" one.gentoober.privmsg.BackendSchedulerTest "$TEMP"
  exit
fi
if [ "${PRIVMSG_START_CONCURRENCY_ONLY:-0}" = 1 ]; then
  java -cp "$TEMP/classes:$TEMP/json.jar:$TEMP/gson.jar" one.gentoober.privmsg.BackendStartConcurrencyTest "$TEMP"
  exit
fi
java -cp "$TEMP/classes:$TEMP/json.jar:$TEMP/gson.jar" one.gentoober.privmsg.BackendTest "$TEMP"

java -cp "$TEMP/classes:$TEMP/json.jar:$TEMP/gson.jar" one.gentoober.privmsg.BackendDeliveryPhaseTest "$TEMP"

java -cp "$TEMP/classes:$TEMP/json.jar:$TEMP/gson.jar" one.gentoober.privmsg.BackendAttachmentsTest "$TEMP"

java -cp "$TEMP/classes:$TEMP/json.jar:$TEMP/gson.jar" one.gentoober.privmsg.BackendVoiceTest "$TEMP"

java -cp "$TEMP/classes:$TEMP/json.jar:$TEMP/gson.jar" one.gentoober.privmsg.BackendNostrTest "$TEMP"

java -cp "$TEMP/classes:$TEMP/json.jar:$TEMP/gson.jar" one.gentoober.privmsg.BackendAudioStreamTest "$TEMP" tor

java -cp "$TEMP/classes:$TEMP/json.jar:$TEMP/gson.jar" one.gentoober.privmsg.BackendAudioStreamTest "$TEMP" nostr

java -cp "$TEMP/classes:$TEMP/json.jar:$TEMP/gson.jar" one.gentoober.privmsg.BackendMultiContactTest "$TEMP"

java -cp "$TEMP/classes:$TEMP/json.jar:$TEMP/gson.jar" one.gentoober.privmsg.BackendQueueFairnessTest "$TEMP"

java -cp "$TEMP/classes:$TEMP/json.jar:$TEMP/gson.jar" one.gentoober.privmsg.BackendHistoryLimitTest "$TEMP"

java -cp "$TEMP/classes:$TEMP/json.jar:$TEMP/gson.jar" one.gentoober.privmsg.BackendReplyTest "$TEMP"

java -cp "$TEMP/classes:$TEMP/json.jar:$TEMP/gson.jar" one.gentoober.privmsg.BackendEditTest "$TEMP"

java -cp "$TEMP/classes:$TEMP/json.jar:$TEMP/gson.jar" one.gentoober.privmsg.BackendReadTest "$TEMP"

java -cp "$TEMP/classes:$TEMP/json.jar:$TEMP/gson.jar" one.gentoober.privmsg.BackendReplyLegacyTest "$TEMP"

java -cp "$TEMP/classes:$TEMP/json.jar:$TEMP/gson.jar" one.gentoober.privmsg.BackendStartConcurrencyTest "$TEMP"

java -cp "$TEMP/classes:$TEMP/json.jar:$TEMP/gson.jar" one.gentoober.privmsg.BackendSchedulerTest "$TEMP"

java -cp "$TEMP/classes:$TEMP/json.jar:$TEMP/gson.jar" one.gentoober.privmsg.BackendDeliveryBatchTest "$TEMP"

java -cp "$TEMP/classes:$TEMP/json.jar:$TEMP/gson.jar" one.gentoober.privmsg.BackendV2Test "$TEMP"

java -cp "$TEMP/classes:$TEMP/json.jar:$TEMP/gson.jar" one.gentoober.privmsg.BackendProtectionConcurrencyTest "$TEMP"

java -cp "$TEMP/classes:$TEMP/json.jar:$TEMP/gson.jar" one.gentoober.privmsg.BackendAcceptRecoveryTest "$TEMP"

java -cp "$TEMP/classes:$TEMP/json.jar:$TEMP/gson.jar" one.gentoober.privmsg.BackendNicknameTest "$TEMP"

java -cp "$TEMP/classes:$TEMP/json.jar:$TEMP/gson.jar" one.gentoober.privmsg.BackendInviteErrorsTest "$TEMP"

java -cp "$TEMP/classes:$TEMP/json.jar:$TEMP/gson.jar" one.gentoober.privmsg.BackendNicknameMigrationTest "$TEMP"
