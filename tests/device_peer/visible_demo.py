#!/usr/bin/env python3
"""Visible synthetic Android/Linux Tor demo; never deletes user data.

Creates one clearly labelled test contact. Invitation, fingerprints and UI tree
are used only in memory; the synthetic invite temporarily appears in adb argv.
The Linux peer is temporary and becomes unavailable when this script exits.
"""
import argparse
import hashlib
import re
import sys
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from galaxy_test import Failure, Test

DEVICE_ALIAS = 'Teste Linux'
HOST_TEXT = 'Ola do Linux, conexao de teste estabelecida.'
PHONE_TEXT = 'Ola do Galaxy, mensagem de teste recebida.'


def input_chunks(test, text):
    if not re.fullmatch(r'[A-Za-z0-9_:=-]+', text):
        raise Failure('entrada sintética inválida')
    for start in range(0, len(text), 100):
        test.require_unlocked()
        if not test.app_is_focused():
            raise Failure('o aplicativo perdeu o foco; entrada interrompida')
        test.device('shell', 'input', 'text', text[start:start + 100], timeout=60)


def input_message(test, text):
    if not re.fullmatch(r'[A-Za-z0-9 ,.!]+', text):
        raise Failure('mensagem sintética inválida')
    test.require_unlocked()
    if not test.app_is_focused():
        raise Failure('o aplicativo perdeu o foco; entrada interrompida')
    test.device('shell', 'input', 'text', text.replace(' ', '%s'), timeout=60)


def run(test, hold_seconds):
    test.enable_stay_awake()
    invite, relation = test.prepare_peer(nickname=DEVICE_ALIAS)
    test.phase = 'interface do aplicativo'
    test.wait_unlocked()
    test.launch()
    test.wait_node(text='Aceitar convite', timeout=90)
    # Only check for the reserved label. Other contacts are not opened or altered.
    nodes = test.nodes()
    if any(n.get('text', '').startswith(DEVICE_ALIAS + '  ·  ') for n in nodes):
        raise Failure('já existe uma conversa com o apelido reservado para o teste')
    test.phase = 'aceitação do convite sintético'
    test.tap(test.wait_node(text='Aceitar convite'))
    test.tap(test.wait_node(hint='Como você aparecerá para o contato'))
    input_message(test, 'Galaxy Ensaio')
    test.tap(test.wait_node(hint='Cole o convite recebido'))
    input_chunks(test, invite)
    # Do not print the UI tree, the invite, or even its fingerprint/hash.
    nodes = test.nodes()
    matches = [n.get('text', '') for n in nodes if n.get('class') == 'android.widget.EditText'
               and n.get('text', '').startswith('privmsg1:')]
    if len(matches) != 1 or hashlib.sha256(matches[0].encode()).digest() != hashlib.sha256(invite.encode()).digest():
        raise Failure('texto do convite sintético incompleto; aceite não acionado')
    matches = None
    nodes = None
    invite = None
    test.tap(test.wait_node(text='Aceitar'))
    test.created_relation = True
    test.wait_node(text='Comparar fingerprints', enabled=True, timeout=300)
    print('PASS: convite sintético aceito; contato Teste Linux criado.', flush=True)
    test.phase = 'comparação bilateral das fingerprints sintéticas'
    peer = test.wait_peer(relation, lambda value: bool(value.get('peer_fingerprint')), timeout=300)
    test.tap(test.wait_node(text='Comparar fingerprints', enabled=True))
    nodes = test.nodes()
    strings = '\n'.join(n.get('text', '') for n in nodes)
    found = re.search(r'Sua fingerprint:\s*([A-F0-9]{40,64}).*?Fingerprint do contato:\s*([A-F0-9]{40,64})', strings, re.S)
    if not found or found.group(1) != peer['peer_fingerprint'] or found.group(2) != peer['local_fingerprint']:
        raise Failure('fingerprints sintéticas não coincidem; confirmação recusada')
    nodes = strings = found = peer = None
    test.call('confirm_fingerprints', relation=relation)
    test.tap(test.wait_node(text='Comparei as duas'))
    test.wait_node(text='Enviar', enabled=True, timeout=300)
    test.wait_peer(relation, lambda value: value.get('local_verified') and value.get('peer_verified'), timeout=300)
    print('PASS: fingerprints sintéticas comparadas e confirmadas nos dois lados.', flush=True)
    test.phase = 'mensagem do Galaxy ao Linux'
    test.tap(test.wait_node(hint='Escreva uma mensagem'))
    input_message(test, PHONE_TEXT)
    test.tap(test.wait_node(text='Enviar', enabled=True))
    test.wait_peer(relation, lambda value: any(m.get('direction') == 'in' and m.get('text') == PHONE_TEXT for m in value.get('messages', [])), timeout=300)
    test.wait_node(text='Entregue', timeout=300)
    print('PASS: Galaxy enviou; Linux recebeu e confirmou.', flush=True)
    test.phase = 'mensagem do Linux ao Galaxy'
    test.call('send_message', relation=relation, text=HOST_TEXT)
    test.wait_node(text=HOST_TEXT, timeout=300)
    test.wait_peer(relation, lambda value: any(m.get('direction') == 'out' and m.get('text') == HOST_TEXT and m.get('delivery') == 'delivered' for m in value.get('messages', [])), timeout=300)
    print('PASS: Linux enviou; Galaxy recebeu e confirmou.', flush=True)
    print('A conversa sintética permanecerá no aplicativo. O peer Linux é temporário.', flush=True)
    if hold_seconds:
        print('Mantendo o peer de teste ativo por até %d segundos.' % hold_seconds, flush=True)
        deadline = time.monotonic() + hold_seconds
        while time.monotonic() < deadline:
            time.sleep(min(5, deadline - time.monotonic()))


def main():
    p = argparse.ArgumentParser(description='Demonstração visível com peer Linux temporário e dados sintéticos.')
    p.add_argument('--adb', required=True)
    p.add_argument('--serial', required=True)
    p.add_argument('--hold-seconds', type=int, default=0)
    p.add_argument('--stay-awake-usb', action='store_true')
    args = p.parse_args()
    if not 0 <= args.hold_seconds <= 3600:
        p.error('hold-seconds deve ficar entre 0 e 3600')
    test = Test(args.adb, args.serial, stay_awake_usb=args.stay_awake_usb)
    try:
        run(test, args.hold_seconds)
        return 0
    except (Failure, OSError, ValueError, KeyError, BrokenPipeError) as exc:
        print('FALHA na etapa ' + test.phase + ': ' + (str(exc) if isinstance(exc, Failure) else type(exc).__name__), file=sys.stderr)
        if test.created_relation:
            print('A relação sintética pode permanecer no aplicativo; nenhum dado foi apagado.', file=sys.stderr)
        return 1
    finally:
        test.close()

if __name__ == '__main__':
    raise SystemExit(main())
