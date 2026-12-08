#!/bin/sh
set -eu
cd "$(dirname "$0")/../.."
WORK=$(mktemp -d /tmp/privmsg-backend-provider-XXXXXXXX)
trap 'rm -rf "$WORK"' EXIT HUP INT TERM
java -jar "${PRIVMSG_ANDROID_CACHE:-/tmp/privmsg-android-build}/ecj.jar" -17 -encoding UTF-8 -d "$WORK/classes" \
  tests/backend_provider/src/android/content/Context.java tests/backend_provider/src/org/json/JSONObject.java \
  tests/backend_provider/src/one/gentoober/privmsg/AndroidBackend.java tests/backend_provider/src/one/gentoober/privmsg/BackendProviderTest.java tests/backend_provider/src/one/gentoober/privmsg/MailboxWakeGateTest.java \
  app/src/main/java/one/gentoober/privmsg/PrivmsgBackend.java app/src/main/java/one/gentoober/privmsg/BackendProvider.java app/src/main/java/one/gentoober/privmsg/MailboxWakeGate.java
java -cp "$WORK/classes" one.gentoober.privmsg.BackendProviderTest
java -cp "$WORK/classes" one.gentoober.privmsg.MailboxWakeGateTest
