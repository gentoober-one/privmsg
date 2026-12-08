#!/bin/sh
# Tests only an isolated emulator package, using a fresh synthetic signing key.
set -eu
ROOT=$(CDPATH='' cd -- "$(dirname "$0")/../.." && pwd -P)
ADB=${1:?Informe o caminho do adb}
SERIAL=${2:?Informe o serial do emulador}
case "$SERIAL" in emulator-[0-9]*) ;; *) echo "Use um emulador Android isolado." >&2; exit 1;; esac
[ -n "${ANDROID_HOME:-}" ] || { echo "Defina ANDROID_HOME." >&2; exit 1; }
command -v keytool >/dev/null
[ "$("$ADB" -s "$SERIAL" get-state | tr -d '\r')" = device ]
[ "$("$ADB" -s "$SERIAL" shell getprop ro.kernel.qemu | tr -d '\r')" = 1 ]
[ "$("$ADB" -s "$SERIAL" shell getprop ro.hardware | tr -d '\r')" = ranchu ]
sdk=$("$ADB" -s "$SERIAL" shell getprop ro.build.version.sdk | tr -d '\r')
[ "$sdk" -ge 33 ] || { echo "Use Android 13 ou posterior." >&2; exit 1; }
PACKAGE=one.gentoober.privmsg.waketest
if "$ADB" -s "$SERIAL" shell pm list packages --user 0 | tr -d '\r' | grep -Fxq "package:$PACKAGE"; then
  echo "O pacote de sonda já existe no emulador. Escolha outro emulador." >&2
  exit 1
fi
WORK=$(mktemp -d /tmp/privmsg-mailbox-wake-XXXXXXXX)
installed=0
cleanup() {
  if [ "$installed" = 1 ]; then "$ADB" -s "$SERIAL" uninstall "$PACKAGE" >/dev/null 2>&1 || true; fi
  rm -rf -- "$WORK"
}
trap cleanup EXIT HUP INT TERM
mkdir -p "$WORK/src/main/java/one/gentoober/privmsg"
for file in settings.gradle build.gradle gradle.properties; do cp "$ROOT/tests/mailbox_wake/$file" "$WORK/"; done
cp "$ROOT/tests/mailbox_wake/AndroidManifest.xml" "$WORK/src/main/AndroidManifest.xml"
cp "$ROOT/tests/mailbox_wake/src/one/gentoober/privmsg/"*.java "$WORK/src/main/java/one/gentoober/privmsg/"
for source in MailboxApplication MailboxWorker MailboxWakeGate PushWakeProvider; do
  cp "$ROOT/app/src/main/java/one/gentoober/privmsg/$source.java" "$WORK/src/main/java/one/gentoober/privmsg/"
done
# The synthetic backend distinguishes periodic and one-time executions. The
# hook records only the kind of worker and does not change scheduling logic.
python3 - "$WORK/src/main/java/one/gentoober/privmsg/MailboxWorker.java" <<'PY'
from pathlib import Path
import sys
p = Path(sys.argv[1])
s = p.read_text()
before = '        try {\n            if (BackendProvider.create'
after = '        BackendProvider.kind(getInputData().getBoolean(MailboxApplication.PERIODIC_SYNC, false));\n' + before
if s.count(before) != 1:
    raise SystemExit('Não foi possível aplicar o gancho da sonda.')
p.write_text(s.replace(before, after))
PY
keytool -genkeypair -keystore "$WORK/synthetic.keystore" -storepass android -keypass android \
  -alias androiddebugkey -dname 'CN=Teste PrivMsg' -keyalg RSA -keysize 2048 -validity 1 >/dev/null 2>&1
export PRIVMSG_WAKE_TEST_KEYSTORE="$WORK/synthetic.keystore"
if [ "${PRIVMSG_GRADLE_OFFLINE:-0}" = 1 ]; then
  set -- --offline assembleDebug
else
  set -- assembleDebug
fi
(cd "$WORK" && "${PRIVMSG_GRADLE:-gradle}" "$@" >build.log 2>&1) || {
  tail -40 "$WORK/build.log" >&2
  exit 1
}
"$ADB" -s "$SERIAL" install --user 0 "$WORK/build/outputs/apk/debug/privmsg-wake-test-debug.apk"
installed=1
for phase in atual legado; do
  "$ADB" -s "$SERIAL" shell pm clear --user 0 "$PACKAGE" >/dev/null
  if [ "$phase" = legado ]; then
    output=$("$ADB" -s "$SERIAL" shell am instrument -w -e legacy yes "$PACKAGE/one.gentoober.privmsg.WakeProbe" | tr -d '\r')
  else
    output=$("$ADB" -s "$SERIAL" shell am instrument -w "$PACKAGE/one.gentoober.privmsg.WakeProbe" | tr -d '\r')
  fi
  printf '%s\n' "$output"
  printf '%s\n' "$output" | grep -Fq 'status=PASS:'
  printf '%s\n' "$output" | grep -Fxq 'INSTRUMENTATION_CODE: -1'
  echo "PASS: $phase"
done
