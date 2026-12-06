"""Local relay, disposable keyrings, and a fresh backend JVM in each phase."""
import gzip
import hashlib
import os
import socket
import sqlite3
import subprocess
import sys
import time
from contextlib import contextmanager
from pathlib import Path

work, classpath = sys.argv[1:]
db = Path(work) / "synthetic-relay.sqlite3"
with socket.socket() as sock:
    sock.bind(("127.0.0.1", 0))
    port = sock.getsockname()[1]
env = dict(os.environ, PRIVMSG_RELAY_PORT=str(port), PRIVMSG_RELAY_DB=str(db),
           PRIVMSG_TEST_MAILBOX_HELPER=str(Path("tools/nostr-transport/target/debug/privmsg-nostr-transport").resolve()),
           PRIVMSG_TEST_MAILBOX_URL=f"ws://127.0.0.1:{port}")

@contextmanager
def relay(quota=1000, retention=604800):
    proc = subprocess.Popen([sys.executable, "-I", "tools/mailbox-relay/relay.py"],
                            env=dict(env, PRIVMSG_RELAY_MAX_PER_RECIPIENT=str(quota), PRIVMSG_RELAY_RETENTION_SECONDS=str(retention)), stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    try:
        for _ in range(80):
            if proc.poll() is not None:
                raise RuntimeError("relay indisponível")
            try:
                with socket.create_connection(("127.0.0.1", port), 0.2):
                    break
            except OSError:
                time.sleep(0.1)
        else:
            raise TimeoutError("relay indisponível")
        yield
    finally:
        proc.terminate()
        proc.wait(timeout=8)

def phase(name, who="a"):
    subprocess.run(["java", "-cp", classpath, "one.gentoober.privmsg.BackendMailboxTest",
                    work, name, who], env=env, check=True, timeout=210)

def check_db(count):
    with sqlite3.connect(db) as conn:
        assert conn.execute("select count(*) from wraps").fetchone()[0] == count, "quantidade de wraps inesperada"

# Frozen from f16e02c; compile under a separate name, also in source archives.
fixture = Path("tests/backend/fixtures/AndroidBackend-pre-mailbox.java.gz").read_bytes()
assert hashlib.sha256(fixture).hexdigest() == "7dde385ef525c6a132280fa4a053ac27805324173f79fd43839a8c5ab0d576fb"
source = Path(work) / "PreMailboxBackend.java"
source.write_text(gzip.decompress(fixture).decode().replace("AndroidBackend", "PreMailboxBackend"))
subprocess.run(["java", "-jar", str(Path(work)/"ecj.jar"), "-17", "-encoding", "UTF-8", "-cp", classpath, "-d", str(Path(work)/"classes"),
                str(source), "tests/backend/src/one/gentoober/privmsg/MixedMailboxCompatibility.java"], check=True)
subprocess.run(["java", "-cp", classpath, "one.gentoober.privmsg.MixedMailboxCompatibility", work],
               env=env, check=True, timeout=240)

phase("mixed", "m")
print("PASS capacidades mistas e conversa Tor preservada", flush=True)
phase("pair")
phase("queue")
with relay(0):
    phase("reject")
print("PASS rejeição mantém texto na fila", flush=True)
with relay():
    phase("retry")
    check_db(1)
print("PASS B offline e ACK do relay sem visto", flush=True)
with relay():
    phase("recv", "ab")
    check_db(1)  # Received wrap removed; the only remaining wrap is the receipt for A.
    with sqlite3.connect(db) as conn:
        conn.execute("delete from wraps")
    phase("unsigned", "ab")
    phase("awaiting_recipient")
    check_db(1)  # NIP-59 was authentic, but the OpenPGP receipt was unsigned.
    with sqlite3.connect(db) as conn:
        conn.execute("delete from wraps")
    phase("retry")
    phase("recv", "ab")
    check_db(1)
    with sqlite3.connect(db) as conn:
        delayed = conn.execute("select * from wraps").fetchone()
    phase("delivered")
    check_db(0)
    phase("visible", "ab")
    phase("recv", "ab")  # another JVM publishes B's pending displayed receipt
    phase("displayed")
    check_db(0)
    with sqlite3.connect(db) as conn:
        conn.execute("insert into wraps values(?,?,?,?,?,?)", delayed)
    phase("displayed")
    check_db(0)
print("PASS reinício do relay e dos processos, ACK perdido, deduplicação, entrega e exibição", flush=True)
phase("pair", "e")
phase("queue", "e")
with relay(retention=1):
    phase("publish", "e")
time.sleep(1.2)
with relay():
    phase("empty", "eb")
    phase("awaiting_recipient", "e")
    check_db(0)
phase("expire", "e")
with relay():
    phase("retry", "e")
    phase("recv", "eb")
    phase("delivered", "e")
print("PASS expiração visível e reenvio com o mesmo id", flush=True)
