#!/bin/sh
set -eu
cd "$(dirname "$0")/../.."
WORK=$(mktemp -d "${TMPDIR:-/tmp}/privmsg-onion-test.XXXXXXXX")
trap 'rm -rf "$WORK"' EXIT HUP INT TERM
mkdir -p "$WORK/classes"
ECJ=${PRIVMSG_ANDROID_CACHE:-/tmp/privmsg-android-build}/ecj.jar
java -jar "$ECJ" -1.8 -encoding UTF-8 -d "$WORK/classes" \
 app/src/main/java/one/gentoober/privmsg/OnionAddress.java tests/onion_address/src/one/gentoober/privmsg/OnionAddressTest.java
java -cp "$WORK/classes" one.gentoober.privmsg.OnionAddressTest
