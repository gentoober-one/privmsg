#!/bin/sh
# Build a separate ARM64 GnuPG probe. If SERIAL is supplied, install on that device and run.
set -eu
cd "$(dirname "$0")/../../.."
ROOT=$(pwd)
CACHE=${PRIVMSG_ANDROID_CACHE:-/tmp/privmsg-android-build}
SDK="$CACHE/sdk/android-35/android.jar"
TOOLS="$CACHE/sdk/android-15"
ADB=${ADB:-/tmp/privmsg-android-sdk/platform-tools/adb}
[ -f "$SDK" ] && [ -f "$CACHE/ecj.jar" ] && [ -f "$CACHE/r8.jar" ] || { echo 'Execute ./build.sh para preparar as ferramentas Android.' >&2; exit 1; }
[ -f build/debug.keystore ] || { echo 'Chave de depuração de teste ausente: execute ./build.sh.' >&2; exit 1; }
./prepare-gpg.sh
WORK=$(mktemp -d /tmp/privmsg-gpg-probe-XXXXXXXX)
trap 'rm -rf "$WORK"' EXIT HUP INT TERM
mkdir -p "$WORK/classes" "$WORK/dex" "$WORK/lib/arm64-v8a" dist
cp app/src/main/jniLibs/arm64-v8a/*.so "$WORK/lib/arm64-v8a/"
if [ "${PRIVMSG_PROBE_X86:-0}" = 1 ]; then
  mkdir -p "$WORK/lib/x86_64"
  tests/device/gpg/prepare-x86.sh "$WORK/lib/x86_64"
  printf "%s\n" "ATENÇÃO: teste x86_64 não prova execução ARM64."
fi
java -jar "$CACHE/ecj.jar" -1.8 -encoding UTF-8 -classpath "$SDK" -d "$WORK/classes" \
  app/src/main/java/one/gentoober/privmsg/GpgEngine.java app/src/main/java/one/gentoober/privmsg/DirectorySync.java app/src/main/java/one/gentoober/privmsg/SocketFailureClassifier.java app/src/main/java/one/gentoober/privmsg/OpenPgp.java tests/device/gpg/GpgProbe.java
(cd "$WORK/classes" && zip -qr "$WORK/classes.jar" .)
java -cp "$CACHE/r8.jar" com.android.tools.r8.D8 --min-api 29 --lib "$SDK" --output "$WORK/dex" "$WORK/classes.jar"
"$TOOLS/aapt" package -f -M tests/device/gpg/AndroidManifest.xml -I "$SDK" -F "$WORK/unsigned.apk"
(cd "$WORK/dex" && zip -q -u "$WORK/unsigned.apk" classes.dex)
(cd "$WORK" && zip -q -r "$WORK/unsigned.apk" lib)
"$TOOLS/zipalign" -f -p 4 "$WORK/unsigned.apk" "$WORK/aligned.apk"
"$TOOLS/apksigner" sign --ks "$ROOT/build/debug.keystore" --ks-key-alias privmsg-debug --ks-pass pass:android --key-pass pass:android --out "$ROOT/dist/gpg-probe-test-only.apk" "$WORK/aligned.apk"
"$TOOLS/apksigner" verify "$ROOT/dist/gpg-probe-test-only.apk"
printf '%s\n' "APK de teste: $ROOT/dist/gpg-probe-test-only.apk"
if [ "$#" -eq 0 ]; then exit 0; fi
SERIAL=$1
[ -x "$ADB" ] || { echo 'adb não encontrado; configure ADB.' >&2; exit 1; }
RUN_ID=$(od -An -N8 -tx1 /dev/urandom | tr -d ' \n')
"$ADB" -s "$SERIAL" install -r "$ROOT/dist/gpg-probe-test-only.apk"
"$ADB" -s "$SERIAL" shell am start -n one.gentoober.gpgprobe/one.gentoober.privmsg.GpgProbe -e run_id "$RUN_ID" >/dev/null
count=0
limit=${PRIVMSG_GPG_PROBE_TIMEOUT:-360}
while [ "$count" -lt "$limit" ]; do
  line=$("$ADB" -s "$SERIAL" logcat -d -s PrivmsgGpgProbe:I '*:S' | grep "RUN=$RUN_ID \(PASS\|FAIL\)" | tail -1 || true)
  if [ -n "$line" ]; then
    printf '%s\n' "$line"
    case "$line" in *"RUN=$RUN_ID PASS"*) exit 0;; *) exit 1;; esac
  fi
  sleep 2; count=$((count+2))
done
printf 'Teste sem resultado após %s s.\n' "$limit" >&2
exit 1
