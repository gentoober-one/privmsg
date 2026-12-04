#!/bin/sh
# Isolated syntactic test; no Android device, personal keyring, or relay required.
set -eu
cd "$(dirname "$0")/../.."
WORK=$(mktemp -d /tmp/privmsg-invite-input-XXXXXXXX)
trap 'rm -rf "$WORK"' EXIT HUP INT TERM
curl -fsSL https://repo.maven.apache.org/maven2/org/json/json/20240303/json-20240303.jar -o "$WORK/json.jar"
printf '%s  %s\n' 3cf6cd6892e32e2b4c1c39e0f52f5248a2f5b37646fdfbb79a66b46b618414ed "$WORK/json.jar" | sha256sum -c - >/dev/null
mkdir -p "$WORK/classes"
javac --release 8 -encoding UTF-8 -classpath "$WORK/json.jar" -d "$WORK/classes" \
  app/src/main/java/one/gentoober/privmsg/InviteInput.java \
  tests/device_invite_ui/host/one/gentoober/privmsg/InviteInputTest.java
java -cp "$WORK/classes:$WORK/json.jar" one.gentoober.privmsg.InviteInputTest
