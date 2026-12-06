#!/usr/bin/env python3
"""Synthetic process/lock tests; no app identities, keys, or Tor network."""
import fcntl
import os
import signal
import subprocess
import sys
import tempfile
import time
from pathlib import Path

launcher = os.path.abspath(sys.argv[1])
parent_code = '''import subprocess, sys, time
child = subprocess.Popen([sys.argv[1], sys.argv[2], "/bin/sleep", "60"])
print(child.pid, flush=True)
time.sleep(60)
'''
with tempfile.TemporaryDirectory(prefix='privmsg-supervisor-lock-') as tmp:
    lock = str(Path(tmp) / 'runtime.lock')
    parent = subprocess.Popen([sys.executable, '-c', parent_code, launcher, lock], stdout=subprocess.PIPE, text=True)
    child = None
    try:
        child = int(parent.stdout.readline().strip())
        # Wait until exec completed: this also proves the parent-death signal
        # and lock were established before killing the supervisor parent.
        end = time.monotonic() + 5
        while time.monotonic() < end:
            try:
                if os.readlink('/proc/%d/exe' % child) == os.path.realpath('/bin/sleep'):
                    break
            except (FileNotFoundError, ProcessLookupError):
                pass
            time.sleep(.02)
        else:
            raise AssertionError('launcher não executou o programa')
        with open(lock, 'r+') as file:
            try:
                fcntl.lockf(file, fcntl.LOCK_EX | fcntl.LOCK_NB)
            except BlockingIOError:
                pass
            else:
                raise AssertionError('lock não foi mantido após exec')
        if subprocess.check_output(['java', '-cp', sys.argv[2], 'LockProbe', lock], text=True) != 'busy':
            raise AssertionError('Java não identificou o lock do subprocesso')
        competing = subprocess.run([launcher, lock, '/bin/true'], timeout=5, stdout=subprocess.PIPE, stderr=subprocess.PIPE)
        if competing.returncode == 0:
            raise AssertionError('segundo processo conseguiu usar o mesmo estado')
        parent.kill()
        parent.wait(timeout=5)
        end = time.monotonic() + 5
        while time.monotonic() < end:
            try:
                state = Path('/proc/%d/stat' % child).read_text().split()[2]
                if state == 'Z':
                    break
            except (FileNotFoundError, ProcessLookupError):
                break
            time.sleep(.05)
        else:
            raise AssertionError('subprocesso sobreviveu à morte do pai')
        with open(lock, 'r+') as file:
            fcntl.lockf(file, fcntl.LOCK_EX | fcntl.LOCK_NB)
        if subprocess.check_output(['java', '-cp', sys.argv[2], 'LockProbe', lock], text=True) != 'free':
            raise AssertionError('Java não conseguiu bloquear o estado após encerramento')
        bad = subprocess.run([launcher, '-', 'not-an-absolute-path'], timeout=5, stdout=subprocess.PIPE, stderr=subprocess.PIPE)
        if bad.returncode == 0 or bad.stdout or bad.stderr:
            raise AssertionError('launcher aceitou comando inválido')
        reported = subprocess.Popen([launcher, lock, '/bin/true'], env=dict(os.environ, PRIVMSG_REPORT_CHILD_PID='1'),
                                    stdout=subprocess.PIPE, text=True)
        output, _ = reported.communicate(timeout=5)
        if reported.returncode or output.strip() != f'privmsg-child {reported.pid}':
            raise AssertionError('PID do supervisor não corresponde ao filho')
        print('PASS: lock exclusivo após exec, encerramento após SIGKILL e recusa de caminho inválido')
    finally:
        if parent.poll() is None:
            parent.kill()
            parent.wait()
        if child is not None:
            try:
                os.kill(child, signal.SIGKILL)
            except ProcessLookupError:
                pass
