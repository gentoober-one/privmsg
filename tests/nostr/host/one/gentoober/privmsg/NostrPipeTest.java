package one.gentoober.privmsg;
import android.content.Context;
import java.util.concurrent.*;

/** Local synthetic helper: stdout says ready, stdin is intentionally never read. */
public final class NostrPipeTest {
  public static void main(String[] args) throws Exception {
    String id=new String(new char[64]).replace('\0','a');
    String other=new String(new char[64]).replace('\0','b');
    NostrBackend backend=new NostrBackend(new Context(args[0]),id,NostrBackend.RELAY,id,other,(author,data)->null);
    ExecutorService pool=Executors.newCachedThreadPool();
    try {
      backend.start();
      java.util.concurrent.atomic.AtomicBoolean submitted=new java.util.concurrent.atomic.AtomicBoolean();
      Future<?> blocked=pool.submit(()->{try{backend.send(other,new byte[1024*1024],()->submitted.set(true));}catch(Exception expected){}});
      Thread.sleep(500);
      if(blocked.isDone())throw new AssertionError("pipe não saturado");
      if(submitted.get())throw new AssertionError("callback ocorreu antes de concluir a escrita no helper");
      Future<?> closing=pool.submit(()->{try{backend.closeAndAwait();}catch(Exception failure){throw new RuntimeException(failure);}});
      closing.get(10,TimeUnit.SECONDS);blocked.get(10,TimeUnit.SECONDS);
      if(submitted.get())throw new AssertionError("envio interrompido marcou submissão");
      try { backend.localAddress();throw new AssertionError("helper morto aceito"); }
      catch(java.io.IOException expected) { }
      NostrBackend reopened=new NostrBackend(new Context(args[0]),id,NostrBackend.RELAY,id,other,(author,data)->null);
      try { reopened.start();if(!id.equals(reopened.localAddress()))throw new AssertionError("identidade alterada"); }
      finally { reopened.closeAndAwait(); }
      System.out.println("PASS: fechar destrava pipe saturado, drena callbacks e permite reabertura");
    } finally { backend.closeAndAwait();pool.shutdownNow(); }
  }
}
