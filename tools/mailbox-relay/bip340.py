"""BIP-340 Schnorr (pure Python, test relay only; not constant-time)."""
import hashlib, json, secrets, time
P = 2**256 - 2**32 - 977
N = 0xFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFEBAAEDCE6AF48A03BBFD25E8CD0364141
G = (0x79BE667EF9DCBBAC55A06295CE870B07029BFCDB2DCE28D959F2815B16F81798,
     0x483ADA7726A3C4655DA4FBFC0E1108A8FD17B448A68554199C47D08FFB10D4B8)
def _add(a, b):
    if a is None: return b
    if b is None: return a
    if a[0] == b[0] and a[1] != b[1]: return None
    if a == b: l = 3 * a[0] * a[0] * pow(2 * a[1], P - 2, P) % P
    else: l = (b[1] - a[1]) * pow(b[0] - a[0], P - 2, P) % P
    x = (l * l - a[0] - b[0]) % P
    return (x, (l * (a[0] - x) - a[1]) % P)
def _mul(p, n):
    r = None
    for i in range(256):
        if (n >> i) & 1: r = _add(r, p)
        p = _add(p, p)
    return r
def _tagged(tag, data):
    t = hashlib.sha256(tag.encode()).digest()
    return hashlib.sha256(t + t + data).digest()
def _lift(x):
    if x >= P: return None
    y = pow((pow(x, 3, P) + 7) % P, (P + 1) // 4, P)
    if pow(y, 2, P) != (pow(x, 3, P) + 7) % P: return None
    return (x, y if y % 2 == 0 else P - y)
def schnorr_verify(msg, pub, sig):
    if len(pub) != 32 or len(sig) != 64: return False
    pt = _lift(int.from_bytes(pub, "big"))
    r, s = int.from_bytes(sig[:32], "big"), int.from_bytes(sig[32:], "big")
    if pt is None or r >= P or s >= N: return False
    e = int.from_bytes(_tagged("BIP0340/challenge", sig[:32] + pub + msg), "big") % N
    R = _add(_mul(G, s), _mul((pt[0], P - pt[1]), e))
    return R is not None and R[1] % 2 == 0 and R[0] == r


def schnorr_sign(msg, sk):
    d0 = int.from_bytes(sk, "big"); Pk = _mul(G, d0)
    d = d0 if Pk[1] % 2 == 0 else N - d0
    t = (d ^ int.from_bytes(_tagged("BIP0340/aux", secrets.token_bytes(32)), "big")).to_bytes(32, "big")
    px = Pk[0].to_bytes(32, "big")
    k0 = int.from_bytes(_tagged("BIP0340/nonce", t + px + msg), "big") % N
    R = _mul(G, k0); k = k0 if R[1] % 2 == 0 else N - k0
    rx = R[0].to_bytes(32, "big")
    e = int.from_bytes(_tagged("BIP0340/challenge", rx + px + msg), "big") % N
    return rx + ((k + e * d) % N).to_bytes(32, "big")

def sign_event(sk_hex, kind, tags, content=""):
    sk = bytes.fromhex(sk_hex); pub = _mul(G, int.from_bytes(sk, "big"))[0].to_bytes(32, "big").hex()
    ev = {"pubkey": pub, "created_at": int(time.time()), "kind": kind, "tags": tags, "content": content}
    h = hashlib.sha256(json.dumps([0, pub, ev["created_at"], kind, tags, content], separators=(",", ":"), ensure_ascii=False).encode()).digest()
    ev["id"] = h.hex(); ev["sig"] = schnorr_sign(h, sk).hex(); return ev
