#!/bin/sh
set -eu
cd "$(dirname "$0")/../.."
WORK=$(mktemp -d /tmp/privmsg-gpg-locks-XXXXXXXX)
trap 'rm -rf "$WORK"' EXIT HUP INT TERM
java -jar "${PRIVMSG_ANDROID_CACHE:-/tmp/privmsg-android-build}/ecj.jar" -17 -encoding UTF-8 -d "$WORK/classes" \
  $(find tests/gpg_locks/src -name '*.java') \
  app/src/main/java/one/gentoober/privmsg/GpgEngine.java \
  tests/common/src/one/gentoober/privmsg/DirectorySync.java \
  app/src/main/java/one/gentoober/privmsg/SocketFailureClassifier.java
java -cp "$WORK/classes" one.gentoober.privmsg.GpgLocksTest "$WORK"
