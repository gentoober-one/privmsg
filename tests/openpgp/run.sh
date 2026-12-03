#!/bin/sh
set -eu
cd "$(dirname "$0")/../.."
ROOT=$(pwd)
TEMP=$(mktemp -d /tmp/privmsg-pgp-test-XXXXXX)
cleanup() {
  for dir in "$TEMP/a" "$TEMP/b" "$TEMP/c" "$TEMP/scratch" "$TEMP/expired" "$TEMP/short" "$TEMP/inspection" "$TEMP/future" "$TEMP/far-future" "$TEMP/sub-expiry"; do
    [ ! -d "$dir" ] || gpgconf --homedir "$dir" --kill gpg-agent >/dev/null 2>&1 || true
  done
  rm -rf -- "$TEMP"
}
trap cleanup EXIT HUP INT TERM
fetch() {
  curl -fsSL "$1" -o "$2"
  printf '%s  %s\n' "$3" "$2" | sha256sum -c - >/dev/null
}
fetch https://repo.maven.apache.org/maven2/org/json/json/20240303/json-20240303.jar "$TEMP/json.jar" 3cf6cd6892e32e2b4c1c39e0f52f5248a2f5b37646fdfbb79a66b46b618414ed
fetch https://repo.maven.apache.org/maven2/com/google/code/gson/gson/2.11.0/gson-2.11.0.jar "$TEMP/gson.jar" 57928d6e5a6edeb2abd3770a8f95ba44dce45f3b23b7a9dc2b309c581552a78b
fetch https://repo.maven.apache.org/maven2/org/eclipse/jdt/ecj/3.39.0/ecj-3.39.0.jar "$TEMP/ecj.jar" 01f5a92ac19bb2b3bf85e295a68f2c73c264369109158b566ce9b490af982948
mkdir -p "$TEMP/classes"
java -jar "$TEMP/ecj.jar" -17 -encoding UTF-8 -classpath "$TEMP/json.jar:$TEMP/gson.jar" -d "$TEMP/classes" \
 tests/openpgp/src/android/util/JsonToken.java tests/openpgp/src/android/util/JsonReader.java \
 tests/openpgp/src/one/gentoober/privmsg/GpgEngine.java tests/openpgp/src/one/gentoober/privmsg/OpenPgpTest.java \
 app/src/main/java/one/gentoober/privmsg/OpenPgp.java
java -cp "$TEMP/classes:$TEMP/json.jar:$TEMP/gson.jar" one.gentoober.privmsg.OpenPgpTest "$TEMP"
