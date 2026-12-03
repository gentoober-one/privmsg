#!/bin/sh
set -eu
cd "$(dirname "$0")/../.."
tmp=$(mktemp -d /tmp/privmsg-attachments-XXXXXX)
trap 'rm -rf "$tmp"' EXIT HUP INT TERM
mkdir -p "$tmp/classes" "$tmp/data"
ecj=${PRIVMSG_ECJ_JAR:-/tmp/privmsg-android-build/ecj.jar}
if [ ! -f "$ecj" ]; then
  curl -fsSL https://repo.maven.apache.org/maven2/org/eclipse/jdt/ecj/3.39.0/ecj-3.39.0.jar -o "$tmp/ecj.jar"
  printf '%s  %s\n' 01f5a92ac19bb2b3bf85e295a68f2c73c264369109158b566ce9b490af982948 "$tmp/ecj.jar" | sha256sum -c - >/dev/null
  ecj="$tmp/ecj.jar"
fi
java -jar "$ecj" -17 -encoding UTF-8 -d "$tmp/classes" tests/common/src/one/gentoober/privmsg/DirectorySync.java app/src/main/java/one/gentoober/privmsg/AttachmentStore.java tests/attachments/src/one/gentoober/privmsg/AttachmentStoreTest.java
java -cp "$tmp/classes" one.gentoober.privmsg.AttachmentStoreTest "$tmp/data"
