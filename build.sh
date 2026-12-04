#!/bin/sh
set -eu
cd "$(dirname "$0")"
ROOT=$(pwd)
"$ROOT/tools/sign-apk.sh" --validate
CACHE=${PRIVMSG_ANDROID_CACHE:-/tmp/privmsg-android-build}
mkdir -p "$CACHE" "$ROOT/build/classes" "$ROOT/build/dex" "$ROOT/dist"
download() {
  file=$1 url=$2 sum=$3
  if ! printf '%s  %s\n' "$sum" "$CACHE/$file" | sha256sum -c - >/dev/null 2>&1; then
    curl -fL "$url" -o "$CACHE/$file.part"
    printf '%s  %s\n' "$sum" "$CACHE/$file.part" | sha256sum -c - >/dev/null
    mv "$CACHE/$file.part" "$CACHE/$file"
  fi
}
download platform.zip https://dl.google.com/android/repository/platform-35_r02.zip 0988cacad01b38a18a47bac14a0695f246bc76c1b06c0eeb8eb0dc825ab0c8e0
download build-tools.zip https://dl.google.com/android/repository/build-tools_r35_linux.zip bd3a4966912eb8b30ed0d00b0cda6b6543b949d5ffe00bea54c04c81e1561d88
download ecj.jar https://repo.maven.apache.org/maven2/org/eclipse/jdt/ecj/3.39.0/ecj-3.39.0.jar 01f5a92ac19bb2b3bf85e295a68f2c73c264369109158b566ce9b490af982948
download r8.jar https://dl.google.com/dl/android/maven2/com/android/tools/r8/9.5.34/r8-9.5.34.jar 4707833a0187bc2715a0f7da0193954a27e411bfdf2f4ebdd320d35fdb630a35
download tor.aar https://raw.githubusercontent.com/guardianproject/gpmaven/master/info/guardianproject/tor-android/0.4.9.17.1/tor-android-0.4.9.17.1.aar 74d007c4ed6b5ff4fdadf3e2c3113fe7d7b4026717e633230cd8936a141a9ac3
download localbroadcast.aar https://dl.google.com/dl/android/maven2/androidx/localbroadcastmanager/localbroadcastmanager/1.1.0/localbroadcastmanager-1.1.0.aar a22b94a77789f3b34becd24082231300524011ccc83f026142c49ad60131379b
unzip -oq "$CACHE/platform.zip" -d "$CACHE/sdk"
unzip -oq "$CACHE/build-tools.zip" -d "$CACHE/sdk"
SDK="$CACHE/sdk/android-35/android.jar"
TOOLS="$CACHE/sdk/android-15"
ZXING_JAR=$(sh "$ROOT/tools/zxing-jar.sh")
WORK=$(mktemp -d "$ROOT/build/work.XXXXXXXX")
trap 'rm -rf "$WORK"' EXIT HUP INT TERM
mkdir -p "$WORK/classes" "$WORK/dex" "$WORK/lib/arm64-v8a"
# GnuPG executables and dependencies are packaged as native ARM64 files.
"$ROOT/prepare-gpg.sh"
cp "$ROOT"/app/src/main/jniLibs/arm64-v8a/*.so "$WORK/lib/arm64-v8a/"
# Use a separately built helper when explicitly provided, otherwise build from
# the locked source. It transmits key material only through its standard output.
if [ -n "${PRIVMSG_ONION_AUTH_BIN:-}" ]; then
  test -f "$PRIVMSG_ONION_AUTH_BIN"
  cp "$PRIVMSG_ONION_AUTH_BIN" "$WORK/lib/arm64-v8a/libonion-auth.so"
else
  "$ROOT/prepare-onion-auth.sh"
  cp "$ROOT/build/arti-android/libonion-auth.so" "$WORK/lib/arm64-v8a/libonion-auth.so"
fi
# Arti and its process supervisor are separately built, pinned ARM64 programs.
# Developers may provide an existing matching Arti binary when iterating.
if [ -n "${PRIVMSG_ARTI_ANDROID_BIN:-}" ]; then
  test -f "$PRIVMSG_ARTI_ANDROID_BIN"
  cp "$PRIVMSG_ARTI_ANDROID_BIN" "$WORK/lib/arm64-v8a/libarti.so"
  ARTI_NOTICES=${PRIVMSG_ARTI_LICENSE_INVENTORY:?Defina PRIVMSG_ARTI_LICENSE_INVENTORY para o inventário correspondente ao binário}
else
  "$ROOT/prepare-arti.sh"
  cp "$ROOT/build/arti-android/libarti.so" "$WORK/lib/arm64-v8a/libarti.so"
  ARTI_CACHE=${PRIVMSG_ARTI_CACHE:-"${XDG_CACHE_HOME:-$HOME/.cache}/privmsg-arti-android-build"}
  ARTI_NOTICES="$WORK/arti-notices"
  python3 "$ROOT/tools/arti-license-inventory.py" --cargo "${PRIVMSG_CARGO:-cargo}" \
    --manifest "$ARTI_CACHE/source/arti-2.9.0/Cargo.toml" \
    --crate-archive "$ARTI_CACHE/arti-2.9.0.crate" \
    --binary "$WORK/lib/arm64-v8a/libarti.so" --output "$ARTI_NOTICES"
fi
# Match the collected license inventory to the exact packaged binary.
test -f "$ARTI_NOTICES/arti-arm64.sha256"
EXPECTED_ARTI=$(awk 'NR==1 {print $1}' "$ARTI_NOTICES/arti-arm64.sha256")
ACTUAL_ARTI=$(sha256sum "$WORK/lib/arm64-v8a/libarti.so" | awk '{print $1}')
[ "$EXPECTED_ARTI" = "$ACTUAL_ARTI" ] || { echo 'Inventário Arti não corresponde ao binário.' >&2; exit 1; }
# The optional Nostr transport is built from the locked source by default.
# A caller may reuse an explicitly supplied matching binary and inventory.
if [ -n "${PRIVMSG_NOSTR_ANDROID_BIN:-}" ]; then
  test -f "$PRIVMSG_NOSTR_ANDROID_BIN"
  NOSTR_BIN=$PRIVMSG_NOSTR_ANDROID_BIN
  NOSTR_NOTICES=${PRIVMSG_NOSTR_LICENSE_INVENTORY:?Defina PRIVMSG_NOSTR_LICENSE_INVENTORY para o inventário correspondente ao binário}
else
  "$ROOT/prepare-nostr-transport.sh"
  NOSTR_BIN="$ROOT/build/nostr-android/libnostr-transport.so"
  NOSTR_NOTICES="$ROOT/build/nostr-android/licenses"
fi
test -f "$NOSTR_NOTICES/nostr-arm64.sha256"
test -f "$NOSTR_NOTICES/Cargo.lock.sha256"
EXPECTED_NOSTR=$(awk 'NR==1 {print $1}' "$NOSTR_NOTICES/nostr-arm64.sha256")
ACTUAL_NOSTR=$(sha256sum "$NOSTR_BIN" | awk '{print $1}')
[ "$EXPECTED_NOSTR" = "$ACTUAL_NOSTR" ] || { echo 'Inventário Nostr não corresponde ao binário.' >&2; exit 1; }
EXPECTED_LOCK=$(awk 'NR==1 {print $1}' "$NOSTR_NOTICES/Cargo.lock.sha256")
ACTUAL_LOCK=$(sha256sum "$ROOT/tools/nostr-transport/Cargo.lock" | awk '{print $1}')
[ "$EXPECTED_LOCK" = "$ACTUAL_LOCK" ] || { echo 'Inventário Nostr não corresponde ao Cargo.lock.' >&2; exit 1; }
cp "$NOSTR_BIN" "$WORK/lib/arm64-v8a/libnostr-transport.so"
"$ROOT/prepare-arti-supervisor.sh"
cp "$ROOT/build/arti-android/libarti-supervisor.so" "$WORK/lib/arm64-v8a/libarti-supervisor.so"
unzip -p "$CACHE/tor.aar" classes.jar > "$WORK/tor.jar"
unzip -p "$CACHE/localbroadcast.aar" classes.jar > "$WORK/localbroadcast.jar"
# The Android platform stubs omit LambdaMetafactory; compile against the host JRE
# plus android.jar, then desugar Java lambdas into DEX with D8.
set --
for source in "$ROOT"/app/src/main/java/one/gentoober/privmsg/*.java; do
  # The old C Tor adapter remains in the repository for migration tests, but
  # is not compiled or shipped in the Arti application.
  [ "$(basename "$source")" = TorBackend.java ] || set -- "$@" "$source"
done
java -jar "$CACHE/ecj.jar" -1.8 -encoding UTF-8 -classpath "$SDK:$ZXING_JAR" -d "$WORK/classes" "$@"
# D8 accepts compiled class directories via zip archive.
(cd "$WORK/classes" && zip -qr "$WORK/app-classes.jar" .)
java -cp "$CACHE/r8.jar" com.android.tools.r8.D8 --min-api 29 --lib "$SDK" --output "$WORK/dex" "$WORK/app-classes.jar" "$ZXING_JAR"
mkdir -p "$WORK/assets/licenses/arti"
cp -R "$ROOT/app/src/main/assets/." "$WORK/assets/"
cp "$ARTI_NOTICES"/dependencias.tsv "$ARTI_NOTICES"/pendencias.tsv "$ARTI_NOTICES"/avisos-fontes.tar.gz "$ARTI_NOTICES"/*.sha256 "$WORK/assets/licenses/arti/"
cp "$ROOT/tools/licenses/arti/"LICENSE-* "$WORK/assets/licenses/arti/"
cp "$ROOT/docs/licencas-arti.md" "$WORK/assets/licenses/arti/INVENTARIO.md"
mkdir -p "$WORK/assets/licenses/nostr"
cp "$NOSTR_NOTICES"/dependencias.tsv "$NOSTR_NOTICES"/pendencias.tsv "$NOSTR_NOTICES"/avisos-fontes.tar.gz \
  "$NOSTR_NOTICES"/nostr-arm64.sha256 "$NOSTR_NOTICES"/Cargo.lock.sha256 "$WORK/assets/licenses/nostr/"
cp "$ROOT/docs/licencas-nostr.md" "$WORK/assets/licenses/nostr/INVENTARIO.md"
"$TOOLS/aapt" package -f -M "$ROOT/app/src/main/AndroidManifest.xml" -I "$SDK" -A "$WORK/assets" -S "$ROOT/app/src/main/res" -F "$ROOT/build/unsigned.apk"
(cd "$WORK/dex" && zip -q -u "$ROOT/build/unsigned.apk" classes.dex)
(cd "$WORK" && zip -q -r "$ROOT/build/unsigned.apk" lib)
"$TOOLS/zipalign" -f -p 4 "$ROOT/build/unsigned.apk" "$ROOT/build/aligned.apk"
if [ "${PRIVMSG_ANDROID_BUILD_MODE:-debug}" = release ]; then
  APK="$ROOT/dist/privmsg-android-release.apk"
else
  APK="$ROOT/dist/privmsg-android-experimental.apk"
fi
SIGN_RESULT=$("$ROOT/tools/sign-apk.sh" "$ROOT/build/aligned.apk" "$APK")
printf '%s\n' "$SIGN_RESULT"
APK=$(printf '%s\n' "$SIGN_RESULT" | sed -n 's/^APK_PUBLICADO=//p' | tail -1)
[ -n "$APK" ] && [ -f "$APK" ] || { printf '%s\n' 'APK assinado indisponível.' >&2; exit 1; }
"$TOOLS/aapt" dump badging "$APK"
printf '\nAPK: %s\nAssinatura v4: %s.idsig\n' "$APK" "$APK"
