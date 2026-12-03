package one.gentoober.privmsg;

import android.content.Context;
import java.io.*;
import java.net.Socket;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Real loopback sockets exercise partial frames and deadline cancellation. */
public final class ArtiDeadlineTest {
    static void check(boolean value,String message) { ArtiPoolTest.check(value,message); }
    static void eventually(Callable<Boolean> condition,String message) throws Exception {
        ArtiPoolTest.eventually(condition,message);
    }
    public static void main(String[] args) throws Exception {
        Context context=new Context(new File(args[0],"deadline-context"),args[0]);
        Semaphore global=(Semaphore)ArtiPoolTest.field(null,"GLOBAL_SLOTS");
        ScheduledThreadPoolExecutor deadlines=(ScheduledThreadPoolExecutor)ArtiPoolTest.field(null,"DEADLINES");
        check(deadlines.getRemoveOnCancelPolicy(),"prazos cancelados devem sair da fila");
        AtomicInteger calls=new AtomicInteger();
        ArtiBackend receiver=ArtiPoolTest.backend(context,'e',data->{calls.incrementAndGet();return data;},1500);
        Semaphore local=(Semaphore)ArtiPoolTest.field(receiver,"slots");
        List<Socket> slow=new ArrayList<>();
        for(int i=0;i<8;i++) {
            Socket socket=ArtiPoolTest.connect(receiver);slow.add(socket);
            DataOutputStream out=new DataOutputStream(socket.getOutputStream());out.writeInt(1024);out.writeByte(1);out.flush();
        }
        eventually(()->local.availablePermits()==0,"gotejamento não ocupou as vagas");
        // Continue sending far more often than the 20 s per-read SO_TIMEOUT.
        // The total deadline must still release every slot.
        long start=System.nanoTime();
        for(int n=0;n<20;n++) {
            for(Socket socket:slow)try{socket.getOutputStream().write(1);socket.getOutputStream().flush();}catch(IOException ignored){}
            Thread.sleep(100);
        }
        eventually(()->local.availablePermits()==8 && global.availablePermits()==16,"prazo total não liberou as vagas");
        check(TimeUnit.NANOSECONDS.toSeconds(System.nanoTime()-start)<5,"gotejamento ignorou prazo total");
        check(calls.get()==0,"requisição incompleta chegou ao handler");
        for(Socket socket:slow)ArtiPoolTest.closed(socket);
        Socket healthy=ArtiPoolTest.connect(receiver);ArtiPoolTest.write(healthy);ArtiPoolTest.reply(healthy);
        eventually(()->deadlines.getQueue().isEmpty(),"prazo não foi cancelado após resposta");
        check(calls.get()==1,"requisição válida não foi processada");receiver.close();

        CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1);
        ArtiBackend busy=ArtiPoolTest.backend(context,'f',data->{entered.countDown();release.await();return data;},500);
        Semaphore busySlots=(Semaphore)ArtiPoolTest.field(busy,"slots");
        Socket waiting=ArtiPoolTest.connect(busy);ArtiPoolTest.write(waiting);
        check(entered.await(3,TimeUnit.SECONDS),"handler não iniciou");
        ArtiPoolTest.closed(waiting);
        check(busySlots.availablePermits()==7,"slot foi liberado enquanto handler ainda rodava");
        release.countDown();
        eventually(()->busySlots.availablePermits()==8 && global.availablePermits()==16,"slot não voltou após handler terminar");
        Socket beforeClose=ArtiPoolTest.connect(busy);
        eventually(()->busySlots.availablePermits()==7,"conexão não registrada");
        busy.close();ArtiPoolTest.closed(beforeClose);
        eventually(()->busySlots.availablePermits()==8 && deadlines.getQueue().isEmpty(),"fechamento concorrente vazou prazo ou vaga");
        System.out.println("PASS: prazo total contra gotejamento, cancelamento e recuperação de vagas; handler em curso termina separadamente");
    }
}
