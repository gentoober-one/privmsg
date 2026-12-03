#!/usr/bin/env python3
"""Test a synthetic invite in a separate Android package. Never paste real data."""
import argparse
import hashlib
import random
import re
import secrets
import subprocess
import time
import xml.etree.ElementTree as ET

PACKAGE = "one.gentoober.inputprobe"
ACTIVITY = PACKAGE + "/.InputProbeActivity"
TAG = "PrivmsgInputProbe"

parser = argparse.ArgumentParser()
parser.add_argument("--serial", required=True)
parser.add_argument("--adb", default="./tools/adb-windows")
parser.add_argument("--apk", default="/tmp/privmsg-input-device-probe/dist/inputprobe.apk")
args = parser.parse_args()

def adb(*command, timeout=180, check=True):
    return subprocess.run([args.adb, "-s", args.serial, *command], check=check,
                          stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                          text=True, timeout=timeout)

# Identical alphabet and length to the earlier synthetic invitation. It is
# deliberately not a valid invite and contains no private data.
rng = random.Random(124816)
alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
invite = "privmsg1:" + "".join(rng.choice(alphabet) for _ in range(1573 - 9))
expected = hashlib.sha256(invite.encode()).hexdigest()
adb("install", "-r", args.apk, timeout=120)
failed = False
try:
    for mode in ("single", "chunks"):
        test_id = secrets.token_hex(8)
        adb("shell", "am", "force-stop", PACKAGE)
        adb("shell", "am", "start", "-W", "-n", ACTIVITY, "--es", "test_id", test_id)
        time.sleep(1)
        segments = [invite] if mode == "single" else [invite[i:i+100] for i in range(0, len(invite), 100)]
        for segment in segments:
            adb("shell", "input", "text", segment)
        time.sleep(2)
        output = adb("logcat", "-d", "-s", TAG + ":I", "*:S").stdout
        matches = re.findall(r"RESULT test=" + test_id + r" length=(\d+) sha256=([a-f0-9]{64})", output)
        if not matches:
            raise RuntimeError("O resultado da sonda não apareceu no logcat")
        length, digest = matches[-1]
        valid = int(length) == len(invite) and digest == expected
        print(f"{mode}: conteúdo no campo: {length}/{len(invite)} bytes; SHA-256 {'correto' if valid else 'diferente'}", flush=True)
        failed |= not valid
        dump = adb("exec-out", "uiautomator", "dump", "/dev/tty", timeout=45).stdout
        match = re.search(r"<\?xml.*?</hierarchy>", dump, flags=re.DOTALL)
        if not match:
            print(f"{mode}: árvore de acessibilidade indisponível", flush=True)
        else:
            nodes = [x for x in ET.fromstring(match.group(0)).iter("node") if x.get("class") == "android.widget.EditText"]
            if len(nodes) != 1:
                raise RuntimeError("Campo de teste não encontrado na acessibilidade")
            observed = nodes[0].get("text", "")
            same = hashlib.sha256(observed.encode()).hexdigest() == expected
            print(f"{mode}: texto da acessibilidade: {len(observed)}/{len(invite)} caracteres; SHA-256 {'correto' if same else 'diferente'}", flush=True)
finally:
    adb("shell", "am", "force-stop", PACKAGE, check=False)
if failed:
    raise SystemExit(1)
