#!/bin/sh
set -eu
ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/../.." && pwd)
TEMP=$(mktemp -d)
trap 'rm -rf "$TEMP"' EXIT HUP INT TERM
curl -fsSL https://repo.maven.apache.org/maven2/org/json/json/20240303/json-20240303.jar -o "$TEMP/json.jar"
printf '%s  %s\n' 3cf6cd6892e32e2b4c1c39e0f52f5248a2f5b37646fdfbb79a66b46b618414ed "$TEMP/json.jar" | sha256sum -c - >/dev/null
mkdir -p "$TEMP/classes"
javac -encoding UTF-8 -cp "$TEMP/json.jar" -d "$TEMP/classes" \
 "$ROOT/tests/attachment_audio/src/android/media/MediaDataSource.java" \
 "$ROOT/app/src/main/java/one/gentoober/privmsg/PrivmsgBackend.java" \
 "$ROOT/app/src/main/java/one/gentoober/privmsg/AttachmentAudioSource.java" \
 "$ROOT/app/src/main/java/one/gentoober/privmsg/VoiceWaveform.java" \
 "$ROOT/tests/attachment_audio/src/one/gentoober/privmsg/AttachmentAudioSourceTest.java" \
 "$ROOT/tests/voice_waveform/VoiceWaveformSourceTest.java"
java -cp "$TEMP/classes:$TEMP/json.jar" one.gentoober.privmsg.AttachmentAudioSourceTest
java -cp "$TEMP/classes:$TEMP/json.jar" one.gentoober.privmsg.VoiceWaveformSourceTest
