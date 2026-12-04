#!/bin/sh
set -eu
ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/../.." && pwd)
TEMP=$(mktemp -d)
trap 'rm -rf "$TEMP"' EXIT HUP INT TERM
curl -fsSL https://repo.maven.apache.org/maven2/org/json/json/20240303/json-20240303.jar -o "$TEMP/json.jar"
printf '%s  %s\n' 3cf6cd6892e32e2b4c1c39e0f52f5248a2f5b37646fdfbb79a66b46b618414ed "$TEMP/json.jar" | sha256sum -c - >/dev/null
cat > "$TEMP/libnostr-transport.so" <<'HELPER'
#!/bin/sh
printf '%s\n' '{"op":"ready","public":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"}'
exec sleep 60
HELPER
chmod 700 "$TEMP/libnostr-transport.so"
mkdir -p "$TEMP/classes"
javac -encoding UTF-8 -cp "$TEMP/json.jar" -d "$TEMP/classes" \
 "$ROOT/tests/nostr/host/android/content/pm/ApplicationInfo.java" "$ROOT/tests/nostr/host/android/content/Context.java" \
 "$ROOT/tests/nostr/host/android/util/Base64.java" "$ROOT/app/src/main/java/one/gentoober/privmsg/NostrBackend.java" \
 "$ROOT/tests/nostr/host/one/gentoober/privmsg/NostrPipeTest.java"
java -cp "$TEMP/classes:$TEMP/json.jar" one.gentoober.privmsg.NostrPipeTest "$TEMP"
