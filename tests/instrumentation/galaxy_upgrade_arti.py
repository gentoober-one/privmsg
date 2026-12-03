#!/usr/bin/env python3
"""Upgrade a synthetic v0.6 C Tor Android contact to Arti; never touch the real app."""
import argparse
import re
import subprocess
import sys
import time
from pathlib import Path

from galaxy_e2e import Failure, Runner, ROOT, PACKAGE

DEFAULT_OLD_APK = ROOT / 'dist' / 'instrumentation-legacy-test-only.apk'
DEFAULT_NEW_APK = ROOT / 'dist' / 'instrumentation-arti-test-only.apk'
BEFORE = 'MensagemSinteticaAntesAtualizacao'
AFTER_PHONE = 'MensagemSinteticaAndroidAposAtualizacao'
AFTER_HOST = 'MensagemSinteticaLinuxAposAtualizacao'


def selected(chat, direction, text):
    return [m for m in chat.get('messages', []) if m.get('direction') == direction and m.get('text') == text]


class UpgradeRunner(Runner):
    def __init__(self, adb, serial, old_apk, new_apk):
        super().__init__(adb, serial)
        self.old_apk = old_apk.resolve()
        self.new_apk = new_apk.resolve()

    def install(self):
        details = self.command('shell', 'dumpsys', 'package', PACKAGE, check=False)
        if re.search(r'(?m)^\s*Package \[' + re.escape(PACKAGE) + r'\]', details):
            raise Failure('pacote de sonda preexistente; preservado')
        if 'Unable to find package' not in details and 'not found' not in details.lower():
            raise Failure('não foi possível confirmar ausência global da sonda')
        listing = self.command('shell', 'pm', 'list', 'packages', '--user', '0', PACKAGE)
        if any(line.strip() == 'package:' + PACKAGE for line in listing.splitlines()):
            raise Failure('pacote de sonda preexistente; preservado')
        if not self.old_apk.is_file() or not self.new_apk.is_file():
            raise Failure('as duas sondas precisam ser compiladas')
        self.command('install', '--no-incremental', str(self.old_apk), timeout=180)
        self.installed = True

    def upgrade_probe(self):
        # Force-stop only the separate instrumentation package; keep its data and UID.
        self.command('shell', 'am', 'force-stop', PACKAGE)
        if self.instrument is not None:
            try:
                self.instrument.wait(timeout=20)
            except subprocess.TimeoutExpired:
                self.instrument.terminate()
                self.instrument.wait(timeout=10)
            self.instrument = None
        if self.forward is not None:
            self.command('forward', '--remove', 'tcp:' + str(self.forward), check=False)
            self.forward = None
        result = self.command('install', '--no-incremental', '-r', str(self.new_apk), timeout=180)
        if 'Success' not in result:
            raise Failure('atualização sobreposta não foi confirmada')
        self.start_instrumentation()

    def run(self):
        self.phase = 'instalação sintética v0.6'
        self.install()
        self.start_instrumentation()
        if self.phone('status').get('profile'):
            raise Failure('estado inesperado na sonda nova')
        self.phone('create_profile')
        self.peer = subprocess.Popen([str(ROOT / 'tests/device_peer/run.sh')], cwd=ROOT,
                                     stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                                     stderr=subprocess.DEVNULL, text=True, bufsize=1)
        self.host('create_profile')
        self.phase = 'convite e confirmação bilateral antes da atualização'
        invitation = self.host('create_invite', alias='Android')['invite']
        contacts = self.host('status').get('contacts', [])
        if len(contacts) != 1:
            raise Failure('estado Linux inesperado')
        relation = contacts[0]['id']
        if self.phone('accept_invite', alias='Linux', invite=invitation).get('relation') != relation:
            raise Failure('convite divergente')
        invitation = None
        host, phone = self.both_until(relation, lambda a,b: bool(a.get('peer_fingerprint')) and bool(b.get('peer_fingerprint')), timeout=600)
        host_fingerprint = host.get('local_fingerprint')
        phone_fingerprint = phone.get('local_fingerprint')
        if host_fingerprint != phone.get('peer_fingerprint') or phone_fingerprint != host.get('peer_fingerprint'):
            raise Failure('fingerprints divergentes')
        self.host('confirm_fingerprints', relation=relation)
        self.phone('confirm_fingerprints', relation=relation)
        self.both_until(relation, lambda a,b: all(x.get('local_verified') and x.get('peer_verified') for x in (a,b)), timeout=600)
        self.phase = 'mensagem anterior ao upgrade'
        self.phone('send_message', relation=relation, text=BEFORE)
        host, phone = self.both_until(relation, lambda a,b: len(selected(a,'in',BEFORE)) == 1 and any(m.get('delivery') == 'delivered' for m in selected(b,'out',BEFORE)), timeout=600)
        previous_id = selected(phone,'out',BEFORE)[0]['id']
        if selected(host,'in',BEFORE)[0]['id'] != previous_id:
            raise Failure('id anterior divergente')
        print('PASS: relação e mensagem sintéticas com C Tor na sonda v0.6', flush=True)

        self.phase = 'instalação sobreposta do Arti'
        self.upgrade_probe()
        status = self.phone('status')
        ids = [x.get('id') for x in status.get('contacts', [])]
        if ids != [relation]:
            raise Failure('contato não foi preservado')
        phone = self.phone('get_conversation', relation=relation)
        if phone.get('local_fingerprint') != phone_fingerprint or phone.get('peer_fingerprint') != host_fingerprint:
            raise Failure('fingerprints não foram preservadas')
        if not phone.get('local_verified') or not phone.get('peer_verified'):
            raise Failure('verificação não foi preservada')
        if len(selected(phone,'out',BEFORE)) != 1 or selected(phone,'out',BEFORE)[0].get('id') != previous_id:
            raise Failure('histórico anterior não foi preservado')
        print('PASS: install -r preservou estado, contato, fingerprints e histórico sintéticos', flush=True)

        self.phase = 'mensagem Android para Linux após upgrade'
        self.phone('send_message', relation=relation, text=AFTER_PHONE)
        self.both_until(relation, lambda a,b: len(selected(a,'in',AFTER_PHONE)) == 1 and any(m.get('delivery') == 'delivered' for m in selected(b,'out',AFTER_PHONE)), timeout=900)
        print('PASS: Android com Arti enviou ao contato antigo', flush=True)
        self.phase = 'mensagem Linux para onion Android antigo após upgrade'
        self.host('send_message', relation=relation, text=AFTER_HOST)
        host, phone = self.both_until(relation, lambda a,b: len(selected(b,'in',AFTER_HOST)) == 1 and any(m.get('delivery') == 'delivered' for m in selected(a,'out',AFTER_HOST)), timeout=900)
        if len(selected(phone,'out',BEFORE)) != 1:
            raise Failure('histórico anterior duplicado ou ausente')
        print('PASS: contato antigo enviou ao mesmo onion Android após upgrade', flush=True)
        self.phase = 'limpeza da relação sintética'
        self.phone('end', relation=relation)
        self.host('end', relation=relation)
        print('PASS: relações sintéticas encerradas', flush=True)


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--adb', required=True)
    parser.add_argument('--serial', required=True)
    parser.add_argument('--old-apk', type=Path, default=DEFAULT_OLD_APK)
    parser.add_argument('--new-apk', type=Path, default=DEFAULT_NEW_APK)
    parser.add_argument('--execute', action='store_true')
    args = parser.parse_args()
    if not args.execute:
        parser.error('passe --execute para executar exclusivamente na sonda isolada')
    runner = UpgradeRunner(args.adb, args.serial, args.old_apk, args.new_apk)
    try:
        runner.run()
    except (Failure, OSError, ValueError, KeyError, BrokenPipeError) as exc:
        print('FALHA na etapa ' + runner.phase + ': ' + (str(exc) if isinstance(exc, Failure) else type(exc).__name__), file=sys.stderr)
        sys.exit(1)
    finally:
        runner.close()
