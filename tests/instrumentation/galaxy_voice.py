#!/usr/bin/env python3
"""Synthetic WAV notes via real Tor: isolated Android backend vs Linux peer.

Only one.gentoober.probe is installed; the production package is never touched.
WAV samples are deterministic test bytes, not microphone recordings. The Android
control bridge exchanges only boolean comparisons, never audio data.
"""
import argparse
import json
import os
import re
import socket
import struct
import subprocess
import sys
import tempfile
from pathlib import Path
from galaxy_e2e import Failure, Runner, ROOT
from galaxy_attachments import matching

PCM_LENGTH = 48000


def voice(distorted):
    samples = bytes((i * 31 + 17) & 0xff for i in range(PCM_LENGTH))
    rate = 12000 if distorted else 16000
    return struct.pack('<4sI4s4sIHHIIHH4sI', b'RIFF', 36 + len(samples), b'WAVE',
                       b'fmt ', 16, 1, 1, rate, rate * 2, 2, 16,
                       b'data', len(samples)) + samples


class VoiceRunner(Runner):
    def install(self):
        # Never update or remove any pre-existing package, even on another user.
        details = self.command('shell','dumpsys','package','one.gentoober.probe',check=False)
        if re.search(r'(?m)^\s*Package \[one\.gentoober\.probe\]',details):
            raise Failure('pacote de teste preexistente; preservado')
        if 'Unable to find package' not in details and 'not found' not in details.lower():
            raise Failure('não foi possível confirmar ausência global da sonda')
        listing=self.command('shell','pm','list','packages','--user','0','one.gentoober.probe')
        if any(line.strip()=='package:one.gentoober.probe' for line in listing.splitlines()):
            raise Failure('pacote de teste preexistente; preservado')
        if not self.apk.is_file(): raise Failure('APK de sonda indisponível')
        self.command('install','--no-incremental',str(self.apk),timeout=180)
        self.installed=True

    def phone(self, action, **args):
        # ADB forward is accessible through loopback on the test host. Keep the
        # framed JSON in memory and avoid spawning a shell with private values.
        if self.forward is None:
            raise Failure('instrumentação indisponível')
        request = json.dumps({'token': self.token, 'action': action, 'args': args}, separators=(',', ':')).encode()
        try:
            with socket.create_connection(('127.0.0.1', self.forward), timeout=300) as connection:
                connection.sendall(struct.pack('>I',len(request)) + request)
                def read_exact(size):
                    chunks = bytearray()
                    while len(chunks) < size:
                        piece = connection.recv(size-len(chunks))
                        if not piece: raise Failure('sonda Android encerrou conexão')
                        chunks.extend(piece)
                    return chunks
                length = struct.unpack('>I', read_exact(4))[0]
                if not 1 <= length <= 262144: raise Failure('resposta inválida da sonda')
                reply = json.loads(read_exact(length))
        except (OSError, ValueError) as error:
            raise Failure('sonda Android indisponível') from error
        if reply.get('ok') is not True:
            raise Failure('ação ' + action + ' recusada pela sonda Android')
        return reply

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
        self.phase = 'convite e identidades Tor'
        invite = self.host('create_invite', alias='EnsaioAndroid')['invite']
        contacts = self.host('status').get('contacts', [])
        if len(contacts) != 1:
            raise Failure('relação Linux inesperada')
        relation = contacts[0]['id']
        if self.phone('accept_invite', alias='EnsaioLinux', invite=invite).get('relation') != relation:
            raise Failure('contexto de convite divergente')
        invite = None
        host, phone = self.both_until(relation, lambda a,b: bool(a.get('peer_fingerprint')) and bool(b.get('peer_fingerprint')), timeout=600)
        if host.get('peer_fingerprint') != phone.get('local_fingerprint') or host.get('local_fingerprint') != phone.get('peer_fingerprint'):
            raise Failure('fingerprints divergentes')
        self.host('confirm_fingerprints', relation=relation)
        self.phone('confirm_fingerprints', relation=relation)
        self.both_until(relation, lambda a,b: all(x.get('local_verified') and x.get('peer_verified') for x in (a,b)), timeout=600)
        print('PASS: identidades sintéticas e confirmação bilateral', flush=True)
        with tempfile.TemporaryDirectory(prefix='privmsg-voice-e2e-') as directory:
            os.chmod(directory, 0o700)
            for index, distorted in enumerate((False, True), start=1):
                mode = 'grave' if distorted else 'normal'
                expected = voice(distorted)
                self.phase = 'voz ' + mode + ' Android para Linux'
                self.phone('synthetic_send_voice', relation=relation, distorted=distorted)
                host, phone = self.both_until(relation, lambda a,b: len(matching(a, 'in', 'Áudio.wav')) == index and len([m for m in matching(b, 'out', 'Áudio.wav') if m.get('delivery') == 'delivered']) == index, timeout=900)
                message = matching(host, 'in', 'Áudio.wav')[-1]
                if message.get('mime') != 'audio/wav' or message.get('size') != len(expected):
                    raise Failure('metadados de voz divergentes')
                output = Path(directory) / ('recebido-' + mode + '.wav')
                self.host('save_attachment', relation=relation, id=message['id'], uri=str(output))
                if output.read_bytes() != expected:
                    raise Failure('conteúdo de voz Android divergente')
                print('PASS: voz ' + mode + ' e recibo Android para Linux', flush=True)
                self.phase = 'voz ' + mode + ' Linux para Android'
                source = Path(directory) / ('fonte-' + mode + '.wav')
                source.write_bytes(expected)
                name = 'voz-sintetica-' + mode + '.wav'
                self.host('send_attachment', relation=relation, name=name, mime='audio/wav', uri=str(source))
                host, phone = self.both_until(relation, lambda a,b: any(m.get('delivery') == 'delivered' for m in matching(a, 'out', name)) and len(matching(b, 'in', name)) == 1, timeout=900)
                message = matching(phone, 'in', name)[0]
                if message.get('mime') != 'audio/wav' or message.get('size') != len(expected):
                    raise Failure('metadados de voz Linux divergentes')
                if not self.phone('synthetic_check_voice', relation=relation, message=message['id'], distorted=distorted).get('matches'):
                    raise Failure('prévia de voz no Android divergente')
                print('PASS: voz ' + mode + ', prévia e recibo Linux para Android', flush=True)
        self.phase = 'encerramento sintético'
        self.phone('end', relation=relation)
        self.host('end', relation=relation)
        print('PASS: relações sintéticas encerradas', flush=True)


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--adb', required=True)
    parser.add_argument('--serial', required=True)
    parser.add_argument('--apk', type=Path, default=ROOT / 'dist' / 'instrumentation-test-only.apk',
                        help='caminho para o APK da sonda; use uma cópia no C: quando necessário')
    parser.add_argument('--execute', action='store_true', help='instala e remove apenas a sonda isolada')
    args = parser.parse_args()
    if not args.execute:
        parser.error('passe --execute para executar o ensaio isolado')
    test = VoiceRunner(args.adb, args.serial)
    test.apk = args.apk
    try:
        test.run()
    except (Failure, OSError, ValueError, KeyError, BrokenPipeError) as exc:
        print('FALHA na etapa ' + test.phase + ': ' + (str(exc) if isinstance(exc, Failure) else type(exc).__name__), file=sys.stderr)
        sys.exit(1)
    finally:
        test.close()
