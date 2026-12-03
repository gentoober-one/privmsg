#!/usr/bin/env python3
"""Negative client-auth probe for a running synthetic C Tor device peer.

Reads the target synthetic onion from the peer's private test directory; never
prints an onion, credential or Tor logs. The tested Tor instance and its test
credentials are created solely in tmpfs and removed after exit.
"""
import argparse
import base64
import os
import re
import signal
import socket
import subprocess
import tempfile
import time
import sys
from pathlib import Path
from cryptography.hazmat.primitives import serialization
from cryptography.hazmat.primitives.asymmetric.x25519 import X25519PrivateKey


def readexact(sock, count):
    data=b''
    while len(data)<count:
        piece=sock.recv(count-len(data))
        if not piece:
            raise RuntimeError('SOCKS interrompido')
        data+=piece
    return data


def refused(port, onion):
    with socket.create_connection(('127.0.0.1',port),timeout=20) as sock:
        sock.settimeout(120)
        sock.sendall(b'\x05\x01\x00')
        if readexact(sock,2)!=b'\x05\x00':
            raise RuntimeError('SOCKS indisponível')
        target=onion.encode('ascii')
        sock.sendall(b'\x05\x01\x00\x03'+bytes([len(target)])+target+b'\x00\x50')
        version, result, reserved=readexact(sock,3)
        if version!=5 or reserved!=0:
            raise RuntimeError('resposta SOCKS inválida')
        return result!=0


def main(peer_dir=None, target=None):
    if target is None:
        candidates=list(Path(peer_dir).glob('linux/tor-*/clients/peer.auth_private'))
        if len(candidates)!=1:
            raise RuntimeError('credencial sintética de referência indisponível')
        target=candidates[0].read_text(encoding='ascii').split(':',1)[0]+'.onion'
    if not re.fullmatch(r'[a-z2-7]{55}d\.onion',target):
        raise RuntimeError('onion sintético inválido')
    with tempfile.TemporaryDirectory(prefix='privmsg-noauth-',dir='/dev/shm') as tmp:
        root=Path(tmp); data=root/'data'; auth=root/'auth'
        data.mkdir(mode=0o700); auth.mkdir(mode=0o700)
        with socket.socket() as reserve:
            reserve.bind(('127.0.0.1',0)); port=reserve.getsockname()[1]
        config=root/'torrc'; log=root/'tor.log'
        config.write_text('SocksPort 127.0.0.1:'+str(port)+'\nDataDirectory '+str(data)+'\nClientOnionAuthDir '+str(auth)+'\nAvoidDiskWrites 1\nLog notice file '+str(log)+'\n',encoding='ascii')
        tor=subprocess.Popen(['tor','-f',str(config)],stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
        try:
            limit=time.monotonic()+240
            while time.monotonic()<limit:
                if tor.poll() is not None: raise RuntimeError('Tor da sonda parou')
                if log.exists() and 'Bootstrapped 100%' in log.read_text(errors='replace'): break
                time.sleep(1)
            else: raise RuntimeError('Tor da sonda não inicializou')
            if not refused(port,target): raise RuntimeError('acesso sem credencial foi aceito')
            print('PASS: sem credencial não alcançou o onion',flush=True)
            key=X25519PrivateKey.generate().private_bytes(serialization.Encoding.Raw,serialization.PrivateFormat.Raw,serialization.NoEncryption())
            wrong=base64.b32encode(key).decode('ascii').rstrip('=')
            entry=auth/'wrong.auth_private'; entry.write_text(target[:-6]+':descriptor:x25519:'+wrong+'\n',encoding='ascii'); entry.chmod(0o600)
            os.kill(tor.pid,signal.SIGHUP); time.sleep(2)
            if not refused(port,target): raise RuntimeError('acesso com chave errada foi aceito')
            print('PASS: credencial errada não alcançou o onion',flush=True)
        finally:
            tor.terminate()
            try: tor.wait(timeout=10)
            except subprocess.TimeoutExpired:
                tor.kill(); tor.wait()


if __name__=='__main__':
    parser=argparse.ArgumentParser(); parser.add_argument('peer_dir',nargs='?'); parser.add_argument('--stdin',action='store_true'); args=parser.parse_args()
    if args.stdin:
        main(target=sys.stdin.readline().strip())
    elif args.peer_dir:
        main(peer_dir=args.peer_dir)
    else:
        parser.error('informe peer_dir ou --stdin')
