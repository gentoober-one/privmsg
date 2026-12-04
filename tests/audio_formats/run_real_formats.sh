#!/bin/sh
set -eu
ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/../.." && pwd)
TEMP=$(mktemp -d)
trap 'rm -rf "$TEMP"' EXIT HUP INT TERM
for name in sample.wav sample.mp3 sample.m4a sample.ogg sample.flac sample.aac sample.webm; do
 case "$name" in
  *.wav) codec=pcm_s16le;; *.mp3) codec=libmp3lame;; *.m4a|*.aac) codec=aac;; *.ogg) codec=libopus;; *.webm) codec=libvorbis;; *.flac) codec=flac;;
 esac
 ffmpeg -nostdin -v error -f lavfi -i 'sine=frequency=440:duration=0.2' -c:a "$codec" "$TEMP/$name"
 ffmpeg -nostdin -v error -xerror -i "$TEMP/$name" -f null -
done
mkdir -p "$TEMP/classes"
javac -encoding UTF-8 -d "$TEMP/classes" "$ROOT/app/src/main/java/one/gentoober/privmsg/AudioFormats.java" "$ROOT/tests/audio_formats/src/one/gentoober/privmsg/AudioFormatFilesTest.java"
java -cp "$TEMP/classes" one.gentoober.privmsg.AudioFormatFilesTest \
 "audio/wav=$TEMP/sample.wav" "audio/mpeg=$TEMP/sample.mp3" "audio/mp4=$TEMP/sample.m4a" \
 "audio/ogg=$TEMP/sample.ogg" "audio/flac=$TEMP/sample.flac" "audio/aac=$TEMP/sample.aac" "audio/webm=$TEMP/sample.webm"
