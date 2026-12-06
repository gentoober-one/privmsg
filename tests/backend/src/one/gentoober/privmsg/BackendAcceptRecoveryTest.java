package one.gentoober.privmsg;

import android.content.Context;
import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Map;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.JSONObject;

import static one.gentoober.privmsg.BackendMultiContactTest.*;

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
        String invitation=a.call(version==1 ? "create_invite" : "create_invite_v2",
            new JSONObject().put("alias","Parceiro de testes").put("nickname","Pompom")).getString("invite");
        AtomicBoolean once=new AtomicBoolean();String prefix=cb.getFilesDir().getAbsolutePath()+"/";
        GpgEngine.beforeProtection=(path,command) -> { if(path.startsWith(prefix) && once.compareAndSet(false,true)) throw new java.io.IOException("synthetic interruption"); };
        TorBackend.networkSuspended=true;
        String id;
        try {
            id=b.call(version==1 ? "accept_invite" : "accept_invite_v2",
                new JSONObject().put("nickname","Chicó").put("invite",invitation)).getString("relation");
            JSONObject journal=state(b).getJSONObject("contacts").getJSONObject(id);
            if(!journal.has("accept_token") || !journal.optBoolean("gpg_migration_pending")) throw new AssertionError("acceptance journal missing");
        } finally {GpgEngine.beforeProtection=null;}
        retire(b);TorBackend.closeContext(cb);
        AndroidBackend restarted=new AndroidBackend(cb);
        JSONObject restoredChat=chat(restarted,id);
        check("Pompom".equals(restoredChat.getString("alias")) && "Pompom".equals(restoredChat.getString("peer_nickname"))
            && "Chicó".equals(restoredChat.getString("local_nickname")),"acceptance journal did not restore nicknames");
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
        check("Chicó".equals(chat(a,id).getString("peer_nickname")),"resumed join omitted the signed nickname");
        retire(restarted);TorBackend.closeContext(cb);
        AndroidBackend retried=new AndroidBackend(cb);
        JSONObject before=state(retried).getJSONObject("contacts").getJSONObject(id);
        if(!joinId.equals(before.optString("join_id")) || !cipher.equals(before.optString("pending_join")))
            throw new AssertionError("join changed after restart");
        TorBackend.loseCondition=null;TorBackend.networkSuspended=false;retried.call("status",new JSONObject());
        BackendMultiContactTest.waitFor(() -> !state(retried).getJSONObject("contacts").getJSONObject(id).has("pending_join"),"resumed join receipt not retried");
        if(!joinId.equals(state(a).getJSONObject("contacts").getJSONObject(id).optString("accepted_join_id")))
            throw new AssertionError("duplicate join altered acceptance");
        check("Chicó".equals(chat(a,id).getString("peer_nickname")) && "Pompom".equals(chat(retried,id).getString("peer_nickname")),
            "retry after restart changed nicknames");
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
    private static JSONObject savedContact(AndroidBackend backend,String id) throws Exception {
        return state(backend).getJSONObject("contacts").getJSONObject(id);
    }
    private static void runLostJoinReceipt(String root,int version) throws Exception {
        Context ca=new Context(new File(root,"receipt-a-"+version)), cb=new Context(new File(root,"receipt-b-"+version));
        AndroidBackend a=new AndroidBackend(ca), b=new AndroidBackend(cb);
        try {
            a.call("create_profile",new JSONObject()); b.call("create_profile",new JSONObject());
            String invite=a.call(version==1 ? "create_invite" : "create_invite_v2",new JSONObject().put("alias","B")).getString("invite");
            AtomicBoolean dropped=new AtomicBoolean();
            TorBackend.loseReplies=packet -> {
                if(!"join".equals(packet.optString("kind"))) return false;
                dropped.set(true);
                return true;
            };
            String id=b.call(version==1 ? "accept_invite" : "accept_invite_v2",new JSONObject().put("alias","A").put("invite",invite)).getString("relation");
            waitFor(dropped::get,"join receipt was not dropped");
            BackendTest.reject(() -> b.call("confirm_fingerprints",relation(id)),"acceptor confirmed before join receipt");
            check(!chat(b,id).optBoolean("local_verified"),"rejected comparison changed verification state");
            synchronized(a) {
                JSONObject contact=savedContact(a,id);
                String fingerprint=contact.getString("peer_fpr");
                contact.put("peer_fpr","");
                check("awaiting_identity".equals(chat(a,id).optString("state")),"missing identity was not reflected in state");
                BackendTest.reject(() -> a.call("confirm_fingerprints",relation(id)),"confirmation accepted without peer fingerprint");
                contact.put("peer_fpr",fingerprint);
                check("ready_to_compare".equals(chat(a,id).optString("state")),"comparison did not become available after identity arrival");
            }
            a.call("confirm_fingerprints",relation(id));
            check("awaiting_peer".equals(chat(a,id).optString("state")),"unilateral confirmation was treated as bilateral");
            // Simulate the flag persisted by older versions which allowed early
            // local confirmation; migration must still withhold traffic.
            synchronized(b) {
                savedContact(b,id).put("local_verified",true);
                persist(b,state(b));
            }
            waitFor(() -> { synchronized(a) { return savedContact(a,id).optBoolean("peer_notified"); } },"creator did not finish confirmation exchange");
            JSONObject pending=chat(b,id);
            check(pending.optBoolean("local_verified") && pending.optBoolean("peer_verified"),"valid early comparisons were lost");
            check("awaiting_join".equals(pending.optString("state")),"acceptor appeared ready before receiving join receipt");
            check(!chat(a,id).optBoolean("peer_verified"),"creator was told that the acceptor was ready before the join receipt");
            BackendTest.reject(() -> send(a,id,"cedo no emissor"),"creator accepted text before bilateral verification");

            // Reload an acceptor with both persisted verification flags, as
            // produced by the old app while its join receipt was still missing.
            retire(b);
            TorBackend.closeContext(cb);
            AndroidBackend restored=new AndroidBackend(cb);
            try {
                JSONObject reloaded=chat(restored,id);
                check(reloaded.optBoolean("local_verified") && reloaded.optBoolean("peer_verified") && "awaiting_join".equals(reloaded.optString("state")),"pending acceptance changed after restart");
                BackendTest.reject(() -> send(restored,id,"cedo no aceitante"),"acceptor sent text with persisted flags before receiving join receipt");
                File file=new File(root,"receipt-attachment-"+version);
                Files.write(file.toPath(),new byte[] {1,2,3});
                BackendTest.reject(() -> restored.call("send_attachment",relation(id).put("name","amostra.bin")
                    .put("mime","application/octet-stream").put("uri",file.toString())),"acceptor queued a valid attachment before receiving join receipt");

                // The old creator may also have marked the acceptor verified.
                // Its messages stay durable and queued until normal recovery.
                synchronized(a) {
                    savedContact(a,id).put("peer_verified",true);
                    persist(a,state(a));
                }
                String queued="Mensagem enfileirada antes da atualização";
                send(a,id,queued);
                String onion=onion(cb,id);
                waitFor(() -> TorBackend.NETWORK.containsKey(onion),"acceptor listener did not recover");
                String cipher=chat(a,id).getJSONArray("messages").getJSONObject(0).getString("cipher");
                byte[] frame=new JSONObject().put("kind","message").put("payload",cipher).toString().getBytes(StandardCharsets.UTF_8);
                BackendTest.reject(() -> TorBackend.inject(cb,frame),"acceptor acknowledged text with persisted flags before receiving join receipt");
                check(chat(restored,id).getJSONArray("messages").length()==0,"acceptor persisted traffic before receiving join receipt");

                TorBackend.loseReplies=null;
                waitFor(() -> "verified".equals(chat(restored,id).optString("state")),"retry of the join receipt did not restore readiness");
                waitDelivery(a,id,queued,restored);
                send(restored,id,"Resposta após o recibo de aceite");
                waitDelivery(restored,id,"Resposta após o recibo de aceite",a);
                check(chat(restored,id).getJSONArray("messages").length()==2,"retried message was lost or duplicated");
            } finally { retire(restored); }
        } finally {
            TorBackend.loseReplies=null;
            retire(a); retire(b);
            TorBackend.closeContext(ca); TorBackend.closeContext(cb);
        }
    }
    public static void main(String[] args) throws Exception {
        try {
            for(int version=1;version<=2;version++) {
                run(args[0],version);
                runLostJoinReceipt(args[0],version);
            }
            System.out.println("PASS: aceite v1/v2 retomado após falha e expiração persistida sem reenvios");
            System.out.println("PASS: perda do recibo de aceite v1/v2 retém liberação e fila após reinício; entrega bilateral recuperada");
        } finally {GpgEngine.beforeProtection=null;TorBackend.networkSuspended=false;TorBackend.loseNextReply=false;TorBackend.loseCondition=null;TorBackend.loseReplies=null;}
    }
}
