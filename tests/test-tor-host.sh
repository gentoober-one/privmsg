#!/bin/sh
# Teste do enquadramento SOCKS em loopback; execute build.sh antes para popular o cache.
set -eu
cd "$(dirname "$0")/.."
CACHE=${PRIVMSG_ANDROID_CACHE:-/tmp/privmsg-android-build}
WORK=$(mktemp -d "${TMPDIR:-/tmp}/privmsg-tor-test.XXXXXXXX")
trap 'rm -rf "$WORK"' EXIT HUP INT TERM
mkdir -p "$WORK/classes"
unzip -p "$CACHE/tor.aar" classes.jar > "$WORK/tor.jar"
unzip -p "$CACHE/localbroadcast.aar" classes.jar > "$WORK/localbroadcast.jar"
SDK="$CACHE/sdk/android-35/android.jar"
java -jar "$CACHE/ecj.jar" -1.8 -encoding UTF-8 -classpath "$SDK:$WORK/tor.jar:$WORK/localbroadcast.jar" -d "$WORK/classes" app/src/main/java/one/gentoober/privmsg/OnionAddress.java app/src/main/java/one/gentoober/privmsg/TorBackend.java tests/java/one/gentoober/privmsg/TorBackendTest.java
java -cp "$WORK/classes:$WORK/tor.jar:$WORK/localbroadcast.jar:$SDK" one.gentoober.privmsg.TorBackendTest
