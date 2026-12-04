#!/bin/sh
# Run the existing backend compilation against an isolated, failing provider.
set -eu
ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/../.." && pwd)
TEMP_CLOSE=$(mktemp -d /tmp/privmsg-close-test-XXXXXX)
trap 'rm -rf -- "$TEMP_CLOSE"' EXIT HUP INT TERM
mkdir -p "$TEMP_CLOSE/tests/backend"
ln -s "$ROOT/app" "$TEMP_CLOSE/app"
ln -s "$ROOT/tests/common" "$TEMP_CLOSE/tests/common"
ln -s "$ROOT/tests/openpgp" "$TEMP_CLOSE/tests/openpgp"
ln -s "$ROOT/tests/backend/src" "$TEMP_CLOSE/tests/backend/src"
ln -s "$ROOT/tests/backend/fixtures" "$TEMP_CLOSE/tests/backend/fixtures"
ln -s "$ROOT/tests/backend_close_failure" "$TEMP_CLOSE/tests/backend_close_failure"
awk '
{
    gsub("tests/common/src/one/gentoober/privmsg/AttachmentFiles.java", "tests/backend_close_failure/src/one/gentoober/privmsg/AttachmentFiles.java tests/backend_close_failure/src/one/gentoober/privmsg/CloseFailureTest.java")
}
/^if \[ "\$\{PRIVMSG_VOICE_ONLY/ {
    print "java -cp \"$TEMP/classes:$TEMP/json.jar:$TEMP/gson.jar\" one.gentoober.privmsg.CloseFailureTest \"$TEMP\""
    print "exit"
}
{ print }
' "$ROOT/tests/backend/run.sh" > "$TEMP_CLOSE/tests/backend/run.sh"
chmod +x "$TEMP_CLOSE/tests/backend/run.sh"
"$TEMP_CLOSE/tests/backend/run.sh"
