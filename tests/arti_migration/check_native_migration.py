#!/usr/bin/env python3
"""Exercise the official Arti C Tor importer on disposable identities."""
import argparse
import hashlib
import os
from pathlib import Path
import subprocess
import tempfile
import time


def digest(directory):
    return {p.name: hashlib.sha256(p.read_bytes()).digest() for p in directory.iterdir() if p.is_file()}


def invoke(arti, conf, *args, okay=True):
    result = subprocess.run([str(arti), '-c', str(conf), 'hss', '-n', 'test', *args], text=True, capture_output=True, timeout=30)
    if (result.returncode == 0) != okay:
        raise RuntimeError('A operação da sonda retornou estado inesperado: ' + result.stderr[-500:])
    return result.stdout.strip()


def run(arti):
    with tempfile.TemporaryDirectory(prefix='privmsg-arti-import-') as tmp:
        root = Path(tmp)
        os.chmod(root, 0o700)
        for name in ('tor', 'state', 'cache'): (root / name).mkdir(mode=0o700)
        hidden = root / 'onion'
        torrc = root / 'torrc'
        torrc.write_text(f'DataDirectory {root}/tor\nDisableNetwork 1\nSocksPort 0\nHiddenServiceDir {hidden}\nHiddenServiceVersion 3\nHiddenServicePort 80 127.0.0.1:9\nHiddenServiceDir {root}/other\nHiddenServiceVersion 3\nHiddenServicePort 80 127.0.0.1:9\n')
        process = subprocess.Popen(['tor', '-f', str(torrc)], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        try:
            end = time.monotonic() + 20
            while not ((hidden / 'hostname').is_file() and (root / 'other' / 'hostname').is_file()):
                if process.poll() is not None or time.monotonic() >= end: raise RuntimeError('Tor não criou fixture')
                time.sleep(.1)
        finally:
            process.terminate()
            process.wait(timeout=20)
        expected = (hidden / 'hostname').read_text().strip()
        old = digest(hidden)
        conf = root / 'arti.toml'
        common = f'[storage]\ncache_dir = "{root}/cache"\nstate_dir = "{root}/state"\n[logging]\nconsole = "error"\n[proxy]\nsocks_listen = []\ndns_listen = []\n[onion_services.test]\nproxy_ports = [["*", "destroy"]]\n'
        c_tor = f'[storage.keystore.ctor.services.test]\npath = "{hidden}"\nid = "legacy"\n'
        conf.write_text(common + c_tor)
        invoke(arti, conf, 'ctor-migrate', '--batch')
        if digest(hidden) != old: raise RuntimeError('arquivos legados mudaram na importação')
        # Once the C Tor store is removed, address resolution can only use the
        # newly imported native Arti key, proving migration (not fallback).
        conf.write_text(common)
        if invoke(arti, conf, 'onion-address') != expected: raise RuntimeError('chave nativa divergiu')
        print('PASS: importação oficial preservou onion e não alterou arquivos C Tor')
        # A missing private legacy key must not destroy the valid native key.
        (hidden / 'hs_ed25519_secret_key').unlink()
        conf.write_text(common + c_tor)
        invoke(arti, conf, 'ctor-migrate', '--batch', okay=False)
        conf.write_text(common)
        if invoke(arti, conf, 'onion-address') != expected: raise RuntimeError('falha danificou identidade nativa')
        print('PASS: importação sem chave privada falhou antes de apagar a identidade nativa')
        # Replace the secret with another fully valid expanded secret; the
        # legacy public file and hostname remain unchanged. Import must reveal
        # the mismatch by deriving the address from that secret alone.
        other_secret = (root / 'other' / 'hs_ed25519_secret_key').read_bytes()
        (hidden / 'hs_ed25519_secret_key').write_bytes(other_secret)
        os.chmod(hidden / 'hs_ed25519_secret_key', 0o600)
        fresh = root / 'mismatch-state'
        fresh.mkdir(mode=0o700)
        mismatch_common = common.replace(str(root / 'state'), str(fresh))
        conf.write_text(mismatch_common + c_tor)
        invoke(arti, conf, 'ctor-migrate', '--batch')
        conf.write_text(mismatch_common)
        derived = invoke(arti, conf, 'onion-address')
        other_expected = (root / 'other' / 'hostname').read_text().strip()
        if derived == expected or derived != other_expected:
            raise RuntimeError('importação não detectou divergência da chave secreta')
        print('PASS: segredo válido divergente produz onion distinto após importação isolada')

if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--arti', required=True, type=Path)
    args = parser.parse_args()
    run(args.arti)
