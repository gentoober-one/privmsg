#!/bin/sh
# Build the pinned official Arti CLI for the PRIVMSG Android transport.
set -eu
ROOT=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
CACHE=${PRIVMSG_ARTI_CACHE:-"${XDG_CACHE_HOME:-$HOME/.cache}/privmsg-arti-android-build"}
NDK=${PRIVMSG_ANDROID_NDK:?Defina PRIVMSG_ANDROID_NDK para um Android NDK Linux}
CARGO=${PRIVMSG_CARGO:-cargo}
TOOLS="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin"
CC="$TOOLS/aarch64-linux-android29-clang"
AR="$TOOLS/llvm-ar"
[ -x "$CC" ] && [ -x "$AR" ] || { printf '%s\n' 'Compilador Android ARM64 indisponível no NDK indicado' >&2; exit 1; }
mkdir -p "$CACHE" "$ROOT/build/arti-android"
ARCHIVE="$CACHE/arti-2.9.0.crate"
EXPECTED=b82ab0706dc491be86057cea8831ac6ad373654cee6647399a4fa0c58d96fd5a
if ! printf '%s  %s\n' "$EXPECTED" "$ARCHIVE" | sha256sum -c - >/dev/null 2>&1; then
    curl -fL https://static.crates.io/crates/arti/arti-2.9.0.crate -o "$ARCHIVE.part"
    printf '%s  %s\n' "$EXPECTED" "$ARCHIVE.part" | sha256sum -c - >/dev/null
    mv "$ARCHIVE.part" "$ARCHIVE"
fi
SRC="$CACHE/source"
if [ ! -f "$SRC/arti-2.9.0/Cargo.lock" ]; then
    mkdir -p "$SRC"
    tar -xzf "$ARCHIVE" -C "$SRC"
fi
# Arti's Cargo.lock pins dependency versions/checksums. Use a private build
# directory; callers can set CARGO_HOME/RUSTUP_HOME for isolated toolchains.
CARGO_TARGET_DIR="$CACHE/target" \
CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$CC" \
CC_aarch64_linux_android="$CC" AR_aarch64_linux_android="$AR" \
"$CARGO" build --manifest-path "$SRC/arti-2.9.0/Cargo.toml" --locked --release \
    --target aarch64-linux-android --no-default-features \
    --features tokio,rustls-ring,static-sqlite,onion-service-client,onion-service-service,onion-service-cli-extra,vanguards,harden,restricted-discovery
BIN="$CACHE/target/aarch64-linux-android/release/arti"
[ -f "$BIN" ] || { printf '%s\n' 'Executável Arti não foi produzido' >&2; exit 1; }
"$TOOLS/llvm-readelf" -h "$BIN" | grep -q 'AArch64' || { printf '%s\n' 'Arquitetura Arti inválida' >&2; exit 1; }
cp "$BIN" "$ROOT/build/arti-android/libarti.so"
chmod 0755 "$ROOT/build/arti-android/libarti.so"
printf 'Arti ARM64: %s\n' "$ROOT/build/arti-android/libarti.so"
