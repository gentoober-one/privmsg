package one.gentoober.privmsg;
import android.content.Context;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.*;

public final class NostrHostTest {
  static void require(boolean okay,String why) { if(!okay)throw new AssertionError(why); }
  public static void main(String[] args) throws Exception {
    Field startTimeout=NostrBackend.class.getDeclaredField("START_TIMEOUT_SECONDS");startTimeout.setAccessible(true);
    Field sendTimeout=NostrBackend.class.getDeclaredField("SEND_TIMEOUT_SECONDS");sendTimeout.setAccessible(true);
    require(startTimeout.getLong(null)==60 && sendTimeout.getLong(null)==180,"prazos");
    Context context=new Context(args[0]);String[] a=NostrBackend.generateKeys(context), b=NostrBackend.generateKeys(context);
    String relation=new String(new char[64]).replace('\0','a');
    byte[] frame="synthetic".getBytes(StandardCharsets.UTF_8);
    NostrBackend sender=new NostrBackend(context,relation,NostrBackend.RELAY,a[0],b[1],(author,data)->data.clone());
    NostrBackend receiver=new NostrBackend(context,relation,NostrBackend.RELAY,b[0],a[1],(author,data)->data.clone());
    sender.start();receiver.start();
    try {
      for(int i=0;i<10;i++) { require(Arrays.equals(frame,sender.send(b[1],frame)),"resposta"); sender.cancel(); }
      require(Arrays.equals(frame,sender.send(b[1],frame)),"pendências esgotadas");sender.acknowledge();
      System.out.println("PASS: onze respostas, cancelamentos e limite de pendências");
      Field processField=NostrBackend.class.getDeclaredField("process");processField.setAccessible(true);
      Process process=(Process)processField.get(sender);process.destroyForcibly();process.waitFor();
      boolean unavailable=false;
      for(int i=0;i<50;i++) { try {sender.localAddress();Thread.sleep(100);} catch(java.io.IOException expected) {unavailable=true;break;} }
      require(unavailable,"helper morto aceito");sender.closeAndAwait();
      NostrBackend reopened=new NostrBackend(context,relation,NostrBackend.RELAY,a[0],b[1],(author,data)->data.clone());
      try { reopened.start();require(reopened.localAddress().equals(a[1]),"identidade mudou");require(Arrays.equals(frame,reopened.send(b[1],frame)),"reconexão");reopened.cancel(); }
      finally { reopened.closeAndAwait(); }
      System.out.println("PASS: falha do helper e reconexão com a mesma identidade");
    } finally { sender.closeAndAwait();receiver.closeAndAwait(); }
    CountDownLatch entered=new CountDownLatch(1), release=new CountDownLatch(1);
    NostrBackend blocked=new NostrBackend(context,relation,NostrBackend.RELAY,b[0],a[1],(author,data)->{
      entered.countDown();boolean done=false;while(!done)try{done=release.await(1,TimeUnit.SECONDS);}catch(InterruptedException ignored){}
      return data.clone();
    });
    NostrBackend caller=new NostrBackend(context,relation,NostrBackend.RELAY,a[0],b[1],(author,data)->data.clone());
    ExecutorService pool=Executors.newCachedThreadPool();
    try {
      blocked.start();caller.start();
      Future<?> sending=pool.submit(()->{try{caller.send(b[1],frame);}catch(Exception ignored){}});
      require(entered.await(30,TimeUnit.SECONDS),"callback ausente");
      Future<?> closing=pool.submit(()->{try{blocked.closeAndAwait();}catch(Exception failure){throw new RuntimeException(failure);}});
      Thread.sleep(300);require(!closing.isDone(),"close não aguardou callback");
      release.countDown();closing.get(10,TimeUnit.SECONDS);sending.cancel(true);
      System.out.println("PASS: encerramento aguarda callback ativo mesmo após interrupção");
    } finally {release.countDown();caller.closeAndAwait();blocked.closeAndAwait();pool.shutdownNow();}
  }
}
