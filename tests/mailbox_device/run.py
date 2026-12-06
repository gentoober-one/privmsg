"""Run an already installed lab probe against an ephemeral localhost relay."""
import os
from pathlib import Path
import socket
import subprocess
import sys
from tempfile import TemporaryDirectory
import time

adb, serial = sys.argv[1:]
package = "one.gentoober.privmsg.mailboxlab"
def device(*args):
    return subprocess.check_output([adb, "-s", serial, *args], text=True, timeout=180).strip()

with TemporaryDirectory(prefix="privmsg-device-mailbox-") as tmp:
    with socket.socket() as s:
        s.bind(("127.0.0.1", 0))
        port = s.getsockname()[1]
    env = dict(os.environ, PRIVMSG_RELAY_PORT=str(port), PRIVMSG_RELAY_DB=str(Path(tmp)/"relay.db"))
    proc = subprocess.Popen([sys.executable, "-I", "tools/mailbox-relay/relay.py"], env=env,
                            stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    remote = None
    try:
        for _ in range(60):
            if proc.poll() is not None: raise RuntimeError("relay local indisponível")
            try:
                with socket.create_connection(("127.0.0.1", port), 0.2):
                    break
            except OSError:
                time.sleep(0.1)
        else:
            raise TimeoutError("relay local indisponível")
        # NIP-42 requires the URL in AUTH to match the relay URL. Preserve the
        # host port at the device end; never replace an existing reverse mapping.
        device("reverse", "--no-rebind", f"tcp:{port}", f"tcp:{port}")
        remote = f"tcp:{port}"
        result = device("shell", "am", "instrument", "--user", "0", "-w", "-e", "relay",
                        f"ws://127.0.0.1:{port}", f"{package}.probe/one.gentoober.privmsg.MailboxProbe")
        if "PASS OpenPGP" not in result or "INSTRUMENTATION_CODE: -1" not in result:
            raise RuntimeError("instrumentação sem PASS: " + result)
        print("PASS OpenPGP e caixa postal ARM64 em loopback, configuração, trabalho com rede e notificação genérica; um aparelho")
    finally:
        try:
            if remote: device("reverse", "--remove", remote)
        finally:
            proc.terminate()
            proc.wait(timeout=8)
