package one.gentoober.privmsg;
import android.content.Context;
import android.system.Os;
import java.io.File;
import java.util.*;
public final class ArtiBackendFailureTest {
 static String id(char c){char[] a=new char[64];Arrays.fill(a,c);return new String(a);}
 static void check(boolean b,String s){if(!b)throw new AssertionError(s);}
 public static void main(String[] args)throws Exception {
  String a=id('7'),b=id('8');Context c=new Context(new File(args[0],"failure"),args[1]);
  ArtiBackend.registerKnownRelations(c,Collections.<String>emptyList());
  ArtiBackend first=new ArtiBackend(c,a,x->x);first.start();String old=first.getOnion();
  Os.killInsteadOfHup=true;boolean failed=false;
  try {new ArtiBackend(c,b,x->x).start();}catch(Exception expected){failed=true;}
  check(failed,"process kill did not fail");
  boolean closed=false;try{first.getOnion();}catch(Exception expected){closed=true;}
  check(closed,"stale relation remained usable after process death");
  ArtiBackend.registerKnownRelations(c,Arrays.asList(a,b));
  first=new ArtiBackend(c,a,x->x);first.start();check(old.equals(first.getOnion()),"existing identity changed after failure");
  ArtiBackend second=new ArtiBackend(c,b,x->x);second.start();first.close();second.close();
  System.out.println("PASS: morte durante recarga falha fechado e permite recuperar as duas relações");
  // Kill the shared process *before* starting a different relationship. The
  // old backend is still registered; starting B must clear stale endpoints.
  ArtiBackend.registerKnownRelations(c,Arrays.asList(a,b));
  first=new ArtiBackend(c,a,x->x);first.start();check(old.equals(first.getOnion()),"identidade anterior divergente");
  java.lang.reflect.Field runtimeField=ArtiBackend.class.getDeclaredField("runtime");runtimeField.setAccessible(true);
  Object runtime=runtimeField.get(null);java.lang.reflect.Field processField=runtime.getClass().getDeclaredField("process");processField.setAccessible(true);
  Process process=(Process)processField.get(runtime);process.destroyForcibly();check(process.waitFor(15,java.util.concurrent.TimeUnit.SECONDS),"processo de teste não terminou");
  second=new ArtiBackend(c,b,x->x);second.start();check(second.getOnion()!=null,"relação B não iniciou");
  boolean stale=false;try{first.getOnion();}catch(Exception expected){stale=true;}check(stale,"relação A permaneceu ativa após morte");
  ArtiBackend recovered=new ArtiBackend(c,a,x->x);recovered.start();check(old.equals(recovered.getOnion()),"onion A mudou após recuperação");
  second.close();recovered.close();
  System.out.println("PASS: processo morto antes de iniciar B é substituído e A mantém o onion");
 }
}
