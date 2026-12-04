#!/usr/bin/env python3
"""Synthetic edit interoperability: isolated Android probe and Linux over Tor."""
import argparse
import subprocess
import sys

from galaxy_e2e import Failure, Runner, ROOT


def matching(conversation, text, direction):
    return [m for m in conversation.get('messages', [])
            if m.get('text') == text and m.get('direction') == direction]


class EditRunner(Runner):
    def run(self):
        self.phase = 'pacote sintético isolado'
        self.install()
        self.start_instrumentation()
        if self.phone('status').get('profile'):
            raise Failure('perfil sintético inesperado')
        self.phone('create_profile')
        self.peer = subprocess.Popen([str(ROOT / 'tests/device_peer/run.sh')], cwd=ROOT,
                                     stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                                     stderr=subprocess.DEVNULL, text=True, bufsize=1)
        self.host('create_profile')
        self.phase = 'convite e confirmação bilateral'
        invite = self.host('create_invite', alias='EnsaioAndroid')['invite']
        relation = self.host('status')['contacts'][0]['id']
        if self.phone('accept_invite', alias='EnsaioLinux', invite=invite).get('relation') != relation:
            raise Failure('convite divergente')
        invite = None
        host, phone = self.both_until(relation, lambda a,b: bool(a.get('peer_fingerprint')) and bool(b.get('peer_fingerprint')), timeout=600)
        if host.get('peer_fingerprint') != phone.get('local_fingerprint') or host.get('local_fingerprint') != phone.get('peer_fingerprint'):
            raise Failure('fingerprints divergentes')
        self.host('confirm_fingerprints', relation=relation)
        self.phone('confirm_fingerprints', relation=relation)
        self.both_until(relation, lambda a,b: all(x.get('local_verified') and x.get('peer_verified') for x in (a,b)), timeout=600)
        print('PASS: confirmação bilateral por Tor real', flush=True)

        self.phase = 'edição Android para Linux'
        self.phone('send_message', relation=relation, text='OriginalSinteticaAndroid')
        host, phone = self.both_until(relation, lambda a,b: len(matching(a,'OriginalSinteticaAndroid','in')) == 1 and any(m.get('delivery') == 'delivered' for m in matching(b,'OriginalSinteticaAndroid','out')), timeout=600)
        item = matching(phone, 'OriginalSinteticaAndroid', 'out')[0]
        target = item['id']
        if matching(host, 'OriginalSinteticaAndroid', 'in')[0]['id'] != target:
            raise Failure('id Android divergente')
        self.phone('edit_message', relation=relation, id=target, text='EditadaSinteticaAndroid')
        host, phone = self.both_until(relation, lambda a,b: len(matching(a,'EditadaSinteticaAndroid','in')) == 1 and any(m.get('edit_delivery') == 'delivered' for m in matching(b,'EditadaSinteticaAndroid','out')), timeout=600)
        if matching(host,'EditadaSinteticaAndroid','in')[0].get('id') != target or not matching(host,'EditadaSinteticaAndroid','in')[0].get('edited'):
            raise Failure('edição Android sem identidade ou marcador')
        if matching(host,'OriginalSinteticaAndroid','in'):
            raise Failure('original Android duplicada')
        print('PASS: edição Android para Linux persistida e recibo autenticado', flush=True)

        self.phase = 'edição Linux para Android'
        self.host('send_message', relation=relation, text='OriginalSinteticaLinux')
        host, phone = self.both_until(relation, lambda a,b: len(matching(b,'OriginalSinteticaLinux','in')) == 1 and any(m.get('delivery') == 'delivered' for m in matching(a,'OriginalSinteticaLinux','out')), timeout=600)
        item = matching(host, 'OriginalSinteticaLinux', 'out')[0]
        target = item['id']
        if matching(phone, 'OriginalSinteticaLinux', 'in')[0]['id'] != target:
            raise Failure('id Linux divergente')
        self.host('edit_message', relation=relation, id=target, text='EditadaSinteticaLinux')
        host, phone = self.both_until(relation, lambda a,b: len(matching(b,'EditadaSinteticaLinux','in')) == 1 and any(m.get('edit_delivery') == 'delivered' for m in matching(a,'EditadaSinteticaLinux','out')), timeout=600)
        if matching(phone,'EditadaSinteticaLinux','in')[0].get('id') != target or not matching(phone,'EditadaSinteticaLinux','in')[0].get('edited'):
            raise Failure('edição Linux sem identidade ou marcador')
        self.restart_instrumentation()
        phone = self.phone('get_conversation', relation=relation)
        changed = matching(phone,'EditadaSinteticaLinux','in')
        if len(changed) != 1 or changed[0].get('id') != target or not changed[0].get('edited'):
            raise Failure('edição não persistiu após reinício')
        print('PASS: edição Linux para Android, recibo e persistência após reinício', flush=True)
        self.phone('end', relation=relation)
        self.host('end', relation=relation)
        print('PASS: relações sintéticas encerradas', flush=True)


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--adb', required=True)
    parser.add_argument('--serial', required=True)
    parser.add_argument('--execute', action='store_true')
    args = parser.parse_args()
    if not args.execute:
        parser.error('passe --execute para executar o teste isolado')
    runner = EditRunner(args.adb, args.serial)
    try:
        runner.run()
    except (Failure, OSError, ValueError, KeyError, BrokenPipeError) as exc:
        print('FALHA na etapa ' + runner.phase + ': ' + (str(exc) if isinstance(exc, Failure) else type(exc).__name__), file=sys.stderr)
        sys.exit(1)
    finally:
        runner.close()
