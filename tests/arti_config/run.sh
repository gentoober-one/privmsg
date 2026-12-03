#!/bin/sh
set -eu
cd "$(dirname "$0")/../.."
ARTI_BIN=${ARTI_BIN:?Indique o Arti 2.9.0 de host com suporte a serviços onion}
case "$ARTI_BIN" in /*) ;; *) echo 'ARTI_BIN deve ser caminho absoluto' >&2; exit 1;; esac
TEST_DIR=$(mktemp -d /tmp/privmsg-arti-config-XXXXXX)
cleanup(){ rm -rf -- "$TEST_DIR"; }
trap cleanup EXIT HUP INT TERM
mkdir -p "$TEST_DIR/classes"
curl -fsSL https://repo.maven.apache.org/maven2/org/json/json/20240303/json-20240303.jar -o "$TEST_DIR/json.jar"
printf '%s  %s\n' 3cf6cd6892e32e2b4c1c39e0f52f5248a2f5b37646fdfbb79a66b46b618414ed "$TEST_DIR/json.jar" | sha256sum -c - >/dev/null
java -jar /tmp/privmsg-android-build/ecj.jar -17 -encoding UTF-8 -classpath "$TEST_DIR/json.jar" -d "$TEST_DIR/classes" \
 tests/arti_backend_host/src/android/content/pm/ApplicationInfo.java tests/arti_backend_host/src/android/content/Context.java \
 tests/arti_backend_host/src/android/system/*.java tests/arti_backend_host/src/one/gentoober/privmsg/DirectorySync.java \
 app/src/main/java/one/gentoober/privmsg/OnionAddress.java app/src/main/java/one/gentoober/privmsg/ArtiBackend.java tests/arti_config/src/one/gentoober/privmsg/ArtiConfigTest.java
java -cp "$TEST_DIR/classes:$TEST_DIR/json.jar" one.gentoober.privmsg.ArtiConfigTest "$TEST_DIR" "$ARTI_BIN"
