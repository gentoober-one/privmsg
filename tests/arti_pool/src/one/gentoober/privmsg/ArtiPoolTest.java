package one.gentoober.privmsg;

import android.content.Context;
import java.io.*;
import java.lang.reflect.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

public final class ArtiPoolTest {
    static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    static Object field(Object obj,String name)throws Exception{
        Field f=ArtiBackend.class.getDeclaredField(name);f.setAccessible(true);return f.get(obj);
    }
    static String id(char c){char[] chars=new char[64];Arrays.fill(chars,c);return new String(chars);}
    static ArtiBackend backend(Context context,char id,ArtiBackend.Handler h)throws Exception{
        return backend(context,id,h,-1);
    }
    static ArtiBackend backend(Context context,char id,ArtiBackend.Handler h,long deadline)throws Exception{
        ArtiBackend b=deadline>0?new ArtiBackend(context,id(id),h,deadline):new ArtiBackend(context,id(id),h);
        ServerSocket listener=new ServerSocket(0,50,InetAddress.getByAddress(new byte[]{127,0,0,1}));
        Field f=ArtiBackend.class.getDeclaredField("listener");f.setAccessible(true);f.set(b,listener);
        Method serve=ArtiBackend.class.getDeclaredMethod("serve");serve.setAccessible(true);
        Thread t=new Thread(()->{try{serve.invoke(b);}catch(Exception e){throw new AssertionError(e);}});
        t.setDaemon(true);t.start();return b;
    }
    static Socket connect(ArtiBackend b)throws Exception{
        ServerSocket listener=(ServerSocket)field(b,"listener");
        Socket s=new Socket(InetAddress.getByAddress(new byte[]{127,0,0,1}),listener.getLocalPort());s.setSoTimeout(3000);return s;
    }
    static void write(Socket s)throws Exception{DataOutputStream o=new DataOutputStream(s.getOutputStream());o.writeInt(1);o.write(42);o.flush();}
    static void closed(Socket s)throws Exception{
        try{check(s.getInputStream().read()==-1,"socket de excesso não foi fechado");}
        catch(SocketException expected){}finally{s.close();}
    }
    static void eventually(Callable<Boolean> condition,String error)throws Exception{
        long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
        while(System.nanoTime()<until){if(condition.call())return;Thread.sleep(10);}throw new AssertionError(error);
    }
    static void reply(Socket s)throws Exception{
        DataInputStream in=new DataInputStream(s.getInputStream());check(in.readInt()==1 && in.read()==42,"resposta inválida");s.close();
    }
    public static void main(String[] args)throws Exception{
        Context context=new Context(new File(args[0],"context"),args[0]);
        Semaphore global=(Semaphore)field(null,"GLOBAL_SLOTS");
        ThreadPoolExecutor pool=(ThreadPoolExecutor)field(null,"CONNECTIONS");
        check(pool.getMaximumPoolSize()==16 && pool.getQueue() instanceof SynchronousQueue,"pool deve ser limitado e sem fila");
        CountDownLatch blocking=new CountDownLatch(16),releasePool=new CountDownLatch(1);
        for(int i=0;i<16;i++)pool.execute(()->{blocking.countDown();try{releasePool.await();}catch(InterruptedException e){Thread.currentThread().interrupt();}});
        check(blocking.await(3,TimeUnit.SECONDS),"pool não saturou");
        AtomicInteger calls=new AtomicInteger();ArtiBackend reject=backend(context,'a',x->{calls.incrementAndGet();return x;});
        Socket rejected=connect(reject);closed(rejected);
        eventually(()->global.availablePermits()==16 && ((Semaphore)field(reject,"slots")).availablePermits()==8,"vagas perdidas após rejeição");
        check(calls.get()==0,"processou requisição rejeitada");releasePool.countDown();
        eventually(()->pool.getActiveCount()==0,"workers não liberados");
        Socket recovered=connect(reject);write(recovered);reply(recovered);
        eventually(()->global.availablePermits()==16,"vaga perdida após sucesso");reject.close();

        CountDownLatch entered=new CountDownLatch(16),release=new CountDownLatch(1);
        ArtiBackend.Handler h=x->{entered.countDown();release.await();return x;};
        ArtiBackend a=backend(context,'b',h),b=backend(context,'c',h),c=backend(context,'d',h);
        List<Socket> active=new ArrayList<>();
        for(int i=0;i<8;i++){Socket s=connect(a);write(s);active.add(s);}
        eventually(()->((Semaphore)field(a,"slots")).availablePermits()==0,"limite por relação não atingido");
        Socket excess=connect(a);closed(excess);
        for(int i=0;i<8;i++){Socket s=connect(b);write(s);active.add(s);}
        check(entered.await(5,TimeUnit.SECONDS),"não houve 16 workers ativos");
        excess=connect(c);closed(excess);
        check(((Semaphore)field(c,"slots")).availablePermits()==8,"vazou vaga local ao exceder limite global");
        a.close();for(int i=0;i<8;i++)closed(active.get(i));
        release.countDown();
        for(int i=8;i<16;i++)reply(active.get(i));
        eventually(()->global.availablePermits()==16 && ((Semaphore)field(a,"slots")).availablePermits()==8 && ((Semaphore)field(b,"slots")).availablePermits()==8,"vagas perdidas no fechamento concorrente");
        b.close();c.close();
        System.out.println("PASS: pool sem fila, rejeição recuperável, limites por relação/global e fechamento concorrente");
    }
}
