#!/bin/sh
# Static ELF checks only; these do not prove execution on Android.
set -eu
cd "$(dirname "$0")/.."
BASE=app/src/main/jniLibs/arm64-v8a
[ -f "$BASE/libgpg.so" ] || ./prepare-gpg.sh
for lib in "$BASE"/*.so; do
  readelf -h "$lib" | grep -q 'Machine:.*AArch64' || { echo "ELF não é ARM64: $lib" >&2; exit 1; }
  [ "$(patchelf --print-rpath "$lib")" = '$ORIGIN' ] || { echo "RUNPATH incorreto: $lib" >&2; exit 1; }
  for dep in $(patchelf --print-needed "$lib"); do
    case "$dep" in libc.so|libm.so|libdl.so) continue;; esac
    [ -f "$BASE/$dep" ] || { echo "Dependência ausente: $dep ($lib)" >&2; exit 1; }
  done
done
for executable in libgpg.so libgpg-agent.so libgpgconf.so; do
  readelf -l "$BASE/$executable" | grep -q 'Requesting program interpreter: /system/bin/linker64' || {
    echo "Interpretador Android ausente: $executable" >&2; exit 1;
  }
done
echo 'OK: ELF ARM64, interpretador Android, RUNPATH e dependências presentes (verificação estática).'
