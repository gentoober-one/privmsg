#!/usr/bin/env python3
"""Synthetic authenticated read receipts between isolated Android and Linux Tor peers."""
import argparse
import subprocess
import sys
from galaxy_e2e import Failure, Runner, ROOT


def matching(conversation, text, direction):
    return [m for m in conversation.get('messages', []) if m.get('text') == text and m.get('direction') == direction]


class ReadRunner(Runner):
    def run(self):
        self.phase = 'pacote sintético isolado'
        self.install()
        self.start_instrumentation()
        if self.phone('status').get('profile'):
            raise Failure('perfil sintético inesperado')
        self.phone('create_profile')
        self.peer = subprocess.Popen([str(ROOT / 'tests/device_peer/run.sh')], cwd=ROOT, stdin=subprocess.PIPE,
                                     stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, text=True, bufsize=1)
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
        for sending, receiving, text in ((self.phone, self.host, 'LeituraSinteticaAndroid'), (self.host, self.phone, 'LeituraSinteticaLinux')):
            self.phase = 'leitura sintética ' + text
            sending('send_message', relation=relation, text=text)
            self.both_until(relation, lambda a,b: len(matching(a,text,'out')) + len(matching(b,text,'out')) == 1 and len(matching(a,text,'in')) + len(matching(b,text,'in')) == 1 and any(m.get('delivery') == 'delivered' for m in matching(a,text,'out') + matching(b,text,'out')), timeout=600)
            sent=matching(sending('get_conversation', relation=relation),text,'out')[0]
            received=matching(receiving('get_conversation', relation=relation),text,'in')[0]
            if sent['id'] != received['id'] or sent.get('read'):
                raise Failure('leitura prematura ou id divergente')
            receiving('mark_read', relation=relation, items=[{'id':sent['id'],'revision':0}])
            self.both_until(relation, lambda a,b: any(m.get('read') for m in matching(a,text,'out') + matching(b,text,'out')), timeout=600)
            print('PASS: recibo autenticado ' + text, flush=True)
        self.restart_instrumentation()
        phone=self.phone('get_conversation', relation=relation)
        if not matching(phone,'LeituraSinteticaAndroid','out')[0].get('read'):
            raise Failure('leitura Android não persistiu após reinício')
        self.phone('end', relation=relation)
        self.host('end', relation=relation)
        print('PASS: persistência e relações sintéticas encerradas', flush=True)

if __name__ == '__main__':
    parser=argparse.ArgumentParser()
    parser.add_argument('--adb',required=True)
    parser.add_argument('--serial',required=True)
    parser.add_argument('--execute',action='store_true')
    args=parser.parse_args()
    if not args.execute: parser.error('passe --execute para executar o teste isolado')
    runner=ReadRunner(args.adb,args.serial)
    try:
        runner.run()
    except (Failure,OSError,ValueError,KeyError,BrokenPipeError) as exc:
        print('FALHA na etapa '+runner.phase+': '+(str(exc) if isinstance(exc,Failure) else type(exc).__name__),file=sys.stderr)
        sys.exit(1)
    finally:
        runner.close()
