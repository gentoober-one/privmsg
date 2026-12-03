#!/bin/sh
# Requer Tor local; usa serviços sintéticos e rede desativada.
set -eu
cd "$(dirname "$0")/../.."
CACHE=${PRIVMSG_ANDROID_CACHE:-/tmp/privmsg-android-build}
WORK=$(mktemp -d "${TMPDIR:-/tmp}/privmsg-tor-dynamic.XXXXXXXX")
trap 'rm -rf "$WORK"' EXIT HUP INT TERM
mkdir -p "$WORK/classes" "$WORK/relations"
unzip -p "$CACHE/tor.aar" classes.jar > "$WORK/tor.jar"
java -jar "$CACHE/ecj.jar" -1.8 -encoding UTF-8 -classpath "$WORK/tor.jar" -d "$WORK/classes" \
 tests/tor_shutdown/src/android/content/*.java tests/tor_shutdown/src/android/os/*.java tests/tor_shutdown/src/android/system/*.java \
 tests/tor_shutdown/src/org/torproject/jni/TorService.java \
 app/src/main/java/one/gentoober/privmsg/OnionAddress.java app/src/main/java/one/gentoober/privmsg/TorBackend.java tests/tor_shutdown/src/one/gentoober/privmsg/TorDynamicTest.java
python3 - "$WORK" <<'PY'
import os, subprocess, sys, time
work=sys.argv[1]
config=os.path.join(work,'torrc')
with open(config,'w') as f:
    f.write('DataDirectory '+work+'/data\nControlPort auto\nControlPortWriteToFile '+work+'/control\nCookieAuthentication 0\nSocksPort 0\nDisableNetwork 1\n')
p=subprocess.Popen(['tor','-f',config],stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
try:
    for i in range(100):
        if os.path.exists(work+'/control'): break
        if p.poll() is not None: raise RuntimeError('Tor encerrou')
        time.sleep(.1)
    with open(work+'/control') as f: port=f.read().strip().split(':')[-1]
    subprocess.run(['java','-cp',work+'/classes:'+work+'/tor.jar','one.gentoober.privmsg.TorDynamicTest',work+'/relations',port],check=True,timeout=30)
finally:
    p.terminate(); p.wait(timeout=10)
PY
