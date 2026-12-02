#!/usr/bin/env python3
"""Isolated Android instrumentation vs Linux Tor peer; synthetic data only.

This script intentionally targets its own test APK, never one.gentoober.privmsg.
Invitations, fingerprints, transport tokens, and messages stay in process memory.
It installs the test APK only after confirming that its package was absent, then
uninstalls only that package in finally. It never clears/stops the production app.
"""
import argparse
import base64
import json
import re
import secrets
import select
import subprocess
import sys
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
PACKAGE = 'one.gentoober.probe'
COMPONENT = PACKAGE + '/one.gentoober.privmsg.InstrumentProbe'
PHONE_TEXT = 'TesteSinteticoTelefone'
LINUX_TEXT = 'TesteSinteticoLinux'

POWERSHELL = r'''
$ErrorActionPreference = 'Stop'
$p = [int]$probePort
$body = [Convert]::FromBase64String($probePayload)
$c = [System.Net.Sockets.TcpClient]::new()
try {
  $c.ReceiveTimeout=270000; $c.SendTimeout=270000
  $c.Connect('127.0.0.1', $p)
  $s=$c.GetStream(); $header=[BitConverter]::GetBytes([int]$body.Length)
  if ([BitConverter]::IsLittleEndian) {[Array]::Reverse($header)}
  $s.Write($header,0,4); $s.Write($body,0,$body.Length); $s.Flush()
  $head = New-Object byte[] 4; $pos=0
  while($pos -lt 4) {$n=$s.Read($head,$pos,4-$pos); if($n -le 0){throw 'socket'}; $pos += $n}
  if ([BitConverter]::IsLittleEndian) {[Array]::Reverse($head)}
  $length=[BitConverter]::ToInt32($head,0)
  if ($length -lt 1 -or $length -gt 262144) {throw 'frame'}
  $reply=New-Object byte[] $length; $pos=0
  while($pos -lt $length) {$n=$s.Read($reply,$pos,$length-$pos); if($n -le 0){throw 'socket'}; $pos += $n}
  [Console]::Out.WriteLine([Convert]::ToBase64String($reply))
} finally {$c.Close()}
'''

class Failure(Exception):
    pass

class Runner:
    def __init__(self, adb, serial):
        self.adb = adb
        self.serial = serial
        self.installed = False
        self.forward = None
        self.instrument = None
        self.peer = None
        self.token = None
        self.phase = 'preparação'

    def command(self, *args, timeout=90, check=True):
        try:
            process = subprocess.run([self.adb, '-s', self.serial, *args], stdout=subprocess.PIPE,
                                     stderr=subprocess.PIPE, timeout=timeout)
        except (OSError, subprocess.TimeoutExpired) as e:
            raise Failure('ADB indisponível ou tempo excedido') from e
        if check and process.returncode:
            raise Failure('comando ADB recusado')
        return process.stdout.decode('utf-8', 'replace')

    def install(self):
        # A package might exist in another Android user even when absent in user 0.
        # `dumpsys package NAME` is global and only its presence marker is used.
        details = self.command('shell', 'dumpsys', 'package', PACKAGE, check=False)
        if re.search(r'(?m)^\s*Package \[' + re.escape(PACKAGE) + r'\]', details):
            raise Failure('pacote de teste preexistente; preservado')
        if 'Unable to find package' not in details and 'not found' not in details.lower():
            raise Failure('não foi possível confirmar ausência global da sonda')
        listing = self.command('shell', 'pm', 'list', 'packages', '--user', '0', PACKAGE)
        if any(line.strip() == 'package:' + PACKAGE for line in listing.splitlines()):
            raise Failure('pacote de teste preexistente; preservado')
        apk = ROOT / 'dist' / 'instrumentation-test-only.apk'
        if not apk.is_file():
            raise Failure('execute tests/instrumentation/build.sh')
        self.command('install', '--no-incremental', str(apk), timeout=180)
        self.installed = True

    def start_instrumentation(self):
        self.token = secrets.token_hex(16)
        self.instrument = subprocess.Popen([self.adb, '-s', self.serial, 'shell', 'am', 'instrument', '-w',
                                            '-e', 'run_id', self.token, COMPONENT],
                                           stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, text=True, bufsize=1)
        deadline = time.monotonic() + 90
        while time.monotonic() < deadline:
            ready, _, _ = select.select([self.instrument.stdout], [], [], 2)
            if ready:
                line = self.instrument.stdout.readline()
                if not line:
                    raise Failure('instrumentação terminou antes de iniciar')
                if 'result=READY' in line:
                    break
                if 'result=FAILED' in line or 'INSTRUMENTATION_FAILED' in line:
                    raise Failure('instrumentação recusada pelo Android')
            if self.instrument.poll() is not None:
                raise Failure('instrumentação terminou antes de iniciar')
        else:
            raise Failure('instrumentação não ficou pronta')
        raw = self.command('forward', 'tcp:0', 'localabstract:privmsg-instrument-' + self.token)
        value = raw.strip()
        if not re.fullmatch(r'\d{1,5}', value) or not 1 <= int(value) <= 65535:
            raise Failure('encaminhamento ADB indisponível')
        self.forward = int(value)

    def phone(self, action, **args):
        if self.forward is None:
            raise Failure('instrumentação indisponível')
        request = json.dumps({'token': self.token, 'action': action, 'args': args}, separators=(',', ':')).encode()
        encoded = base64.b64encode(request).decode('ascii')
        try:
            script = '$probePort=' + str(self.forward) + "; $probePayload='" + encoded + "';\n" + POWERSHELL
            encoded_script = base64.b64encode(script.encode('utf-16le')).decode('ascii')
            process = subprocess.run(['powershell.exe', '-NoProfile', '-NonInteractive', '-EncodedCommand', encoded_script],
                                     stdout=subprocess.PIPE, stderr=subprocess.PIPE, timeout=300)
        except (OSError, subprocess.TimeoutExpired) as e:
            raise Failure('sonda Android indisponível') from e
        if process.returncode:
            raise Failure('sonda Android recusou conexão')
        try:
            reply = json.loads(base64.b64decode(process.stdout.strip().splitlines()[-1], validate=True))
        except (ValueError, IndexError) as e:
            raise Failure('resposta inválida da sonda Android') from e
        if reply.get('ok') is not True:
            details = ' '.join(str(reply.get(k, '')) for k in ('error', 'where', 'cause'))
            if not re.fullmatch(r'[A-Za-z0-9_.:/ ]*', details): details = ''
            raise Failure('ação ' + action + ' recusada pela sonda Android (' + details.strip() + ')')
        return reply

    def host(self, action, **args):
        self.peer.stdin.write(json.dumps({'peer': 'linux', 'action': action, 'args': args}, separators=(',', ':')) + '\n')
        self.peer.stdin.flush()
        ready, _, _ = select.select([self.peer.stdout], [], [], 240)
        if not ready:
            raise Failure('Tor da ponta Linux excedeu o tempo')
        try:
            response = json.loads(self.peer.stdout.readline())
        except ValueError as e:
            raise Failure('resposta inválida da ponta Linux') from e
        if response.get('ok') is not True:
            raise Failure('ação recusada pela ponta Linux')
        return response

    def both_until(self, relation, predicate, timeout=300):
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            host = self.host('get_conversation', relation=relation)
            phone = self.phone('get_conversation', relation=relation)
            if predicate(host, phone):
                return host, phone
            time.sleep(3)
        raise Failure('entrega ou confirmação excedeu o tempo')

    def restart_instrumentation(self):
        # Force-stop only the test-only package; production app is never targeted.
        self.command('shell', 'am', 'force-stop', PACKAGE)
        if self.instrument is not None:
            try: self.instrument.wait(timeout=20)
            except subprocess.TimeoutExpired:
                self.instrument.terminate(); self.instrument.wait(timeout=10)
        if self.forward is not None:
            self.command('forward', '--remove', 'tcp:' + str(self.forward), check=False)
            self.forward = None
        self.start_instrumentation()

    def run(self):
        self.phase = 'pacote sintético isolado'
        self.install()
        self.start_instrumentation()
        if self.phone('status').get('profile'):
            raise Failure('perfil sintético inesperado; abortado')
        self.phone('create_profile')
        self.peer = subprocess.Popen([str(ROOT / 'tests/device_peer/run.sh')], cwd=ROOT,
                                     stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                                     stderr=subprocess.DEVNULL, text=True, bufsize=1)
        self.host('create_profile')
        self.phase = 'convite e duas identidades Tor'
        invite = self.host('create_invite', alias='EnsaioAndroid')['invite']
        contacts = self.host('status').get('contacts', [])
        if len(contacts) != 1:
            raise Failure('relação Linux inesperada')
        relation = contacts[0]['id']
        reply = self.phone('accept_invite', alias='EnsaioLinux', invite=invite)
        invite = None
        if reply.get('relation') != relation:
            raise Failure('contexto de convite divergente')
        host, phone = self.both_until(relation, lambda a,b: bool(a.get('peer_fingerprint')) and bool(b.get('peer_fingerprint')))
        self.phase = 'verificação bilateral'
        if host.get('peer_fingerprint') != phone.get('local_fingerprint') or host.get('local_fingerprint') != phone.get('peer_fingerprint'):
            raise Failure('fingerprints divergentes')
        self.host('confirm_fingerprints', relation=relation)
        self.phone('confirm_fingerprints', relation=relation)
        self.both_until(relation, lambda a,b: all(x.get('local_verified') and x.get('peer_verified') for x in (a,b)))
        print('PASS: fingerprints sintéticas e confirmação bilateral', flush=True)
        self.phase = 'mensagem e recibo Android para Linux'
        self.phone('send_message', relation=relation, text=PHONE_TEXT)
        self.both_until(relation, lambda a,b: any(m.get('direction') == 'in' and m.get('text') == PHONE_TEXT for m in a.get('messages', [])) and any(m.get('direction') == 'out' and m.get('text') == PHONE_TEXT and m.get('delivery') == 'delivered' for m in b.get('messages', [])))
        print('PASS: mensagem e recibo autenticado Android para Linux', flush=True)
        self.phase = 'mensagem e recibo Linux para Android'
        self.host('send_message', relation=relation, text=LINUX_TEXT)
        self.both_until(relation, lambda a,b: any(m.get('direction') == 'out' and m.get('text') == LINUX_TEXT and m.get('delivery') == 'delivered' for m in a.get('messages', [])) and any(m.get('direction') == 'in' and m.get('text') == LINUX_TEXT for m in b.get('messages', [])))
        print('PASS: mensagem e recibo autenticado Linux para Android', flush=True)
        self.phase = 'encerramento sintético'
        self.phone('end', relation=relation)
        self.host('end', relation=relation)
        print('PASS: relações sintéticas encerradas', flush=True)

    def close(self):
        # Only objects created by this runner are touched; no logs are cleared.
        if self.peer is not None:
            try:
                if self.peer.stdin: self.peer.stdin.close()
                self.peer.wait(timeout=15)
            except Exception:
                self.peer.terminate()
                try: self.peer.wait(timeout=10)
                except subprocess.TimeoutExpired:
                    self.peer.kill(); self.peer.wait()
        if self.forward is not None:
            try: self.command('forward', '--remove', 'tcp:' + str(self.forward), check=False)
            except Exception: pass
        if self.instrument is not None:
            try: self.command('shell', 'am', 'force-stop', PACKAGE, check=False)
            except Exception: pass
            try: self.instrument.wait(timeout=10)
            except subprocess.TimeoutExpired:
                self.instrument.terminate()
        if self.installed:
            try: self.command('uninstall', PACKAGE, check=False)
            except Exception: pass

if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--adb', required=True, help='wrapper adb capaz de converter caminhos WSL')
    parser.add_argument('--serial', required=True)
    parser.add_argument('--execute', action='store_true', help='autoriza instalar a sonda isolada e executar o teste')
    args = parser.parse_args()
    if not args.execute:
        parser.error('passe --execute somente após confirmar o dispositivo e que o teste pode interromper sua própria sonda')
    test = Runner(args.adb, args.serial)
    try:
        test.run()
    except (Failure, OSError, ValueError, KeyError, BrokenPipeError) as exc:
        # Exception details from external processes are never echoed.
        print('FALHA na etapa ' + test.phase + ': ' + (str(exc) if isinstance(exc, Failure) else type(exc).__name__), file=sys.stderr)
        sys.exit(1)
    finally:
        test.close()
