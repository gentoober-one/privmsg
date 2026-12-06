package one.gentoober.privmsg;

import android.content.Context;
import java.io.File;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.json.JSONObject;

/** The simulated transport stalls one startup without stalling an existing listener. */
public final class BackendStartConcurrencyTest {
    private static <T> FutureTask<T> start(java.util.concurrent.Callable<T> work) {
        FutureTask<T> task = new FutureTask<>(work);
        Thread thread = new Thread(task); thread.setDaemon(true); thread.start(); return task;
    }

    public static void main(String[] args) throws Exception {
        Context context = new Context(new File(args[0], "concurrent-start"));
        AndroidBackend backend = new AndroidBackend(context);
        AndroidBackend peer = new AndroidBackend(new Context(new File(args[0], "concurrent-peer")));
        backend.call("create_profile", new JSONObject());
        peer.call("create_profile", new JSONObject());
        String invite=backend.call("create_invite", new JSONObject().put("alias", "existing")).getString("invite");
        String id=peer.call("accept_invite",new JSONObject().put("alias","peer").put("invite",invite)).getString("relation");
        BackendMultiContactTest.waitFor(() -> !BackendMultiContactTest.chat(backend,id).optString("peer_fingerprint").isEmpty(),"join missing");
        BackendTest.awaitComparison(peer,id);
        backend.call("confirm_fingerprints", BackendMultiContactTest.relation(id));
        peer.call("confirm_fingerprints", BackendMultiContactTest.relation(id));
        BackendMultiContactTest.waitFor(() -> BackendMultiContactTest.chat(backend,id).optBoolean("peer_verified") && BackendMultiContactTest.chat(peer,id).optBoolean("peer_verified"),"verification missing");
        TorBackend.stallStartContext = context;
        TorBackend.stallStartEntered = new CountDownLatch(1);
        TorBackend.stallStartRelease = new CountDownLatch(1);
        FutureTask<JSONObject> second = start(() -> backend.call("create_invite", new JSONObject().put("alias", "second")));
        try {
            if (!TorBackend.stallStartEntered.await(10, TimeUnit.SECONDS)) throw new AssertionError("startup did not begin");
            FutureTask<Boolean> receive = start(() -> {
                try { TorBackend.inject(context, "not-json".getBytes(java.nio.charset.StandardCharsets.UTF_8)); }
                catch (Exception expected) { return true; }
                throw new AssertionError("invalid frame was accepted");
            });
            FutureTask<JSONObject> status = start(() -> backend.call("status", new JSONObject()));
            try {
                receive.get(1, TimeUnit.SECONDS);
                if(status.get(1, TimeUnit.SECONDS).getJSONArray("contacts").length()!=1)throw new AssertionError("partially initialized contact visible");
            } catch (TimeoutException blocked) {
                throw new AssertionError("existing listener or status blocked by another contact starting", blocked);
            }
            BackendMultiContactTest.send(peer,id,"mensagem durante inicialização");
            start(() -> { BackendMultiContactTest.waitDelivery(peer,id,"mensagem durante inicialização",backend); return true; }).get(5,TimeUnit.SECONDS);
        } finally {
            TorBackend.stallStartContext = null;
            TorBackend.stallStartRelease.countDown();
            try { second.get(10, TimeUnit.SECONDS); } catch (ExecutionException ignored) { }
        }
        slowClose(context,backend,peer,id);
        concurrentReload(args[0]);
        TorBackend.closeContext(context);
        raceLifecycle(args[0],"block",true);
        raceLifecycle(args[0],"end",false);
        failedStart(args[0]);
        System.out.println("OK: listener and status remain responsive during another contact startup");
    }

    private static void slowClose(Context context,AndroidBackend backend,AndroidBackend peer,String id) throws Exception {
        org.json.JSONArray contacts=backend.call("status",new JSONObject()).getJSONArray("contacts");
        String other=null;
        for(int i=0;i<contacts.length();i++)if(!id.equals(contacts.getJSONObject(i).getString("id")))other=contacts.getJSONObject(i).getString("id");
        if(other==null)throw new AssertionError("second contact missing");
        String target=other;
        TorBackend.stallCloseContext=context;TorBackend.stallCloseEntered=new CountDownLatch(1);TorBackend.stallCloseRelease=new CountDownLatch(1);
        FutureTask<JSONObject> block=start(() -> backend.call("block",BackendMultiContactTest.relation(target)));
        try {
            if(!TorBackend.stallCloseEntered.await(10,TimeUnit.SECONDS))throw new AssertionError("close not reached");
            BackendMultiContactTest.send(peer,id,"mensagem durante encerramento");
            start(() -> { BackendMultiContactTest.waitDelivery(peer,id,"mensagem durante encerramento",backend); return true; }).get(5,TimeUnit.SECONDS);
        } finally {
            TorBackend.stallCloseContext=null;TorBackend.stallCloseRelease.countDown();
            block.get(10,TimeUnit.SECONDS);
        }
    }

    private static void concurrentReload(String base) throws Exception {
        Context context=new Context(new File(base,"reload-target"));
        AndroidBackend receiver=new AndroidBackend(context);
        AndroidBackend inviter=new AndroidBackend(new Context(new File(base,"reload-peer")));
        receiver.call("create_profile",new JSONObject());inviter.call("create_profile",new JSONObject());
        String invite=inviter.call("create_invite",new JSONObject().put("alias","target")).getString("invite");
        TorBackend.stallStartContext=context;TorBackend.stallStartEntered=new CountDownLatch(1);TorBackend.stallStartRelease=new CountDownLatch(1);
        FutureTask<JSONObject> accept=start(() -> receiver.call("accept_invite",new JSONObject().put("alias","peer").put("invite",invite)));
        try {
            if(!TorBackend.stallStartEntered.await(10,TimeUnit.SECONDS))throw new AssertionError("start not reached");
            SecureStore.failPath=context.getFilesDir().toString();
            try { receiver.call("create_profile",new JSONObject());throw new AssertionError("save failure not injected"); }
            catch(java.io.IOException expected) { }
            TorBackend.networkSuspended=false;
            TorBackend.stallStartContext=null;TorBackend.stallStartRelease.countDown();
            String id=accept.get(15,TimeUnit.SECONDS).getString("relation");
            BackendMultiContactTest.waitFor(() -> !BackendMultiContactTest.chat(inviter,id).optString("peer_fingerprint").isEmpty(),"join lost after state reload");
        } finally {
            TorBackend.networkSuspended=false;TorBackend.stallStartContext=null;TorBackend.stallStartRelease.countDown();TorBackend.closeContext(context);
        }
    }

    private static void raceLifecycle(String base, String action, boolean interrupt) throws Exception {
        Context context=new Context(new File(base,"lifecycle-"+action));
        AndroidBackend backend=new AndroidBackend(context);
        backend.call("create_profile",new JSONObject());
        backend.call("create_invite",new JSONObject().put("alias","existing"));
        String id=TorBackend.IDENTITIES.keySet().stream().filter(k -> k.startsWith(context.getFilesDir().toString())).findFirst().get().substring(context.getFilesDir().toString().length());
        TorBackend.stallStartContext=context;
        TorBackend.stallStartEntered=new CountDownLatch(1);TorBackend.stallStartRelease=new CountDownLatch(1);
        java.util.concurrent.atomic.AtomicReference<Thread> owner=new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.atomic.AtomicBoolean succeeded=new java.util.concurrent.atomic.AtomicBoolean();
        FutureTask<Boolean> create=start(() -> {
            owner.set(Thread.currentThread());
            try { backend.call("create_invite",new JSONObject().put("alias","second")); succeeded.set(true); return Thread.currentThread().isInterrupted(); }
            catch (Exception e) { return Thread.currentThread().isInterrupted(); }
        });
        try {
            if(!TorBackend.stallStartEntered.await(10,TimeUnit.SECONDS))throw new AssertionError("start not reached");
            if(interrupt)owner.get().interrupt();
            FutureTask<JSONObject> operation=start(() -> backend.call(action,BackendMultiContactTest.relation(id)));
            try { operation.get(500,TimeUnit.MILLISECONDS); throw new AssertionError(action+" ran before start completed"); }
            catch(TimeoutException expected) { }
            TorBackend.stallStartContext=null;TorBackend.stallStartRelease.countDown();
            boolean preserved=create.get(15,TimeUnit.SECONDS);
            if(interrupt&&!preserved)throw new AssertionError("interrupt not preserved");
            if(interrupt&&succeeded.get())throw new AssertionError("interrupted invitation was published");
            operation.get(15,TimeUnit.SECONDS);
            JSONObject status=backend.call("status",new JSONObject());
            boolean found=false;
            org.json.JSONArray list=status.getJSONArray("contacts");
            if(interrupt&&list.length()!=1)throw new AssertionError("interrupted relation remained");
            for(int i=0;i<list.length();i++)if(id.equals(list.getJSONObject(i).getString("id"))) {
                found=true;if(!"blocked".equals(list.getJSONObject(i).getString("state")))throw new AssertionError("contact not blocked");
            }
            if("end".equals(action)&&found)throw new AssertionError("ended contact still present");
            if("block".equals(action)&&!found)throw new AssertionError("blocked contact missing");
        } finally {
            TorBackend.stallStartContext=null;TorBackend.stallStartRelease.countDown();TorBackend.closeContext(context);
        }
    }

    private static void failedStart(String base) throws Exception {
        Context context=new Context(new File(base,"lifecycle-failure"));
        AndroidBackend backend=new AndroidBackend(context);
        backend.call("create_profile",new JSONObject());
        backend.call("create_invite",new JSONObject().put("alias","existing"));
        TorBackend.stallStartContext=context;TorBackend.failStalledStart=true;
        TorBackend.stallStartEntered=new CountDownLatch(1);TorBackend.stallStartRelease=new CountDownLatch(1);
        FutureTask<Boolean> create=start(() -> {
            try { backend.call("create_invite",new JSONObject().put("alias","failure"));return false; }
            catch(Exception expected) { return true; }
        });
        try {
            if(!TorBackend.stallStartEntered.await(10,TimeUnit.SECONDS))throw new AssertionError("start not reached");
            TorBackend.stallStartRelease.countDown();
            if(!create.get(15,TimeUnit.SECONDS))throw new AssertionError("start failure ignored");
            if(backend.call("status",new JSONObject()).getJSONArray("contacts").length()!=1)throw new AssertionError("partial contact remained");
            File[] keyrings=context.getFilesDir().listFiles(f -> f.getName().startsWith("gpg-"));
            if(keyrings==null||keyrings.length!=1)throw new AssertionError("failed relation keyring remained");
        } finally {
            TorBackend.failStalledStart=false;TorBackend.stallStartContext=null;TorBackend.stallStartRelease.countDown();TorBackend.closeContext(context);
        }
    }
}
