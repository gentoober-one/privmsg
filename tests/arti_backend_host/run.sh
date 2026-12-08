#!/bin/sh
set -eu
cd "$(dirname "$0")/../.."
ARTI_BIN=${ARTI_BIN:?Indique o binário Arti 2.9.0 com serviços onion habilitados}
case "$ARTI_BIN" in /*) ;; *) echo 'ARTI_BIN deve ser caminho absoluto' >&2; exit 1;; esac
TEST_DIR=$(mktemp -d /tmp/privmsg-arti-backend-XXXXXX)
cleanup(){ rm -rf -- "$TEST_DIR"; }
trap cleanup EXIT HUP INT TERM
mkdir -p "$TEST_DIR/bin" "$TEST_DIR/classes"
ln -s "$ARTI_BIN" "$TEST_DIR/bin/libarti.so.real"
cat > "$TEST_DIR/bin/libarti.so" <<'WRAPPER'
#!/bin/sh
if [ -f "$0.hang" ]; then
 printf '%s' "$$" > "$0.pid"
 exec sleep 60
fi
exec "$0.real" "$@"
WRAPPER
chmod +x "$TEST_DIR/bin/libarti.so"
cc -std=c11 -O2 -Wall -Wextra -Werror native/arti-supervisor.c -o "$TEST_DIR/bin/libarti-supervisor.so"
curl -fsSL https://repo.maven.apache.org/maven2/org/json/json/20240303/json-20240303.jar -o "$TEST_DIR/json.jar"
printf '%s  %s\n' 3cf6cd6892e32e2b4c1c39e0f52f5248a2f5b37646fdfbb79a66b46b618414ed "$TEST_DIR/json.jar" | sha256sum -c - >/dev/null
java -jar "${PRIVMSG_ANDROID_CACHE:-/tmp/privmsg-android-build}/ecj.jar" -17 -encoding UTF-8 -classpath "$TEST_DIR/json.jar" -d "$TEST_DIR/classes" \
 tests/arti_backend_host/src/android/content/pm/ApplicationInfo.java tests/arti_backend_host/src/android/content/Context.java \
 tests/arti_backend_host/src/android/system/*.java tests/arti_backend_host/src/one/gentoober/privmsg/*.java \
 app/src/main/java/one/gentoober/privmsg/OnionAddress.java app/src/main/java/one/gentoober/privmsg/ArtiBackend.java
if [ "${ARTI_LOCAL_IDENTITY_ONLY:-0}" = 1 ]; then
 java -cp "$TEST_DIR/classes:$TEST_DIR/json.jar" one.gentoober.privmsg.ArtiLocalIdentityTest "$TEST_DIR" "$TEST_DIR/bin"; exit
fi
java -cp "$TEST_DIR/classes:$TEST_DIR/json.jar" one.gentoober.privmsg.ArtiStateVisibilityTest
if [ "${ARTI_VISIBILITY_ONLY:-0}" = 1 ]; then exit; fi
if [ "${ARTI_TEST_ONLY:-0}" = 1 ]; then
 java -Dprivmsg.quick=true -cp "$TEST_DIR/classes:$TEST_DIR/json.jar" one.gentoober.privmsg.ArtiBackendTest "$TEST_DIR" "$TEST_DIR/bin"
elif [ "${ARTI_QUICK:-0}" = 1 ]; then
 java -cp "$TEST_DIR/classes:$TEST_DIR/json.jar" one.gentoober.privmsg.ArtiBackendInterruptionTest "$TEST_DIR" "$TEST_DIR/bin"
 java -Dprivmsg.quick=true -cp "$TEST_DIR/classes:$TEST_DIR/json.jar" one.gentoober.privmsg.ArtiBackendTest "$TEST_DIR" "$TEST_DIR/bin"
elif [ "${ARTI_FAILURE_ONLY:-0}" = 1 ]; then
 java -cp "$TEST_DIR/classes:$TEST_DIR/json.jar" one.gentoober.privmsg.ArtiBackendInterruptionTest "$TEST_DIR" "$TEST_DIR/bin"
 java -cp "$TEST_DIR/classes:$TEST_DIR/json.jar" one.gentoober.privmsg.ArtiBackendFailureTest "$TEST_DIR" "$TEST_DIR/bin"
else
 java -cp "$TEST_DIR/classes:$TEST_DIR/json.jar" one.gentoober.privmsg.ArtiBackendInterruptionTest "$TEST_DIR" "$TEST_DIR/bin"
 java -cp "$TEST_DIR/classes:$TEST_DIR/json.jar" one.gentoober.privmsg.ArtiBackendFailureTest "$TEST_DIR" "$TEST_DIR/bin"
 java -cp "$TEST_DIR/classes:$TEST_DIR/json.jar" one.gentoober.privmsg.ArtiBackendTest "$TEST_DIR" "$TEST_DIR/bin"
fi
