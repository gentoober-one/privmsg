#!/usr/bin/env python3
"""Inventory Arti's resolved Android build and collect available legal files.

This is an aid for license review, not a determination of compliance. The exact
crate graph comes from `cargo tree --locked`; no network access is required after
building. Never reads app data or key material.
"""
import argparse
import gzip
import hashlib
import io
import os
from pathlib import Path
import re
import subprocess
import sys
import tarfile
import tomllib

FEATURES = ('tokio,rustls-ring,static-sqlite,onion-service-client,'
            'onion-service-service,onion-service-cli-extra,vanguards,harden,restricted-discovery')
PATTERN = re.compile(r'(?i)^(?:licen[sc]e|copying|notice|copyright|authors|credits)(?:[._-].*)?$')
PKG = re.compile(r'^([A-Za-z0-9_-]+) v([A-Za-z0-9.+_-]+)(?: \([^)]*\))?$')


def safe_sources(directory):
    """List candidate notices inside this source tree, without following links."""
    found = []
    for current, dirs, files in os.walk(directory, followlinks=False):
        base = Path(current)
        dirs[:] = sorted(d for d in dirs if not (base / d).is_symlink() and d not in ('.git', 'target'))
        for name in sorted(files):
            file = base / name
            if PATTERN.match(name) and not file.is_symlink() and file.is_file():
                found.append(file)
    return found


def add_tar(tar, name, data):
    info = tarfile.TarInfo(name)
    info.size, info.mode, info.mtime = len(data), 0o644, 0
    info.uid = info.gid = 0
    info.uname = info.gname = ''
    tar.addfile(info, io.BytesIO(data))


def run():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--manifest', type=Path, required=True, help='Cargo.toml do código-fonte Arti 2.9.0 compilado')
    p.add_argument('--output', type=Path, required=True, help='diretório para inventário e arquivo de avisos')
    p.add_argument('--cargo', default=os.environ.get('PRIVMSG_CARGO', 'cargo'))
    p.add_argument('--binary', type=Path, help='executável ARM64 produzido, para registrar seu SHA-256')
    p.add_argument('--crate-archive', type=Path, help='arquivo arti-2.9.0.crate de origem, para conferir seu SHA-256')
    args = p.parse_args()
    manifest = args.manifest.resolve(strict=True)
    source = manifest.parent
    lock = source / 'Cargo.lock'
    if not lock.is_file():
        raise ValueError('Cargo.lock ausente; não é possível identificar as versões usadas')
    manifest_data = tomllib.loads(manifest.read_text(encoding='utf-8'))
    if manifest_data.get('package', {}).get('name') != 'arti' or manifest_data.get('package', {}).get('version') != '2.9.0':
        raise ValueError('Manifesto não corresponde a Arti 2.9.0')
    cmd = [args.cargo, 'tree', '--manifest-path', str(manifest), '--locked', '--offline',
           '--target', 'aarch64-linux-android', '--no-default-features', '--features', FEATURES,
           '--edges', 'normal,build', '--prefix', 'none', '--format', '{p}\t{l}']
    result = subprocess.run(cmd, check=True, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True)
    packages = {}
    for line in result.stdout.splitlines():
        line = line.removesuffix(' (*)')
        if '\t' not in line:
            raise ValueError('Linha inesperada no cargo tree')
        package, license_name = line.split('\t', 1)
        match = PKG.fullmatch(package)
        if not match:
            raise ValueError('Pacote inesperado no cargo tree: ' + package)
        name, version = match.groups()
        previous = packages.setdefault((name, version), license_name)
        if previous != license_name:
            raise ValueError('Licenças divergentes para pacote ' + name)
    lock_data = tomllib.loads(lock.read_text(encoding='utf-8'))
    locked = {(p['name'], p['version']): p for p in lock_data.get('package', [])}
    cargo_home = Path(os.environ.get('CARGO_HOME', str(Path.home() / '.cargo'))).expanduser()
    registry = cargo_home / 'registry' / 'src'
    indices = sorted(p for p in registry.iterdir() if p.is_dir()) if registry.is_dir() else []
    args.output.mkdir(parents=True, exist_ok=True)
    inventory, unresolved, notices = [], [], []
    for name, version in sorted(packages):
        license_name = packages[(name, version)]
        record = locked.get((name, version), {})
        checksum = record.get('checksum', '')
        origin = record.get('source', '')
        if name == 'arti' and version == '2.9.0':
            crate_source = source
        else:
            matches = [i / (name + '-' + version) for i in indices if (i / (name + '-' + version)).is_dir()]
            # Different registries could have the same name/version but distinct sources.
            if len(matches) != 1:
                unresolved.append(f'{name}\t{version}\tFonte local não identificada unicamente')
                crate_source = None
            else:
                crate_source = matches[0]
        found = safe_sources(crate_source) if crate_source else []
        if not found:
            unresolved.append(f'{name}\t{version}\tNenhum arquivo de licença/aviso localizado no pacote fonte')
            # Some crates place license/copyright notices in a README. Preserve it
            # for manual review, without treating it as proof of compliance.
            if crate_source:
                for candidate in ('README.md', 'README', 'Readme.md'):
                    readme = crate_source / candidate
                    if readme.is_file() and not readme.is_symlink():
                        found.append(readme)
                        break
        for path in found:
            relative = path.relative_to(crate_source).as_posix()
            if '..' in Path(relative).parts:
                raise ValueError('Caminho de aviso inválido')
            data = path.read_bytes()
            if len(data) > 5 * 1024 * 1024:
                unresolved.append(f'{name}\t{version}\tAviso omitido por tamanho: {relative}')
                continue
            notices.append((f'{name}-{version}/{relative}', data))
        inventory.append(f'{name}\t{version}\t{license_name}\t{origin}\t{checksum}')
    tree_text = ('Pacote\tVersão\tLicença declarada\tFonte\tSHA-256 no Cargo.lock\n' + '\n'.join(inventory) + '\n').encode()
    missing_text = ('Itens que exigem conferência manual; ausência aqui não comprova conformidade.\n' + '\n'.join(unresolved) + '\n').encode()
    (args.output / 'dependencias.tsv').write_bytes(tree_text)
    (args.output / 'pendencias.tsv').write_bytes(missing_text)
    (args.output / 'Cargo.lock.sha256').write_text(hashlib.sha256(lock.read_bytes()).hexdigest() + '  Cargo.lock\n', encoding='ascii')
    if args.binary:
        (args.output / 'arti-arm64.sha256').write_text(hashlib.sha256(args.binary.read_bytes()).hexdigest() + '  arti-android-arm64\n', encoding='ascii')
    if args.crate_archive:
        checksum = hashlib.sha256(args.crate_archive.read_bytes()).hexdigest()
        if checksum != 'b82ab0706dc491be86057cea8831ac6ad373654cee6647399a4fa0c58d96fd5a':
            raise ValueError('SHA-256 do pacote Arti de origem não corresponde à versão fixada')
        (args.output / 'arti-fonte.sha256').write_text(checksum + '  arti-2.9.0.crate\n', encoding='ascii')
    # The crate tarball omits the root licenses; these are the upstream files
    # from the pinned Arti tag, tracked alongside this collector.
    for filename in ('LICENSE-MIT', 'LICENSE-APACHE'):
        upstream = Path(__file__).resolve().parent / 'licenses' / 'arti' / filename
        notices.append(('arti-upstream/' + filename, upstream.read_bytes()))
    archive_path = args.output / 'avisos-fontes.tar.gz'
    with archive_path.open('wb') as raw:
        with gzip.GzipFile(filename='', mode='wb', fileobj=raw, mtime=0) as gz:
            with tarfile.open(fileobj=gz, mode='w') as tar:
                for name, data in sorted(notices):
                    add_tar(tar, name, data)
    print(f'{len(packages)} pacotes; {len(notices)} arquivos de aviso; {len(unresolved)} itens para revisão')
    print('Saída:', args.output)


if __name__ == '__main__':
    try:
        run()
    except (OSError, ValueError, subprocess.CalledProcessError) as exc:
        print('Falha ao coletar avisos:', exc, file=sys.stderr)
        sys.exit(1)
