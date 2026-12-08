package one.gentoober.privmsg;
import android.content.Context;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.json.JSONObject;
public final class BackendProvider {
    interface MailboxWake { void wakeMailbox(); }
    interface Backend { JSONObject call(String action, JSONObject args) throws Exception; }
    static volatile boolean testMode, failAll;
    static final ThreadLocal<Boolean> periodic=ThreadLocal.withInitial(()->false);
    static void kind(boolean value) { periodic.set(value); }
    static final AtomicInteger calls = new AtomicInteger();
    static final CountDownLatch first = new CountDownLatch(1), release = new CountDownLatch(1), second = new CountDownLatch(1);
    public static Backend create(Context context) {
        return (action,args) -> {
            if ("mailbox_settings".equals(action)) return new JSONObject().put("relay",testMode ? "ws://127.0.0.1:9999" : "");
            if ("mailbox_sync".equals(action)) {
                if (periodic.get() && !failAll) return new JSONObject().put("ok",true);
                int n=calls.incrementAndGet();
                if(n==1) { first.countDown(); if(!release.await(25,TimeUnit.SECONDS)) throw new IllegalStateException(); }
                if(n==2) second.countDown();
                return new JSONObject().put("ok",n!=1 && !failAll);
            }
            throw new IllegalArgumentException();
        };
    }
}
