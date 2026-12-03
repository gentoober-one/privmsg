#!/usr/bin/env python3
"""C Tor -> Arti onion continuity. Entirely synthetic; requires real Tor network."""
import argparse
import hashlib
import os
from pathlib import Path
import socket
import socketserver
import subprocess
import tempfile
import threading
import time

MARKER = b'privmsg synthetic migration'

class Echo(socketserver.BaseRequestHandler):
    def handle(self):
        self.request.settimeout(20)
        if exactly(self.request, len(MARKER)) == MARKER:
            self.request.sendall(MARKER)

class Server(socketserver.ThreadingTCPServer):
    allow_reuse_address = True
    daemon_threads = True

def stop(process):
    if process and process.poll() is None:
        process.terminate()
        try: process.wait(timeout=20)
        except subprocess.TimeoutExpired:
            process.kill()
            process.wait(timeout=10)

def free_port():
    with socket.socket() as s:
        s.bind(('127.0.0.1', 0))
        return s.getsockname()[1]

def wait_for(path, text, timeout, process):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        if process.poll() is not None:
            raise RuntimeError('processo terminou antes de ficar pronto')
        if path.exists() and text in path.read_text(errors='replace'):
            return
        time.sleep(.25)
    raise TimeoutError('processo não ficou pronto')

def exactly(sock, n):
    out = b''
    while len(out) < n:
        result = sock.recv(n - len(out))
        if not result:
            raise OSError('conexão terminada')
        out += result
    return out

def wait_echo(proxy_port, onion, process, timeout):
    end = time.monotonic() + timeout
    start = time.monotonic()
    host = onion.encode('ascii')
    if len(host) != 62 or not onion.endswith('.onion'):
        raise RuntimeError('endereço onion sintético inválido')
    while time.monotonic() < end:
        if process.poll() is not None:
            raise RuntimeError('servidor terminou durante teste')
        try:
            with socket.create_connection(('127.0.0.1', proxy_port), timeout=12) as s:
                s.settimeout(20)
                s.sendall(b'\x05\x01\x00')
                if exactly(s, 2) != b'\x05\x00': raise OSError('SOCKS indisponível')
                # ATYP=3 ensures Tor, not the local resolver, receives the hostname.
                s.sendall(b'\x05\x01\x00\x03' + bytes([len(host)]) + host + b'\x00\x50')
                reply = exactly(s, 4)
                if reply[:3] != b'\x05\x00\x00': raise OSError('onion indisponível')
                size = {1: 4, 4: 16}.get(reply[3])
                if reply[3] == 3: size = exactly(s, 1)[0]
                if size is None: raise OSError('resposta SOCKS inválida')
                exactly(s, size + 2)
                s.sendall(MARKER)
                if exactly(s, len(MARKER)) != MARKER: raise OSError('eco divergente')
                return time.monotonic() - start
        except (OSError, TimeoutError):
            time.sleep(2)
    raise TimeoutError('serviço onion não respondeu')

def hash_keys(directory):
    return {name: hashlib.sha256((directory / name).read_bytes()).digest() for name in ('hostname', 'hs_ed25519_secret_key', 'hs_ed25519_public_key')}

def run(arti):
    processes = []
    with tempfile.TemporaryDirectory(prefix='privmsg-arti-transition-') as tmp:
        root = Path(tmp)
        os.chmod(root, 0o700)
        echo = Server(('127.0.0.1', 0), Echo)
        threading.Thread(target=echo.serve_forever, daemon=True).start()
        try:
            for name in ('client', 'server', 'state', 'cache'): (root / name).mkdir(mode=0o700)
            socks = free_port()
            (root / 'client.conf').write_text(f'DataDirectory {root}/client\nSocksPort 127.0.0.1:{socks}\nLog notice file {root}/client.log\n')
            client = subprocess.Popen(['tor', '-f', str(root / 'client.conf')], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
            processes.append(client)
            wait_for(root / 'client.log', 'Bootstrapped 100%', 180, client)
            (root / 'server.conf').write_text(f'DataDirectory {root}/server\nSocksPort 0\nHiddenServiceDir {root}/onion\nHiddenServiceVersion 3\nHiddenServicePort 80 127.0.0.1:{echo.server_address[1]}\nLog notice file {root}/server.log\n')
            ctor = subprocess.Popen(['tor', '-f', str(root / 'server.conf')], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
            processes.append(ctor)
            wait_for(root / 'onion' / 'hostname', '.onion', 60, ctor)
            onion = (root / 'onion' / 'hostname').read_text().strip()
            legacy = hash_keys(root / 'onion')
            print('C Tor respondeu em %.1f s' % wait_echo(socks, onion, ctor, 240), flush=True)
            stop(ctor)
            if legacy != hash_keys(root / 'onion'): raise RuntimeError('chaves legadas alteradas pelo encerramento')
            conf = root / 'arti.toml'
            conf.write_text(f'[storage]\ncache_dir = "{root}/cache"\nstate_dir = "{root}/state"\n[logging]\nconsole = "warn"\n[proxy]\nsocks_listen = []\ndns_listen = []\n[onion_services.test]\nproxy_ports = [["80", "127.0.0.1:{echo.server_address[1]}"]]\n[storage.keystore.ctor.services.test]\npath = "{root}/onion"\nid = "legacy"\n')
            result = subprocess.run([str(arti), '-c', str(conf), 'hss', '-n', 'test', 'onion-address'], text=True, capture_output=True, timeout=30)
            if result.returncode or result.stdout.strip() != onion: raise RuntimeError('Arti não leu a mesma identidade')
            native = subprocess.Popen([str(arti), '-c', str(conf), 'proxy'], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
            processes.append(native)
            print('Arti respondeu com o mesmo onion em %.1f s' % wait_echo(socks, onion, native, 300), flush=True)
            stop(native)
            if legacy != hash_keys(root / 'onion'): raise RuntimeError('Arti alterou chaves legadas')
            print('PASS: mesmo endereço acessível antes/depois; chaves legadas preservadas')
        finally:
            for process in reversed(processes): stop(process)
            echo.shutdown()
            echo.server_close()

if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--arti', required=True, type=Path)
    args = parser.parse_args()
    run(args.arti)
