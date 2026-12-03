#!/usr/bin/env python3
"""Run only the isolated synthetic-key probe; never accesses the real app."""
import argparse
import re
import secrets
import subprocess
import sys
import time
from pathlib import Path

parser=argparse.ArgumentParser()
parser.add_argument('--adb',required=True)
parser.add_argument('--serial',required=True)
parser.add_argument('--execute',action='store_true')
args=parser.parse_args()
if not args.execute: parser.error('passe --execute para executar a sonda isolada')
root=Path(__file__).resolve().parents[3]
package='one.gentoober.gpgpassprobe'
installed=False;rid=secrets.token_hex(8)
def command(*values,timeout=60,check=True):
    result=subprocess.run([args.adb,'-s',args.serial,*values],stdout=subprocess.PIPE,stderr=subprocess.PIPE,text=True,timeout=timeout)
    if check and result.returncode: raise RuntimeError('ADB recusou '+values[0])
    return result.stdout
try:
    details=command('shell','dumpsys','package',package,check=False)
    if re.search(r'(?m)^\s*Package \['+re.escape(package)+r'\]',details): raise RuntimeError('pacote de teste preexistente; preservado')
    if 'Unable to find package' not in details and 'not found' not in details.lower(): raise RuntimeError('ausência global do pacote não confirmada')
    if any(line.strip()=='package:'+package for line in command('shell','pm','list','packages','--user','0',package).splitlines()): raise RuntimeError('pacote de teste preexistente; preservado')
    command('install','--no-incremental',str(root/'dist/gpg-protection-test-only.apk'),timeout=180);installed=True
    command('shell','am','start','-n',package+'/one.gentoober.privmsg.GpgPassProbe','-e','run_id',rid)
    deadline=time.monotonic()+360;reported=set()
    while time.monotonic()<deadline:
        output=command('logcat','-d','-s','PrivmsgGpgPass:I','*:S')
        for line in output.splitlines():
            if 'RUN='+rid+' ' not in line: continue
            phase=line.split('RUN='+rid+' ',1)[1].strip()
            if phase not in reported: print(phase,flush=True);reported.add(phase)
            if phase.startswith('FINAL PASS'): sys.exit(0)
            if phase.startswith('FINAL FAIL'): raise RuntimeError('sonda falhou')
        time.sleep(2)
    raise RuntimeError('tempo de sonda excedido')
except (OSError,RuntimeError,subprocess.TimeoutExpired) as error:
    print('FALHA:',str(error),file=sys.stderr,flush=True);sys.exit(1)
finally:
    if installed:
        try: print('Remoção da sonda:',command('uninstall',package).strip(),flush=True)
        except Exception: print('Falha ao remover sonda sintética; investigar',file=sys.stderr,flush=True)
