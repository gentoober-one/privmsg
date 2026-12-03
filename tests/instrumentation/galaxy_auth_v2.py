#!/usr/bin/env python3
"""Experimental onion client auth: synthetic Android probe and Linux C Tor.

Only the separate test package is installed, and all identities and messages
are synthetic. Invitations and credentials are never printed.
"""
import argparse
import subprocess
import sys
import time
from galaxy_e2e import Failure, Runner, ROOT


def has_message(chat, text, direction, delivery=None):
    return any(item.get('text') == text and item.get('direction') == direction
               and (delivery is None or item.get('delivery') == delivery)
               for item in chat.get('messages', []))


class V2Runner(Runner):
    def run(self):
        self.phase = 'sonda isolada'
        self.install()
        self.start_instrumentation()
        if self.phone('status').get('profile'):
            raise Failure('perfil sintético inesperado')
        self.phone('create_profile')
        self.peer = subprocess.Popen([str(ROOT / 'tests/device_peer/run.sh')], cwd=ROOT,
                                     stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                                     stderr=subprocess.DEVNULL, text=True, bufsize=1)
        self.host('create_profile')

        self.phase = 'convite v2 Android para Linux'
        invitation = self.phone('create_invite_v2', alias='LinuxSintetico')['invite']
        android = self.phone('status')['contacts']
        if len(android) != 1 or not invitation.startswith('privmsg2:'):
            raise Failure('convite v2 indisponível')
        relation = android[0]['id']
        if self.host('accept_invite_v2', alias='AndroidSintetico', invite=invitation).get('relation') != relation:
            raise Failure('relação divergente')
        invitation = None
        host, phone = self.both_until(relation, lambda a, b: bool(a.get('peer_fingerprint')) and bool(b.get('peer_fingerprint')), timeout=900)
        if host.get('peer_fingerprint') != phone.get('local_fingerprint') or host.get('local_fingerprint') != phone.get('peer_fingerprint'):
            raise Failure('fingerprints sintéticas divergentes')
        self.host('confirm_fingerprints', relation=relation)
        self.phone('confirm_fingerprints', relation=relation)
        self.both_until(relation, lambda a, b: all(c.get('local_verified') and c.get('peer_verified') for c in (a,b)), timeout=900)
        print('PASS: convite v2 e confirmação bilateral pelo Tor', flush=True)

        self.phase = 'mensagem Android para Linux'
        self.phone('send_message', relation=relation, text='MensagemV2Android')
        self.both_until(relation, lambda a,b: has_message(a,'MensagemV2Android','in') and has_message(b,'MensagemV2Android','out','delivered'), timeout=900)
        print('PASS: mensagem v2 Android para Linux com recibo', flush=True)

        self.phase = 'negação de clientes não autorizados'
        target=self.host('synthetic_auth_target',relation=relation).get('onion','')
        try:
            negative=subprocess.run(['python3',str(ROOT/'tests/instrumentation/negative_auth_v2.py'),'--stdin'],
                                    input=target+'\n',text=True,stdout=subprocess.PIPE,stderr=subprocess.DEVNULL,timeout=600)
        except subprocess.TimeoutExpired as error:
            raise Failure('sonda negativa de autorização excedeu o tempo') from error
        finally:
            target=None
        if negative.returncode:
            raise Failure('sonda negativa de autorização falhou')
        for line in negative.stdout.splitlines():
            if line.startswith('PASS: '): print(line,flush=True)

        self.phase = 'recibo perdido e reinício Android'
        self.host('hold_network')
        self.host('send_message', relation=relation, text='MensagemV2Linux')
        self.host('release_and_drop_message')
        deadline=time.monotonic()+600
        while time.monotonic()<deadline and not self.host('drop_status').get('lost'):
            time.sleep(2)
        if time.monotonic()>=deadline:
            raise Failure('perda de recibo não observada')
        print('PASS: confirmação v2 descartada após a persistência; reiniciando sonda', flush=True)
        self.restart_instrumentation()
        host, phone = self.both_until(relation, lambda a,b: has_message(a,'MensagemV2Linux','out','delivered') and has_message(b,'MensagemV2Linux','in'), timeout=900)
        if sum(1 for m in phone.get('messages',[]) if m.get('text')=='MensagemV2Linux' and m.get('direction')=='in')!=1:
            raise Failure('duplicata após reinício')
        print('PASS: recibo v2 perdido, reinício e deduplicação', flush=True)

        self.phase = 'segundo convite v2 Linux para Android'
        invite2 = self.host('create_invite_v2', alias='AndroidDois')['invite']
        ids = [c['id'] for c in self.host('status')['contacts'] if c['id'] != relation]
        if len(ids)!=1 or self.phone('accept_invite_v2', alias='LinuxDois', invite=invite2).get('relation')!=ids[0]:
            raise Failure('segundo convite divergente')
        invite2 = None
        relation2=ids[0]
        self.both_until(relation2, lambda a,b: bool(a.get('peer_fingerprint')) and bool(b.get('peer_fingerprint')), timeout=900)
        self.host('confirm_fingerprints', relation=relation2)
        self.phone('confirm_fingerprints', relation=relation2)
        self.both_until(relation2, lambda a,b: all(c.get('local_verified') and c.get('peer_verified') for c in (a,b)), timeout=900)
        self.phone('send_message', relation=relation2, text='SegundaRelacaoV2')
        self.both_until(relation2, lambda a,b: has_message(a,'SegundaRelacaoV2','in') and has_message(b,'SegundaRelacaoV2','out','delivered'), timeout=900)
        print('PASS: segundo convite v2 Linux para Android e envio', flush=True)

        self.phase = 'relação v1 coexistente'
        legacy = self.host('create_invite', alias='AndroidLegado')['invite']
        ids = [c['id'] for c in self.host('status')['contacts'] if c['id'] not in (relation,relation2)]
        if len(ids)!=1 or self.phone('accept_invite', alias='LinuxLegado', invite=legacy).get('relation')!=ids[0]:
            raise Failure('convite v1 divergente')
        legacy=None
        relation3=ids[0]
        self.both_until(relation3, lambda a,b: bool(a.get('peer_fingerprint')) and bool(b.get('peer_fingerprint')), timeout=900)
        self.host('confirm_fingerprints', relation=relation3)
        self.phone('confirm_fingerprints', relation=relation3)
        self.both_until(relation3, lambda a,b: all(c.get('local_verified') and c.get('peer_verified') for c in (a,b)), timeout=900)
        self.phone('send_message', relation=relation3, text='RelacaoV1')
        self.both_until(relation3, lambda a,b: has_message(a,'RelacaoV1','in') and has_message(b,'RelacaoV1','out','delivered'), timeout=900)
        self.host('send_message', relation=relation, text='V2AposV1')
        self.both_until(relation, lambda a,b: has_message(a,'V2AposV1','out','delivered') and has_message(b,'V2AposV1','in'), timeout=900)
        print('PASS: relação v1 coexistente e continuidade da relação v2', flush=True)

        self.phase = 'encerramento sintético'
        self.phone('end', relation=relation3)
        self.host('end', relation=relation3)
        self.phone('end', relation=relation2)
        self.host('end', relation=relation2)
        self.phone('end', relation=relation)
        self.host('end', relation=relation)
        print('PASS: relações sintéticas encerradas', flush=True)


if __name__ == '__main__':
    parser=argparse.ArgumentParser()
    parser.add_argument('--adb',required=True)
    parser.add_argument('--serial',required=True)
    parser.add_argument('--execute',action='store_true')
    args=parser.parse_args()
    if not args.execute:
        parser.error('passe --execute para executar a sonda isolada')
    runner=V2Runner(args.adb,args.serial)
    try:
        runner.run()
    except (Failure,OSError,ValueError,KeyError,BrokenPipeError) as exc:
        print('FALHA na etapa '+runner.phase+': '+(str(exc) if isinstance(exc,Failure) else type(exc).__name__),file=sys.stderr)
        sys.exit(1)
    finally:
        runner.close()
