#!/usr/bin/env python3
"""Real relay test; installs and removes one test-only package, without UI."""
import argparse
import os
import re
import select
import shutil
import subprocess
import sys
import tempfile
import time
from pathlib import Path

PACKAGE = 'one.gentoober.nostrprobe'
COMPONENT = PACKAGE + '/one.gentoober.privmsg.NostrDeviceProbe'


def adb(binary, serial, *args, timeout=120, check=True):
    try:
        result = subprocess.run([binary, '-s', serial, *args], stdout=subprocess.PIPE,
                                stderr=subprocess.PIPE, timeout=timeout)
    except (OSError, subprocess.TimeoutExpired) as exc:
        raise RuntimeError('ADB indisponível ou tempo excedido') from exc
    if check and result.returncode:
        raise RuntimeError('comando ADB recusado')
    return result.stdout.decode('utf-8', 'replace')


def instrumentation(binary, serial, phase):
    print('ETAPA:', phase, flush=True)
    process = subprocess.Popen([binary,'-s',serial,'shell','am','instrument','-w','-e','phase',phase,COMPONENT],
                               stdout=subprocess.PIPE,stderr=subprocess.DEVNULL)
    deadline=time.monotonic()+1800
    next_notice=time.monotonic()+45
    pending=b''
    passed=False
    try:
        while True:
            now=time.monotonic()
            if now >= deadline: raise RuntimeError('instrumentação excedeu o tempo')
            if now >= next_notice:
                print('Aguardando etapa sintética e relay...',flush=True)
                next_notice=now+45
            ready,_,_=select.select([process.stdout],[],[],1)
            if not ready:
                if process.poll() is not None: break
                continue
            data=os.read(process.stdout.fileno(),4096)
            if not data: break
            pending+=data
            if len(pending)>16384: raise RuntimeError('resposta excessiva da sonda')
            while b'\n' in pending:
                raw,pending=pending.split(b'\n',1)
                line=raw.decode('utf-8','replace').rstrip('\r')
                # The probe emits only fixed labels, exception classes and synthetic phases.
                if line.startswith(('INSTRUMENTATION_STATUS: phase=','INSTRUMENTATION_RESULT:','INSTRUMENTATION_CODE:')):
                    print(line,flush=True)
                if line == 'INSTRUMENTATION_RESULT: result=PASS: '+phase: passed=True
        if process.wait(timeout=10)!=0: raise RuntimeError('instrumentação recusada')
    finally:
        if process.poll() is None:
            process.terminate()
            try: process.wait(timeout=10)
            except subprocess.TimeoutExpired: process.kill();process.wait()
    if not passed:
        raise RuntimeError('fase ' + phase + ' não passou')


def main(args):
    installed = False
    completed = False
    local_apk = None
    details = adb(args.adb,args.serial,'shell','dumpsys','package',PACKAGE,check=False)
    if re.search(r'(?m)^\s*Package \[' + re.escape(PACKAGE) + r'\]',details):
        raise RuntimeError('pacote de teste preexistente; preservado')
    if 'Unable to find package' not in details and 'not found' not in details.lower():
        raise RuntimeError('não foi possível confirmar ausência global da sonda')
    if not args.apk.is_file(): raise RuntimeError('APK de sonda indisponível')
    try:
        # Windows ADB may not read a WSL UNC path reliably. Copy only the
        # synthetic, public test APK to a unique file in the supplied temp dir.
        with tempfile.NamedTemporaryFile(prefix='privmsg-nostr-probe-', suffix='.apk', dir=args.adb_temp, delete=False) as dest:
            local_apk = Path(dest.name)
            with args.apk.open('rb') as src: shutil.copyfileobj(src,dest)
        adb(args.adb,args.serial,'install','--no-incremental',str(local_apk),timeout=180)
        installed = True
        if args.reads_only:
            instrumentation(args.adb,args.serial,'read')
            print('PASS: confirmação de leitura Nostr e revisão de edição', flush=True)
        elif args.edits_only:
            instrumentation(args.adb,args.serial,'edit')
            print('PASS: edições e recibos Nostr nos dois sentidos', flush=True)
        elif args.voice_only:
            instrumentation(args.adb,args.serial,'voice')
            print('PASS: voz e recibos Nostr nos dois sentidos', flush=True)
        else:
            instrumentation(args.adb,args.serial,'initial')
            print('ETAPA: reiniciando somente o pacote de teste', flush=True)
            adb(args.adb,args.serial,'shell','am','force-stop',PACKAGE)
            instrumentation(args.adb,args.serial,'resume')
            print('PASS: troca Nostr, perda injetada de ACK, reinício e deduplicação', flush=True)
        completed = True
    finally:
        if installed and args.keep_on_failure and not completed:
            print('Sonda isolada preservada temporariamente para diagnóstico.',flush=True)
        elif installed:
            try:
                adb(args.adb,args.serial,'uninstall',PACKAGE,timeout=180)
                print('Sonda isolada removida.',flush=True)
            except RuntimeError:
                print('ATENÇÃO: não foi possível remover a sonda isolada; verifique apenas ' + PACKAGE, file=sys.stderr,flush=True)
        if local_apk is not None:
            local_apk.unlink(missing_ok=True)


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--adb', required=True)
    parser.add_argument('--serial', required=True)
    parser.add_argument('--apk', type=Path, required=True)
    parser.add_argument('--adb-temp', type=Path, required=True, help='diretório temporário acessível pelo ADB host, como o Temp do Windows')
    parser.add_argument('--execute', action='store_true', help='instala e remove apenas a sonda isolada')
    focused = parser.add_mutually_exclusive_group()
    focused.add_argument('--edits-only', action='store_true', help='exercita apenas convites, mensagens e edições')
    focused.add_argument('--voice-only', action='store_true', help='exercita convites, mensagens, edições e voz')
    focused.add_argument('--reads-only', action='store_true', help='exercita confirmação de leitura em mensagens e edições')
    parser.add_argument('--keep-on-failure', action='store_true', help='preserva a sonda instalada em caso de falha para diagnóstico manual')
    args = parser.parse_args()
    if not args.execute: parser.error('passe --execute para iniciar')
    try: main(args)
    except (RuntimeError,OSError,ValueError) as exc:
        print('FALHA:', str(exc) if isinstance(exc,RuntimeError) else type(exc).__name__,file=sys.stderr)
        sys.exit(1)
