#!/usr/bin/env python3
"""PrivMsg test mailbox relay (v1). Test use only, behind loopback/SSH tunnel.

Implements only what the mailbox needs:
- NIP-42: every connection gets an AUTH challenge; nothing is served or
  stored before a valid kind-22242 response.
- EVENT kind 1059 (NIP-59 gift wrap) with exactly one `p` tag, signed, within
  size limit and per-recipient/per-publisher quotas. Stored in SQLite.
- REQ only for kinds [1059] and `#p` equal to the authenticated key.
- EVENT kind 5 from the authenticated recipient deletes its own envelopes.
- Retention: RETENTION_SECONDS from storage (default 7 days) or the event's
  NIP-40 expiration, whichever is first. Purged on startup and periodically.

Logs never contain event content, ids or public keys.
"""
import asyncio, hashlib, json, os, secrets, sqlite3, sys, time
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))  # bip340 and vendored deps
import websockets  # noqa: E402

HOST = os.environ.get("PRIVMSG_RELAY_HOST", "127.0.0.1")
PORT = int(os.environ.get("PRIVMSG_RELAY_PORT", "7447"))
URL = os.environ.get("PRIVMSG_RELAY_URL", f"ws://127.0.0.1:{PORT}")
DB = os.environ.get("PRIVMSG_RELAY_DB", "mailbox.sqlite3")
RETENTION = int(os.environ.get("PRIVMSG_RELAY_RETENTION_SECONDS", str(7 * 24 * 3600)))
MAX_EVENT = int(os.environ.get("PRIVMSG_RELAY_MAX_EVENT_BYTES", str(96 * 1024)))
MAX_PER_RECIPIENT = int(os.environ.get("PRIVMSG_RELAY_MAX_PER_RECIPIENT", "1000"))
MAX_PER_PUBLISHER_HOUR = int(os.environ.get("PRIVMSG_RELAY_MAX_PER_PUBLISHER_HOUR", "600"))
MAX_CONNECTIONS = int(os.environ.get("PRIVMSG_RELAY_MAX_CONNECTIONS", "64"))
if HOST not in ("127.0.0.1", "::1", "localhost"):
    sys.exit("recusado: o relay de teste só escuta em loopback")

from bip340 import schnorr_verify  # noqa: E402

def _hex(v, n): return isinstance(v, str) and len(v) == n and all(c in "0123456789abcdef" for c in v)
def valid_event(ev):
    try:
        if not (_hex(ev["id"], 64) and _hex(ev["pubkey"], 64) and _hex(ev["sig"], 128)): return False
        if not isinstance(ev["kind"], int) or not isinstance(ev["created_at"], int) or not isinstance(ev["content"], str): return False
        if not isinstance(ev["tags"], list) or not all(isinstance(t, list) and all(isinstance(x, str) for x in t) for t in ev["tags"]): return False
        ser = json.dumps([0, ev["pubkey"], ev["created_at"], ev["kind"], ev["tags"], ev["content"]], separators=(",", ":"), ensure_ascii=False).encode()
        h = hashlib.sha256(ser).digest()
        return h.hex() == ev["id"] and schnorr_verify(h, bytes.fromhex(ev["pubkey"]), bytes.fromhex(ev["sig"]))
    except (KeyError, TypeError, ValueError):
        return False
def tags(ev, name): return [t[1] for t in ev["tags"] if len(t) >= 2 and t[0] == name]

# --- storage ---------------------------------------------------------------
db = sqlite3.connect(DB, isolation_level=None)
db.execute("PRAGMA journal_mode=WAL")
db.execute("CREATE TABLE IF NOT EXISTS wraps(id TEXT PRIMARY KEY, recipient TEXT NOT NULL, publisher TEXT NOT NULL, stored INTEGER NOT NULL, expires INTEGER NOT NULL, raw TEXT NOT NULL)")
db.execute("CREATE INDEX IF NOT EXISTS wraps_recipient ON wraps(recipient, stored)")
def purge():
    n = db.execute("DELETE FROM wraps WHERE expires <= ?", (int(time.time()),)).rowcount
    if n: log(f"retenção: {n} envelope(s) expirado(s) removido(s)")
def log(msg): print(time.strftime("%Y-%m-%dT%H:%M:%S"), msg, flush=True)

subscribers = {}  # websocket -> {sub_id: recipient}
connections = 0

async def handle(ws):
    global connections
    if connections >= MAX_CONNECTIONS:
        await ws.close(1013, "busy"); return
    connections += 1
    challenge = secrets.token_hex(16)
    authed = None
    subscribers[ws] = {}
    async def send(*msg): await ws.send(json.dumps(list(msg), separators=(",", ":")))
    try:
        await send("AUTH", challenge)
        async for raw in ws:
            if isinstance(raw, bytes) or len(raw) > MAX_EVENT + 1024:
                await send("NOTICE", "invalid: too large"); continue
            try: msg = json.loads(raw)
            except ValueError: await send("NOTICE", "invalid: json"); continue
            if not isinstance(msg, list) or not msg: continue
            kind = msg[0]
            if kind == "AUTH" and len(msg) == 2 and isinstance(msg[1], dict):
                ev = msg[1]
                ok = (valid_event(ev) and ev["kind"] == 22242 and tags(ev, "challenge") == [challenge]
                      and [u.rstrip("/") for u in tags(ev, "relay")] == [URL.rstrip("/")] and abs(ev["created_at"] - time.time()) < 600)
                if ok: authed = ev["pubkey"]
                await send("OK", ev.get("id", ""), ok, "" if ok else "auth-required: invalid auth")
            elif kind == "EVENT" and len(msg) == 2 and isinstance(msg[1], dict):
                await on_event(msg[1], authed, send)
            elif kind == "REQ" and len(msg) >= 3 and isinstance(msg[1], str) and len(msg[1]) <= 64:
                sid = msg[1]
                if authed is None: await send("CLOSED", sid, "auth-required: authenticate first"); continue
                filters = msg[2:]
                if not all(isinstance(f, dict) and f.get("kinds") == [1059] and f.get("#p") == [authed] and set(f) <= {"kinds", "#p", "limit", "since"} for f in filters):
                    await send("CLOSED", sid, "restricted: only your own kind 1059 envelopes"); continue
                if len(subscribers[ws]) >= 4 and sid not in subscribers[ws]:
                    await send("CLOSED", sid, "restricted: too many subscriptions"); continue
                purge()
                for (row,) in db.execute("SELECT raw FROM wraps WHERE recipient=? AND expires>? ORDER BY stored", (authed, int(time.time()))):
                    await send("EVENT", sid, json.loads(row))
                subscribers[ws][sid] = authed
                await send("EOSE", sid)
            elif kind == "CLOSE" and len(msg) == 2:
                subscribers[ws].pop(msg[1], None)
    except websockets.ConnectionClosed:
        pass
    finally:
        subscribers.pop(ws, None); connections -= 1

async def on_event(ev, authed, send):
    eid = ev.get("id", "") if isinstance(ev.get("id"), str) else ""
    if authed is None: return await send("OK", eid, False, "auth-required: authenticate first")
    if len(json.dumps(ev)) > MAX_EVENT: return await send("OK", eid, False, "invalid: event too large")
    if not valid_event(ev): return await send("OK", eid, False, "invalid: bad signature or id")
    now = int(time.time())
    if ev["kind"] == 5:
        ids = [i for i in tags(ev, "e") if _hex(i, 64)][:100]
        if ev["pubkey"] != authed or not ids: return await send("OK", eid, False, "restricted: only the recipient may delete")
        n = sum(db.execute("DELETE FROM wraps WHERE id=? AND recipient=?", (i, authed)).rowcount for i in ids)
        log(f"exclusão pelo destinatário: {n} envelope(s)")
        return await send("OK", eid, True, "")
    if ev["kind"] != 1059: return await send("OK", eid, False, "blocked: only kind 1059 is accepted")
    p = tags(ev, "p")
    if len(p) != 1 or not _hex(p[0], 64): return await send("OK", eid, False, "invalid: exactly one recipient")
    exp = [int(x) for x in tags(ev, "expiration") if x.isdigit()]
    expires = min([now + RETENTION] + exp)
    if expires <= now: return await send("OK", eid, False, "invalid: expired")
    if db.execute("SELECT 1 FROM wraps WHERE id=?", (ev["id"],)).fetchone():
        return await send("OK", eid, True, "duplicate: already stored")
    if db.execute("SELECT COUNT(*) FROM wraps WHERE recipient=?", (p[0],)).fetchone()[0] >= MAX_PER_RECIPIENT:
        return await send("OK", eid, False, "rate-limited: recipient mailbox full")
    if db.execute("SELECT COUNT(*) FROM wraps WHERE publisher=? AND stored>?", (authed, now - 3600)).fetchone()[0] >= MAX_PER_PUBLISHER_HOUR:
        return await send("OK", eid, False, "rate-limited: publisher quota")
    db.execute("INSERT INTO wraps VALUES(?,?,?,?,?,?)", (ev["id"], p[0], authed, now, expires, json.dumps(ev, separators=(",", ":"))))
    await send("OK", eid, True, "")
    for ws, subs in list(subscribers.items()):
        for sid, who in list(subs.items()):
            if who == p[0]:
                try: await ws.send(json.dumps(["EVENT", sid, ev], separators=(",", ":")))
                except websockets.ConnectionClosed: pass

async def janitor():
    while True:
        await asyncio.sleep(300); purge()

async def main():
    purge()
    async with websockets.serve(handle, HOST, PORT, max_size=MAX_EVENT + 1024, ping_interval=30):
        log(f"relay de teste em {HOST}:{PORT}, retenção {RETENTION}s")
        await janitor()

if __name__ == "__main__":
    asyncio.run(main())
