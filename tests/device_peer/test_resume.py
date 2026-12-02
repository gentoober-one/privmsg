"""Host-only checks: test cleanup refuses non-synthetic or ambiguous relations."""
import contextlib
import io
import sys
import unittest
from pathlib import Path
from unittest.mock import patch
from xml.etree.ElementTree import Element

sys.path.insert(0, str(Path(__file__).resolve().parent))
import resume_after_fix as resume
from galaxy_test import Test


def node(text, klass='android.widget.Button'):
    return Element('node', {'text': text, 'class': klass, 'bounds': '[0,0][20,20]', 'enabled': 'true'})


class FakeTest:
    contact_rows = []
    instances = []
    def __init__(self, *args, **kwargs):
        self.taps = []
        self.ended = False
        self.closed = False
        self.stay_restore_error = False
        self.__class__.instances.append(self)
    def require_unlocked(self): pass
    def enable_stay_awake(self): pass
    def launch(self): pass
    def close(self): self.closed = True
    def nodes(self):
        if self.ended:
            return [node('Nenhuma conversa ainda.', 'android.widget.TextView')]
        return [node('Criar convite'), node('Aceitar convite')] + [node(x) for x in self.contact_rows]
    find = staticmethod(Test.find)
    def tap(self, target):
        label = target[0].get('text')
        self.taps.append(label)
        if label == 'Confirmar': self.ended = True
    def wait_node(self, text, timeout=None):
        return (node(text), (10,10))


class ResumeSafetyTest(unittest.TestCase):
    def invoke(self, rows, *, confirmed=True, restore_failure=False):
        FakeTest.contact_rows = rows
        FakeTest.instances = []
        args = ['resume_after_fix.py', '--adb', '/fake/adb', '--serial', 'synthetic']
        if confirmed: args += ['--confirm-synthetic-relation']
        class Result: returncode = 0
        def run_child(*_args, **_kwargs):
            if not FakeTest.instances or FakeTest.instances[0].closed:
                raise AssertionError('stay-awake lease closed before child finished')
            return Result()
        with patch.object(sys, 'argv', args), patch.object(resume, 'Test', FakeTest), \
             patch.object(resume.subprocess, 'run', side_effect=run_child) as child, \
             contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(io.StringIO()):
            result = resume.main()
        return result, FakeTest.instances, child

    def test_explicit_confirmation_required(self):
        result, instances, child = self.invoke(['ParEnsaio  ·  Bloqueado'], confirmed=False)
        self.assertEqual(result, 2); self.assertEqual(instances, []); child.assert_not_called()

    def test_other_or_multiple_contacts_never_touched(self):
        for rows in [['Outro  ·  Bloqueado'], ['ParEnsaio  ·  Bloqueado', 'Outro  ·  Bloqueado'], ['ParEnsaio  ·  Aguardando conexão']]:
            result, instances, child = self.invoke(rows)
            self.assertEqual(result, 1); self.assertEqual(instances[0].taps, []); self.assertTrue(instances[0].closed); child.assert_not_called()

    def test_only_exact_synthetic_contact_is_closed(self):
        result, instances, child = self.invoke(['ParEnsaio  ·  Bloqueado'])
        self.assertEqual(result, 0)
        self.assertEqual(instances[0].taps, ['ParEnsaio  ·  Bloqueado', 'Encerrar relação', 'Confirmar'])
        self.assertTrue(instances[0].closed); child.assert_called_once()
        self.assertIn('--resume-created-empty-profile', child.call_args.args[0])

if __name__ == '__main__':
    unittest.main()
