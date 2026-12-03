package one.gentoober.privmsg;
import android.content.Context;
import org.json.JSONObject;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;
public final class BackendProviderTest {
    private static void check(boolean okay) { if (!okay) throw new AssertionError(); }
    public static void main(String[] args) throws Exception {
        Context c=new Context();
        PrivmsgBackend one=BackendProvider.create(c), two=BackendProvider.create(c);
        check(AndroidBackend.attempts==0); // Activity.onCreate never opens the store.
        for (int i=0;i<3;i++) {
            try { one.call("status",new JSONObject()); throw new AssertionError(); }
            catch (IllegalStateException expected) { check("Estado privado indisponível".equals(expected.getMessage())); }
        }
        check(AndroidBackend.created==0); // Failure, including corruption, never fabricates a profile.
        AndroidBackend.unavailable=false;
        CountDownLatch go=new CountDownLatch(1); AtomicReference<Throwable> failure=new AtomicReference<>();
        Thread[] threads=new Thread[12];
        for(int i=0;i<threads.length;i++) {
            final PrivmsgBackend target=i%2==0 ? one : two;
            threads[i]=new Thread(() -> { try {go.await(); JSONObject result=new JSONObject(); check(target.call("status",result)==result);} catch(Throwable e) {failure.compareAndSet(null,e);} });
            threads[i].start();
        }
        go.countDown(); for(Thread t:threads)t.join();
        if(failure.get()!=null)throw new AssertionError(failure.get());
        check(AndroidBackend.created==1 && AndroidBackend.attempts==4 && AndroidBackend.constructorThread!=Thread.currentThread());
        try { two.call("failure",new JSONObject()); throw new AssertionError(); }
        catch (IllegalArgumentException expected) { check("backend failure".equals(expected.getMessage())); }
        check(BackendProvider.create(c).call("status",new JSONObject())!=null && AndroidBackend.created==1);
        System.out.println("PASS: inicialização lazy, falha segura e retomada concorrente com backend único");
    }
}
