import argparse,base64,contextlib,os,pathlib,socket,struct,subprocess,tempfile,threading,time
from cryptography.hazmat.primitives.asymmetric.x25519 import X25519PrivateKey
parser=argparse.ArgumentParser()
parser.add_argument('--arti',required=True,help='Arti host com restricted-discovery')
args=parser.parse_args()
temporary=tempfile.TemporaryDirectory(prefix='privmsg-arti-auth-real-')
root=pathlib.Path(temporary.name);os.umask(0o077)
arti=str(pathlib.Path(args.arti).resolve(strict=True))
def pair():
 s=X25519PrivateKey.generate();enc=lambda x:base64.b32encode(x).decode().rstrip('=');return enc(s.private_bytes_raw()),enc(s.public_key().public_bytes_raw())
def port():
 s=socket.socket();s.bind(('127.0.0.1',0));p=s.getsockname()[1];s.close();return p
secret,pub=pair();wrong,_=pair();echoport=port();listener=socket.socket();listener.setsockopt(socket.SOL_SOCKET,socket.SO_REUSEADDR,1);listener.bind(('127.0.0.1',echoport));listener.listen();listener.settimeout(1)
stop=threading.Event();procs=[]
def echo():
 while not stop.is_set():
  try:
   with listener.accept()[0] as s:s.settimeout(10);s.sendall(s.recv(16))
  except (OSError,TimeoutError):pass
threading.Thread(target=echo,daemon=True).start()
def tor(name,options):
 d=root/name;d.mkdir(mode=0o700);(d/'data').mkdir(mode=0o700)
 (d/'torrc').write_text(f'DataDirectory {d}/data\nLog notice file {d}/log\nAvoidDiskWrites 1\n'+options)
 p=subprocess.Popen(['tor','-f',str(d/'torrc')],stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL);procs.append(p);return p

def articonf(name,port,authdir=None,service=False):
 d=root/name;d.mkdir(mode=0o700)
 (d/'state').mkdir(mode=0o700);(d/'cache').mkdir(mode=0o700)
 conf=f'[storage]\nstate_dir="{d}/state"\ncache_dir="{d}/cache"\n[proxy]\nsocks_listen="127.0.0.1:{port}"\ndns_listen=[]\n[address_filter]\nallow_onion_addrs=true\n[logging]\nconsole="warn"\n'
 if authdir:conf+=f'[[storage.keystore.ctor.clients]]\nid="ctor-client"\npath="{authdir}"\n'
 if service:conf+=f'[onion_services."demo"]\nproxy_ports=[["80","127.0.0.1:{echoport}"]]\n[onion_services."demo".restricted_discovery]\nenabled=true\n[onion_services."demo".restricted_discovery.static_keys]\npeer="descriptor:x25519:{pub}"\n'
 (d/'arti.toml').write_text(conf);return d/'arti.toml'
def runarti(config,name):
 log=open(root/(name+'.log'),'wb');p=subprocess.Popen([arti,'-c',str(config),'proxy'],stdout=log,stderr=log);procs.append(p);return p
def socks(port,onion,timeout=30):
 try:
  with socket.create_connection(('127.0.0.1',port),timeout=timeout) as s:
   s.settimeout(timeout);s.sendall(b'\x05\x01\x00');r=s.recv(2)
   if r!=b'\x05\x00':return False
   host=onion.encode();s.sendall(b'\x05\x01\x00\x03'+bytes([len(host)])+host+struct.pack('!H',80));h=s.recv(4)
   if len(h)!=4 or h[1]!=0:return False
   if h[3]==1:s.recv(4)
   elif h[3]==4:s.recv(16)
   elif h[3]==3:s.recv(s.recv(1)[0])
   s.recv(2);s.sendall(b'test');return s.recv(4)==b'test'
 except (OSError,ValueError):return False
def wait(ok,deadline=360):
 end=time.monotonic()+deadline
 while time.monotonic()<end:
  if ok():return
  time.sleep(3)
 raise RuntimeError('timeout')
def close(p):
 p.terminate()
 try:p.wait(timeout=15)
 except subprocess.TimeoutExpired:p.kill();p.wait()
try:
 # C Tor v3 service, Arti 2.9 restricted-discovery client.
 svc=root/'ctor-service';svc.mkdir(mode=0o700);(svc/'authorized_clients').mkdir(mode=0o700);(svc/'authorized_clients'/'peer.auth').write_text('descriptor:x25519:'+pub+'\n')
 ts=tor('ctor-server',f'SocksPort 0\nHiddenServiceDir {svc}\nHiddenServicePort 80 127.0.0.1:{echoport}\n')
 wait(lambda:(svc/'hostname').exists(),90);onion=(svc/'hostname').read_text().strip()
 keys=root/'arti-client-keys';keys.mkdir(mode=0o700);(keys/'peer.auth_private').write_text(onion[:-6]+':descriptor:x25519:'+secret+'\n')
 ap=port();ac=runarti(articonf('arti-client',ap,keys),'arti-client')
 wait(lambda:socks(ap,onion,30));print('PASS: cliente Arti com credencial conectou ao serviço C Tor',flush=True)
 close(ac);close(ts)
 # Arti 2.9 restricted-discovery service, C Tor v3 client.
 ap2=port();config=articonf('arti-server',ap2,service=True)
 p=subprocess.run([arti,'-c',str(config),'hss','--nickname','demo','onion-address','--generate','if-needed'],capture_output=True,text=True,timeout=60)
 if p.returncode:raise RuntimeError('arti hss: '+p.stderr[-500:])
 onion=p.stdout.strip();assert len(onion)==62 and onion.endswith('.onion')
 a=runarti(config,'arti-server')
 k=root/'ctor-client-keys';k.mkdir(mode=0o700);(k/'peer.auth_private').write_text(onion[:-6]+':descriptor:x25519:'+secret+'\n')
 cp=port();client=tor('ctor-client',f'SocksPort 127.0.0.1:{cp}\nClientOnionAuthDir {k}\n')
 wait(lambda:socks(cp,onion,30));print('PASS: cliente C Tor com credencial conectou ao serviço Arti',flush=True)
 # A distinct wrong client must not connect to Arti service.
 bad=root/'badkeys';bad.mkdir(mode=0o700);(bad/'peer.auth_private').write_text(onion[:-6]+':descriptor:x25519:'+wrong+'\n')
 bp=port();wrong_client=tor('wrong-client',f'SocksPort 127.0.0.1:{bp}\nClientOnionAuthDir {bad}\n')
 # Wait until wrong Tor is bootstrapped, so failure isn't merely startup.
 wait(lambda:(root/'wrong-client'/'log').exists() and 'Bootstrapped 100%' in (root/'wrong-client'/'log').read_text(),240)
 assert not socks(bp,onion,90),'wrong key connected'
 print('PASS: cliente C Tor inicializado com chave errada não conectou ao serviço Arti',flush=True)
 close(wrong_client)
 none=root/'nonekeys';none.mkdir(mode=0o700)
 np=port();no_key=tor('no-key-client',f'SocksPort 127.0.0.1:{np}\nClientOnionAuthDir {none}\n')
 wait(lambda:(root/'no-key-client'/'log').exists() and 'Bootstrapped 100%' in (root/'no-key-client'/'log').read_text(),240)
 assert not socks(np,onion,90),'client without key connected'
 print('PASS: cliente C Tor sem chave não conectou ao serviço Arti',flush=True)
finally:
 stop.set();listener.close()
 for p in procs:
  if p.poll() is None:close(p)
 temporary.cleanup()
