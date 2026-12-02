#!/bin/sh
# EXPERIMENTAL: prebuilt Termux GnuPG 2.5.24 for ARM64; no proof of Android runtime compatibility.
# Downloads are hash checked. GnuPG and libraries remain subject to their upstream licenses.
set -eu
[ "$#" -eq 1 ] || { echo "Uso: $0 DIRETORIO_SAIDA" >&2; exit 1; }
out=$1
mkdir -p "$out"
base=https://packages.termux.dev/apt/termux-main
cache=${PRIVMSG_GPG_X86_CACHE:-/tmp/privmsg-gpg-x86-build}
mkdir -p "$cache/download" "$cache/root"
fetch() {
  name=$1 sha=$2
  file="$cache/download/$(basename "$name")"
  if ! printf '%s  %s\n' "$sha" "$file" | sha256sum -c - >/dev/null 2>&1; then
    curl -fsSL "$base/$name" -o "$file.part"
    printf '%s  %s\n' "$sha" "$file.part" | sha256sum -c - >/dev/null
    mv "$file.part" "$file"
  fi
  dpkg-deb -x "$file" "$cache/root"
}
fetch pool/main/g/gnupg/gnupg_2.5.24_x86_64.deb 6b60354d5840dbd63c08c8b97423d4c9f4bd4c5bc0a90b5e4e5b0f8fa0d61681
fetch pool/main/liba/libassuan/libassuan_3.0.2-1_x86_64.deb 80efeac96544024e2f09afe8e80558928b597d1ebebf3379e9b51b499d036eb2
fetch pool/main/libb/libbz2/libbz2_1.0.8-8_x86_64.deb f6f81d38a40c1626202da1e87727e5a3e6de296b1c0eb252af8948646b164ca0
fetch pool/main/libg/libgcrypt/libgcrypt_1.12.4_x86_64.deb 764cd23ee3507ecdc7ffe6bd9b4c9d97b15d6acd1adcef0814361b7565ab2721
fetch pool/main/libg/libgpg-error/libgpg-error_1.61_x86_64.deb b645274b1ae452b4a9fe85bf0c14c0e4ab7a8370bb4f5141112314a61be660ff
fetch pool/main/libn/libnpth/libnpth_1.8_x86_64.deb 6bd7f871946563a11ddbbf679f486256df38fb87366cc5af0b74e73ae9d89c0c
fetch pool/main/libs/libsqlite/libsqlite_3.54.1-2_x86_64.deb a1fe361739b43c0c58ab559650c37b106f7bb7a7c8e1256e8b77bf0249145e5c
fetch pool/main/r/readline/readline_8.3.6_x86_64.deb e9684798d13ede05f785315f68d3ff739563db2abef0e73db4dc9b8e17ded368
fetch pool/main/liba/libandroid-support/libandroid-support_29-1_x86_64.deb 665900760c05959ec076082a0941f05bd452f301e5a70bdfa7383fd3404d44d5
fetch pool/main/n/ncurses/ncurses_6.6.20260307+really6.5.20250830_x86_64.deb 3f30f53c6a41c8450d146d4d42611a44be6ba0a8de1e8bb4dc903109a5fc3ff1
fetch pool/main/z/zlib/zlib_1.4_x86_64.deb 55ab8f16e492d6ed03c2e2bf701af52cf54a313442dd7adedd3d6f3e3eba2e4f
fetch pool/main/t/termux-licenses/termux-licenses_2.2_all.deb a3265cd1cf7d04754f2fb683eaf5b21918263792fd714457127900c1d6d9bcd9
src="$cache/root/data/data/com.termux/files/usr"
cp "$src/bin/gpg" "$out/libgpg.so"
cp "$src/bin/gpg-agent" "$out/libgpg-agent.so"
cp "$src/bin/gpgconf" "$out/libgpgconf.so"
for item in 'libassuan.so' 'libgcrypt.so' 'libgpg-error.so' 'libnpth.so' 'libsqlite3.so' 'libandroid-support.so'; do cp -L "$src/lib/$item" "$out/$item"; done
cp -L "$src/lib/libz.so.1" "$out/libz.so"
cp -L "$src/lib/libbz2.so.1.0" "$out/libbz2.so"
cp -L "$src/lib/libreadline.so.8" "$out/libreadline.so"
cp -L "$src/lib/libncursesw.so.6" "$out/libncursesw.so"
for file in "$out"/*.so; do
  patchelf --set-rpath '$ORIGIN' "$file"
  patchelf --replace-needed libz.so.1 libz.so "$file"
  patchelf --replace-needed libbz2.so.1.0 libbz2.so "$file"
  patchelf --replace-needed libreadline.so.8 libreadline.so "$file"
  patchelf --replace-needed libncursesw.so.6 libncursesw.so "$file"
done
printf '%s\n' 'Binários x86_64 de diagnóstico preparados.'
