#!/bin/sh
# Compile the instrumentation against the exact local lab build, with its debug key.
set -eu
cd "$(dirname "$0")/../.."
sdk=${ANDROID_HOME:?}
tools="$sdk/build-tools/37.0.0"
android="$sdk/platforms/android-37.0/android.jar"
classes=build/intermediates/javac/debug/compileDebugJavaWithJavac/classes
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
mkdir "$tmp/classes" "$tmp/dex"
javac -source 8 -target 8 -cp "$android:$classes" -d "$tmp/classes" tests/mailbox_device/MailboxProbe.java
jar cf "$tmp/probe.jar" -C "$tmp/classes" .
"$tools/d8" --min-api 29 --lib "$android" --classpath "$classes" --output "$tmp/dex" "$tmp/probe.jar"
"$tools/aapt" package -f -M tests/mailbox_device/AndroidManifest.xml -I "$android" -F "$tmp/base.apk"
(cd "$tmp/dex" && zip -q "$tmp/base.apk" classes.dex)
"$tools/zipalign" -f 4 "$tmp/base.apk" "$tmp/aligned.apk"
"$tools/apksigner" sign --ks "${PRIVMSG_ANDROID_KEYSTORE:-build/debug.keystore}" --ks-key-alias privmsg-debug --ks-pass pass:android --key-pass pass:android --out dist/mailbox-lab-probe.apk "$tmp/aligned.apk"
