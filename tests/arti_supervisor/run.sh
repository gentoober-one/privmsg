#!/bin/sh
set -eu
ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/../.." && pwd)
TEMP=$(mktemp -d /tmp/privmsg-arti-supervisor-XXXXXX)
trap 'rm -rf -- "$TEMP"' EXIT HUP INT TERM
cc -std=c11 -Wall -Wextra -Werror -O2 "$ROOT/native/arti-supervisor.c" -o "$TEMP/supervisor"
java -jar "${PRIVMSG_ANDROID_CACHE:-/tmp/privmsg-android-build}/ecj.jar" -17 -d "$TEMP" "$ROOT/tests/arti_supervisor/LockProbe.java"
python3 "$ROOT/tests/arti_supervisor/test_supervisor.py" "$TEMP/supervisor" "$TEMP"
