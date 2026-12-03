#!/usr/bin/env python3
"""Two synthetic C Tor peers and a disposable Android Arti probe.

No operation targets the production package. The test-only introspection returns
only a boolean indicating that the two active onion identities differ.
"""
import argparse
import json
import re
import select
import subprocess
import sys
import time
from pathlib import Path

from galaxy_e2e import Failure, Runner, ROOT, PACKAGE
from galaxy_upgrade_arti import UpgradeRunner

DEFAULT_APK = ROOT / 'dist' / 'instrumentation-arti-test-only.apk'


def matching(chat, direction, text):
    return [m for m in chat.get('messages', [])
            if m.get('direction') == direction and m.get('text') == text]


class MultiRunner(UpgradeRunner):
    def __init__(self, adb, serial, apk):
        super().__init__(adb, serial, apk, apk)

    def host_for(self, peer, action, **args):
        if peer not in ('linuxa', 'linuxb'):
            raise Failure('perfil sintético inválido')
        self.peer.stdin.write(json.dumps({'peer': peer, 'action': action, 'args': args},
                                         separators=(',', ':')) + '\n')
        self.peer.stdin.flush()
        ready, _, _ = select.select([self.peer.stdout], [], [], 240)
        if not ready:
            raise Failure('Tor da ponta Linux excedeu o tempo')
        try:
            response = json.loads(self.peer.stdout.readline())
        except ValueError as exc:
            raise Failure('resposta inválida da ponta Linux') from exc
        if response.get('ok') is not True:
            details = ' '.join(str(response.get(k, '')) for k in ('error', 'where'))
            if not re.fullmatch(r'[A-Za-z0-9_.:/ ]*', details):
                details = ''
            raise Failure('ação ' + action + ' recusada pela ponta Linux (' + details.strip() + ')')
        return response

    def pair_until(self, peer, relation, predicate, timeout=900):
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            host = self.host_for(peer, 'get_conversation', relation=relation)
            phone = self.phone('get_conversation', relation=relation)
            if predicate(host, phone):
                return host, phone
            time.sleep(3)
        raise Failure('entrega ou confirmação excedeu o tempo')

    def establish(self, peer, alias):
        before = {c['id'] for c in self.phone('status').get('contacts', [])}
        invitation = self.phone('create_invite', alias=alias)['invite']
        after = {c['id'] for c in self.phone('status').get('contacts', [])}
        new = after - before
        if len(new) != 1 or len(after) != len(before) + 1:
            raise Failure('criação de relação divergente')
        relation = next(iter(new))
        # GnuPG rejects a public key created in the future. A freshly generated
        # phone key can appear future-dated if the device clock is ahead of Linux;
        # wait for the synthetic peer clock instead of weakening validation.
        phone_clock = self.command('shell', 'date', '+%s').strip()
        if not re.fullmatch(r'[0-9]{9,12}', phone_clock):
            raise Failure('relógio do aparelho indisponível')
        wait = int(phone_clock) + 2 - time.time()
        if wait > 120:
            raise Failure('diferença de relógio excede o limite do ensaio')
        if wait > 0:
            print('ETAPA: aguardando relógio do peer sintético alcançar a chave', flush=True)
            time.sleep(wait)
        if self.host_for(peer, 'accept_invite', alias='Android', invite=invitation).get('relation') != relation:
            raise Failure('convite divergente')
        invitation = None
        host, phone = self.pair_until(peer, relation,
            lambda a,b: bool(a.get('peer_fingerprint')) and bool(b.get('peer_fingerprint')))
        if host.get('peer_fingerprint') != phone.get('local_fingerprint') or host.get('local_fingerprint') != phone.get('peer_fingerprint'):
            raise Failure('fingerprints divergentes')
        self.host_for(peer, 'confirm_fingerprints', relation=relation)
        self.phone('confirm_fingerprints', relation=relation)
        host, phone = self.pair_until(peer, relation,
            lambda a,b: all(x.get('local_verified') and x.get('peer_verified') for x in (a,b)))
        return relation, phone.get('local_fingerprint'), phone.get('peer_fingerprint')

    def exchange(self, peer, relation, label):
        phone_text = 'SinteticaAndroid' + label
        host_text = 'SinteticaLinux' + label
        self.phone('send_message', relation=relation, text=phone_text)
        host, phone = self.pair_until(peer, relation,
            lambda a,b: len(matching(a,'in',phone_text)) == 1 and
                        any(m.get('delivery') == 'delivered' for m in matching(b,'out',phone_text)))
        if matching(host,'in',phone_text)[0].get('id') != matching(phone,'out',phone_text)[0].get('id'):
            raise Failure('id de mensagem Android divergente')
        self.host_for(peer, 'send_message', relation=relation, text=host_text)
        host, phone = self.pair_until(peer, relation,
            lambda a,b: len(matching(b,'in',host_text)) == 1 and
                        any(m.get('delivery') == 'delivered' for m in matching(a,'out',host_text)))
        if matching(phone,'in',host_text)[0].get('id') != matching(host,'out',host_text)[0].get('id'):
            raise Failure('id de mensagem Linux divergente')
        print('PASS: duas direções e recibos autenticados no contato ' + label, flush=True)

    def run(self):
        self.phase = 'pacote sintético isolado'
        self.install()
        self.start_instrumentation()
        if self.phone('status').get('profile'):
            raise Failure('estado inesperado na sonda nova')
        self.phone('create_profile')
        self.peer = subprocess.Popen([str(ROOT / 'tests/device_peer/run.sh')], cwd=ROOT,
                                     stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                                     stderr=subprocess.DEVNULL, text=True, bufsize=1)
        self.host_for('linuxa', 'create_profile')
        self.host_for('linuxb', 'create_profile')
        self.phase = 'primeiro convite e confirmação'
        print('ETAPA: iniciando o primeiro contato sintético', flush=True)
        first, first_local, first_peer = self.establish('linuxa', 'ContatoSinteticoA')
        self.exchange('linuxa', first, 'Aantes')
        self.phase = 'segundo convite e confirmação sem derrubar o primeiro'
        print('ETAPA: iniciando o segundo contato sintético', flush=True)
        second, second_local, second_peer = self.establish('linuxb', 'ContatoSinteticoB')
        fingerprints = (first_local, first_peer, second_local, second_peer)
        if first == second or any(not value for value in fingerprints) or len(set(fingerprints)) != 4:
            raise Failure('identidades OpenPGP não são distintas')
        result = self.phone('synthetic_distinct_onions', first=first, second=second)
        if result.get('distinct') is not True:
            raise Failure('endereços onion não são distintos')
        print('PASS: dois contatos, quatro fingerprints e dois onions distintos', flush=True)
        self.phase = 'mensagens nos dois sentidos para ambos contatos'
        self.exchange('linuxa', first, 'Aapos')
        self.exchange('linuxb', second, 'Bapos')
        self.phase = 'isolamento de históricos'
        first_chat = self.phone('get_conversation', relation=first)
        second_chat = self.phone('get_conversation', relation=second)
        if matching(first_chat,'in','SinteticaLinuxBapos') or matching(second_chat,'in','SinteticaLinuxAapos'):
            raise Failure('mensagem na relação errada')
        if len(self.phone('status').get('contacts', [])) != 2:
            raise Failure('contatos ausentes')
        print('PASS: históricos separados com os dois contatos simultâneos', flush=True)
        self.phase = 'reinício da sonda e reenvio com ambos contatos'
        print('ETAPA: reiniciando apenas a sonda', flush=True)
        self.restart_instrumentation()
        self.exchange('linuxa', first, 'Areinicio')
        self.exchange('linuxb', second, 'Breinicio')
        if self.phone('synthetic_distinct_onions', first=first, second=second).get('distinct') is not True:
            raise Failure('identidades onion divergentes após reinício')
        print('PASS: ambos contatos continuaram funcionando após reinício', flush=True)
        self.phase = 'encerramento sintético'
        self.phone('end', relation=first)
        self.phone('end', relation=second)
        self.host_for('linuxa', 'end', relation=first)
        self.host_for('linuxb', 'end', relation=second)
        print('PASS: relações sintéticas encerradas', flush=True)


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--adb', required=True)
    parser.add_argument('--serial', required=True)
    parser.add_argument('--apk', type=Path, default=DEFAULT_APK)
    parser.add_argument('--execute', action='store_true')
    args = parser.parse_args()
    if not args.execute:
        parser.error('passe --execute para executar exclusivamente na sonda isolada')
    test = MultiRunner(args.adb, args.serial, args.apk)
    try:
        test.run()
    except (Failure, OSError, ValueError, KeyError, BrokenPipeError) as exc:
        print('FALHA na etapa ' + test.phase + ': ' + (str(exc) if isinstance(exc, Failure) else type(exc).__name__), file=sys.stderr)
        sys.exit(1)
    finally:
        test.close()
