#!/usr/bin/env python3
"""Synthetic local relay: deliberately reject fragments to test safe retry."""
import asyncio, base64, json, os, sys
import websockets

binary=sys.argv[1]
class Relay:
    def __init__(self):
        self.subscriptions={}; self.attempts={}; self.original={}; self.request_author=None
        self.first_rejection=asyncio.Event(); self.cancel_id=None; self.deletion=None; self.reject_limit=int(os.environ.get("PRIVMSG_TEST_REJECT_COUNT","2"))
    async def handle(self,ws):
        self.subscriptions[ws]=[]
        try:
            async for raw in ws:
                msg=json.loads(raw)
                if msg[0]=='REQ':
                    sid,flt=msg[1],msg[2];self.subscriptions[ws].append((sid,flt))
                    await ws.send(json.dumps(['EOSE',sid]))
                elif msg[0]=='EVENT':
                    event=msg[1]; eid=event['id']; kind=event['kind']
                    if kind==29978 and event['pubkey']==self.request_author:
                        count=self.attempts.get(eid,0)+1;self.attempts[eid]=count
                        if eid in self.original: assert self.original[eid]==event, 'evento alterado durante retentativa'
                        else: self.original[eid]=event
                        if count<=self.reject_limit:
                            if self.cancel_id is None: self.first_rejection.set()
                            await ws.send(json.dumps(['OK',eid,False,'rate-limited: synthetic']))
                            continue
                    await ws.send(json.dumps(['OK',eid,True,'']))
                    if kind==5: self.deletion=event
                    if kind==29978:
                        for conn,subscriptions in list(self.subscriptions.items()):
                            for sid,flt in subscriptions:
                                if event['kind'] in flt.get('kinds',[]) and any(t[0]=='p' and t[1] in flt.get('#p',[]) for t in event['tags']):
                                    await conn.send(json.dumps(['EVENT',sid,event]))
        except websockets.exceptions.ConnectionClosed:
            pass
        finally:
            self.subscriptions.pop(ws,None)
async def process():
    env=dict(os.environ,PRIVMSG_NOSTR_TEST_LOCAL='1')
    return await asyncio.create_subprocess_exec(binary,stdin=asyncio.subprocess.PIPE,stdout=asyncio.subprocess.PIPE,stderr=asyncio.subprocess.DEVNULL,env=env)
async def command(p,value):
    p.stdin.write((json.dumps(value,separators=(',',':'))+'\n').encode());await p.stdin.drain()
async def receive(p,op,timeout=90):
    async def wait():
        while True:
            line=await p.stdout.readline()
            if not line: raise RuntimeError('helper encerrado')
            value=json.loads(line)
            if value.get('op')=='error': raise RuntimeError('helper: '+value.get('code','error'))
            if value.get('op')==op:return value
    return await asyncio.wait_for(wait(),timeout)
async def keys():
    p=await process();await command(p,{'op':'keygen'});result=await receive(p,'keys',10);await p.wait();return result
async def main():
    relay=Relay(); akey=await keys();bkey=await keys();relay.request_author=akey['public']
    async with websockets.serve(relay.handle,'127.0.0.1',0,max_size=2*1024*1024) as server:
        port=server.sockets[0].getsockname()[1];endpoint='ws://127.0.0.1:'+str(port)
        a=await process();b=await process()
        try:
            await command(a,{'op':'init','relay':endpoint,'private':akey['private'],'peer':bkey['public']})
            await command(b,{'op':'init','relay':endpoint,'private':bkey['private'],'peer':akey['public']})
            await receive(a,'ready');await receive(b,'ready')
            ident=os.urandom(16).hex();payload=b'synthetic local test'
            await command(a,{'op':'send','id':ident,'peer':bkey['public'],'data':base64.b64encode(payload).decode()})
            if relay.reject_limit>=4:
                async def wait_error():
                    while True:
                        line=await a.stdout.readline()
                        if not line: raise RuntimeError('helper encerrado')
                        value=json.loads(line)
                        if value.get('op')=='error': return value
                failure=await asyncio.wait_for(wait_error(),90)
                assert failure.get('code')=='relay_rate_limited', 'classificação incorreta'
                assert list(relay.attempts.values())==[4] and relay.deletion is None
                print('PASS: quatro recusas esgotam retentativas sem marcar entrega',flush=True)
                return
            arrived=await receive(b,'request',45)
            assert arrived['id']==ident and base64.b64decode(arrived['data'])==payload
            assert list(relay.attempts.values())==[3]
            reply=b'synthetic response'
            await command(b,{'op':'reply','id':ident,'peer':akey['public'],'data':base64.b64encode(reply).decode()})
            response=await receive(a,'response');assert base64.b64decode(response['data'])==reply
            await command(a,{'op':'ack','id':ident});await receive(a,'deletion_requested')
            removed=[t[1] for t in relay.deletion['tags'] if t[0]=='e']
            assert len(removed)==1 and len(set(removed))==1, 'IDs duplicados na exclusão'
            print('PASS: duas recusas, mesmo evento aceito, resposta e exclusão sem IDs duplicados',flush=True)
            relay.first_rejection.clear(); relay.cancel_id='pending'
            ident2=os.urandom(16).hex();await command(a,{'op':'send','id':ident2,'peer':bkey['public'],'data':base64.b64encode(payload).decode()})
            # Wait until the new event was rejected, then cancel before the 5s retry.
            for _ in range(100):
                if len(relay.attempts)>1: break
                await asyncio.sleep(.1)
            else: raise AssertionError('cancelamento sem rejeição inicial')
            candidate=next(e for e in relay.attempts if e not in removed)
            await command(a,{'op':'cancel','id':ident2});await asyncio.sleep(6)
            assert relay.attempts[candidate]==1, 'evento reenviado após cancelamento'
            print('PASS: cancelamento interrompe retentativa pendente',flush=True)
        finally:
            for p in (a,b):
                if p.returncode is None:
                    try: await command(p,{'op':'close'})
                    except (BrokenPipeError,ConnectionResetError): pass
                    try: await asyncio.wait_for(p.wait(),5)
                    except asyncio.TimeoutError: p.kill();await p.wait()
asyncio.run(main())
