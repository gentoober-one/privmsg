#!/usr/bin/env python3
"""Only synthetic C Tor keys: ensure Arti reads identities without changing them."""
import argparse
import hashlib
import os
from pathlib import Path
import subprocess
import tempfile
import time


def digest(directory):
    return {p.name: hashlib.sha256(p.read_bytes()).digest() for p in directory.iterdir() if p.is_file()}


def run(arti):
    with tempfile.TemporaryDirectory(prefix='privmsg-arti-migration-') as tmp:
        root = Path(tmp)
        os.chmod(root, 0o700)
        data = root / 'tor-data'
        data.mkdir(mode=0o700)
        hidden = root / 'onion'
        torrc = root / 'torrc'
        torrc.write_text(f'DataDirectory {data}\nDisableNetwork 1\nSocksPort 0\nHiddenServiceDir {hidden}\nHiddenServiceVersion 3\nHiddenServicePort 80 127.0.0.1:9\n')
        tor = subprocess.Popen(['tor', '-f', str(torrc)], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        try:
            deadline = time.monotonic() + 20
            while not (hidden / 'hostname').is_file():
                if tor.poll() is not None or time.monotonic() >= deadline:
                    raise RuntimeError('Tor não gerou identidade sintética')
                time.sleep(.1)
        finally:
            tor.terminate()
            tor.wait(timeout=20)
        expected = (hidden / 'hostname').read_text().strip()
        before = digest(hidden)
        cache, state = root / 'cache', root / 'state'
        cache.mkdir(mode=0o700)
        state.mkdir(mode=0o700)
        config = root / 'arti.toml'
        config.write_text(f'[storage]\ncache_dir = "{cache}"\nstate_dir = "{state}"\n[logging]\nconsole = "error"\n[proxy]\nsocks_listen = []\ndns_listen = []\n[onion_services.test]\nproxy_ports = [["*", "destroy"]]\n[storage.keystore.ctor.services.test]\npath = "{hidden}"\nid = "legacy"\n')
        result = subprocess.run([str(arti), '-c', str(config), 'hss', '-n', 'test', 'onion-address'], text=True, capture_output=True, timeout=30)
        if result.returncode or result.stdout.strip() != expected:
            raise RuntimeError('Arti não leu o endereço C Tor sintético: ' + result.stderr[-1000:])
        if before != digest(hidden):
            raise RuntimeError('arquivos C Tor sintéticos foram alterados')
        print('PASS: Arti leu a identidade C Tor sintética e preservou endereço e arquivos')
        # Check selection in the presence of a conflicting native key.
        # Integrations must compare against the pinned hostname regardless
        # of the priority observed in this particular Arti version.
        conflict = root / 'conflicting-state'
        conflict.mkdir(mode=0o700)
        conf_native = root / 'native.toml'
        conf_native.write_text(f'[storage]\ncache_dir = "{cache}"\nstate_dir = "{conflict}"\n[logging]\nconsole = "error"\n[proxy]\nsocks_listen = []\ndns_listen = []\n[onion_services.test]\nproxy_ports = [["*", "destroy"]]\n')
        native = subprocess.run([str(arti), '-c', str(conf_native), 'hss', '-n', 'test', 'onion-address', '--generate', 'if-needed'], text=True, capture_output=True, timeout=30)
        if native.returncode or not native.stdout.strip().endswith('.onion') or native.stdout.strip() == expected:
            raise RuntimeError('não foi possível criar conflito sintético')
        conf_native.write_text(conf_native.read_text() + f'[storage.keystore.ctor.services.test]\npath = "{hidden}"\nid = "legacy"\n')
        selected = subprocess.run([str(arti), '-c', str(conf_native), 'hss', '-n', 'test', 'onion-address'], text=True, capture_output=True, timeout=30)
        if selected.returncode or selected.stdout.strip() != expected:
            raise RuntimeError('conflito: endereço escolhido não foi o C Tor esperado')
        if before != digest(hidden):
            raise RuntimeError('arquivos C Tor sintéticos foram alterados')
        print('PASS: chave C Tor escolhida em conflito sintético; compare o endereço em produção')
        # The CLI only resolves the public key: a successful address query is
        # not proof that the corresponding secret key exists or is usable.
        secret = hidden / 'hs_ed25519_secret_key'
        key_bytes = secret.read_bytes()
        secret.unlink()
        public_only = subprocess.run([str(arti), '-c', str(config), 'hss', '-n', 'test', 'onion-address'], text=True, capture_output=True, timeout=30)
        if public_only.returncode or public_only.stdout.strip() != expected:
            raise RuntimeError('comportamento de chave pública mudou; reavalie a validação')
        secret.write_bytes(key_bytes)
        os.chmod(secret, 0o600)
        if before != digest(hidden):
            raise RuntimeError('fixture C Tor não foi restaurada')
        print('PASS: endereço sozinho não comprova presença da chave privada')


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--arti', required=True, type=Path)
    args = parser.parse_args()
    run(args.arti)
