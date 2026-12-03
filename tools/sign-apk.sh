#!/bin/sh
# Sign only a prepared APK. Release credentials are read by apksigner from
# environment variables, never interpolated into command-line arguments.
set -eu
ROOT=$(CDPATH='' cd -- "$(dirname -- "$0")/.." && pwd -P)
MODE=${PRIVMSG_ANDROID_BUILD_MODE:-debug}
case "$MODE" in
  debug)
    KEYSTORE=${PRIVMSG_ANDROID_KEYSTORE:-"$ROOT/build/debug.keystore"}
    if [ -n "${PRIVMSG_ANDROID_KEYSTORE:-}" ] && [ ! -f "$KEYSTORE" ]; then
      printf '%s\n' 'Keystore de depuração informado não existe.' >&2; exit 1
    fi
    ALIAS=privmsg-debug
    ;;
  release)
    : "${PRIVMSG_RELEASE_KEYSTORE:?Defina PRIVMSG_RELEASE_KEYSTORE para uma chave externa existente}"
    : "${PRIVMSG_RELEASE_KEY_ALIAS:?Defina PRIVMSG_RELEASE_KEY_ALIAS}"
    : "${PRIVMSG_RELEASE_STORE_PASS:?Defina PRIVMSG_RELEASE_STORE_PASS}"
    : "${PRIVMSG_RELEASE_KEY_PASS:?Defina PRIVMSG_RELEASE_KEY_PASS}"
    if [ -n "${PRIVMSG_ANDROID_KEYSTORE:-}" ]; then
      printf '%s\n' 'Não combine a chave de depuração com o modo release.' >&2; exit 1
    fi
    KEYSTORE=$(realpath -e -- "$PRIVMSG_RELEASE_KEYSTORE") || { printf '%s\n' 'Keystore release indisponível.' >&2; exit 1; }
    [ -f "$KEYSTORE" ] || { printf '%s\n' 'Keystore release inválido.' >&2; exit 1; }
    case "$KEYSTORE" in "$ROOT"|"$ROOT"/*) printf '%s\n' 'Mantenha o keystore release fora da árvore do projeto.' >&2; exit 1;; esac
    ALIAS=$PRIVMSG_RELEASE_KEY_ALIAS
    ;;
  *) printf '%s\n' 'Modo inválido: use debug ou release.' >&2; exit 1;;
esac

[ "${1:-}" = --validate ] && [ "$#" -eq 1 ] && exit 0
[ "$#" -eq 2 ] || { printf '%s\n' 'Uso: sign-apk.sh APK_ALINHADO APK_ASSINADO' >&2; exit 1; }
INPUT=$1 OUTPUT=$2
[ -f "$INPUT" ] || { printf '%s\n' 'APK alinhado indisponível.' >&2; exit 1; }
CACHE=${PRIVMSG_ANDROID_CACHE:-/tmp/privmsg-android-build}
SIGNER="$CACHE/sdk/android-15/apksigner"
[ -x "$SIGNER" ] || { printf '%s\n' 'apksigner indisponível.' >&2; exit 1; }
if [ "$MODE" = debug ] && [ ! -f "$KEYSTORE" ]; then
  mkdir -p "$(dirname "$KEYSTORE")"
  keytool -genkeypair -keystore "$KEYSTORE" -storepass android -keypass android -alias "$ALIAS" -keyalg RSA -keysize 2048 -validity 3650 -dname 'CN=Privmsg experimental' -noprompt >/dev/null 2>&1
  chmod 0600 "$KEYSTORE"
fi

OUTDIR=$(dirname -- "$OUTPUT")
mkdir -p "$OUTDIR"
WORK=$(mktemp -d "$OUTDIR/.privmsg-sign-XXXXXXXX")
trap 'rm -rf "$WORK"' EXIT HUP INT TERM
BASE=$(basename -- "$OUTPUT")
SIGNED="$WORK/$BASE"
if [ "$MODE" = release ]; then
  "$SIGNER" sign --ks "$KEYSTORE" --ks-key-alias "$ALIAS" --ks-pass env:PRIVMSG_RELEASE_STORE_PASS --key-pass env:PRIVMSG_RELEASE_KEY_PASS --v4-signing-enabled true --out "$SIGNED" "$INPUT"
else
  "$SIGNER" sign --ks "$KEYSTORE" --ks-key-alias "$ALIAS" --ks-pass pass:android --key-pass pass:android --v4-signing-enabled true --out "$SIGNED" "$INPUT"
fi
"$SIGNER" verify "$SIGNED"
[ -s "$SIGNED.idsig" ] || { printf '%s\n' 'Assinatura v4 ausente.' >&2; exit 1; }
# The apksigner CLI does not load .idsig when verifying. The public apksig
# API checks the APK and explicitly supplied sidecar together.
[ -f "$CACHE/ecj.jar" ] || { printf '%s\n' 'Compilador Java indisponível.' >&2; exit 1; }
mkdir "$WORK/.verify"
java -jar "$CACHE/ecj.jar" -17 -classpath "$CACHE/sdk/android-15/lib/apksigner.jar" -d "$WORK/.verify" "$ROOT/tools/VerifyApkV4.java"
java -cp "$WORK/.verify:$CACHE/sdk/android-15/lib/apksigner.jar" VerifyApkV4 "$SIGNED" "$SIGNED.idsig"
printf '%s\n' 'APK e assinatura v4 verificados.'
rm -rf -- "$WORK/.verify"
if [ "$MODE" = release ]; then
  # An immutable, uniquely named directory publishes the verified pair with one
  # rename. Older releases remain available and concurrent builds never share
  # an output pathname. This is not a promise of power-loss durability.
  mkdir -p "$OUTDIR/releases"
  suffix=${WORK##*.privmsg-sign-}
  release_dir="$OUTDIR/releases/${BASE%.apk}-$suffix"
  mv -nT -- "$WORK" "$release_dir"
  [ ! -e "$WORK" ] || { printf '%s\n' 'Diretório de release já existe.' >&2; exit 1; }
  OUTPUT="$release_dir/$BASE"
else
  # Serialize writers to the stable debug pathname. Remove the old sidecar
  # first so an interrupted replacement cannot pair it with a different APK.
  command -v flock >/dev/null 2>&1 || { printf '%s\n' 'flock indisponível.' >&2; exit 1; }
  exec 9>"$OUTDIR/.$BASE.lock"
  flock -x 9
  rm -f -- "$OUTPUT.idsig"
  mv -f -- "$SIGNED" "$OUTPUT"
  mv -f -- "$SIGNED.idsig" "$OUTPUT.idsig"
fi
printf 'APK_PUBLICADO=%s\n' "$OUTPUT"
