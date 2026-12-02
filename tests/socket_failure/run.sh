#!/bin/sh
set -eu
cd "$(dirname "$0")/../.."
WORK=$(mktemp -d /tmp/privmsg-socket-classify-XXXXXXXX)
CACHE=${PRIVMSG_ANDROID_CACHE:-/tmp/privmsg-android-build}
java -jar "$CACHE/ecj.jar" -1.8 -encoding UTF-8 -d "$WORK" app/src/main/java/one/gentoober/privmsg/SocketFailureClassifier.java tests/socket_failure/SocketFailureClassifierTest.java
java -cp "$WORK" one.gentoober.privmsg.SocketFailureClassifierTest
