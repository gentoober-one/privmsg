#!/usr/bin/env python3
"""Synthetic reply-to interoperability: isolated Android probe and Linux over Tor."""
import argparse
import subprocess
import sys

from galaxy_e2e import Failure, Runner, ROOT


def matching(conversation, text, direction):
    return [m for m in conversation.get('messages', [])
            if m.get('text') == text and m.get('direction') == direction]


class ReplyRunner(Runner):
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
        host, phone = self.both_until(relation, lambda a,b: bool(a.get('peer_fingerprint')) and bool(b.get('peer_fingerprint')), timeout=600)
        if host.get('peer_fingerprint') != phone.get('local_fingerprint') or host.get('local_fingerprint') != phone.get('peer_fingerprint'):
            raise Failure('fingerprints divergentes')
        self.host('confirm_fingerprints', relation=relation)
        self.phone('confirm_fingerprints', relation=relation)
        self.both_until(relation, lambda a,b: all(x.get('local_verified') and x.get('peer_verified') for x in (a,b)), timeout=600)
        print('PASS: confirmação bilateral por Tor real', flush=True)

        self.phase = 'mensagem de referência'
        self.host('send_message', relation=relation, text='OriginalSintetica')
        host, phone = self.both_until(relation, lambda a,b: len(matching(b,'OriginalSintetica','in')) == 1 and any(m.get('delivery') == 'delivered' for m in matching(a,'OriginalSintetica','out')), timeout=600)
        original = matching(phone, 'OriginalSintetica', 'in')[0]['id']
        if matching(host, 'OriginalSintetica', 'out')[0]['id'] != original:
            raise Failure('id da mensagem divergente')

        self.phase = 'resposta Android para Linux'
        self.phone('send_message', relation=relation, text='RespostaSinteticaAndroid', reply_to=original)
        host, phone = self.both_until(relation, lambda a,b: len(matching(a,'RespostaSinteticaAndroid','in')) == 1 and any(m.get('delivery') == 'delivered' for m in matching(b,'RespostaSinteticaAndroid','out')), timeout=600)
        answer = matching(host, 'RespostaSinteticaAndroid', 'in')[0]
        if answer.get('reply_to') != original or matching(phone,'RespostaSinteticaAndroid','out')[0].get('reply_to') != original:
            raise Failure('referência Android divergente')
        answer_id = answer['id']
        print('PASS: resposta Android para Linux autenticada', flush=True)

        self.phase = 'resposta Linux para Android e reinício'
        self.host('send_message', relation=relation, text='RespostaSinteticaLinux', reply_to=answer_id)
        host, phone = self.both_until(relation, lambda a,b: len(matching(b,'RespostaSinteticaLinux','in')) == 1 and any(m.get('delivery') == 'delivered' for m in matching(a,'RespostaSinteticaLinux','out')), timeout=600)
        if matching(phone,'RespostaSinteticaLinux','in')[0].get('reply_to') != answer_id:
            raise Failure('referência Linux divergente')
        self.restart_instrumentation()
        phone = self.phone('get_conversation', relation=relation)
        if len(matching(phone,'RespostaSinteticaLinux','in')) != 1 or matching(phone,'RespostaSinteticaLinux','in')[0].get('reply_to') != answer_id:
            raise Failure('referência não persistiu após reinício')
        print('PASS: resposta Linux para Android e persistência após reinício', flush=True)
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
    runner = ReplyRunner(args.adb, args.serial)
    try:
        runner.run()
    except (Failure, OSError, ValueError, KeyError, BrokenPipeError) as exc:
        print('FALHA na etapa ' + runner.phase + ': ' + (str(exc) if isinstance(exc, Failure) else type(exc).__name__), file=sys.stderr)
        sys.exit(1)
    finally:
        runner.close()
