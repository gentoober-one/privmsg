#!/bin/sh
# ZXing Core is pinned and verified before it is used by builds or tests.
set -eu
CACHE=${PRIVMSG_ANDROID_CACHE:-/tmp/privmsg-android-build}
mkdir -p "$CACHE"
JAR="$CACHE/zxing-core-3.5.3.jar"
SUM=8d8064c1636fdaef7189dd9055c7d59950a8940a12f2293956446ec3c109fd82
if ! printf '%s  %s\n' "$SUM" "$JAR" | sha256sum -c - >/dev/null 2>&1; then
  TMP=$(mktemp "$CACHE/zxing-XXXXXXXX.jar")
  trap 'rm -f "$TMP"' EXIT HUP INT TERM
  curl -fLsS https://repo.maven.apache.org/maven2/com/google/zxing/core/3.5.3/core-3.5.3.jar -o "$TMP"
  printf '%s  %s\n' "$SUM" "$TMP" | sha256sum -c - >/dev/null
  mv -f "$TMP" "$JAR"
fi
printf '%s\n' "$JAR"
