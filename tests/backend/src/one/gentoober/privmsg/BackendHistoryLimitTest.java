package one.gentoober.privmsg;

import android.content.Context;
import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collections;
import org.json.JSONArray;
import org.json.JSONObject;

/** Regression for bounded history, queued attachments and authenticated deduplication. */
public final class BackendHistoryLimitTest {
    private static final long WEEK=7L*86400;
    private static String hex(int n) { return String.format(java.util.Locale.ROOT,"%064x",n); }
    private static JSONObject state(AndroidBackend b) throws Exception {
        Field f=AndroidBackend.class.getDeclaredField("state"); f.setAccessible(true); return (JSONObject)f.get(b);
    }
    private static AttachmentStore attachments(AndroidBackend b) throws Exception {
        Field f=AndroidBackend.class.getDeclaredField("attachments"); f.setAccessible(true); return (AttachmentStore)f.get(b);
    }
    private static void persist(AndroidBackend b) throws Exception {
        Method m=AndroidBackend.class.getDeclaredMethod("save"); m.setAccessible(true); m.invoke(b);
    }
    private static byte[] receive(AndroidBackend b,String id,byte[] frame) throws Exception {
        Method m=AndroidBackend.class.getDeclaredMethod("receive",String.class,byte[].class); m.setAccessible(true);
        try { return (byte[])m.invoke(b,id,frame); }
        catch(java.lang.reflect.InvocationTargetException e) { throw (Exception)e.getCause(); }
    }
    private static JSONObject pendingFile(int n,long expires) throws Exception {
        return new JSONObject().put("id",hex(n)).put("type","attachment").put("direction","out")
            .put("name","synthetic.bin").put("mime","application/octet-stream").put("size",1)
            .put("delivery","queued").put("expires",expires).put("part_ids",new JSONArray().put(hex(n+10000))).put("next_part",0);
    }
    private static JSONObject oldText(int n) throws Exception {
        return new JSONObject().put("id",hex(n)).put("direction","in").put("text","histórico sintético");
    }
    private static byte[] frame(OpenPgp g,JSONObject message,String from,String to) throws Exception {
        byte[] cipher=g.seal(message,from,to);
        return new JSONObject().put("kind","message").put("payload",java.util.Base64.getUrlEncoder().encodeToString(cipher)).toString().getBytes(StandardCharsets.UTF_8);
    }
    public static void main(String[] args) throws Exception {
        File root=new File(args[0],"history-limit"); root.mkdirs();
        Context ca=new Context(new File(root,"a")), cb=new Context(new File(root,"b"));
        AndroidBackend a=new AndroidBackend(ca), b=new AndroidBackend(cb);
        a.call("create_profile",new JSONObject()); b.call("create_profile",new JSONObject());
        String invite=a.call("create_invite",new JSONObject().put("alias","B")).getString("invite");
        String id=b.call("accept_invite",new JSONObject().put("alias","A").put("invite",invite)).getString("relation");
        BackendTest.waitFor(() -> !BackendTest.conversation(a,id).optString("peer_fingerprint").isEmpty(),"join");
        BackendTest.awaitComparison(b,id);
        a.call("confirm_fingerprints",BackendTest.request(id)); b.call("confirm_fingerprints",BackendTest.request(id));
        BackendTest.waitFor(() -> BackendTest.conversation(a,id).optBoolean("peer_verified") && BackendTest.conversation(b,id).optBoolean("peer_verified"),"confirmação");
        Thread.sleep(500); TorBackend.networkSuspended=true;
        long time=System.currentTimeMillis()/1000;
        File small=new File(root,"small.bin"); Files.write(small.toPath(),new byte[]{42});
        synchronized(a) {
            JSONObject c=state(a).getJSONObject("contacts").getJSONObject(id); JSONArray h=new JSONArray();
            h.put(pendingFile(1,time+WEEK)); attachments(a).put(id,hex(1),0,new byte[]{42});
            for(int i=2;i<=100;i++) h.put(new JSONObject().put("id",hex(i)).put("direction","out").put("delivery","queued").put("cipher","synthetic").put("expires",time+WEEK));
            for(int i=100;i<500;i++) h.put(oldText(1000+i));
            c.put("messages",h); persist(a);
        }
        BackendTest.reject(() -> a.call("send_message",BackendTest.request(id).put("text","recusada")),"100 pendentes aceitou texto");
        BackendTest.reject(() -> a.call("send_attachment",BackendTest.request(id).put("name","x").put("mime","application/octet-stream").put("uri",small.toString())),"100 pendentes aceitou anexo");
        synchronized(a) {
            JSONArray h=state(a).getJSONObject("contacts").getJSONObject(id).getJSONArray("messages");
            h.getJSONObject(1).put("expires",time-1); persist(a);
        }
        a.call("send_message",BackendTest.request(id).put("text","aceita após expiração"));
        synchronized(a) {
            JSONArray h=state(a).getJSONObject("contacts").getJSONObject(id).getJSONArray("messages");
            BackendTest.check(h.length()==500 && hex(1).equals(h.getJSONObject(0).getString("id")),"anexo pendente removido ou tamanho incorreto");
            BackendTest.check("queued".equals(h.getJSONObject(0).getString("delivery")) && attachments(a).get(id,hex(1),0)[0]==42,"fragmento pendente perdido");
        }
        synchronized(a) {
            JSONArray h=state(a).getJSONObject("contacts").getJSONObject(id).getJSONArray("messages");
            h.getJSONObject(1).put("expires",time-1); persist(a);
        }
        a.call("send_attachment",BackendTest.request(id).put("name","out.bin").put("mime","application/octet-stream").put("uri",small.toString()));
        synchronized(a) {
            JSONArray h=state(a).getJSONObject("contacts").getJSONObject(id).getJSONArray("messages");
            BackendTest.check(h.length()==500 && hex(1).equals(h.getJSONObject(0).getString("id")) && "attachment".equals(h.getJSONObject(499).getString("type")),"envio de anexo não rotacionou com segurança");
            BackendTest.check(attachments(a).get(id,hex(1),0)[0]==42,"anexo antigo pendente foi perdido");
        }
        String af=BackendTest.conversation(a,id).getString("local_fingerprint"), bf=BackendTest.conversation(b,id).getString("local_fingerprint");
        OpenPgp ag=new OpenPgp(new GpgEngine(ca,id));
        synchronized(b) {
            JSONObject c=state(b).getJSONObject("contacts").getJSONObject(id); JSONArray h=new JSONArray();
            h.put(pendingFile(11,time+WEEK)); attachments(b).put(id,hex(11),0,new byte[]{7});
            h.put(new JSONObject().put("id",hex(12)).put("type","attachment").put("direction","in").put("name","old.bin").put("mime","application/octet-stream").put("size",1));
            attachments(b).put(id,hex(12),0,new byte[]{8});
            for(int i=2;i<500;i++) h.put(oldText(2000+i));
            c.put("messages",h); persist(b);
        }
        JSONObject text=new JSONObject().put("v",1).put("conversation",id).put("sender",af).put("recipient",bf).put("type","text").put("id",hex(99999)).put("text","mensagem recebida").put("created",time).put("expires",time+WEEK);
        byte[] packet=frame(ag,text,af,bf);
        SecureStore.failPath=cb.getFilesDir().toString();
        BackendTest.reject(() -> receive(b,id,packet),"recibo após falha de persistência");
        synchronized(b) {
            JSONArray h=state(b).getJSONObject("contacts").getJSONObject(id).getJSONArray("messages");
            BackendTest.check(h.length()==500 && hex(12).equals(h.getJSONObject(1).getString("id")) && attachments(b).get(id,hex(12),0)[0]==8,"falha apagou histórico ou fragmento antes de persistir");
        }
        byte[] response=receive(b,id,packet);
        JSONObject responseObj=new JSONObject(new String(response,StandardCharsets.UTF_8));
        JSONObject ack=ag.open(java.util.Base64.getUrlDecoder().decode(responseObj.getString("payload")),bf,af,id,Collections.singleton("ack"));
        BackendTest.check(hex(99999).equals(ack.getString("reference")),"recibo autenticado incorreto");
        synchronized(b) {
            JSONArray h=state(b).getJSONObject("contacts").getJSONObject(id).getJSONArray("messages");
            BackendTest.check(h.length()==500 && hex(11).equals(h.getJSONObject(0).getString("id")) && hex(99999).equals(h.getJSONObject(499).getString("id")),"rotação de recepção incorreta");
            BackendTest.check(attachments(b).get(id,hex(11),0)[0]==7,"anexo pendente da recepção removido");
            BackendTest.check(!new File(cb.getFilesDir(),"attachments/"+AttachmentStore.chunkName(id,hex(12),0)).exists(),"fragmento antigo não removido");
        }
        TorBackend.closeContext(cb); AndroidBackend restarted=new AndroidBackend(cb);
        receive(restarted,id,packet);
        synchronized(restarted) {
            JSONArray h=state(restarted).getJSONObject("contacts").getJSONObject(id).getJSONArray("messages");
            BackendTest.check(h.length()==500 && hex(99999).equals(h.getJSONObject(499).getString("id")),"duplicata após reinício alterou histórico");
        }
        JSONObject file=new JSONObject().put("v",1).put("conversation",id).put("sender",af).put("recipient",bf).put("type","attachment_part").put("id",hex(99998)).put("attachment",hex(99997)).put("part",0).put("parts",1).put("name","novo.bin").put("mime","application/octet-stream").put("size",1).put("created",time).put("expires",time+WEEK).put("data",java.util.Base64.getUrlEncoder().encodeToString(new byte[]{9}));
        byte[] filePacket=frame(ag,file,af,bf); receive(restarted,id,filePacket); receive(restarted,id,filePacket);
        synchronized(restarted) {
            JSONArray h=state(restarted).getJSONObject("contacts").getJSONObject(id).getJSONArray("messages");
            BackendTest.check(h.length()==500 && hex(11).equals(h.getJSONObject(0).getString("id")) && hex(99997).equals(h.getJSONObject(499).getString("id")),"rotação ou deduplicação de anexo incorreta");
            BackendTest.check(attachments(restarted).get(id,hex(99997),0)[0]==9,"anexo recebido ausente");
        }
        // Legacy installations can already have 500 queued entries. Receiving
        // must neither delete pending messages nor refuse the new message.
        synchronized(restarted) {
            JSONObject c=state(restarted).getJSONObject("contacts").getJSONObject(id); JSONArray h=new JSONArray();
            for(int i=0;i<500;i++) h.put(new JSONObject().put("id",hex(30000+i)).put("direction","out").put("delivery","queued").put("cipher","synthetic").put("expires",time+WEEK));
            c.put("messages",h); persist(restarted);
        }
        JSONObject legacyText=new JSONObject(text.toString()).put("id",hex(99996));
        receive(restarted,id,frame(ag,legacyText,af,bf));
        synchronized(restarted) {
            JSONArray h=state(restarted).getJSONObject("contacts").getJSONObject(id).getJSONArray("messages");
            BackendTest.check(h.length()==501 && hex(30000).equals(h.getJSONObject(0).getString("id")) && hex(99996).equals(h.getJSONObject(500).getString("id")),"fila legada impediu recepção ou perdeu pendentes");
        }
        System.out.println("OK: limite de histórico, fila, expiração, anexos, recibo autenticado e deduplicação após reinício");
    }
}
