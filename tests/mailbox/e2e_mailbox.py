#!/usr/bin/env python3
"""End-to-end mailbox test with disposable profiles and synthetic text.

Usage: e2e_mailbox.py <helper-binary> <relay.py> [ws://127.0.0.1:PORT]
Without a URL a local relay is started (and restarted) by the test. With a
URL (e.g. an SSH tunnel to the VPS) the relay restart step is delegated to
PRIVMSG_RELAY_RESTART_CMD.

The Client class models the backend contract the Android app must follow:
persistent outbox keyed by logical id, persistent set of received ids,
receipts as their own envelopes, status promotion only from authenticated
receipts (never from the relay ACK). Frames here are plaintext JSON inside
NIP-59/NIP-44; in the app they are the existing OpenPGP ciphertext.
Never prints keys, ids or message text.
"""
import base64, hashlib, json, os, queue, secrets, subprocess, sys, tempfile, threading, time, asyncio

HELPER, RELAY_PY = sys.argv[1], sys.argv[2]
EXTERNAL = sys.argv[3] if len(sys.argv) > 3 else None
PORT = int(EXTERNAL.rsplit(":", 1)[1]) if EXTERNAL else 17447
URL = EXTERNAL or f"ws://127.0.0.1:{PORT}"
WORK = tempfile.mkdtemp(prefix="privmsg-mbox-")
results = []
def check(name, cond):
    results.append((name, bool(cond))); print(("PASS " if cond else "FAIL ") + name, flush=True)
    return cond

class Relay:
    def __init__(self, retention=None, port=PORT, db="relay.sqlite3"):
        self.env = dict(os.environ, PRIVMSG_RELAY_PORT=str(port), PRIVMSG_RELAY_DB=os.path.join(WORK, db))
        if retention: self.env["PRIVMSG_RELAY_RETENTION_SECONDS"] = str(retention)
        self.port = port; self.p = None
    def start(self):
        if EXTERNAL and self.port == PORT: return
        self.p = subprocess.Popen([sys.executable, "-I", RELAY_PY], env=self.env, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        for _ in range(50):
            time.sleep(0.1)
            try:
                import socket; socket.create_connection(("127.0.0.1", self.port), 0.2).close(); return
            except OSError: pass
        raise RuntimeError("relay não subiu")
    def restart(self):
        if EXTERNAL and self.port == PORT:
            cmd = os.environ.get("PRIVMSG_RELAY_RESTART_CMD")
            if not cmd: raise RuntimeError("defina PRIVMSG_RELAY_RESTART_CMD")
            subprocess.run(cmd, shell=True, check=True); time.sleep(3); return
        self.p.terminate(); self.p.wait(5); self.start()
    def stop(self):
        if self.p: self.p.terminate(); self.p.wait(5)

def keygen():
    p = subprocess.run([HELPER], input='{"op":"keygen"}\n', capture_output=True, text=True, timeout=15)
    k = json.loads(p.stdout.splitlines()[0]); return k["private"], k["public"]

class Client:
    """Persistent profile. State survives process restarts via a JSON file."""
    def __init__(self, name, secret, public, url=URL):
        self.name, self.secret, self.public, self.url = name, secret, public, url
        self.path = os.path.join(WORK, name + ".json"); self.proc = None
        self.state = json.load(open(self.path)) if os.path.exists(self.path) else {"out": {}, "in": {}, "receipts": {}, "pending_receipts": {}}
    def save(self):
        tmp = self.path + ".tmp"; json.dump(self.state, open(tmp, "w")); os.replace(tmp, self.path)
    def open(self):
        self.q = queue.Queue()
        self.proc = subprocess.Popen([HELPER], stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, text=True, bufsize=1)
        threading.Thread(target=self._read, daemon=True).start()
        self._cmd({"op": "mailbox_init", "relay": self.url, "private": self.secret})
        self.wait(lambda m: m["op"] == "ready", 30, "ready")
        self.wait(lambda m: m["op"] == "mbox_synced", 30, "synced")
        self.flush()
    def _read(self):
        for line in self.proc.stdout:
            try: m = json.loads(line)
            except ValueError: continue
            if m["op"] == "mbox_frame": self.on_frame(m)
            self.q.put(m)
        self.q.put({"op": "closed"})
    def _cmd(self, v): self.proc.stdin.write(json.dumps(v) + "\n"); self.proc.stdin.flush()
    def wait(self, pred, timeout, what):
        end = time.time() + timeout
        while time.time() < end:
            try: m = self.q.get(timeout=0.2)
            except queue.Empty: continue
            if pred(m): return m
            if m["op"] in ("closed", "error"): raise RuntimeError(f"{self.name}: {m['op']} esperando {what}")
        raise TimeoutError(f"{self.name}: {what}")
    def drain(self, seconds=1.5):
        end = time.time() + seconds
        while time.time() < end:
            try: self.q.get(timeout=0.1)
            except queue.Empty: pass
    def kill(self):
        """Abrupt close (force-stop): no goodbye, nothing flushed."""
        if self.proc: self.proc.kill(); self.proc.wait(5); self.proc = None
    # --- backend contract ---
    def send_text(self, peer, text, mid=None):
        mid = mid or secrets.token_hex(16)
        self.state["out"][mid] = {"peer": peer, "frame": json.dumps({"t": "msg", "text": text}), "status": "queued"}
        self.save(); self.flush(); return mid
    def flush(self):
        """Publish everything still unconfirmed by the relay; same logical id on resend."""
        if not self.proc: return
        for mid, m in self.state["out"].items():
            if m["status"] == "queued": self._publish(mid, m["peer"], m["frame"])
        for rid, r in list(self.state["pending_receipts"].items()):
            self._publish(rid, r["peer"], r["frame"])
    def _publish(self, mid, peer, frame):
        self._cmd({"op": "mbox_send", "id": mid, "peer": peer, "data": base64.b64encode(frame.encode()).decode()})
        m = self.wait(lambda x: x["op"] in ("mbox_stored", "mbox_error") and x.get("id") == mid, 30, "stored")
        if m["op"] != "mbox_stored": return False
        if mid in self.state["out"] and self.state["out"][mid]["status"] == "queued":
            self.state["out"][mid]["status"] = "awaiting_recipient"   # relay accepted; still no ✓
        if mid in self.state["pending_receipts"]:
            wrap = self.state["pending_receipts"].pop(mid).get("ack_wrap")
            if wrap: self._cmd({"op": "mbox_delete", "wraps": [wrap]})
        self.save(); return True
    def on_frame(self, m):
        frame = json.loads(base64.b64decode(m["data"]))
        if frame["t"] == "msg":
            new = m["id"] not in self.state["in"]
            if new:
                self.state["in"][m["id"]] = {"from": m["author"], "text": frame["text"], "shown": 0, "displayed": False}
            self.state["in"][m["id"]]["shown"] += 0  # display counted by UI, not by delivery
            # (Re)acknowledge even duplicates: the earlier ✓ may have been lost.
            rid = hashlib.sha256(("r1" + m["id"]).encode()).hexdigest()[:32]
            if rid not in self.state["pending_receipts"] or new:
                self.state["pending_receipts"][rid] = {"peer": m["author"], "frame": json.dumps({"t": "rcpt", "of": m["id"], "level": 1}), "ack_wrap": m["wrap"]}
            self.save()
        elif frame["t"] == "rcpt":
            out = self.state["out"].get(frame["of"])
            if out and out["peer"] == m["author"]:   # authenticated via NIP-59 seal signature
                order = {"queued": 0, "awaiting_recipient": 1, "delivered": 2, "displayed": 3}
                new = "delivered" if frame["level"] == 1 else "displayed"
                if order[new] > order[out["status"]]: out["status"] = new
                self.save()
            self._cmd({"op": "mbox_delete", "wraps": [m["wrap"]]})
    def open_conversation(self):
        """Messages become visible on screen → ✓✓ receipts."""
        for mid, m in self.state["in"].items():
            if not m["displayed"]:
                m["displayed"] = True; m["shown"] += 1
                rid = hashlib.sha256(("r2" + mid).encode()).hexdigest()[:32]
                self.state["pending_receipts"][rid] = {"peer": m["from"], "frame": json.dumps({"t": "rcpt", "of": mid, "level": 2})}
        self.save(); self.flush()

# --- raw access-control probe (BIP-340 signing for disposable keys) --------
sys.path.insert(0, os.path.dirname(os.path.abspath(RELAY_PY)))
def sign_event(sk_hex, kind, tags, content=""):
    import importlib.util
    spec = importlib.util.spec_from_file_location("bip", RELAY_PY.replace("relay.py", "bip340.py")); bip = importlib.util.module_from_spec(spec); spec.loader.exec_module(bip)
    return bip.sign_event(sk_hex, kind, tags, content)

async def probe(url, sk, target_p):
    import websockets
    async with websockets.connect(url) as ws:
        chal = json.loads(await ws.recv())
        await ws.send(json.dumps(["REQ", "x", {"kinds": [1059], "#p": [target_p]}]))
        pre = json.loads(await ws.recv())
        auth = sign_event(sk, 22242, [["relay", url], ["challenge", chal[1]]])
        await ws.send(json.dumps(["AUTH", auth])); ok = json.loads(await ws.recv())
        await ws.send(json.dumps(["REQ", "y", {"kinds": [1059], "#p": [target_p]}]))
        post = json.loads(await ws.recv())
        await ws.send(json.dumps(["REQ", "z", {"kinds": [1059]}]))
        nofilter = json.loads(await ws.recv())
        return pre, ok, post, nofilter

def main():
    relay = Relay(); relay.start()
    sa, pa = keygen(); sb, pb = keygen(); sc, pc = keygen()
    A, B = Client("A", sa, pa), Client("B", sb, pb)
    try:
        # 1. A sends while B is offline, then A is force-closed.
        A.open(); m1 = A.send_text(pb, "sintético-1")
        check("relay ACK leva a 'aguardando destinatário', não a ✓", A.state["out"][m1]["status"] == "awaiting_recipient")
        A.kill()
        # 2. Relay restarts while nobody is connected.
        relay.restart()
        # 3. Access control: C cannot read B's mailbox; unauthenticated REQ refused.
        pre, ok, post, nf = asyncio.run(probe(URL, sc, pb))
        check("REQ sem autenticação recusado", pre[0] == "CLOSED" and "auth-required" in pre[2])
        check("AUTH NIP-42 aceito para perfil descartável", ok[0] == "OK" and ok[2] is True)
        check("terceiro autenticado não lê envelopes do destinatário", post[0] == "CLOSED" and "restricted" in post[2])
        check("REQ sem #p recusado", nf[0] == "CLOSED")
        # 4. B comes online, crashes after persisting but before its ✓ is stored (receipt lost).
        B.open(); B.drain(2)
        check("B recebeu após reinício do relay", m1 in B.state["in"])
        # simulate a lost receipt: forget the fact that it was published
        B.kill()
        B2 = Client("B", sb, pb); B2.state["pending_receipts"][hashlib.sha256(("r1" + m1).encode()).hexdigest()[:32]] = {"peer": pa, "frame": json.dumps({"t": "rcpt", "of": m1, "level": 1})}; B2.save()
        B2.open(); B2.drain(2)
        check("B exibe a mensagem uma única vez após reconexão", len(B2.state["in"]) == 1)
        # 5. A resends the same logical id (lost relay ACK scenario) → still one copy.
        A2 = Client("A", sa, pa); A2.state["out"][m1]["status"] = "queued"; A2.save()
        A2.open(); A2.drain(3)
        B2.drain(2)
        check("reenvio com mesmo id lógico não duplica em B", len(B2.state["in"]) == 1)
        check("A recupera ✓ ao voltar (recibo sobreviveu com A offline)", A2.state["out"][m1]["status"] == "delivered")
        # 6. B opens the conversation → ✓✓ to A (A online).
        B2.open_conversation(); A2.drain(3)
        check("A recebe ✓✓ quando B abre a conversa", A2.state["out"][m1]["status"] == "displayed")
        check("mensagem exibida exatamente uma vez", B2.state["in"][m1]["shown"] == 1)
        # 7. Restart everything once more: no duplicates, no status regression.
        A2.kill(); B2.kill(); relay.restart()
        B3, A3 = Client("B", sb, pb), Client("A", sa, pa); B3.open(); A3.open(); B3.drain(2); A3.drain(2)
        check("após novo reinício: sem duplicata e sem regressão de status",
              len(B3.state["in"]) == 1 and A3.state["out"][m1]["status"] == "displayed")
        B3.kill(); A3.kill()
    finally:
        relay.stop()
    # 8. Expiration with a short-retention relay (local only).
    r2 = Relay(retention=3, port=PORT + 1, db="exp.sqlite3"); r2.start()
    try:
        url2 = f"ws://127.0.0.1:{PORT + 1}"
        X, Y = Client("X", sa, pa, url2), Client("Y", sb, pb, url2)
        X.open(); mx = X.send_text(pb, "sintético-exp"); X.kill(); time.sleep(4)
        Y.open(); Y.drain(2)
        check("envelope expirado não é entregue; remetente continua sem ✓ (sem falso sucesso)",
              mx not in Y.state["in"] and X.state["out"][mx]["status"] == "awaiting_recipient")
        Y.kill()
    finally:
        r2.stop()
    failed = [n for n, ok in results if not ok]
    print(f"\n{len(results) - len(failed)}/{len(results)} verificações passaram", flush=True)
    sys.exit(1 if failed else 0)

if __name__ == "__main__":
    main()
