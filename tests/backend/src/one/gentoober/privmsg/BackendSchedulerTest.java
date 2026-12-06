package one.gentoober.privmsg;

import android.content.Context;
import java.io.File;
import java.lang.reflect.Field;
import java.util.Map;
import org.json.JSONObject;

/** Timed retries and listener startup must not depend on UI polling. */
public final class BackendSchedulerTest {
    private static JSONObject contact(AndroidBackend backend, String id) throws Exception {
        Field f=AndroidBackend.class.getDeclaredField("state"); f.setAccessible(true);
        synchronized (backend) { return new JSONObject(((JSONObject)f.get(backend)).getJSONObject("contacts").getJSONObject(id).toString()); }
    }
    private static boolean scheduled(AndroidBackend backend,String id) throws Exception {
        Field f=AndroidBackend.class.getDeclaredField("delivery"); f.setAccessible(true);
        synchronized (backend) { return ((Map<?,?>)f.get(backend)).containsKey(id); }
    }
    private static Object timer(AndroidBackend backend,String id) throws Exception {
        Field f=AndroidBackend.class.getDeclaredField("delivery"); f.setAccessible(true);
        synchronized (backend) {
            Object slot=((Map<?,?>)f.get(backend)).get(id);
            if(slot==null) return null;
            Field t=slot.getClass().getDeclaredField("timer"); t.setAccessible(true); return t.get(slot);
        }
    }
    private static int failures(AndroidBackend backend,String id) throws Exception {
        Field f=AndroidBackend.class.getDeclaredField("delivery"); f.setAccessible(true);
        synchronized (backend) {
            Object slot=((Map<?,?>)f.get(backend)).get(id);
            if(slot==null) return 0;
            Field count=slot.getClass().getDeclaredField("failures"); count.setAccessible(true); return count.getInt(slot);
        }
    }
    private static boolean endpoint(Context context) {
        // inject cannot inspect an endpoint without sending invalid data; identity is stable in this fixture.
        return TorBackend.NETWORK.values().stream().anyMatch(value -> {
            try { Field f=TorBackend.class.getDeclaredField("context"); f.setAccessible(true); return f.get(value)==context; }
            catch (Exception e) { throw new RuntimeException(e); }
        });
    }
    public static void main(String[] args) throws Exception {
        File root=new File(args[0],"scheduler");
        Context ca=new Context(new File(root,"a")), cb=new Context(new File(root,"b"));
        AndroidBackend a=new AndroidBackend(ca), b=new AndroidBackend(cb);
        a.call("create_profile",new JSONObject()); b.call("create_profile",new JSONObject());
        String invitation=a.call("create_invite",new JSONObject().put("alias","B")).getString("invite");
        String id=b.call("accept_invite",new JSONObject().put("alias","A").put("invite",invitation)).getString("relation");
        BackendTest.waitFor(() -> contact(a,id).has("peer_fpr"),"join não concluído sem polling");
        BackendTest.waitFor(() -> !contact(b,id).has("accept_token") && !contact(b,id).has("pending_join"),"aceite sem polling não concluído");
        a.call("confirm_fingerprints",BackendTest.request(id)); b.call("confirm_fingerprints",BackendTest.request(id));
        BackendTest.waitFor(() -> contact(a,id).optBoolean("peer_verified") && contact(b,id).optBoolean("peer_verified"),"confirmação sem polling");
        TorBackend.networkSuspended=true;
        a.call("send_message",BackendTest.request(id).put("text","tentativa automática"));
        BackendTest.waitFor(() -> failures(a,id)>0 && timer(a,id)!=null,"retentativa não agendada");
        Object pendingTimer=timer(a,id);
        for(int i=0;i<5;i++) { a.call("status",new JSONObject()); BackendTest.conversation(a,id); }
        BackendTest.check(pendingTimer==timer(a,id),"consultas reiniciaram o temporizador de retentativa");
        BackendTest.check(!"delivered".equals(contact(a,id).getJSONArray("messages").getJSONObject(0).optString("delivery")),"enviado com a rede suspensa");
        TorBackend.networkSuspended=false;
        BackendTest.waitFor(() -> "delivered".equals(contact(a,id).getJSONArray("messages").getJSONObject(0).optString("delivery")),"fila não retomada automaticamente");
        BackendTest.check(contact(b,id).getJSONArray("messages").length()==1,"recepção automática falhou");
        // A new process runs one initial backend call and must restore an idle listener.
        TorBackend.closeContext(cb);
        AndroidBackend restarted=new AndroidBackend(cb);
        restarted.call("status",new JSONObject());
        BackendTest.waitFor(() -> endpoint(cb),"listener ocioso não voltou após reinício");
        TorBackend.networkSuspended=true;
        a.call("send_message",BackendTest.request(id).put("text","não reenviar após bloqueio"));
        a.call("block",BackendTest.request(id));
        BackendTest.check(!scheduled(a,id),"agendamento sobreviveu ao bloqueio");
        TorBackend.networkSuspended=false;
        Thread.sleep(6000);
        BackendTest.check(!scheduled(a,id),"timer ressuscitou relação bloqueada");
        BackendTest.check(contact(restarted,id).getJSONArray("messages").length()==1,"envio continuou após bloqueio");
        restarted.call("end",BackendTest.request(id));
        BackendTest.check(!scheduled(restarted,id),"agendamento sobreviveu ao encerramento");
        System.out.println("OK: scheduler retenta sem polling, restaura listener ocioso e cancela ao bloquear/encerrar");
    }
}
