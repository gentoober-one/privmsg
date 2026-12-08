package one.gentoober.privmsg;

import android.content.Context;
import java.io.File;
import java.lang.reflect.Field;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

/** Timed retries and listener startup must not depend on UI polling. */
public final class BackendSchedulerTest {
    private static long retryDelay(JSONObject contact,int failures,long time) throws Exception {
        java.lang.reflect.Method method=AndroidBackend.class.getDeclaredMethod("retryDelayMillis",JSONObject.class,int.class,long.class);
        method.setAccessible(true);
        return (long)method.invoke(null,contact,failures,time);
    }
    private static void checkRetryBounds() throws Exception {
        long time=1700000000L;
        JSONObject pending=new JSONObject().put("direction","out").put("cipher","synthetic").put("expires",time+30);
        JSONObject contact=new JSONObject().put("protocol_v",1).put("local_verified",true).put("peer_verified",true)
            .put("messages",new JSONArray().put(pending));
        long[] lower={5000,10000,20000,40000,60000,60000,60000};
        boolean varied=false;
        long first=-1;
        for(int failures=0;failures<lower.length;failures++) for(int sample=0;sample<40;sample++) {
            long delay=retryDelay(contact,failures,time), low=lower[failures];
            BackendTest.check(delay>=low && delay<=Math.min(72000,low+low/5),"intervalo Tor fora do limite");
            if(failures==6) { if(first<0) first=delay; else if(first!=delay) varied=true; }
        }
        BackendTest.check(varied,"retentativas sem jitter");
        contact.put("protocol_v",2);
        BackendTest.check(retryDelay(contact,6,time)<=72000,"Tor restrito sem limite");
        pending.remove("cipher"); pending.put("type","attachment").put("delivery","queued");
        BackendTest.check(retryDelay(contact,6,time)<=72000,"anexo Tor sem limite");
        pending.put("expires",time);
        BackendTest.check(retryDelay(contact,6,time)==300000,"item expirado reduziu o intervalo");
        pending.put("expires",time+30); contact.put("protocol_v",3);
        BackendTest.check(retryDelay(contact,6,time)==300000,"Nostr alterado");
        contact.put("protocol_v",1).put("peer_verified",false);
        BackendTest.check(retryDelay(contact,6,time)==300000,"relação não verificada mudou intervalo");
        contact.put("peer_verified",true);
        pending.put("mailbox_id","synthetic");
        BackendTest.check(retryDelay(contact,6,time)==300000,"item de caixa postal mudou intervalo Tor");
        pending.remove("mailbox_id"); pending.remove("expires");
        BackendTest.check(retryDelay(contact,6,time)<=72000,"item antigo sem prazo não foi retomado");
        pending.put("delivery","delivered");
        BackendTest.check(retryDelay(contact,6,time)==300000,"item entregue mudou intervalo");
        contact.put("messages",new JSONArray());
        BackendTest.check(retryDelay(contact,6,time)==300000,"relação ociosa mudou intervalo");
    }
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
        checkRetryBounds();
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
