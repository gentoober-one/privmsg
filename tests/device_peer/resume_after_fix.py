#!/usr/bin/env python3
"""Remove only the explicitly attested synthetic blocked relation, then repeat E2E.

This script does not install APKs or clear/uninstall app data. It never prints or
persists UI trees, message text, invitations, fingerprints or relation IDs.
"""
import argparse
import subprocess
import sys
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from galaxy_test import Test, Failure, PACKAGE

EXPECTED = 'ParEnsaio  ·  Bloqueado'


def main():
    parser = argparse.ArgumentParser(description='Retomar teste sintético do Galaxy após correção.')
    parser.add_argument('--adb', required=True)
    parser.add_argument('--serial', required=True)
    parser.add_argument('--confirm-synthetic-relation', action='store_true',
                        help='confirmar que ParEnsaio bloqueado foi criado pelo teste desta sessão')
    args = parser.parse_args()
    if not args.confirm_synthetic_relation:
        print('FALHA: confirmação explícita da relação sintética é obrigatória.', file=sys.stderr)
        return 2
    test = Test(args.adb, args.serial, resume_empty_test_profile=True, stay_awake_usb=True)
    stage = 'verificação da relação sintética'
    result = 1
    try:
        test.require_unlocked()
        test.enable_stay_awake()
        test.launch()
        deadline = time.monotonic() + 60
        while time.monotonic() < deadline:
            nodes = test.nodes()
            if test.find(nodes, text='Criar convite') and test.find(nodes, text='Aceitar convite'):
                break
            time.sleep(3)
        else:
            raise Failure('tela de conversas indisponível')
        # Only the explicitly named blocked test relationship may be touched.
        rows = [n.get('text', '') for n in nodes if n.get('class') == 'android.widget.Button' and '  ·  ' in n.get('text', '')]
        if len(rows) != 1 or rows[0] != EXPECTED:
            raise Failure('não foi possível confirmar que existe apenas a relação sintética bloqueada')
        target = test.find(nodes, text=EXPECTED, klass='android.widget.Button')
        if not target:
            raise Failure('relação sintética bloqueada não está visível')
        test.tap(target)
        test.wait_node(text='Bloqueado', timeout=60)
        test.tap(test.wait_node(text='Encerrar relação', timeout=60))
        test.wait_node(text='Encerrar relação?', timeout=30)
        test.tap(test.wait_node(text='Confirmar', timeout=30))
        stage = 'encerramento da relação sintética'
        deadline = time.monotonic() + 120
        while time.monotonic() < deadline:
            nodes = test.nodes()
            if test.find(nodes, text='Não foi possível concluir'):
                raise Failure('o aplicativo recusou encerrar a relação sintética')
            if test.find(nodes, text='Nenhuma conversa ainda.'):
                print('PASS: relação sintética anterior encerrada; perfil vazio preservado', flush=True)
                break
            time.sleep(3)
        else:
            raise Failure('encerramento da relação excedeu o tempo')
        # Keep the outer stay-awake lease until the child has fully finished.
        stage = 'novo ensaio ponta a ponta'
        command = [sys.executable, str(Path(__file__).resolve().with_name('galaxy_test.py')),
                   '--adb', args.adb, '--serial', args.serial,
                   '--resume-created-empty-profile', '--stay-awake-usb']
        result = subprocess.run(command, check=False).returncode
    except (Failure, OSError, ValueError) as exc:
        print('FALHA na etapa ' + stage + ': ' + (str(exc) if isinstance(exc, Failure) else type(exc).__name__), file=sys.stderr)
        result = 1
    finally:
        test.close()
    return 1 if test.stay_restore_error else result

if __name__ == '__main__':
    raise SystemExit(main())
