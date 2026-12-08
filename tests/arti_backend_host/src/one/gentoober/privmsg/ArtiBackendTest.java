package one.gentoober.privmsg;
import android.content.Context;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
public final class ArtiBackendTest {
 static final String A=repeat('a'), B=repeat('b'), X=repeat('c'), D=repeat('d'), E=repeat('e'), F=repeat('f');
 static String repeat(char x){char[] a=new char[64];Arrays.fill(a,x);return new String(a);}
 static void check(boolean b,String reason){if(!b)throw new AssertionError(reason);}
 static void deliver(ArtiBackend from,String host,String expected)throws Exception {
  long end=System.nanoTime()+TimeUnit.MINUTES.toNanos(4);Exception last=null;
  while(System.nanoTime()<end){try{check(Arrays.equals(expected.getBytes(StandardCharsets.US_ASCII),from.send(host,expected.getBytes(StandardCharsets.US_ASCII))),"wrong echo");return;}catch(IOException e){last=e;Thread.sleep(2000);}}
  throw new AssertionError("onion timeout",last);
 }
 static void downgrade()throws Exception {
  try(ServerSocket server=new ServerSocket(0,1,InetAddress.getByName("127.0.0.1"))){
   Thread t=new Thread(()->{try(Socket s=server.accept()){InputStream in=s.getInputStream();byte[] hello=new byte[3];new DataInputStream(in).readFully(hello);check(Arrays.equals(hello,new byte[]{5,1,2}),"client must require isolation auth");s.getOutputStream().write(new byte[]{5,0});s.getOutputStream().flush();}catch(Exception e){throw new RuntimeException(e);}});t.start();
   boolean rejected=false;try{ArtiBackend.sendToSocks("d573yaiy5tu4qm777cyzcui7gf5jaa5jspe5lk3dbd5pv5lyxcvgy4yd.onion",new byte[]{1},server.getLocalPort(),A);}catch(IOException e){rejected=true;}t.join();check(rejected,"unauthenticated downgrade accepted");
  }
  System.out.println("PASS: SOCKS exige isolamento e recusa downgrade");
 }
 static void cancelInFlight(Context c)throws Exception {
  try(ServerSocket server=new ServerSocket(0,1,InetAddress.getByName("127.0.0.1"))){
   ArtiBackend owner=new ArtiBackend(c,A,data->data);CountDownLatch accepted=new CountDownLatch(1),done=new CountDownLatch(1);
   Thread t=new Thread(()->{try{ArtiBackend.sendToSocks("d573yaiy5tu4qm777cyzcui7gf5jaa5jspe5lk3dbd5pv5lyxcvgy4yd.onion",new byte[]{1},server.getLocalPort(),A,owner);}catch(IOException expected){}finally{done.countDown();}});t.start();
   try(Socket pending=server.accept()){accepted.countDown();check(accepted.await(2,TimeUnit.SECONDS),"socket ausente");owner.close();check(done.await(3,TimeUnit.SECONDS),"socket de saída não foi encerrado");}
   t.join();
  }
  System.out.println("PASS: encerramento interrompe envio em trânsito");
 }
 static void submittedAfterFrame()throws Exception {
  try(ServerSocket server=new ServerSocket(0,1,InetAddress.getByName("127.0.0.1"))){
   CountDownLatch beforeConnect=new CountDownLatch(1), allowConnect=new CountDownLatch(1), frameRead=new CountDownLatch(1), allowReply=new CountDownLatch(1), submitted=new CountDownLatch(1);
   ExecutorService executor=Executors.newFixedThreadPool(2);
   Future<?> peer=executor.submit(()->{try(Socket s=server.accept()){
    DataInputStream in=new DataInputStream(s.getInputStream());DataOutputStream out=new DataOutputStream(s.getOutputStream());
    byte[] hello=new byte[3];in.readFully(hello);out.write(new byte[]{5,2});out.flush();
    check(in.readUnsignedByte()==1,"versão de autenticação");byte[] user=new byte[in.readUnsignedByte()];in.readFully(user);byte[] pass=new byte[in.readUnsignedByte()];in.readFully(pass);out.write(new byte[]{1,0});out.flush();
    byte[] header=new byte[4];in.readFully(header);int nameLength=in.readUnsignedByte();byte[] name=new byte[nameLength];in.readFully(name);in.readUnsignedShort();
    beforeConnect.countDown();check(allowConnect.await(5,TimeUnit.SECONDS),"conexão não liberada");out.write(new byte[]{5,0,0,1,127,0,0,1,0,80});out.flush();
    byte[] frame=new byte[in.readInt()];in.readFully(frame);check(Arrays.equals(frame,new byte[]{1,2,3}),"quadro divergente");frameRead.countDown();
    check(allowReply.await(5,TimeUnit.SECONDS),"resposta não liberada");out.writeInt(1);out.writeByte(9);out.flush();
   }catch(Exception e){throw new RuntimeException(e);}});
   Future<byte[]> result=executor.submit(()->ArtiBackend.sendToSocks("d573yaiy5tu4qm777cyzcui7gf5jaa5jspe5lk3dbd5pv5lyxcvgy4yd.onion",new byte[]{1,2,3},server.getLocalPort(),A,null,submitted::countDown));
   try {
    check(beforeConnect.await(5,TimeUnit.SECONDS),"SOCKS não conectado");check(submitted.getCount()==1,"callback ocorreu antes do envio");allowConnect.countDown();
    check(frameRead.await(5,TimeUnit.SECONDS) && submitted.await(5,TimeUnit.SECONDS),"quadro ou callback ausente");check(!result.isDone(),"retorno ocorreu antes do recibo");allowReply.countDown();
    check(Arrays.equals(result.get(5,TimeUnit.SECONDS),new byte[]{9}),"resposta divergente");peer.get(5,TimeUnit.SECONDS);
   } finally { allowConnect.countDown();allowReply.countDown();executor.shutdownNow(); }
  }
  System.out.println("PASS: callback Tor somente após quadro enviado e antes da resposta");
 }
 static File fixture(Context c,File root,String id)throws Exception {
  File target=c.getDir("onion-"+id,0), data=new File(root,"tor-"+id);data.mkdirs();
  Files.setPosixFilePermissions(target.toPath(),java.nio.file.attribute.PosixFilePermissions.fromString("rwx------"));Files.setPosixFilePermissions(data.toPath(),java.nio.file.attribute.PosixFilePermissions.fromString("rwx------"));
  File conf=new File(root,"torrc-"+id);Files.write(conf.toPath(),Arrays.asList("DataDirectory "+data,"DisableNetwork 1","SocksPort 0","HiddenServiceDir "+target,"HiddenServiceVersion 3","HiddenServicePort 80 127.0.0.1:9"));
  Process p=new ProcessBuilder("tor","-f",conf.getAbsolutePath()).redirectError(new File("/dev/null")).redirectOutput(new File("/dev/null")).start();
  try{long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);while(!new File(target,"hostname").isFile()&&p.isAlive()&&System.nanoTime()<end)Thread.sleep(100);check(new File(target,"hostname").isFile(),"fixture legado indisponível");}
  finally{p.destroy();p.waitFor(15,TimeUnit.SECONDS);}
  return target;
 }
 @SuppressWarnings("unchecked") static Set<String> unusable()throws Exception{java.lang.reflect.Field f=ArtiBackend.class.getDeclaredField("UNUSABLE");f.setAccessible(true);return (Set<String>)f.get(null);}
 public static void main(String[] args)throws Exception {
  File root=new File(args[0]);Context c=new Context(new File(root,"context"),args[1]);downgrade();cancelInFlight(c);submittedAfterFrame();
  check(ArtiBackend.anyActiveFailure(new HashSet<String>(Arrays.asList(A)),Arrays.asList(A,B)),"falha em relação anterior ignorada");
  check(ArtiBackend.anyActiveFailure(new HashSet<String>(Arrays.asList(B)),Arrays.asList(A,B)),"falha na nova relação ignorada");
  check(!ArtiBackend.anyActiveFailure(new HashSet<String>(Arrays.asList(X)),Arrays.asList(A,B)),"falha em relação encerrada afetou ativas");
  System.out.println("PASS: recarga falha quando qualquer relação ativa é recusada");
  File valid=fixture(c,root,D), mismatch=fixture(c,root,E);
  Files.copy(new File(valid,"hs_ed25519_secret_key").toPath(),new File(mismatch,"hs_ed25519_secret_key").toPath(),StandardCopyOption.REPLACE_EXISTING);
  byte[] legacy=Files.readAllBytes(new File(valid,"hs_ed25519_secret_key").toPath());
  File privateRoot=c.getDir("privmsg-arti",0);File orphan=new File(privateRoot,"validate-orphan");orphan.mkdirs();Files.write(new File(orphan,"synthetic-secret").toPath(),new byte[]{1});
  File outside=new File(root,"outside");outside.mkdirs();Files.write(new File(outside,"keep").toPath(),new byte[]{1});
  Files.createSymbolicLink(new File(privateRoot,"validate-symlink").toPath(),outside.toPath());
  ArtiBackend.registerKnownRelations(c,Arrays.asList(X,D,E));
  check(!orphan.exists() && !Files.exists(new File(privateRoot,"validate-symlink").toPath(),LinkOption.NOFOLLOW_LINKS) && new File(outside,"keep").exists(),"limpeza de temporários insegura");
  check(!unusable().contains(D) && unusable().contains(E),"validação de chave legada incorreta");
  check(ArtiBackend.identityUnavailable(X),"chave persistida ausente não foi sinalizada");
  ArtiBackendInterruptionTest.forceRetry(E);boolean rejected=false;
  try{new ArtiBackend(c,E,x->x).start();}catch(Exception expected){rejected=true;}
  check(rejected&&ArtiBackend.identityUnavailable(E),"chave divergente foi aceita na revalidação");
  check(Arrays.equals(legacy,Files.readAllBytes(new File(valid,"hs_ed25519_secret_key").toPath())),"segredo legado alterado");
  System.out.println("PASS: legado válido, par divergente e limpeza segura de temporários");
  if(Boolean.getBoolean("privmsg.quick"))return;
  ArtiBackend a=new ArtiBackend(c,A,data->data), b=new ArtiBackend(c,B,data->data);
  a.start();String addrA=a.getOnion();
  String prepared=ArtiBackend.createLocalIdentity(c,F);
  check(OnionAddress.valid(prepared) && addrA.equals(a.getOnion()),"criação local afetou serviço ativo");
  ArtiBackend preparedService=new ArtiBackend(c,F,data->data);preparedService.start();
  check(prepared.equals(preparedService.getOnion()),"onion preparado divergiu ao conectar");
  preparedService.close();check(addrA.equals(a.getOnion()),"fechamento alterou serviço existente");
  boolean missing=false;try{ArtiBackend invalid=new ArtiBackend(c,X,data->data);invalid.start();}catch(Exception e){missing=true;}
  check(missing && addrA.equals(a.getOnion()),"falha de relação afetou serviço ativo");
  b.start();String addrB=b.getOnion();check(!addrA.equals(addrB),"onions iguais");
  deliver(a,addrB,"sintetico-b");deliver(b,addrA,"sintetico-a");
  System.out.println("PASS: dois onions e quadros bidirecionais via Arti real");
  b.close();deliver(a,addrA,"continua-a");a.close();
  ArtiBackend.registerKnownRelations(c,Arrays.asList(A,B));
  a=new ArtiBackend(c,A,data->data);a.start();check(addrA.equals(a.getOnion()),"identidade mudou");a.close();
  ArtiBackend.deleteRelation(c,B);
  ArtiBackend.registerKnownRelations(c,Arrays.asList(A,X));
  a=new ArtiBackend(c,A,data->data);a.start();check(addrA.equals(a.getOnion()),"outra identidade alterada");a.close();
  boolean absent=false;try{ArtiBackend invalid=new ArtiBackend(c,X,data->data);invalid.start();}catch(Exception e){absent=true;}check(absent,"relacao antiga sem chave recriada");
  System.out.println("PASS: reinício, remoção seletiva e recusa de regenerar chave ausente");
 }
}
