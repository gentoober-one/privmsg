#!/bin/sh
# Build the pinned X25519 keypair helper for Android ARM64. It writes raw keys
# only to its parent's pipe and accepts no secret command-line arguments.
set -eu
ROOT=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
NDK=${PRIVMSG_ANDROID_NDK:?Defina PRIVMSG_ANDROID_NDK para um Android NDK Linux}
CARGO=${PRIVMSG_CARGO:-cargo}
TOOLS="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin"
CC="$TOOLS/aarch64-linux-android29-clang"
AR="$TOOLS/llvm-ar"
[ -x "$CC" ] && [ -x "$AR" ] || { printf '%s\n' 'Compilador Android ARM64 indisponível' >&2; exit 1; }
CACHE=${PRIVMSG_ONION_AUTH_CACHE:-"${XDG_CACHE_HOME:-$HOME/.cache}/privmsg-onion-auth-android"}
mkdir -p "$CACHE" "$ROOT/build/arti-android"
CARGO_TARGET_DIR="$CACHE/target" CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$CC" \
CC_aarch64_linux_android="$CC" AR_aarch64_linux_android="$AR" \
"$CARGO" build --locked --release --target aarch64-linux-android --manifest-path "$ROOT/tools/onion-auth/Cargo.toml"
BIN="$CACHE/target/aarch64-linux-android/release/privmsg-onion-auth"
[ -f "$BIN" ] || { printf '%s\n' 'Helper X25519 indisponível' >&2; exit 1; }
"$TOOLS/llvm-readelf" -h "$BIN" | grep -q 'AArch64' || { printf '%s\n' 'Arquitetura inválida' >&2; exit 1; }
cp "$BIN" "$ROOT/build/arti-android/libonion-auth.so"
chmod 0755 "$ROOT/build/arti-android/libonion-auth.so"
printf 'Helper X25519 ARM64: %s\n' "$ROOT/build/arti-android/libonion-auth.so"
