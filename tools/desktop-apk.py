"""Keep the newest signed PrivMsg build on the developer's configured desktop."""
import fcntl
import hashlib
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile

desktop, source, aapt, revision, variant = sys.argv[1:]
desktop, source = Path(desktop), Path(source)
names = {"one.gentoober.privmsg": "Privmsg", "one.gentoober.privmsg.mailboxlab": "Privmsg-Laboratorio"}


def app_name(path):
    result = subprocess.run([aapt, "dump", "badging", str(path)], capture_output=True)
    package = re.search(rb"^package: name='([^']+)'", result.stdout, re.MULTILINE)
    if result.returncode == 0 and package:
        return names.get(package[1].decode("ascii"))


def digest(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").digest()


if not desktop.is_absolute() or not re.fullmatch(r"[0-9a-f]+", revision) or variant not in ("debug", "release"):
    sys.exit("Destino ou identificação do build inválidos.")
name = app_name(source)
if not name:
    sys.exit("O APK de origem não é um instalador do PrivMsg.")
target = desktop / f"{name}-{revision}-arm64-{variant}.apk"
lock = os.open(desktop, os.O_RDONLY | os.O_DIRECTORY)
try:
    fcntl.flock(lock, fcntl.LOCK_EX)
    if target.is_symlink() or (target.exists() and (not target.is_file() or app_name(target) != name)):
        sys.exit("Outro arquivo já ocupa o destino no Desktop.")
    expected = digest(source)
    if not target.exists() or digest(target) != expected:
        tmp = tempfile.NamedTemporaryFile(dir=desktop, prefix=".privmsg-", delete=False)
        staged = Path(tmp.name)
        try:
            with tmp, source.open("rb") as stream:
                shutil.copyfileobj(stream, tmp)
                tmp.flush()
                os.fsync(tmp.fileno())
            if digest(staged) != expected:
                sys.exit("A cópia do APK divergiu da origem.")
            os.replace(staged, target)
            target.with_suffix(".apk.idsig").unlink(missing_ok=True)
        finally:
            staged.unlink(missing_ok=True)
    if digest(target) != expected:
        sys.exit("O APK no Desktop não passou na conferência SHA-256.")

    for old in desktop.iterdir():
        if old == target or old.is_symlink() or not old.is_file() or old.suffix.lower() != ".apk":
            continue
        if app_name(old):
            old.unlink()
            old.with_suffix(old.suffix + ".idsig").unlink(missing_ok=True)
            print(f"Versão anterior removida: {old.name}")
    print(f"APK no Desktop: {target}")
finally:
    os.close(lock)
