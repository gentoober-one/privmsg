#!/bin/sh
# Real apksigner with two synthetic disposable keypairs; never touches app keys.
set -eu
cd "$(dirname "$0")/../.."
ROOT=$(pwd -P)
CACHE=${PRIVMSG_ANDROID_CACHE:-/tmp/privmsg-android-build}
TOOLS="$CACHE/sdk/android-15"
SDK="$CACHE/sdk/android-35/android.jar"
[ -x "$TOOLS/aapt" ] && [ -x "$TOOLS/apksigner" ] && [ -f "$SDK" ] || { echo 'Ferramentas Android não preparadas.' >&2; exit 1; }
TEST_DIR=$(mktemp -d /tmp/privmsg-signing-test-XXXXXXXX)
IN_TREE=$(mktemp -d "$ROOT/build/signing-test-XXXXXXXX")
trap 'rm -rf "$TEST_DIR" "$IN_TREE"' EXIT HUP INT TERM
cat > "$TEST_DIR/AndroidManifest.xml" <<'EOF'
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="one.gentoober.signingtest"><uses-sdk android:minSdkVersion="29"/><application android:label="Signing test"/></manifest>
EOF
"$TOOLS/aapt" package -f -M "$TEST_DIR/AndroidManifest.xml" -I "$SDK" -F "$TEST_DIR/input.apk"
"$TOOLS/zipalign" -f -p 4 "$TEST_DIR/input.apk" "$TEST_DIR/aligned.apk"
keytool -genkeypair -keystore "$TEST_DIR/debug.keystore" -storepass android -keypass android -alias privmsg-debug -keyalg RSA -keysize 2048 -validity 30 -dname 'CN=Synthetic Debug' -noprompt >/dev/null 2>&1
keytool -genkeypair -keystore "$TEST_DIR/release.keystore" -storepass synthetic-store -keypass synthetic-store -alias synthetic-release -keyalg RSA -keysize 2048 -validity 30 -dname 'CN=Synthetic Release' -noprompt >/dev/null 2>&1
PRIVMSG_ANDROID_KEYSTORE="$TEST_DIR/debug.keystore" "$ROOT/tools/sign-apk.sh" "$TEST_DIR/aligned.apk" "$TEST_DIR/debug.apk" >"$TEST_DIR/debug.log" 2>&1
test -s "$TEST_DIR/debug.apk.idsig"
"$TOOLS/apksigner" verify "$TEST_DIR/debug.apk"
export PRIVMSG_ANDROID_BUILD_MODE=release
export PRIVMSG_RELEASE_KEYSTORE="$TEST_DIR/release.keystore" PRIVMSG_RELEASE_KEY_ALIAS=synthetic-release
export PRIVMSG_RELEASE_STORE_PASS=synthetic-store PRIVMSG_RELEASE_KEY_PASS=synthetic-store
"$ROOT/tools/sign-apk.sh" --validate
printf '%s\n' 'versão anterior' > "$TEST_DIR/release.apk"
"$ROOT/tools/sign-apk.sh" "$TEST_DIR/aligned.apk" "$TEST_DIR/release.apk" >"$TEST_DIR/release.log" 2>&1
release_apk=$(sed -n 's/^APK_PUBLICADO=//p' "$TEST_DIR/release.log")
case "$release_apk" in "$TEST_DIR"/releases/*/release.apk) ;; *) echo 'Caminho de release inválido.' >&2; exit 1;; esac
[ "$(cat "$TEST_DIR/release.apk")" = 'versão anterior' ]
test -s "$release_apk.idsig"
"$TOOLS/apksigner" verify --verbose "$release_apk" >"$TEST_DIR/verify.log" 2>&1
# Verify the detached sidecar, which apksigner's CLI does not load for verify.
java -jar "$CACHE/ecj.jar" -17 -classpath "$TOOLS/lib/apksigner.jar" -d "$TEST_DIR" "$ROOT/tools/VerifyApkV4.java"
java -cp "$TEST_DIR:$TOOLS/lib/apksigner.jar" VerifyApkV4 "$release_apk" "$release_apk.idsig"
# Verify the sidecar is bound to this APK, not merely present.
if java -cp "$TEST_DIR:$TOOLS/lib/apksigner.jar" VerifyApkV4 "$TEST_DIR/debug.apk" "$release_apk.idsig" >/dev/null 2>&1; then echo 'Assinatura v4 incorretamente aceita para outro APK.' >&2; exit 1; fi
debug_fpr=$("$TOOLS/apksigner" verify --print-certs "$TEST_DIR/debug.apk" 2>/dev/null | sed -n 's/Signer #1 certificate SHA-256 digest: //p')
release_fpr=$("$TOOLS/apksigner" verify --print-certs "$release_apk" 2>/dev/null | sed -n 's/Signer #1 certificate SHA-256 digest: //p')
[ -n "$debug_fpr" ] && [ -n "$release_fpr" ] && [ "$debug_fpr" != "$release_fpr" ]
if grep -Fq 'synthetic-store' "$TEST_DIR/release.log"; then echo 'Senha sintética vazou no log.' >&2; exit 1; fi
original=$(sha256sum "$release_apk" | cut -d ' ' -f 1)
original_idsig=$(sha256sum "$release_apk.idsig" | cut -d ' ' -f 1)
if PRIVMSG_RELEASE_STORE_PASS=senha-incorreta "$ROOT/tools/sign-apk.sh" "$TEST_DIR/aligned.apk" "$TEST_DIR/release.apk" >"$TEST_DIR/failure.log" 2>&1; then echo 'Senha inválida aceita.' >&2; exit 1; fi
[ "$original" = "$(sha256sum "$release_apk" | cut -d ' ' -f 1)" ]
[ "$original_idsig" = "$(sha256sum "$release_apk.idsig" | cut -d ' ' -f 1)" ]
if grep -Fq 'senha-incorreta' "$TEST_DIR/failure.log"; then echo 'Senha sintética vazou no erro.' >&2; exit 1; fi
cp "$TEST_DIR/release.keystore" "$IN_TREE/release.keystore"
if PRIVMSG_RELEASE_KEYSTORE="$IN_TREE/release.keystore" "$ROOT/tools/sign-apk.sh" --validate >/dev/null 2>&1; then echo 'Keystore dentro da árvore aceito.' >&2; exit 1; fi
if PRIVMSG_RELEASE_KEYSTORE="$TEST_DIR/missing.keystore" "$ROOT/tools/sign-apk.sh" --validate >/dev/null 2>&1; then echo 'Keystore ausente aceito.' >&2; exit 1; fi
if PRIVMSG_RELEASE_KEY_PASS='' "$ROOT/tools/sign-apk.sh" --validate >/dev/null 2>&1; then echo 'Senha vazia aceita.' >&2; exit 1; fi
if PRIVMSG_ANDROID_KEYSTORE="$TEST_DIR/debug.keystore" "$ROOT/tools/sign-apk.sh" --validate >/dev/null 2>&1; then echo 'Modo release aceitou chave de depuração.' >&2; exit 1; fi
if PRIVMSG_ANDROID_BUILD_MODE=invalido "$ROOT/tools/sign-apk.sh" --validate >/dev/null 2>&1; then echo 'Modo inválido aceito.' >&2; exit 1; fi
# Concurrent release builds produce separate verified directories and preserve
# the previous immutable pair.
"$ROOT/tools/sign-apk.sh" "$TEST_DIR/aligned.apk" "$TEST_DIR/release.apk" >"$TEST_DIR/release-a.log" 2>&1 & first=$!
"$ROOT/tools/sign-apk.sh" "$TEST_DIR/aligned.apk" "$TEST_DIR/release.apk" >"$TEST_DIR/release-b.log" 2>&1 & second=$!
wait "$first"; wait "$second"
release_a=$(sed -n 's/^APK_PUBLICADO=//p' "$TEST_DIR/release-a.log")
release_b=$(sed -n 's/^APK_PUBLICADO=//p' "$TEST_DIR/release-b.log")
[ -n "$release_a" ] && [ -n "$release_b" ] && [ "$release_a" != "$release_b" ] && [ "$release_a" != "$release_apk" ] && [ "$release_b" != "$release_apk" ]
java -cp "$TEST_DIR:$TOOLS/lib/apksigner.jar" VerifyApkV4 "$release_a" "$release_a.idsig"
java -cp "$TEST_DIR:$TOOLS/lib/apksigner.jar" VerifyApkV4 "$release_b" "$release_b.idsig"
[ "$original" = "$(sha256sum "$release_apk" | cut -d ' ' -f 1)" ]
[ "$original_idsig" = "$(sha256sum "$release_apk.idsig" | cut -d ' ' -f 1)" ]
# Interrupt replacement immediately before publishing the new sidecar. The old
# one must already be absent; a stale sidecar must never accompany the new APK.
mkdir "$TEST_DIR/shim"
cat > "$TEST_DIR/shim/mv" <<'EOF'
#!/bin/sh
if [ "${FAIL_MV_IDSIG:-}" = 1 ]; then
  for argument in "$@"; do case "$argument" in *.idsig) exit 1;; esac; done
fi
exec /usr/bin/mv "$@"
EOF
chmod +x "$TEST_DIR/shim/mv"
if PATH="$TEST_DIR/shim:$PATH" FAIL_MV_IDSIG=1 PRIVMSG_ANDROID_BUILD_MODE=debug PRIVMSG_ANDROID_KEYSTORE="$TEST_DIR/debug.keystore" "$ROOT/tools/sign-apk.sh" "$TEST_DIR/aligned.apk" "$TEST_DIR/debug.apk" >"$TEST_DIR/interrupted.log" 2>&1; then
  echo 'Falha simulada na publicação não foi detectada.' >&2; exit 1
fi
[ -s "$TEST_DIR/debug.apk" ] && [ ! -e "$TEST_DIR/debug.apk.idsig" ]
# Different simultaneous debug writers to the stable name must still leave a
# matching pair. The persistent lock file cannot be removed between writers.
keytool -genkeypair -keystore "$TEST_DIR/debug2.keystore" -storepass android -keypass android -alias privmsg-debug -keyalg RSA -keysize 2048 -validity 30 -dname 'CN=Synthetic Debug 2' -noprompt >/dev/null 2>&1
PRIVMSG_ANDROID_BUILD_MODE=debug PRIVMSG_ANDROID_KEYSTORE="$TEST_DIR/debug.keystore" "$ROOT/tools/sign-apk.sh" "$TEST_DIR/aligned.apk" "$TEST_DIR/debug.apk" >"$TEST_DIR/debug-a.log" 2>&1 & first=$!
PRIVMSG_ANDROID_BUILD_MODE=debug PRIVMSG_ANDROID_KEYSTORE="$TEST_DIR/debug2.keystore" "$ROOT/tools/sign-apk.sh" "$TEST_DIR/aligned.apk" "$TEST_DIR/debug.apk" >"$TEST_DIR/debug-b.log" 2>&1 & second=$!
wait "$first"; wait "$second"
java -cp "$TEST_DIR:$TOOLS/lib/apksigner.jar" VerifyApkV4 "$TEST_DIR/debug.apk" "$TEST_DIR/debug.apk.idsig"
echo 'PASS: assinaturas debug/release, pares v4, publicação concorrente e falha sem sidecar antigo'
