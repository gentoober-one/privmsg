#!/bin/sh
# EXPERIMENTAL: prebuilt Termux GnuPG 2.5.24 for ARM64; no proof of Android runtime compatibility.
# Downloads are hash checked. GnuPG and libraries remain subject to their upstream licenses.
set -eu
cd "$(dirname "$0")"
base=https://packages.termux.dev/apt/termux-main
cache=${PRIVMSG_GPG_CACHE:-/tmp/privmsg-gpg-arm-build}
mkdir -p "$cache/download" "$cache/root" app/src/main/jniLibs/arm64-v8a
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
fetch pool/main/g/gnupg/gnupg_2.5.24_aarch64.deb a8a6701d586bc880d42a3d038e9e55f3c5323b171eb16c35f701254db143dd5c
fetch pool/main/liba/libassuan/libassuan_3.0.2-1_aarch64.deb 4886a69d2a30a26429ab4c2f7262a5c8fb30449dcda80358e9213c6715398fc3
fetch pool/main/libb/libbz2/libbz2_1.0.8-8_aarch64.deb 4335d7f060650b0aabef545d1334c2f9f280223d5962e13c24a00ec934b794ba
fetch pool/main/libg/libgcrypt/libgcrypt_1.12.4_aarch64.deb 806d8ae1e2b6d41037b94e95736f9709672cac052b133241fa9a18f70e7c432e
fetch pool/main/libg/libgpg-error/libgpg-error_1.61_aarch64.deb 452afa22fe36e4d79679e91eae6e22855dd1f855e2a7e1840736279b26611d8f
fetch pool/main/libn/libnpth/libnpth_1.8_aarch64.deb 00afe9e4e723cf80e998266c3dcd659c0771aef59617f7a85810e5b521a7cfe2
fetch pool/main/libs/libsqlite/libsqlite_3.54.1-2_aarch64.deb 3f6368dbaa1faf4d6edf2844f6312d5eea25ebf1aea5912bd5cf622f7cb0083c
fetch pool/main/r/readline/readline_8.3.6_aarch64.deb 616cc73009bc0223f61caed8dd09455714455aa5ea5e180126e2f69c4c775136
fetch pool/main/liba/libandroid-support/libandroid-support_29-1_aarch64.deb f2f145d6135ad4843ac9670153be3e3944dc1e6f1736d46d2306c28f2b86f517
fetch pool/main/n/ncurses/ncurses_6.6.20260307+really6.5.20250830_aarch64.deb f44bbfdc3d42ec0217bffa978309390e59cea5a48a9a83226d4a496c42ad0b99
fetch pool/main/z/zlib/zlib_1.4_aarch64.deb e3027565ae50bcd8ba5113c988b589754ae192c9cc3e6afbe3e4ed7c06b2598e
fetch pool/main/t/termux-licenses/termux-licenses_2.2_all.deb a3265cd1cf7d04754f2fb683eaf5b21918263792fd714457127900c1d6d9bcd9
src="$cache/root/data/data/com.termux/files/usr"
out=app/src/main/jniLibs/arm64-v8a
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
mkdir -p app/src/main/assets/licenses/gpg
for file in GPL-3.0.txt GPL-2.0.txt LGPL-2.0.txt LGPL-2.1.txt 'Public Domain.txt'; do cp "$src/share/LICENSES/$file" app/src/main/assets/licenses/gpg/; done
for name in libbz2 ncurses zlib; do cp "$src/share/doc/$name/copyright" "app/src/main/assets/licenses/gpg/$name.txt"; done
cp "$src/share/doc/libgcrypt/LICENSES" app/src/main/assets/licenses/gpg/libgcrypt-additional.txt
cp "$src/share/doc/libandroid-support/LICENSE.txt" app/src/main/assets/licenses/gpg/libandroid-support.txt
cp "$src/share/doc/libandroid-support/LICENSE.txt.1" app/src/main/assets/licenses/gpg/wcwidth.txt
cp GPG-ANDROID-EXPERIMENTAL.md app/src/main/assets/licenses/gpg/FONTES.md
printf '%s\n' 'Arquivos ARM64 preparados; compatibilidade em Android ainda precisa ser testada.'
