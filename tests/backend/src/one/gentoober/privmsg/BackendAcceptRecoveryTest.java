package one.gentoober.privmsg;

import android.content.Context;
import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.JSONObject;

/** Acceptance journal survives a temporary protection failure and process restart. */
public final class BackendAcceptRecoveryTest {
    private static JSONObject state(AndroidBackend backend) throws Exception {
        Field field=AndroidBackend.class.getDeclaredField("state");field.setAccessible(true);return (JSONObject)field.get(backend);
    }
    private static void persist(AndroidBackend backend,JSONObject value) throws Exception {
        Field field=AndroidBackend.class.getDeclaredField("store");field.setAccessible(true);((SecureStore)field.get(backend)).save(value);
    }
    private static void retire(AndroidBackend backend) throws Exception {
        Field field=AndroidBackend.class.getDeclaredField("delivery");field.setAccessible(true);
        long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(90);
        while(System.nanoTime()<deadline) {
            synchronized(backend) {
                Map<?,?> slots=(Map<?,?>)field.get(backend);boolean running=false;
                for(Object slot:slots.values()) {
                    Field timer=slot.getClass().getDeclaredField("timer");timer.setAccessible(true);
                    ScheduledFuture<?> future=(ScheduledFuture<?>)timer.get(slot);if(future!=null)future.cancel(false);
                    Field busy=slot.getClass().getDeclaredField("running");busy.setAccessible(true);running|=busy.getBoolean(slot);
                }
                if(!running) {slots.clear();return;}
            }
            Thread.sleep(50);
        }
        throw new AssertionError("old backend did not stop");
    }
    private static void run(String root,int version) throws Exception {
        Context ca=new Context(new File(root,"accept-a-"+version)),cb=new Context(new File(root,"accept-b-"+version));
        AndroidBackend a=new AndroidBackend(ca), b=new AndroidBackend(cb);
        a.call("create_profile",new JSONObject());b.call("create_profile",new JSONObject());
        String invitation=a.call(version==1 ? "create_invite" : "create_invite_v2",new JSONObject().put("alias","peer")).getString("invite");
        AtomicBoolean once=new AtomicBoolean();String prefix=cb.getFilesDir().getAbsolutePath()+"/";
        GpgEngine.beforeProtection=(path,command) -> { if(path.startsWith(prefix) && once.compareAndSet(false,true)) throw new java.io.IOException("synthetic interruption"); };
        TorBackend.networkSuspended=true;
        String id;
        try {
            id=b.call(version==1 ? "accept_invite" : "accept_invite_v2",new JSONObject().put("alias","peer").put("invite",invitation)).getString("relation");
            JSONObject journal=state(b).getJSONObject("contacts").getJSONObject(id);
            if(!journal.has("accept_token") || !journal.optBoolean("gpg_migration_pending")) throw new AssertionError("acceptance journal missing");
        } finally {GpgEngine.beforeProtection=null;}
        retire(b);TorBackend.closeContext(cb);
        AndroidBackend restarted=new AndroidBackend(cb);
        TorBackend.loseCondition=packet -> {
            if(!"join".equals(packet.optString("kind"))) return false;
            TorBackend.networkSuspended=true;return true;
        };
        TorBackend.loseNextReply=true;
        TorBackend.networkSuspended=false;restarted.call("status",new JSONObject());
        BackendMultiContactTest.waitFor(() -> !TorBackend.loseNextReply,"resumed join receipt not dropped");
        JSONObject queued=state(restarted).getJSONObject("contacts").getJSONObject(id);
        String joinId=queued.getString("join_id"),cipher=queued.getString("pending_join");
        if(queued.has("accept_token") || !joinId.equals(state(a).getJSONObject("contacts").getJSONObject(id).optString("accepted_join_id")))
            throw new AssertionError("resumed join not persisted before acknowledgement");
        retire(restarted);TorBackend.closeContext(cb);
        AndroidBackend retried=new AndroidBackend(cb);
        JSONObject before=state(retried).getJSONObject("contacts").getJSONObject(id);
        if(!joinId.equals(before.optString("join_id")) || !cipher.equals(before.optString("pending_join")))
            throw new AssertionError("join changed after restart");
        TorBackend.loseCondition=null;TorBackend.networkSuspended=false;retried.call("status",new JSONObject());
        BackendMultiContactTest.waitFor(() -> !state(retried).getJSONObject("contacts").getJSONObject(id).has("pending_join"),"resumed join receipt not retried");
        if(!joinId.equals(state(a).getJSONObject("contacts").getJSONObject(id).optString("accepted_join_id")))
            throw new AssertionError("duplicate join altered acceptance");
        JSONObject expired=state(retried).getJSONObject("contacts").getJSONObject(id);
        synchronized(retried) {
            expired.put("accept_token",new String(new char[64]).replace('\0','a')).put("accept_expires",1).put("local_verified",true).put("peer_notified",false);
            expired.remove("pending_join");persist(retried,state(retried));
            Method expire=AndroidBackend.class.getDeclaredMethod("expireAcceptance",JSONObject.class);expire.setAccessible(true);
            if(!((Boolean)expire.invoke(retried,expired)))throw new AssertionError("expired journal accepted");
            Method pending=AndroidBackend.class.getDeclaredMethod("hasPendingWork",JSONObject.class);pending.setAccessible(true);
            if((Boolean)pending.invoke(retried,expired))throw new AssertionError("expired invite retries");
        }
        AndroidBackend reloaded=new AndroidBackend(cb);
        if(!"invite_expired".equals(reloaded.call("get_conversation",BackendMultiContactTest.relation(id)).getString("state")))
            throw new AssertionError("expiry not durable");
        boolean rejected=false;
        try { reloaded.call("confirm_fingerprints",BackendMultiContactTest.relation(id)); } catch(Exception expected) { rejected=true; }
        if(!rejected) throw new AssertionError("expired invite confirmed");
        retire(reloaded);retire(retried);TorBackend.closeContext(ca);TorBackend.closeContext(cb);
    }
    public static void main(String[] args) throws Exception {
        try {run(args[0],1);run(args[0],2);System.out.println("PASS: aceite v1/v2 retomado após falha e expiração persistida sem reenvios");}
        finally {GpgEngine.beforeProtection=null;TorBackend.networkSuspended=false;TorBackend.loseNextReply=false;TorBackend.loseCondition=null;}
    }
}
