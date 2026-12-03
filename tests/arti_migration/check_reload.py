#!/usr/bin/env python3
"""Disposable pre-import then SIGHUP of service; CLI importer is never concurrent."""
import argparse
import os
from pathlib import Path
import signal
import subprocess
import tempfile
import threading
import time

from check_transition import Echo, Server, free_port, hash_keys, stop, wait_echo, wait_for


def call(arti, conf, nick, *arguments):
    p = subprocess.run([str(arti), '-c', str(conf), 'hss', '-n', nick, *arguments], text=True, capture_output=True, timeout=40)
    if p.returncode: raise RuntimeError('operação de identidade sintética falhou: ' + p.stderr[-500:])
    return p.stdout.strip()


def config(root, port, include_beta, legacy):
    result = f'[storage]\ncache_dir = "{root}/cache"\nstate_dir = "{root}/state"\n[logging]\nconsole = "warn"\n[proxy]\nsocks_listen = []\ndns_listen = []\n[onion_services.alpha]\nproxy_ports = [["80", "127.0.0.1:{port}"]]\n'
    if include_beta:
        result += f'[onion_services.beta]\nproxy_ports = [["80", "127.0.0.1:{port}"]]\n'
    if legacy:
        result += f'[storage.keystore.ctor.services.beta]\npath = "{root}/onion"\nid = "legacy"\n'
    return result


def run(arti):
    processes = []
    with tempfile.TemporaryDirectory(prefix='privmsg-arti-reload-') as tmp:
        root = Path(tmp)
        os.chmod(root, 0o700)
        echo = Server(('127.0.0.1', 0), Echo)
        threading.Thread(target=echo.serve_forever, daemon=True).start()
        try:
            for name in ('client', 'legacy', 'state', 'cache'): (root / name).mkdir(mode=0o700)
            (root / 'legacy.conf').write_text(f'DataDirectory {root}/legacy\nDisableNetwork 1\nSocksPort 0\nHiddenServiceDir {root}/onion\nHiddenServiceVersion 3\nHiddenServicePort 80 127.0.0.1:9\n')
            ctor = subprocess.Popen(['tor', '-f', str(root / 'legacy.conf')], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
            processes.append(ctor)
            wait_for(root / 'onion' / 'hostname', '.onion', 60, ctor)
            stop(ctor)
            original = (root / 'onion' / 'hostname').read_text().strip()
            hashes = hash_keys(root / 'onion')
            conf = root / 'arti.toml'
            conf.write_text(config(root, echo.server_address[1], True, True))
            alpha = call(arti, conf, 'alpha', 'onion-address', '--generate', 'if-needed')
            call(arti, conf, 'beta', 'ctor-migrate', '--batch')
            # Remove CTor provider, proving the following checks read only native keys.
            conf.write_text(config(root, echo.server_address[1], True, False))
            if call(arti, conf, 'beta', 'onion-address') != original: raise RuntimeError('importação nativa divergente')
            conf.write_text(config(root, echo.server_address[1], False, False))
            socks = free_port()
            (root / 'client.conf').write_text(f'DataDirectory {root}/client\nSocksPort 127.0.0.1:{socks}\nLog notice file {root}/client.log\n')
            client = subprocess.Popen(['tor', '-f', str(root / 'client.conf')], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
            processes.append(client)
            wait_for(root / 'client.log', 'Bootstrapped 100%', 180, client)
            native = subprocess.Popen([str(arti), '-c', str(conf), 'proxy'], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
            processes.append(native)
            print('Primeiro serviço respondeu em %.1f s' % wait_echo(socks, alpha, native, 300), flush=True)
            conf.write_text(config(root, echo.server_address[1], True, False))
            os.kill(native.pid, signal.SIGHUP)
            print('Serviço importado respondeu em %.1f s' % wait_echo(socks, original, native, 300), flush=True)
            print('Primeiro serviço permaneceu ativo em %.1f s' % wait_echo(socks, alpha, native, 120), flush=True)
            stop(native)
            if hashes != hash_keys(root / 'onion'): raise RuntimeError('arquivos C Tor alterados')
            print('PASS: serviço legado pré-importado, SIGHUP e continuidade do serviço existente')
        finally:
            for process in reversed(processes): stop(process)
            echo.shutdown()
            echo.server_close()

if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--arti', required=True, type=Path)
    args = parser.parse_args()
    run(args.arti)
