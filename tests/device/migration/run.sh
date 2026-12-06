#!/bin/sh
# Builds two isolated test APKs. Supplying a serial installs them in sequence.
set -eu
cd "$(dirname "$0")/../../.."
ROOT=$(pwd)
CACHE=${PRIVMSG_ANDROID_CACHE:-/tmp/privmsg-android-build}
SDK="$CACHE/sdk/android-35/android.jar"
TOOLS="$CACHE/sdk/android-15"
ADB=${ADB:-"$ROOT/tools/adb-windows"}
[ -f "$SDK" ] && [ -f "$CACHE/ecj.jar" ] && [ -f "$CACHE/r8.jar" ] && [ -f "$CACHE/tor.aar" ] && [ -f "$CACHE/localbroadcast.aar" ] || { echo 'Execute ./build.sh antes deste teste.' >&2; exit 1; }
[ -f "$ROOT/build/debug.keystore" ] || { echo 'Chave de teste não encontrada.' >&2; exit 1; }
WORK=$(mktemp -d /tmp/privmsg-migration-XXXXXXXX)
INSTALLED=0
cleanup() {
  if [ "$INSTALLED" -eq 1 ]; then "$ADB" -s "$SERIAL" uninstall one.gentoober.privmsg.migrationprobe >/dev/null 2>&1 || true; fi
  rm -rf "$WORK"
}
trap cleanup EXIT HUP INT TERM
mkdir -p "$WORK/legacy-src/one/gentoober/privmsg" "$ROOT/dist"
git show 300e1ea:app/src/main/java/one/gentoober/privmsg/SecureStore.java > "$WORK/legacy-src/one/gentoober/privmsg/SecureStore.java"
cp tests/device/migration/legacy/AttachmentStore.java.txt "$WORK/legacy-src/one/gentoober/privmsg/AttachmentStore.java"
unzip -p "$CACHE/tor.aar" classes.jar > "$WORK/tor.jar"
unzip -p "$CACHE/localbroadcast.aar" classes.jar > "$WORK/localbroadcast.jar"
build_one() {
  mode=$1
  mkdir -p "$WORK/$mode/classes" "$WORK/$mode/dex"
  if [ "$mode" = legacy ]; then
    java -jar "$CACHE/ecj.jar" -1.8 -encoding UTF-8 -classpath "$SDK" -d "$WORK/$mode/classes" \
      "$WORK/legacy-src/one/gentoober/privmsg/SecureStore.java" "$WORK/legacy-src/one/gentoober/privmsg/AttachmentStore.java" app/src/main/java/one/gentoober/privmsg/DirectorySync.java tests/device/migration/legacy/MigrationProbe.java
    classpath="$SDK"
  else
    java -jar "$CACHE/ecj.jar" -1.8 -encoding UTF-8 -classpath "$SDK:$WORK/tor.jar:$WORK/localbroadcast.jar" -d "$WORK/$mode/classes" \
      tests/device/migration/current/MigrationProbe.java tests/common/src/one/gentoober/privmsg/MessageNotifications.java \
      app/src/main/java/one/gentoober/privmsg/PrivmsgBackend.java app/src/main/java/one/gentoober/privmsg/OnionAddress.java app/src/main/java/one/gentoober/privmsg/RelationNickname.java app/src/main/java/one/gentoober/privmsg/AudioFormats.java app/src/main/java/one/gentoober/privmsg/MailboxTransport.java app/src/main/java/one/gentoober/privmsg/AndroidBackend.java \
      app/src/main/java/one/gentoober/privmsg/OpenPgp.java app/src/main/java/one/gentoober/privmsg/GpgEngine.java \
      app/src/main/java/one/gentoober/privmsg/SecureStore.java app/src/main/java/one/gentoober/privmsg/TorBackend.java app/src/main/java/one/gentoober/privmsg/ArtiBackend.java app/src/main/java/one/gentoober/privmsg/NostrBackend.java \
      app/src/main/java/one/gentoober/privmsg/AttachmentStore.java app/src/main/java/one/gentoober/privmsg/AttachmentFiles.java \
      app/src/main/java/one/gentoober/privmsg/DirectorySync.java app/src/main/java/one/gentoober/privmsg/SocketFailureClassifier.java
    classpath="$SDK"
  fi
  (cd "$WORK/$mode/classes" && zip -qr "$WORK/$mode/classes.jar" .)
  if [ "$mode" = legacy ]; then
    java -cp "$CACHE/r8.jar" com.android.tools.r8.D8 --min-api 29 --lib "$classpath" --output "$WORK/$mode/dex" "$WORK/$mode/classes.jar"
  else
    java -cp "$CACHE/r8.jar" com.android.tools.r8.D8 --min-api 29 --lib "$classpath" --output "$WORK/$mode/dex" "$WORK/$mode/classes.jar" "$WORK/tor.jar" "$WORK/localbroadcast.jar"
  fi
  "$TOOLS/aapt" package -f -M "tests/device/migration/$mode/AndroidManifest.xml" -I "$SDK" -F "$WORK/$mode/unsigned.apk"
  (cd "$WORK/$mode/dex" && zip -q -u "$WORK/$mode/unsigned.apk" classes.dex)
  "$TOOLS/zipalign" -f -p 4 "$WORK/$mode/unsigned.apk" "$WORK/$mode/aligned.apk"
  "$TOOLS/apksigner" sign --ks "$ROOT/build/debug.keystore" --ks-key-alias privmsg-debug --ks-pass pass:android --key-pass pass:android --out "$ROOT/dist/migration-$mode-test-only.apk" "$WORK/$mode/aligned.apk"
  "$TOOLS/apksigner" verify "$ROOT/dist/migration-$mode-test-only.apk"
}
build_one legacy
build_one current
printf '%s\n' 'Sondas de migração compiladas; pacote separado e dados sintéticos.'
[ "$#" -eq 1 ] || exit 0
SERIAL=$1
[ -x "$ADB" ] || { echo 'adb indisponível.' >&2; exit 1; }
PACKAGE=one.gentoober.privmsg.migrationprobe
details=$("$ADB" -s "$SERIAL" shell dumpsys package "$PACKAGE")
case "$details" in *"Unable to find package"*) ;; *) echo 'Sonda preexistente ou ausência global não confirmada; preservada.' >&2; exit 1;; esac
INSTALLED=1
RUN_ID=$(od -An -N8 -tx1 /dev/urandom | tr -d ' \n')
for mode in legacy current; do
  if [ "$mode" = legacy ]; then
    "$ADB" -s "$SERIAL" install --no-incremental "$ROOT/dist/migration-$mode-test-only.apk"
  else
    "$ADB" -s "$SERIAL" install --no-incremental -r "$ROOT/dist/migration-$mode-test-only.apk"
  fi
  "$ADB" -s "$SERIAL" shell am force-stop "$PACKAGE"
  "$ADB" -s "$SERIAL" shell am start -n "$PACKAGE/one.gentoober.privmsg.MigrationProbe" -e run_id "$RUN_ID" >/dev/null
  if [ "$mode" = legacy ]; then phase=LEGACY; else phase=UPDATED; fi
  count=0
  while [ "$count" -lt 120 ]; do
    line=$("$ADB" -s "$SERIAL" logcat -d -s PrivmsgMigrationProbe:I '*:S' | grep "RUN=$RUN_ID $phase \(PASS\|FAIL\)" | tail -1 || true)
    if [ -n "$line" ]; then
      printf '%s\n' "$line"
      case "$line" in *"RUN=$RUN_ID $phase PASS"*) break;; *) exit 1;; esac
    fi
    sleep 2; count=$((count+2))
  done
  [ "$count" -lt 120 ] || { echo "Sem resultado na fase $phase." >&2; exit 1; }
done
