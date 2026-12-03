#!/usr/bin/env python3
"""Run disposable Arti synthetic probe on a specified Android device."""
import argparse
import re
import os
import secrets
import select
import subprocess
import sys
import time
from pathlib import Path

PACKAGE = 'one.gentoober.artiprobe'
COMPONENT = PACKAGE + '/one.gentoober.artiprobe.ProbeActivity'
APK = Path(os.environ.get('PRIVMSG_ARTI_PROBE_WORK', str(Path.home() / '.cache/privmsg-arti-android/probe'))) / 'dist/artiprobe.apk'


def adb(adb_path, serial, *args, check=True, timeout=180):
    result = subprocess.run([adb_path, '-s', serial, *args], capture_output=True, text=True, timeout=timeout)
    if check and result.returncode:
        raise RuntimeError('comando ADB falhou')
    return result.stdout


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--adb', required=True)
    parser.add_argument('--serial', required=True)
    parser.add_argument('--apk', type=Path, default=APK)
    parser.add_argument('--execute', action='store_true')
    parser.add_argument('--parent-death', action='store_true', help='mata apenas a sonda e verifica o processo filho')
    opts = parser.parse_args()
    if not opts.execute:
        parser.error('use --execute para executar a sonda isolada')
    details = adb(opts.adb, opts.serial, 'shell', 'dumpsys', 'package', PACKAGE, check=False)
    if re.search(r'(?m)^\s*Package \[' + re.escape(PACKAGE) + r'\]', details):
        raise RuntimeError('pacote de sonda preexistente foi preservado')
    if 'Unable to find package' not in details and 'not found' not in details.lower():
        raise RuntimeError('não foi possível confirmar ausência global do pacote')
    user = adb(opts.adb, opts.serial, 'shell', 'pm', 'list', 'packages', '--user', '0', PACKAGE)
    if any(line.strip() == 'package:' + PACKAGE for line in user.splitlines()):
        raise RuntimeError('pacote de sonda preexistente foi preservado')
    installed = False
    logs = None
    token = secrets.token_hex(8)
    try:
        adb(opts.adb, opts.serial, 'install', '--no-incremental', str(opts.apk), timeout=240)
        installed = True
        logs = subprocess.Popen([opts.adb, '-s', opts.serial, 'logcat', '-v', 'brief', '-s', 'PrivmsgArtiProbe:I', '*:S'],
                                stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, bufsize=0)
        start = ['shell', 'am', 'start', '-n', COMPONENT, '--es', 'run_id', token]
        if opts.parent_death:
            start += ['--ez', 'kill_self', 'true']
        adb(opts.adb, opts.serial, *start)
        deadline = time.monotonic() + 720
        buffered = b''
        while time.monotonic() < deadline:
            ready, _, _ = select.select([logs.stdout], [], [], 2)
            if not ready:
                continue
            chunk = os.read(logs.stdout.fileno(), 8192)
            if not chunk:
                raise RuntimeError('log da sonda interrompido')
            buffered += chunk
            while b'\n' in buffered:
                raw, buffered = buffered.split(b'\n', 1)
                line = raw.decode('utf-8', 'replace')
                marker = token + ' '
                if marker not in line:
                    continue
                event = line.split(marker, 1)[1].strip()
                print(event, flush=True)
                if event == 'PASS':
                    return
                if event.startswith('FAIL_'):
                    raise RuntimeError('sonda reportou falha')
                if event.startswith('SELF_KILL_READY_') and opts.parent_death:
                    pid = event.removeprefix('SELF_KILL_READY_')
                    if not re.fullmatch(r'[0-9]{1,8}', pid):
                        raise RuntimeError('PID da sonda inválido')
                    before = adb(opts.adb, opts.serial, 'shell', 'ps', '-A', '-o', 'PID,NAME')
                    if not any(re.match(r'^\s*'+pid+r'\s+.*libarti\.so\s*$', line) for line in before.splitlines()):
                        print('PID_STATUS_BEFORE', repr([line for line in before.splitlines() if re.match(r'^\s*'+pid+r'\s+', line)]), flush=True)
                        raise RuntimeError('processo Arti não encontrado antes da morte do pai')
                    print('PARENT_DEATH_CHILD_ALIVE_BEFORE', flush=True)
                    time.sleep(13)
                    until = time.monotonic() + 40
                    while time.monotonic() < until:
                        proc = adb(opts.adb, opts.serial, 'shell', 'ps', '-A', '-o', 'PID,NAME')
                        if not any(re.match(r'^\s*'+pid+r'\s+.*libarti\.so\s*$', line) for line in proc.splitlines()):
                            print('PARENT_DEATH_CHILD_GONE', flush=True)
                            return
                        time.sleep(2)
                    raise RuntimeError('processo Arti permaneceu após morte do pai')
        raise RuntimeError('prazo de execução excedido')
    finally:
        if logs is not None:
            logs.terminate()
            try: logs.wait(timeout=10)
            except subprocess.TimeoutExpired: logs.kill(); logs.wait()
        if installed:
            adb(opts.adb, opts.serial, 'shell', 'am', 'force-stop', PACKAGE, check=False)
            adb(opts.adb, opts.serial, 'uninstall', PACKAGE, check=False)


if __name__ == '__main__':
    try:
        main()
    except (RuntimeError, OSError, subprocess.TimeoutExpired) as exc:
        print('FALHA:', str(exc), file=sys.stderr)
        sys.exit(1)
