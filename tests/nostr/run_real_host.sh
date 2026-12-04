#!/bin/sh
set -eu
ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/../.." && pwd)
TEMP=$(mktemp -d)
trap 'rm -rf "$TEMP"' EXIT HUP INT TERM
curl -fsSL https://repo.maven.apache.org/maven2/org/json/json/20240303/json-20240303.jar -o "$TEMP/json.jar"
printf '%s  %s\n' 3cf6cd6892e32e2b4c1c39e0f52f5248a2f5b37646fdfbb79a66b46b618414ed "$TEMP/json.jar" | sha256sum -c - >/dev/null
CARGO_CMD=${PRIVMSG_CARGO:-cargo}
"$CARGO_CMD" build --manifest-path "$ROOT/tools/nostr-transport/Cargo.toml" --locked \
  --message-format=json-render-diagnostics > "$TEMP/cargo-messages.json"
# Cargo reports the executable path, including a configured target directory.
NOSTR_BIN=$(python3 - "$TEMP/cargo-messages.json" <<'PY'
import json
import sys

executables = set()
with open(sys.argv[1], encoding='utf-8') as stream:
    for line in stream:
        item = json.loads(line)
        if (item.get('reason') == 'compiler-artifact'
                and item.get('target', {}).get('name') == 'privmsg-nostr-transport'
                and item.get('executable')):
            executables.add(item['executable'])
if len(executables) != 1:
    raise SystemExit('executável Nostr de teste não identificado')
print(executables.pop())
PY
)
test -x "$NOSTR_BIN" || { printf '%s\n' 'executável Nostr de teste indisponível' >&2; exit 1; }
ln -s "$NOSTR_BIN" "$TEMP/libnostr-transport.so"
mkdir -p "$TEMP/classes"
javac -encoding UTF-8 -cp "$TEMP/json.jar" -d "$TEMP/classes" \
 "$ROOT/tests/nostr/host/android/content/pm/ApplicationInfo.java" "$ROOT/tests/nostr/host/android/content/Context.java" \
 "$ROOT/tests/nostr/host/android/util/Base64.java" "$ROOT/app/src/main/java/one/gentoober/privmsg/NostrBackend.java" \
 "$ROOT/tests/nostr/host/one/gentoober/privmsg/NostrHostTest.java"
java -cp "$TEMP/classes:$TEMP/json.jar" one.gentoober.privmsg.NostrHostTest "$TEMP"
