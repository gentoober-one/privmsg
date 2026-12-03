#!/bin/sh
set -eu
cd "$(dirname "$0")/../../.."
ROOT=$(pwd)
CACHE=${PRIVMSG_ANDROID_CACHE:-/tmp/privmsg-android-build}
SDK="$CACHE/sdk/android-35/android.jar"
TOOLS="$CACHE/sdk/android-15"
./prepare-gpg.sh
WORK=$(mktemp -d /tmp/privmsg-gpg-restart-build-XXXXXXXX)
mkdir -p "$WORK/classes" "$WORK/dex" "$WORK/lib/arm64-v8a" dist
cp app/src/main/jniLibs/arm64-v8a/*.so "$WORK/lib/arm64-v8a/"
java -jar "$CACHE/ecj.jar" -1.8 -encoding UTF-8 -classpath "$SDK" -d "$WORK/classes" app/src/main/java/one/gentoober/privmsg/GpgEngine.java app/src/main/java/one/gentoober/privmsg/DirectorySync.java app/src/main/java/one/gentoober/privmsg/SocketFailureClassifier.java app/src/main/java/one/gentoober/privmsg/OpenPgp.java tests/device/gpg_restart/GpgRestartProbe.java
(cd "$WORK/classes" && zip -qr "$WORK/classes.jar" .)
java -cp "$CACHE/r8.jar" com.android.tools.r8.D8 --min-api 29 --lib "$SDK" --output "$WORK/dex" "$WORK/classes.jar"
"$TOOLS/aapt" package -f -M tests/device/gpg_restart/AndroidManifest.xml -I "$SDK" -F "$WORK/unsigned.apk"
(cd "$WORK/dex" && zip -q -u "$WORK/unsigned.apk" classes.dex)
(cd "$WORK" && zip -q -r "$WORK/unsigned.apk" lib)
"$TOOLS/zipalign" -f -p 4 "$WORK/unsigned.apk" "$WORK/aligned.apk"
"$TOOLS/apksigner" sign --ks "$ROOT/build/debug.keystore" --ks-key-alias privmsg-debug --ks-pass pass:android --key-pass pass:android --out "$ROOT/dist/gpg-restart-probe.apk" "$WORK/aligned.apk"
"$TOOLS/apksigner" verify "$ROOT/dist/gpg-restart-probe.apk"
printf '%s\n' "APK: $ROOT/dist/gpg-restart-probe.apk"
