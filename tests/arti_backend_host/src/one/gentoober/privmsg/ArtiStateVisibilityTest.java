package one.gentoober.privmsg;

import java.lang.reflect.Field;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** A slow transport start holds LOCK; status must still see identity changes. */
public final class ArtiStateVisibilityTest {
    @SuppressWarnings("unchecked")
    public static void main(String[] args) throws Exception {
        if(ArtiBackend.supervisorPid("privmsg-child 1234")!=1234 || ArtiBackend.supervisorPid("ordinary log")!=0 ||
            ArtiBackend.supervisorPid("privmsg-child -1")!=0) throw new AssertionError("PID do supervisor inválido");
        Field lockField=ArtiBackend.class.getDeclaredField("LOCK");lockField.setAccessible(true);
        Object lock=lockField.get(null);
        Field setField=ArtiBackend.class.getDeclaredField("UNUSABLE");setField.setAccessible(true);
        Set<String> unusable=(Set<String>)setField.get(null);
        String id="a".repeat(64);
        CountDownLatch entered=new CountDownLatch(1), release=new CountDownLatch(1), done=new CountDownLatch(1);
        Thread writer=new Thread(() -> { synchronized(lock) {
            unusable.add(id);entered.countDown();
            try { release.await(); } catch(InterruptedException e) { Thread.currentThread().interrupt(); }
        }});
        writer.setDaemon(true);writer.start();
        if(!entered.await(2,TimeUnit.SECONDS))throw new AssertionError("writer did not start");
        final boolean[] visible=new boolean[1];
        Thread reader=new Thread(() -> { visible[0]=ArtiBackend.identityUnavailable(id);done.countDown(); });
        reader.setDaemon(true);reader.start();
        try {
            if(!done.await(2,TimeUnit.SECONDS))throw new AssertionError("status waited for transport lock");
            if(!visible[0])throw new AssertionError("identity failure not visible");
        } finally { release.countDown();writer.join(); }
        synchronized(lock) { unusable.remove(id); }
        if(ArtiBackend.identityUnavailable(id))throw new AssertionError("identity recovery not visible");
        System.out.println("PASS: status de identidade visível sem aguardar inicialização");
    }
}
