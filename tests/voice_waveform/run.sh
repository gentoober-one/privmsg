#!/bin/sh
set -eu
ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/../.." && pwd)
TEMP=$(mktemp -d)
trap 'rm -rf "$TEMP"' EXIT HUP INT TERM
javac -encoding UTF-8 -d "$TEMP" \
    "$ROOT/app/src/main/java/one/gentoober/privmsg/VoiceWaveform.java" \
    "$ROOT/tests/voice_waveform/VoiceWaveformTest.java"
java -cp "$TEMP" one.gentoober.privmsg.VoiceWaveformTest
