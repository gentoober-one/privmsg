#!/bin/sh
# APK isolado: exercita SecureStore sem dados reais nem alterar o app principal.
set -eu
cd "$(dirname "$0")/../../.."
ROOT=$(pwd)
CACHE=${PRIVMSG_ANDROID_CACHE:-/tmp/privmsg-android-build}
SDK="$CACHE/sdk/android-35/android.jar"
TOOLS="$CACHE/sdk/android-15"
ADB=${ADB:-/tmp/privmsg-android-sdk/platform-tools/adb}
[ -f "$SDK" ] && [ -f "$CACHE/ecj.jar" ] && [ -f "$CACHE/r8.jar" ] || { echo 'Execute ./build.sh para preparar as ferramentas Android.' >&2; exit 1; }
[ -f build/debug.keystore ] || { echo 'Chave de depuração de teste ausente.' >&2; exit 1; }
WORK=$(mktemp -d /tmp/privmsg-store-probe-XXXXXXXX)
trap 'rm -rf "$WORK"' EXIT HUP INT TERM
mkdir -p "$WORK/classes" "$WORK/dex" dist
java -jar "$CACHE/ecj.jar" -1.8 -encoding UTF-8 -classpath "$SDK" -d "$WORK/classes" app/src/main/java/one/gentoober/privmsg/SecureStore.java app/src/main/java/one/gentoober/privmsg/AttachmentStore.java app/src/main/java/one/gentoober/privmsg/DirectorySync.java tests/device/store/StoreProbe.java
(cd "$WORK/classes" && zip -qr "$WORK/classes.jar" .)
java -cp "$CACHE/r8.jar" com.android.tools.r8.D8 --min-api 29 --lib "$SDK" --output "$WORK/dex" "$WORK/classes.jar"
"$TOOLS/aapt" package -f -M tests/device/store/AndroidManifest.xml -I "$SDK" -F "$WORK/unsigned.apk"
(cd "$WORK/dex" && zip -q -u "$WORK/unsigned.apk" classes.dex)
"$TOOLS/zipalign" -f -p 4 "$WORK/unsigned.apk" "$WORK/aligned.apk"
"$TOOLS/apksigner" sign --ks "$ROOT/build/debug.keystore" --ks-key-alias privmsg-debug --ks-pass pass:android --key-pass pass:android --out "$ROOT/dist/store-probe-test-only.apk" "$WORK/aligned.apk"
"$TOOLS/apksigner" verify "$ROOT/dist/store-probe-test-only.apk"
printf '%s\n' "APK de teste: $ROOT/dist/store-probe-test-only.apk"
[ "$#" -ne 0 ] || exit 0
SERIAL=$1
[ -x "$ADB" ] || { echo 'adb não encontrado; configure ADB.' >&2; exit 1; }
RUN_ID=$(od -An -N8 -tx1 /dev/urandom | tr -d ' \n')
"$ADB" -s "$SERIAL" install --no-incremental -r "$ROOT/dist/store-probe-test-only.apk"
for phase in WRITE READ; do
  if [ "$phase" = READ ]; then "$ADB" -s "$SERIAL" shell am force-stop one.gentoober.storeprobe; fi
  lower=$(printf '%s' "$phase" | tr '[:upper:]' '[:lower:]')
  "$ADB" -s "$SERIAL" shell am start -n one.gentoober.storeprobe/one.gentoober.privmsg.StoreProbe -e run_id "$RUN_ID" -e phase "$lower" >/dev/null
  count=0
  while [ "$count" -lt 180 ]; do
    line=$("$ADB" -s "$SERIAL" logcat -d -s PrivmsgStoreProbe:I '*:S' | grep "RUN=$RUN_ID $phase \(PASS\|FAIL\)" | tail -1 || true)
    if [ -n "$line" ]; then
      printf '%s\n' "$line"
      case "$line" in *"RUN=$RUN_ID $phase PASS"*) break;; *) exit 1;; esac
    fi
    sleep 2; count=$((count+2))
  done
  if [ "$count" -ge 180 ]; then echo "Teste $phase sem resultado após 180 s." >&2; exit 1; fi
done
