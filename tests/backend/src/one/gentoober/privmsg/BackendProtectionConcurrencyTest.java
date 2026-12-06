package one.gentoober.privmsg;

import android.content.Context;
import java.io.File;
import java.lang.reflect.Field;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONObject;

/** A reload during asynchronous key protection must not discard a new message. */
public final class BackendProtectionConcurrencyTest {
    private static <T> FutureTask<T> start(java.util.concurrent.Callable<T> work) {
        FutureTask<T> task=new FutureTask<>(work); Thread thread=new Thread(task);thread.setDaemon(true);thread.start();return task;
    }
    private static JSONObject state(AndroidBackend backend) throws Exception {
        Field field=AndroidBackend.class.getDeclaredField("state");field.setAccessible(true);return (JSONObject)field.get(backend);
    }
    private static void persist(AndroidBackend backend,JSONObject value) throws Exception {
        Field field=AndroidBackend.class.getDeclaredField("store");field.setAccessible(true);((SecureStore)field.get(backend)).save(value);
    }
    private static void forgetKeyring(AndroidBackend backend,String id) throws Exception {
        Field field=AndroidBackend.class.getDeclaredField("keyrings");field.setAccessible(true);((Map<?,?>)field.get(backend)).remove(id);
    }
    public static void main(String[] args) throws Exception {
        Context ca=new Context(new File(args[0],"protection-a")), cb=new Context(new File(args[0],"protection-b"));
        AndroidBackend a=new AndroidBackend(ca),b=new AndroidBackend(cb);
        a.call("create_profile",new JSONObject());b.call("create_profile",new JSONObject());
        String invitation=a.call("create_invite",new JSONObject().put("alias","peer")).getString("invite");
        String id=b.call("accept_invite",new JSONObject().put("alias","peer").put("invite",invitation)).getString("relation");
        BackendMultiContactTest.waitFor(() -> !BackendMultiContactTest.chat(a,id).optString("peer_fingerprint").isEmpty(),"join missing");
        BackendTest.awaitComparison(b,id);
        a.call("confirm_fingerprints",BackendMultiContactTest.relation(id));b.call("confirm_fingerprints",BackendMultiContactTest.relation(id));
        BackendMultiContactTest.waitFor(() -> BackendMultiContactTest.chat(a,id).optBoolean("peer_verified") && BackendMultiContactTest.chat(b,id).optBoolean("peer_verified"),"verification missing");
        TorBackend.networkSuspended=true;
        synchronized(a) {
            JSONObject value=state(a);value.getJSONObject("contacts").getJSONObject(id).put("gpg_migration_pending",true);
            persist(a,value);forgetKeyring(a,id);
        }
        CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1);
        String home=new File(ca.getFilesDir(),"gpg-"+id).getAbsolutePath();
        GpgEngine.beforeProtection=(path,command) -> {
            if(!home.equals(path)) return;
            entered.countDown();try { if(!release.await(30,TimeUnit.SECONDS)) throw new java.io.IOException("timeout"); }
            catch(InterruptedException e){Thread.currentThread().interrupt();throw new java.io.IOException(e);}
        };
        FutureTask<JSONObject> send=start(() -> a.call("send_message",BackendMultiContactTest.relation(id).put("text","mensagem sintetica")));
        try {
            if(!entered.await(15,TimeUnit.SECONDS)) throw new AssertionError("migration did not start");
            FutureTask<JSONObject> status=start(() -> a.call("status",new JSONObject()));
            status.get(3,TimeUnit.SECONDS);
            SecureStore.failPath=ca.getFilesDir().toString();
            try { a.call("create_profile",new JSONObject());throw new AssertionError("save failure ignored"); }
            catch(java.io.IOException expected) { }
            release.countDown();send.get(90,TimeUnit.SECONDS);
            JSONArray messages=a.call("get_conversation",BackendMultiContactTest.relation(id)).getJSONArray("messages");
            if(messages.length()!=1 || !"mensagem sintetica".equals(messages.getJSONObject(0).optString("text")))
                throw new AssertionError("message lost after concurrent reload");
            System.out.println("PASS: migração fora do monitor e mensagem persistida após recarga concorrente");
            GpgEngine.beforeProtection=null;
            for(boolean afterRename:new boolean[]{false,true}) {
                final String originalPassword;
                synchronized(a) {
                    JSONObject value=state(a),relation=value.getJSONObject("contacts").getJSONObject(id);
                    originalPassword=relation.getString("gpg_passphrase");relation.put("gpg_migration_pending",true);
                    persist(a,value);forgetKeyring(a,id);
                }
                SecureStore.failMigrationPath=ca.getFilesDir().toString();SecureStore.failMigrationRelation=id;SecureStore.persistBeforeMigrationFailure=afterRename;
                try { a.call("send_message",BackendMultiContactTest.relation(id).put("text","tentativa nao gravada"));throw new AssertionError("migration save failure ignored"); }
                catch(java.io.IOException expected) { }
                JSONObject restored=state(a).getJSONObject("contacts").getJSONObject(id);
                if(!originalPassword.equals(restored.getString("gpg_passphrase"))) throw new AssertionError("migration changed the secret");
                if(restored.optBoolean("gpg_migration_pending",true)==afterRename) throw new AssertionError("migration journal outcome wrong");
                boolean sent=false;long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(90);
                while(!sent && System.nanoTime()<deadline) {
                    try { a.call("send_message",BackendMultiContactTest.relation(id).put("text",afterRename ? "depois" : "antes"));sent=true; }
                    catch(Exception preparing) {
                        if(!"relação em preparação".equals(preparing.getMessage())) throw preparing;
                        Thread.sleep(50);
                    }
                }
                if(!sent) throw new AssertionError("migration did not finish");
            }
            if(a.call("get_conversation",BackendMultiContactTest.relation(id)).getJSONArray("messages").length()!=3)
                throw new AssertionError("retry lost or duplicated a message");
            System.out.println("PASS: journal retoma com a mesma senha após falhas antes e depois do rename");
        } finally { GpgEngine.beforeProtection=null;release.countDown();TorBackend.networkSuspended=false;TorBackend.closeContext(ca);TorBackend.closeContext(cb); }
    }
}
