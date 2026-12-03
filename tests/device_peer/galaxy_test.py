#!/usr/bin/env python3
"""Synthetic Galaxy-to-Linux onion test. Does not install APKs or touch existing profiles.

Invitations, fingerprints, the test relation ID, UI trees and synthetic messages stay
in memory. `adb shell input text` exposes a synthetic invitation in argv briefly.
Requires an unlocked device with the updated app installed. No screenshots are taken.
"""
import argparse
import json
import os
import re
import select
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
PACKAGE = 'one.gentoober.privmsg'
ACTIVITY = PACKAGE + '/.MainActivity'
# These are never sent to a real contact; they are distinct from all personal data.
PHONE_TEXT = 'MensagemSinteticaDoTelefone'
HOST_TEXT = 'MensagemSinteticaDoComputador'
HOST_ALIAS = 'ContatoEnsaio'
DEVICE_ALIAS = 'ParEnsaio'

class Failure(Exception):
    pass

class Test:
    def __init__(self, adb, serial, resume_empty_test_profile=False, stay_awake_usb=False):
        self.adb = adb
        self.serial = serial
        self.resume_empty_test_profile = resume_empty_test_profile
        self.stay_awake_usb = stay_awake_usb
        self.stay_original = None
        self.stay_written = None
        self.stay_restore_error = False
        self.peer_name = 'linux'
        self.peer = None
        self.created_relation = False
        self.phase = 'inicialização'

    def device(self, *args, timeout=40):
        try:
            proc = subprocess.run([self.adb, '-s', self.serial, *args], stdout=subprocess.PIPE,
                                  stderr=subprocess.PIPE, timeout=timeout, check=False)
        except (OSError, subprocess.TimeoutExpired) as e:
            raise Failure('ADB indisponível') from e
        if proc.returncode:
            # Do not echo argv, outputs, text, IDs, invitation, or personal data.
            raise Failure('comando ADB recusado')
        return proc.stdout.decode('utf-8', 'replace')

    def enable_stay_awake(self):
        if not self.stay_awake_usb:
            return
        battery = self.device('shell', 'dumpsys', 'battery')
        if not re.search(r'(?mi)^\s*USB powered:\s*true\s*$', battery):
            raise Failure('o aparelho não está recebendo energia USB')
        old = self.device('shell', 'settings', 'get', 'global', 'stay_on_while_plugged_in').strip()
        if old != 'null' and not re.fullmatch(r'\d+', old):
            raise Failure('configuração de tela anterior inválida')
        old_value = 0 if old == 'null' else int(old)
        new = str(old_value | 2)  # USB only; preserve other pre-existing flags.
        if old != new:
            self.stay_original, self.stay_written = old, new
            self.device('shell', 'settings', 'put', 'global', 'stay_on_while_plugged_in', new)
            if self.device('shell', 'settings', 'get', 'global', 'stay_on_while_plugged_in').strip() != new:
                raise Failure('não foi possível manter a tela ativa durante o teste')

    def restore_stay_awake(self):
        if self.stay_written is None:
            return
        try:
            current = self.device('shell', 'settings', 'get', 'global', 'stay_on_while_plugged_in').strip()
            if current != self.stay_written:
                print('Configuração de tela foi alterada externamente; preservada.', file=sys.stderr)
                return
            if self.stay_original == 'null':
                self.device('shell', 'settings', 'delete', 'global', 'stay_on_while_plugged_in')
            else:
                self.device('shell', 'settings', 'put', 'global', 'stay_on_while_plugged_in', self.stay_original)
            if self.device('shell', 'settings', 'get', 'global', 'stay_on_while_plugged_in').strip() != self.stay_original:
                raise Failure('restauração não confirmada')
            print('Configuração de tela restaurada.', flush=True)
            self.stay_written = None
        except Failure:
            self.stay_restore_error = True
            print('Não foi possível restaurar automaticamente a configuração de tela.', file=sys.stderr)

    def require_unlocked(self):
        # Only boolean lockscreen state is inspected; the dump is never printed or saved.
        raw = self.device('shell', 'dumpsys', 'window', 'policy', timeout=40)
        section = raw.split('KeyguardServiceDelegate', 1)
        if len(section) != 2:
            raise Failure('não foi possível confirmar o estado de bloqueio')
        section = section[1].split('Looper state:', 1)[0]
        if not (re.search(r'(?m)^\s*showing=false\s*$', section) and
                re.search(r'(?m)^\s*inputRestricted=false\s*$', section) and
                re.search(r'(?m)^\s*mIsShowing=false\s*$', section) and
                re.search(r'(?m)^\s*interactiveState=INTERACTIVE_STATE_AWAKE\s*$', section)):
            raise Failure('desbloqueie o aparelho e mantenha a tela ligada')

    def app_is_focused(self):
        raw = self.device('shell', 'dumpsys', 'window', timeout=40)
        current = [line for line in raw.splitlines() if 'mCurrentFocus' in line]
        # Never print other window titles or package names.
        return bool(current and PACKAGE in current[-1])

    def nodes(self):
        self.require_unlocked()
        if not self.app_is_focused():
            raise Failure('abra o Privmsg e mantenha a tela desbloqueada')
        raw = self.device('exec-out', 'uiautomator', 'dump', '/dev/tty', timeout=60)
        begin, end = raw.find('<hierarchy'), raw.rfind('</hierarchy>')
        if begin < 0 or end < 0:
            raise Failure('hierarquia do Privmsg indisponível')
        try:
            return list(ET.fromstring(raw[begin:end + len('</hierarchy>')]).iter('node'))
        except ET.ParseError as e:
            raise Failure('hierarquia inválida') from e

    @staticmethod
    def find(nodes, text=None, hint=None, klass=None, enabled=None):
        texts = (text,) if isinstance(text, str) else text
        for node in nodes:
            if texts is not None and not any(node.get('text', '').casefold() == value.casefold() for value in texts):
                continue
            if hint is not None and node.get('text', '').casefold() != hint.casefold() and node.get('hint', '').casefold() != hint.casefold():
                continue
            if klass is not None and node.get('class') != klass:
                continue
            if enabled is not None and node.get('enabled') != ('true' if enabled else 'false'):
                continue
            bounds = re.fullmatch(r'\[(\d+),(\d+)\]\[(\d+),(\d+)\]', node.get('bounds', ''))
            if bounds:
                x1, y1, x2, y2 = map(int, bounds.groups())
                if x2 > x1 and y2 > y1:
                    return node, ((x1 + x2) // 2, (y1 + y2) // 2)
        return None

    def tap(self, target):
        self.require_unlocked()
        if not self.app_is_focused():
            raise Failure('o Privmsg perdeu o foco; nenhuma ação foi realizada')
        _, (x, y) = target
        self.device('shell', 'input', 'tap', str(x), str(y))

    def wait_node(self, *, text=None, hint=None, klass=None, enabled=None, timeout=180):
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            target = self.find(self.nodes(), text=text, hint=hint, klass=klass, enabled=enabled)
            if target:
                return target
            time.sleep(3)
        raise Failure('etapa da interface excedeu o tempo')

    def enter(self, text):
        # The invitation is generated for this test and is never printed or saved.
        if not re.fullmatch(r'[A-Za-z0-9_:=-]+', text):
            raise Failure('entrada de teste inválida')
        for i in range(0, len(text), 120):
            self.require_unlocked()
            if not self.app_is_focused():
                raise Failure('o Privmsg perdeu o foco; entrada interrompida')
            self.device('shell', 'input', 'text', text[i:i+120], timeout=60)

    def call(self, action, **kwargs):
        request = {'peer': self.peer_name, 'action': action, 'args': kwargs}
        self.peer.stdin.write(json.dumps(request, separators=(',', ':')) + '\n')
        self.peer.stdin.flush()
        readable, _, _ = select.select([self.peer.stdout], [], [], 240)
        if not readable:
            raise Failure('peer Linux ou Tor excedeu o tempo')
        line = self.peer.stdout.readline()
        if not line:
            raise Failure('peer Linux encerrou inesperadamente')
        try:
            value = json.loads(line)
        except ValueError as e:
            raise Failure('resposta inválida do peer Linux') from e
        if value.get('ok') is not True:
            raise Failure('ação recusada pelo peer Linux')
        return value

    def wait_peer(self, relation, predicate, timeout=240):
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            value = self.call('get_conversation', relation=relation)
            if predicate(value):
                return value
            time.sleep(3)
        raise Failure('conexão ou confirmação excedeu o tempo')

    def launch(self):
        self.require_unlocked()
        self.device('shell', 'am', 'start', '-n', ACTIVITY, timeout=60)
        deadline = time.monotonic() + 60
        while time.monotonic() < deadline:
            if self.app_is_focused():
                return
            time.sleep(2)
        raise Failure('abra o Privmsg e mantenha a tela desbloqueada')

    def prepare_peer(self, nickname=HOST_ALIAS):
        self.peer = subprocess.Popen([str(ROOT / 'tests/device_peer/run.sh')], cwd=ROOT,
                                     stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                                     stderr=subprocess.DEVNULL, text=True, bufsize=1)
        self.phase = 'convite sintético e Tor'
        for attempt in range(1, 4):
            self.peer_name = 'linux' + str(attempt)
            try:
                self.call('create_profile')
                invite = self.call('create_invite', alias=DEVICE_ALIAS, nickname=nickname)['invite']
                break
            except Failure:
                if attempt == 3:
                    raise
                print('Aguardando rede Tor; repetindo com outro perfil Linux sintético.', flush=True)
                time.sleep(5)
        contacts = self.call('status').get('contacts', [])
        if len(contacts) != 1:
            raise Failure('perfil de teste inválido')
        print('Peer Tor Linux pronto; aguardando Galaxy desbloqueado.', flush=True)
        return invite, contacts[0]['id']

    def wait_unlocked(self, timeout=600):
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            try:
                self.require_unlocked()
                return
            except Failure:
                time.sleep(4)
        raise Failure('desbloqueio excedeu o tempo')

    def run(self):
        self.phase = 'configuração temporária da tela'
        self.enable_stay_awake()
        if self.stay_awake_usb:
            print('Tela ativa enquanto conectado por USB; valor anterior será restaurado.', flush=True)
        # With explicitly attested synthetic profile, bootstrap Linux first, then
        # wait for unlock while retaining the invite solely in process memory.
        if self.resume_empty_test_profile:
            invite, relation = self.prepare_peer()
            self.phase = 'aguardando desbloqueio do Galaxy'
            self.wait_unlocked()
        self.phase = 'verificação de perfil preexistente'
        self.launch()
        # Never enter or delete an existing user profile; no pm clear/uninstall.
        deadline = time.monotonic() + 60
        while time.monotonic() < deadline:
            nodes = self.nodes()
            create = self.find(nodes, text='Criar perfil')
            existing = self.find(nodes, text='Criar convite') or self.find(nodes, text='Aceitar convite')
            if existing:
                if self.resume_empty_test_profile and self.find(nodes, text='Nenhuma conversa ainda.'):
                    create = None
                    break
                raise Failure('perfil preexistente detectado; teste cancelado sem alterá-lo')
            if create:
                if self.resume_empty_test_profile:
                    raise Failure('perfil sintético esperado não está presente')
                break
            time.sleep(3)
        else:
            raise Failure('não foi possível verificar se já existe perfil')
        self.phase = 'criação de perfil sintético'
        if create:
            self.tap(create)
            self.wait_node(text='Aceitar convite', timeout=90)
        if not self.resume_empty_test_profile:
            invite, relation = self.prepare_peer()
        self.phase = 'aceitação de convite sintético'
        self.tap(self.wait_node(text='Aceitar convite'))
        self.tap(self.wait_node(hint='Como você aparecerá para o contato'))
        self.enter(DEVICE_ALIAS)
        self.tap(self.wait_node(hint='Cole o convite recebido'))
        self.enter(invite)
        # Drop the only Python reference before touching any diagnostics or screen trees.
        invite = None
        self.tap(self.wait_node(text='Aceitar'))
        self.created_relation = True  # Only this synthetic relation can be cleaned up.
        self.wait_node(text='Comparar fingerprints', enabled=True, timeout=240)
        self.phase = 'verificação bilateral'
        remote = self.wait_peer(relation, lambda v: bool(v.get('peer_fingerprint')))
        self.tap(self.wait_node(text='Comparar fingerprints', enabled=True))
        nodes = self.nodes()
        strings = '\n'.join(n.get('text', '') for n in nodes)
        found = re.search(r'Sua fingerprint:\s*([A-F0-9]{40,64}).*?Fingerprint do contato:\s*([A-F0-9]{40,64})', strings, re.S)
        if not found or found.group(1) != remote['peer_fingerprint'] or found.group(2) != remote['local_fingerprint']:
            raise Failure('fingerprints não coincidem; confirmação recusada')
        self.call('confirm_fingerprints', relation=relation)
        self.tap(self.wait_node(text='Comparei as duas'))
        self.wait_node(text='Enviar', enabled=True, timeout=240)
        self.wait_peer(relation, lambda v: v.get('local_verified') and v.get('peer_verified'))
        print('PASS: confirmação bilateral de fingerprints sintéticas', flush=True)
        self.phase = 'mensagem e recibo do telefone'
        self.tap(self.wait_node(hint='Escreva uma mensagem'))
        self.enter(PHONE_TEXT)
        self.tap(self.wait_node(text='Enviar', enabled=True))
        self.wait_peer(relation, lambda v: any(m.get('direction') == 'in' and m.get('text') == PHONE_TEXT for m in v.get('messages', [])))
        self.wait_node(text='Entregue', timeout=180)
        # Allow confirmations and in-flight attempts to settle before dropping one receipt.
        time.sleep(8)
        print('PASS: telefone enviou mensagem ao peer Tor real', flush=True)
        self.phase = 'recibo perdido e persistência após reinício'
        # Prevent the host from transmitting until the exact queued ciphertext is
        # identified; then drop only its receipt, never a confirmation response.
        self.call('hold_network')
        self.call('send_message', relation=relation, text=HOST_TEXT)
        queued = self.call('get_conversation', relation=relation)
        matches = [m for m in queued.get('messages', []) if m.get('direction') == 'out' and m.get('text') == HOST_TEXT and m.get('cipher')]
        if len(matches) != 1:
            raise Failure('fila sintética não está disponível')
        cipher = matches[0]['cipher']
        self.call('release_and_drop', cipher=cipher)
        cipher = None
        deadline = time.monotonic() + 180
        while time.monotonic() < deadline:
            nodes = self.nodes()
            if any(HOST_TEXT in n.get('text', '') for n in nodes):
                break
            time.sleep(4)
        else:
            raise Failure('telefone não recebeu a mensagem sintética')
        # Observe that the one synthetic receipt was actually dropped without
        # calling get_conversation (which would schedule a retransmission).
        deadline = time.monotonic() + 120
        while time.monotonic() < deadline:
            if self.call('drop_status').get('lost'):
                break
            time.sleep(3)
        else:
            raise Failure('perda sintética de recibo não foi observada')
        # Stop only the test app; do not clear app data or touch other packages.
        self.device('shell', 'am', 'force-stop', PACKAGE)
        self.launch()
        self.tap(self.wait_node(text=(HOST_ALIAS + '  ·  Contato verificado',
                                      HOST_ALIAS + '  ·  Aguardando conexão'), timeout=180))
        self.wait_peer(relation, lambda v: any(m.get('direction') == 'out' and m.get('text') == HOST_TEXT and m.get('delivery') == 'delivered' for m in v.get('messages', [])), timeout=300)
        nodes = self.nodes()
        count = sum(HOST_TEXT in n.get('text', '') for n in nodes)
        if count != 1:
            raise Failure('persistência ou deduplicação não verificada')
        print('PASS: recibo autenticado, reinício e ausência de duplicata', flush=True)
        self.phase = 'remoção da relação sintética'
        self.tap(self.wait_node(text='Encerrar relação'))
        self.tap(self.wait_node(text='Confirmar'))
        self.wait_node(text='Nenhuma conversa ainda.', timeout=120)
        self.created_relation = False
        self.call('end', relation=relation)
        print('PASS: relação sintética encerrada', flush=True)

    def close(self):
        self.restore_stay_awake()
        if self.peer is not None:
            if self.peer.stdin:
                self.peer.stdin.close()
            try:
                self.peer.wait(timeout=15)
            except subprocess.TimeoutExpired:
                self.peer.terminate()
                try:
                    self.peer.wait(timeout=10)
                except subprocess.TimeoutExpired:
                    self.peer.kill()
                    self.peer.wait()


def main():
    parser = argparse.ArgumentParser(description='Teste sintético entre um Android e peer Tor Linux.')
    parser.add_argument('--adb', required=True, help='caminho absoluto para adb ou adb.exe')
    parser.add_argument('--serial', required=True, help='serial do Galaxy explicitamente selecionado')
    parser.add_argument('--resume-created-empty-profile', action='store_true',
                        help='somente se o operador confirmou que o perfil vazio foi criado por este mesmo ensaio')
    parser.add_argument('--stay-awake-usb', action='store_true',
                        help='manter tela ligada durante USB; restaurar valor prévio ao encerrar')
    args = parser.parse_args()
    test = Test(args.adb, args.serial, args.resume_created_empty_profile, args.stay_awake_usb)
    result = 0
    try:
        test.run()
    except (Failure, OSError, ValueError, KeyError, BrokenPipeError) as e:
        print('FALHA na etapa ' + test.phase + ': ' + (str(e) if isinstance(e, Failure) else type(e).__name__), file=sys.stderr)
        if test.created_relation:
            print('A relação sintética pode permanecer no app; nenhum dado foi apagado automaticamente.', file=sys.stderr)
        result = 1
    finally:
        test.close()
    return 1 if test.stay_restore_error else result

if __name__ == '__main__':
    raise SystemExit(main())
