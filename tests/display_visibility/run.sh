#!/bin/sh
set -eu
cd "$(dirname "$0")/../.."
WORK=$(mktemp -d "${TMPDIR:-/tmp}/privmsg-visibility-XXXXXXXX")
trap 'rm -rf "$WORK"' EXIT HUP INT TERM
javac -encoding UTF-8 -d "$WORK" \
  app/src/main/java/one/gentoober/privmsg/DisplayVisibility.java \
  tests/display_visibility/src/one/gentoober/privmsg/DisplayVisibilityTest.java
java -cp "$WORK" one.gentoober.privmsg.DisplayVisibilityTest
