#!/bin/sh
set -eu
cd "$(dirname "$0")/../.."
CACHE=${PRIVMSG_ANDROID_CACHE:-/tmp/privmsg-android-build}
WORK=$(mktemp -d "${TMPDIR:-/tmp}/privmsg-tor-stop-test.XXXXXXXX")
trap 'rm -rf "$WORK"' EXIT HUP INT TERM
mkdir -p "$WORK/classes"
unzip -p "$CACHE/tor.aar" classes.jar > "$WORK/tor.jar"
java -jar "$CACHE/ecj.jar" -1.8 -encoding UTF-8 -classpath "$WORK/tor.jar" -d "$WORK/classes" \
 tests/tor_shutdown/src/android/content/*.java tests/tor_shutdown/src/android/os/*.java tests/tor_shutdown/src/android/system/*.java \
 tests/tor_shutdown/src/org/torproject/jni/TorService.java \
 app/src/main/java/one/gentoober/privmsg/OnionAddress.java app/src/main/java/one/gentoober/privmsg/TorBackend.java \
 tests/tor_shutdown/src/one/gentoober/privmsg/TorShutdownTest.java tests/tor_shutdown/src/one/gentoober/privmsg/TorConcurrencyTest.java
java -cp "$WORK/classes:$WORK/tor.jar" one.gentoober.privmsg.TorShutdownTest
java -cp "$WORK/classes:$WORK/tor.jar" one.gentoober.privmsg.TorConcurrencyTest
