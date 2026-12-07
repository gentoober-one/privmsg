"""Mailbox files with a local relay, disposable profiles and a fresh JVM per phase.

Covers: A sends voice (normal + distorted) and a multi-part file while B is
offline, network drop mid-publication with resume of only the missing parts,
relay restart, B receives each item once with matching SHA-256, duplicate and
out-of-order parts, a corrupted part, ✓ and ✓✓ surviving A offline, both
directions, expiration with resend, an over-limit file and a peer without
the capability. Never prints keys, IDs or content.
"""
import os, socket, sqlite3, subprocess, sys, threading, time
from contextlib import contextmanager
from pathlib import Path

work, classpath = sys.argv[1:]
work = Path(work) / "files"; work.mkdir(parents=True, exist_ok=True)
db = work / "relay.sqlite3"
with socket.socket() as s:
    s.bind(("127.0.0.1", 0)); port = s.getsockname()[1]
env = dict(os.environ, PRIVMSG_RELAY_PORT=str(port), PRIVMSG_RELAY_DB=str(db),
           PRIVMSG_TEST_MAILBOX_HELPER=str(Path("tools/nostr-transport/target/debug/privmsg-nostr-transport").resolve()),
           PRIVMSG_TEST_MAILBOX_URL=f"ws://127.0.0.1:{port}")

def start(retention=604800):
    p = subprocess.Popen([sys.executable, "-I", "tools/mailbox-relay/relay.py"], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
                         env=dict(env, PRIVMSG_RELAY_RETENTION_SECONDS=str(retention), PRIVMSG_RELAY_MAX_PER_RECIPIENT="5000",
                                  PRIVMSG_RELAY_MAX_PER_PUBLISHER_HOUR="5000"))
    for _ in range(80):
        try:
            with socket.create_connection(("127.0.0.1", port), 0.2): return p
        except OSError: time.sleep(0.1)
    raise TimeoutError("relay indisponível")

@contextmanager
def relay(retention=604800):
    p = start(retention)
    try: yield p
    finally: p.terminate(); p.wait(8)

def phase(name, who="a", *extra, check=True):
    return subprocess.run(["java", "-cp", classpath, "one.gentoober.privmsg.BackendMailboxFilesTest", str(work), name, who, *extra],
                          env=env, check=check, timeout=600).returncode

def wraps():
    with sqlite3.connect(db) as c: return c.execute("select count(*) from wraps").fetchone()[0]

def ok(msg): print("PASS " + msg, flush=True)

phase("pair")
phase("send")
phase("send_large_rejected")
ok("voz normal, voz distorcida e arquivo de 300 KiB enfileirados na caixa postal; acima de 8 MiB recusado com aviso")

# Network drop in the middle: kill the relay as soon as some wraps are stored.
p = start()
def killer():
    while wraps() < 8: time.sleep(0.05)
    p.kill()
threading.Thread(target=killer, daemon=True).start()
phase("publish", check=False)
if p.poll() is None:
    p.kill(); p.wait(8); raise SystemExit(f"publicação não avançou: {wraps()} wraps")
phase("partial")
before = wraps()
with relay():
    phase("publish")
    phase("stored")
    expected = int((work / "expected-wraps").read_text())
    assert wraps() == expected, f"partes duplicadas ou faltando no relay: {wraps()} != {expected} (antes da queda: {before})"
ok("queda de rede no meio: retomada publicou só as partes faltantes; relay guardou tudo; A em 'aguardando destinatário' sem ✓")

# A is now 'closed' (no more A phases). Relay restarts before B shows up.
with sqlite3.connect(db) as c:
    snapshot = c.execute("select * from wraps").fetchall()
with relay():
    phase("recv", "ab")
    phase("received", "ab", "3")
    # Re-inject every wrap (duplicates, arbitrary order) after B processed them.
    with sqlite3.connect(db) as c:
        for row in reversed(snapshot): c.execute("insert or ignore into wraps values(?,?,?,?,?,?)", row)
    phase("recv", "ab")
    phase("received", "ab", "3")
ok("B volta sozinho após reinício do relay: cada item uma única vez, áudio inteiro e arquivo íntegro (SHA-256); duplicatas fora de ordem ignoradas")

with relay():
    phase("delivered")      # A reopens: ✓ recovered from receipts stored while A was offline
    phase("visible", "ab")
    phase("recv", "ab")      # publishes the ✓✓ receipts
    phase("displayed")
ok("A recupera ✓ ao voltar; ✓✓ só quando os itens aparecem na conversa de B")

# Corrupted part: flip bytes in one stored part wrap before B reads it.
phase("send_small", "a", "sintetico-c.bin")
with relay():
    with sqlite3.connect(db) as c:
        existing = {row[0] for row in c.execute("select id from wraps")}
    phase("publish")
    with sqlite3.connect(db) as c:
        rows = [(wid, raw) for wid, raw in c.execute("select id, raw from wraps") if wid not in existing]
        assert len(rows) >= 2, "novos envelopes de arquivo indisponíveis"
        wid, raw = rows[-1]
        i = raw.index('"content":"') + 40
        c.execute("update wraps set raw=? where id=?", (raw[:i] + ("A" if raw[i] != "A" else "B") + raw[i + 1:], wid))
    phase("recv", "ab")
    phase("incomplete", "ab", "3")
    phase("retry_last")
    phase("publish")
    phase("recv", "ab")
    phase("received", "ab", "4")
ok("parte corrompida descartada, arquivo não liberado; reenvio completa só o que faltava e o hash confere")

# Reverse direction.
with relay():
    phase("send_small", "ab", "sintetico-b.bin")
    phase("publish", "ab")
    phase("recv", "a")
    phase("received", "a", "5")
ok("envio no sentido B → A")

# Expiration: the relay drops the envelope; A shows the deadline and resends.
phase("send_small", "a", "sintetico-e.bin")
with relay(retention=1):
    phase("publish")
time.sleep(1.5)
with relay():
    phase("recv", "ab")
    phase("received", "ab", "5")
phase("expire_out")
with relay():
    phase("retry_last")
    phase("publish")
    phase("recv", "ab")
    phase("received", "ab", "6")
ok("envelope vencido não chega, A vê 'prazo expirado' e o reenvio entrega")

phase("old_peer")
ok("contato sem suporte a arquivos na caixa postal: limitação sinalizada, sem troca silenciosa de transporte")

phase("invite", "i")
ok("convite pode ser reaberto após fechar o QR e após reiniciar, até ser aceito")
