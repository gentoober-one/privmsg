#!/bin/sh
set -eu
ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/../.." && pwd)
TEMP=$(mktemp -d)
trap 'rm -rf "$TEMP"' EXIT HUP INT TERM
javac -encoding UTF-8 -d "$TEMP" "$ROOT/app/src/main/java/one/gentoober/privmsg/AudioFormats.java" "$ROOT/tests/audio_formats/src/one/gentoober/privmsg/AudioFormatsTest.java"
java -cp "$TEMP" one.gentoober.privmsg.AudioFormatsTest
