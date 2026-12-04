#!/bin/sh
# Compile the pinned Nostr transport from source for Android ARM64.
set -eu
ROOT=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
NDK=${PRIVMSG_ANDROID_NDK:?Defina PRIVMSG_ANDROID_NDK para o Android NDK Linux}
CARGO=${PRIVMSG_CARGO:-cargo}
CACHE=${PRIVMSG_NOSTR_CACHE:-"${XDG_CACHE_HOME:-$HOME/.cache}/privmsg-nostr-android-build"}
TOOLS="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin"
CC="$TOOLS/aarch64-linux-android29-clang"
AR="$TOOLS/llvm-ar"
[ -x "$CC" ] && [ -x "$AR" ] || { printf '%s\n' 'Compilador Android ARM64 indisponível' >&2; exit 1; }
mkdir -p "$CACHE" "$ROOT/build/nostr-android"
CARGO_TARGET_DIR="$CACHE/target" CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$CC" \
 CC_aarch64_linux_android="$CC" AR_aarch64_linux_android="$AR" \
 "$CARGO" build --manifest-path "$ROOT/tools/nostr-transport/Cargo.toml" \
 --locked --release --target aarch64-linux-android
BIN="$CACHE/target/aarch64-linux-android/release/privmsg-nostr-transport"
[ -f "$BIN" ] || { printf '%s\n' 'Executável Nostr indisponível' >&2; exit 1; }
"$TOOLS/llvm-readelf" -h "$BIN" | grep -q 'AArch64' || { printf '%s\n' 'Arquitetura Nostr inválida' >&2; exit 1; }
cp "$BIN" "$ROOT/build/nostr-android/libnostr-transport.so"
chmod 0755 "$ROOT/build/nostr-android/libnostr-transport.so"
python3 "$ROOT/tools/nostr-license-inventory.py" --cargo "$CARGO" \
 --manifest "$ROOT/tools/nostr-transport/Cargo.toml" --binary "$BIN" \
 --output "$ROOT/build/nostr-android/licenses"
printf 'Nostr ARM64: %s\n' "$ROOT/build/nostr-android/libnostr-transport.so"
