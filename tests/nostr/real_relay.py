#!/usr/bin/env python3
"""Disposable test keys and random payloads; never prints keys or message data."""
import base64, json, os, queue, subprocess, sys, tempfile, threading, time
binary = sys.argv[1]
def read_stream(proc, q):
    try:
        for line in proc.stdout:
            try: q.put(json.loads(line))
            except (ValueError, UnicodeError): q.put({'op':'invalid'})
    finally: q.put({'op':'closed'})
def instance():
    p=subprocess.Popen([binary],stdin=subprocess.PIPE,stdout=subprocess.PIPE,stderr=subprocess.DEVNULL,text=True,bufsize=1)
    q=queue.Queue(); threading.Thread(target=read_stream,args=(p,q),daemon=True).start()
    return p,q
def send(p, value):
    p.stdin.write(json.dumps(value,separators=(',',':'))+'\n'); p.stdin.flush()
def await_op(q, op, timeout=90):
    end=time.monotonic()+timeout
    while time.monotonic()<end:
        item=q.get(timeout=max(0.1,end-time.monotonic()))
        if item['op']==op: return item
        if item['op'] in ('error','closed','invalid'): raise RuntimeError(item['op'])
    raise TimeoutError(op)
def await_request(receiver, sender, timeout=180):
    started=time.monotonic()
    end=started+timeout
    progress=0
    received=[]
    while time.monotonic()<end:
        try:
            item=sender.get_nowait()
            if item.get('op')=='test_progress': progress=item.get('index',0)
            if item.get('op') in ('error','closed','invalid'): raise RuntimeError('emissor: %s (%s); fragmentos aceitos %s, recebidos %s' % (item['op'],item.get('code',''),progress,received))
        except queue.Empty: pass
        try: item=receiver.get(timeout=min(1,max(0.1,end-time.monotonic())))
        except queue.Empty: continue
        if item.get('op')=='test_received': received.append((item.get('index'),round(time.monotonic()-started,1)))
        if item.get('op')=='request': return item
        if item.get('op') in ('error','closed','invalid'): raise RuntimeError('destinatário: '+item['op'])
    raise TimeoutError('quadro não chegou; fragmentos aceitos: %s; recebidos: %s' % (progress,received))
def keygen():
    p,q=instance()
    try:
        send(p,{'op':'keygen'}); item=await_op(q,'keys',10)
        return item['private'],item['public']
    finally:
        p.terminate(); p.wait(timeout=5)
def gpg_attachment_frame():
    with tempfile.TemporaryDirectory(prefix='privmsg-nostr-gpg-') as home:
        os.chmod(home,0o700)
        gpg=['gpg','--homedir',home,'--no-options','--batch','--yes','--no-tty','--pinentry-mode','loopback','--passphrase','']
        def run(args,data=None):
            return subprocess.run(gpg+args,input=data,stdout=subprocess.PIPE,stderr=subprocess.DEVNULL,check=True).stdout
        try:
            run(['--quick-gen-key','Synthetic test','ed25519','sign','0'])
            listing=run(['--with-colons','--fingerprint']).decode('utf-8')
            fpr=next(line.split(':')[9] for line in listing.splitlines() if line.startswith('fpr:'))
            run(['--quick-add-key',fpr,'cv25519','encrypt','0'])
            chunk=os.urandom(256*1024)
            envelope={'v':3,'conversation':os.urandom(32).hex(),'sender':fpr,'recipient':fpr,'type':'attachment_part','id':os.urandom(16).hex(),'attachment':os.urandom(16).hex(),'part':0,'parts':1,'name':'synthetic.bin','mime':'application/octet-stream','size':len(chunk),'created':int(time.time()),'expires':int(time.time())+300,'data':base64.b64encode(chunk).decode('ascii')}
            ciphertext=run(['--trust-model','always','--local-user',fpr,'--recipient',fpr,'--sign','--encrypt'],json.dumps(envelope,separators=(',',':')).encode())
            return json.dumps({'kind':'message','payload':base64.b64encode(ciphertext).decode('ascii')},separators=(',',':')).encode()
        finally:
            subprocess.run(['gpgconf','--homedir',home,'--kill','gpg-agent'],stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL,check=False)
secret_a,pub_a=keygen(); secret_b,pub_b=keygen()
a,qa=instance(); b,qb=instance()
try:
    send(a,{'op':'init','relay':'wss://relay.nostr.net','private':secret_a,'peer':pub_b})
    send(b,{'op':'init','relay':'wss://relay.nostr.net','private':secret_b,'peer':pub_a})
    assert await_op(qa,'ready')['public']==pub_a
    assert await_op(qb,'ready')['public']==pub_b
    print('Conexões com relay: prontas',flush=True)
    sizes = [int(n) for n in os.environ.get("PRIVMSG_TEST_SIZES", "60000,500000,1048576").split(",") if n]
    frames=[os.urandom(size) for size in sizes]
    if os.environ.get('PRIVMSG_TEST_GPG') == '1': frames.append(gpg_attachment_frame())
    for request in frames:
        size=len(request); started=time.monotonic(); ident=os.urandom(16).hex()
        print('Enviando quadro sintético: %d bytes' % size,flush=True)
        send(a,{'op':'send','id':ident,'peer':pub_b,'data':base64.b64encode(request).decode('ascii')})
        arrived=await_request(qb,qa,timeout=180)
        assert arrived['id']==ident and arrived['author']==pub_a and base64.b64decode(arrived['data'])==request
        reply=os.urandom(100)
        send(b,{'op':'reply','id':ident,'peer':pub_a,'data':base64.b64encode(reply).decode('ascii')})
        received=await_op(qa,'response',timeout=90)
        assert received['id']==ident and received['author']==pub_b and base64.b64decode(received['data'])==reply
        send(a,{'op':'ack','id':ident})
        assert await_op(qa,'deletion_requested')['id']==ident
        print('PASS: quadro de %d bytes e exclusão solicitada, %.2fs' % (size,time.monotonic()-started),flush=True)
    if os.environ.get('PRIVMSG_TEST_SHUTDOWN') == '1':
        send(a,{'op':'test_shutdown'})
        assert a.wait(timeout=10)==0
        print('PASS: stream encerrada finaliza o helper',flush=True)

finally:
    for p in (a,b):
        try:
            if p.poll() is None: send(p,{'op':'close'})
            p.stdin.close()
        except (BrokenPipeError, OSError): pass
        try: p.wait(timeout=5)
        except subprocess.TimeoutExpired: p.kill(); p.wait()
