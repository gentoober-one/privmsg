#!/bin/sh
set -eu
cd "$(dirname "$0")/../.."
CACHE=${PRIVMSG_ANDROID_CACHE:-/tmp/privmsg-android-build}
SDK="$CACHE/sdk/android-35/android.jar"
WORK=$(mktemp -d /tmp/privmsg-gpg-process-XXXXXXXX)
trap 'rm -rf "$WORK"' EXIT HUP INT TERM
java -jar "$CACHE/ecj.jar" -1.8 -encoding UTF-8 -classpath "$SDK" -d "$WORK" \
  app/src/main/java/one/gentoober/privmsg/GpgEngine.java \
  app/src/main/java/one/gentoober/privmsg/DirectorySync.java \
  app/src/main/java/one/gentoober/privmsg/SocketFailureClassifier.java \
  tests/gpg_process/GpgProcessTest.java
java -cp "$WORK:$SDK" one.gentoober.privmsg.GpgProcessTest
