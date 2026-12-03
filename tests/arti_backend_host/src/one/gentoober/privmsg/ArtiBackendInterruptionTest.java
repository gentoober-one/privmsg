package one.gentoober.privmsg;
import android.content.Context;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public final class ArtiBackendInterruptionTest {
 static String id(char c){char[] a=new char[64];Arrays.fill(a,c);return new String(a);}
 static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
 static void awaitFile(Path f)throws Exception {long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);while(!Files.exists(f)&&System.nanoTime()<end)Thread.sleep(50);check(Files.exists(f),"helper não iniciou");}
 static void interruptHelper(Thread task,Path pidFile,AtomicBoolean interrupted)throws Exception {
  awaitFile(pidFile);long pid=Long.parseLong(new String(Files.readAllBytes(pidFile)).trim());
  task.interrupt();task.join(15000);check(!task.isAlive(),"worker não terminou");
  check(interrupted.get(),"sinal de interrupção foi perdido");
  check(!ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false),"auxiliar sobreviveu ao lock/liberação");
  Files.deleteIfExists(pidFile);
 }
 @SuppressWarnings("unchecked") static void forceRetry(String id)throws Exception {
  java.lang.reflect.Field field=ArtiBackend.class.getDeclaredField("RETRY_VALIDATION");field.setAccessible(true);
  ((Map<String,Long>)field.get(null)).put(id,0L);
 }
 public static void main(String[] args)throws Exception {
  File root=new File(args[0]),bin=new File(args[1]);Context c=new Context(new File(root,"interruption"),args[1]);
  Path marker=new File(bin,"libarti.so.hang").toPath(), pid=new File(bin,"libarti.so.pid").toPath();String legacy=id('d');
  File legacyDir=ArtiBackendTest.fixture(c,root,legacy);
  ArtiBackend.registerKnownRelations(c,Collections.<String>emptyList());
  Files.createFile(marker);AtomicBoolean interrupted=new AtomicBoolean();
  Thread worker=new Thread(()->{try{new ArtiBackend(c,id('a'),x->x).start();}catch(Exception expected){interrupted.set(Thread.currentThread().isInterrupted());}});
  worker.start();interruptHelper(worker,pid,interrupted);Files.delete(marker);
  ArtiBackend.registerKnownRelations(c,Collections.<String>emptyList());
  System.out.println("PASS: interrupção encerra auxiliar antes de liberar lock");
  Files.createFile(marker);interrupted.set(false);
  Thread validator=new Thread(()->{try{ArtiBackend.registerKnownRelations(c,Arrays.asList(legacy));}catch(Exception expected){interrupted.set(Thread.currentThread().isInterrupted());}});
  validator.start();interruptHelper(validator,pid,interrupted);Files.delete(marker);
  File privateRoot=c.getDir("privmsg-arti",0);File[] residue=privateRoot.listFiles((d,n)->n.startsWith("validate-"));
  check(residue!=null&&residue.length==0,"cópia temporária remanescente");
  System.out.println("PASS: interrupção encerra importador antes de limpar keystore temporário");
  // A valid C Tor key can fail validation transiently (e.g. binary unavailable).
  Path real=new File(bin,"libarti.so.real").toPath(),target=Files.readSymbolicLink(real);Files.delete(real);
  try{ArtiBackend.registerKnownRelations(c,Arrays.asList(legacy,id('c')));}finally{Files.createSymbolicLink(real,target);}
  check(ArtiBackend.identityUnavailable(legacy),"falha transitória não sinalizada");
  check(ArtiBackend.identityUnavailable(id('c')),"chave inexistente não sinalizada");
  ArtiBackend unaffected=new ArtiBackend(c,id('b'),x->x);unaffected.start();String otherOnion=unaffected.getOnion();
  forceRetry(legacy);String expected=new String(Files.readAllBytes(new File(legacyDir,"hostname").toPath())).trim();
  ArtiBackend recovered=new ArtiBackend(c,legacy,x->x);recovered.start();check(expected.equals(recovered.getOnion()),"onion mudou na recuperação");
  check(!ArtiBackend.identityUnavailable(legacy),"relação não foi recuperada");
  boolean closed=false;try{unaffected.getOnion();}catch(IOException expectedStop){closed=true;}check(closed,"runtime anterior não foi encerrado");
  unaffected=new ArtiBackend(c,id('b'),x->x);unaffected.start();check(otherOnion.equals(unaffected.getOnion()),"outra identidade mudou");
  recovered.close();unaffected.close();
  check(ArtiBackend.identityUnavailable(id('c')),"relação sem chave foi regenerada");
  System.out.println("PASS: revalidação recupera legado e preserva outro onion ativo");
 }
}
