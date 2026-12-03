#!/bin/sh
set -eu
ROOT=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
NDK=${PRIVMSG_ANDROID_NDK:?Defina PRIVMSG_ANDROID_NDK para um Android NDK Linux}
TOOLS="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin"
CC="$TOOLS/aarch64-linux-android29-clang"
[ -x "$CC" ] || { printf '%s\n' 'Compilador Android ARM64 indisponível' >&2; exit 1; }
mkdir -p "$ROOT/build/arti-android"
"$CC" -std=c11 -Wall -Wextra -Werror -O2 -fPIE -pie -Wl,-z,relro,-z,now \
  "$ROOT/native/arti-supervisor.c" -o "$ROOT/build/arti-android/libarti-supervisor.so"
"$TOOLS/llvm-readelf" -h "$ROOT/build/arti-android/libarti-supervisor.so" | grep -q AArch64
printf 'Supervisor ARM64: %s\n' "$ROOT/build/arti-android/libarti-supervisor.so"
