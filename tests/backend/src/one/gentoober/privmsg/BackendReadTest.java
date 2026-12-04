package one.gentoober.privmsg;

import android.content.Context;
import java.io.File;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONObject;

/** Authenticated reads with real GnuPG, isolated profiles and simulated transport. */
public final class BackendReadTest {
    private static JSONObject req(String id) throws Exception { return BackendTest.request(id); }
    private static JSONArray messages(AndroidBackend b,String id) throws Exception { return BackendTest.conversation(b,id).getJSONArray("messages"); }
    private static void check(boolean value,String message) { BackendTest.check(value,message); }
    private static void wake(AndroidBackend b,String id) throws Exception {
        Method m=AndroidBackend.class.getDeclaredMethod("schedulePump",String.class); m.setAccessible(true); m.invoke(b,id);
    }
    private static JSONObject read(String relation,String target,long revision) throws Exception {
        return req(relation).put("items",new JSONArray().put(new JSONObject().put("id",target).put("revision",revision)));
    }
    private static JSONObject contactState(AndroidBackend b,String id) throws Exception {
        java.lang.reflect.Field field=AndroidBackend.class.getDeclaredField("state"); field.setAccessible(true);
        return ((JSONObject)field.get(b)).getJSONObject("contacts").getJSONObject(id);
    }
    private static byte[] frame(OpenPgp pgp,JSONObject body,String from,String to) throws Exception {
        return new JSONObject().put("kind","message").put("payload",Base64.getUrlEncoder().encodeToString(pgp.seal(body,from,to))).toString().getBytes(StandardCharsets.UTF_8);
    }
    private static JSONObject receipt(String relation,String id,String from,String to,String target,long revision) throws Exception {
        long created=System.currentTimeMillis()/1000;
        return new JSONObject().put("v",1).put("conversation",relation).put("id",id).put("sender",from).put("recipient",to).put("type","read_receipt")
            .put("items",new JSONArray().put(new JSONObject().put("id",target).put("revision",revision))).put("created",created).put("expires",created+7L*86400);
    }
    public static void main(String[] args) throws Exception {
        Context ca=new Context(new File(args[0],"read-a")), cb=new Context(new File(args[0],"read-b"));
        AndroidBackend a=new AndroidBackend(ca), b=new AndroidBackend(cb);
        a.call("create_profile",new JSONObject()); b.call("create_profile",new JSONObject());
        String invite=a.call("create_invite",new JSONObject().put("alias","B")).getString("invite");
        String id=b.call("accept_invite",new JSONObject().put("alias","A").put("invite",invite)).getString("relation");
        BackendTest.waitFor(()->!BackendTest.conversation(a,id).optString("peer_fingerprint").isEmpty(),"join não concluído");
        a.call("confirm_fingerprints",req(id)); b.call("confirm_fingerprints",req(id));
        BackendTest.waitFor(()->BackendTest.conversation(a,id).optBoolean("peer_verified") && BackendTest.conversation(b,id).optBoolean("peer_verified"),"confirmação não concluída");
        a.call("send_message",req(id).put("text","primeira mensagem"));
        BackendTest.waitFor(()->messages(b,id).length()==1 && "delivered".equals(messages(a,id).getJSONObject(0).optString("delivery")),"mensagem não entregue");
        String target=messages(a,id).getJSONObject(0).getString("id");
        check(!messages(a,id).getJSONObject(0).optBoolean("read"),"recepção marcou mensagem como lida");
        TorBackend.networkSuspended=true;
        b.call("mark_read",read(id,target,1));
        check(!new SecureStore(cb).load().getJSONObject("contacts").getJSONObject(id).has("pending_reads"),"revisão não exibida foi marcada");
        b.call("mark_read",read(id,target,0));
        JSONObject state=new SecureStore(cb).load().getJSONObject("contacts").getJSONObject(id);
        check(state.getJSONArray("pending_reads").length()==1 && state.getJSONArray("messages").getJSONObject(0).getLong("read_marked_revision")==0,"leitura não persistida");
        synchronized(b) {
            contactState(b,id).getJSONArray("pending_reads").getJSONObject(0).put("expires",1);
            SecureStore store=new SecureStore(cb); JSONObject snapshot=store.load();
            snapshot.getJSONObject("contacts").getJSONObject(id).getJSONArray("pending_reads").getJSONObject(0).put("expires",1);
            store.save(snapshot);
        }
        wake(b,id);
        BackendTest.waitFor(()->!new SecureStore(cb).load().getJSONObject("contacts").getJSONObject(id).has("pending_reads"),"recibo vencido não foi removido offline");
        check(!messages(b,id).getJSONObject(0).has("read_marked_revision"),"expiração não liberou leitura para nova tentativa");
        b.call("mark_read",read(id,target,0));
        state=new SecureStore(cb).load().getJSONObject("contacts").getJSONObject(id);
        String cipher=state.getJSONArray("pending_reads").getJSONObject(0).getString("cipher");
        synchronized(b) {
            JSONArray queue=contactState(b,id).getJSONArray("pending_reads"); JSONObject first=queue.getJSONObject(0);
            while(queue.length()<100) queue.put(new JSONObject(first.toString()));
        }
        BackendTest.reject(()->b.call("mark_read",read(id,target,0)),"fila cheia confirmou leitura sem enfileirar");
        synchronized(b) { JSONArray queue=contactState(b,id).getJSONArray("pending_reads"); while(queue.length()>1) queue.remove(queue.length()-1); }
        b.call("mark_read",read(id,target,0));
        check(new SecureStore(cb).load().getJSONObject("contacts").getJSONObject(id).getJSONArray("pending_reads").length()==1,"leitura duplicada foi enfileirada");
        CountDownLatch lost=new CountDownLatch(1);
        TorBackend.loseCondition=packet->{if(!cipher.equals(packet.optString("payload")))return false;TorBackend.networkSuspended=true;lost.countDown();return true;};
        TorBackend.loseNextReply=true; TorBackend.networkSuspended=false; wake(b,id);
        check(lost.await(30,TimeUnit.SECONDS),"perda de ACK não injetada");
        check(messages(a,id).getJSONObject(0).optBoolean("read"),"leitura não registrada antes do ACK");
        check(new SecureStore(cb).load().getJSONObject("contacts").getJSONObject(id).getJSONArray("pending_reads").length()==1,"ACK perdido removeu recibo");
        TorBackend.loseCondition=null; TorBackend.closeContext(ca);
        AndroidBackend restarted=new AndroidBackend(ca); BackendTest.conversation(restarted,id);
        TorBackend.networkSuspended=false; wake(b,id);
        BackendTest.waitFor(()->!new SecureStore(cb).load().getJSONObject("contacts").getJSONObject(id).has("pending_reads"),"recibo não confirmado após reinício");
        check(messages(restarted,id).getJSONObject(0).optBoolean("read"),"leitura não persistiu após reinício");
        restarted.call("edit_message",req(id).put("id",target).put("text","segunda versão"));
        check(!messages(restarted,id).getJSONObject(0).optBoolean("read"),"edição preservou leitura da versão antiga");
        String from=BackendTest.conversation(b,id).getString("local_fingerprint"), to=BackendTest.conversation(restarted,id).getString("local_fingerprint");
        OpenPgp pgp=new OpenPgp(new GpgEngine(cb,id)); pgp.setPassphrase(new SecureStore(cb).load().getJSONObject("contacts").getJSONObject(id).getString("gpg_passphrase").getBytes(StandardCharsets.US_ASCII));
        byte[] old=frame(pgp,receipt(id,"a".repeat(64),from,to,target,0),from,to); TorBackend.inject(ca,old);
        check(!messages(restarted,id).getJSONObject(0).optBoolean("read"),"leitura antiga marcou edição como lida");
        byte[] wrongContext=frame(pgp,receipt("f".repeat(64),"b".repeat(64),from,to,target,1),from,to);
        BackendTest.reject(()->TorBackend.inject(ca,wrongContext),"recibo de outra conversa aceito");
        Context thirdContext=new Context(new File(args[0],"read-third")); GpgEngine thirdEngine=new GpgEngine(thirdContext,"f".repeat(64));
        OpenPgp third=new OpenPgp(thirdEngine); String thirdFpr=third.generate(); third.importPublic(new OpenPgp(new GpgEngine(ca,id)).exportPublic(to));
        JSONObject forged=receipt(id,"c".repeat(64),from,to,target,1);
        byte[] forgedCipher=thirdEngine.run(java.util.Arrays.asList("--trust-model","always","--local-user",thirdFpr,"--recipient",to,"--sign","--encrypt"),forged.toString().getBytes(StandardCharsets.UTF_8),131072).stdout;
        byte[] forgedFrame=new JSONObject().put("kind","message").put("payload",Base64.getUrlEncoder().encodeToString(forgedCipher)).toString().getBytes(StandardCharsets.UTF_8);
        BackendTest.reject(()->TorBackend.inject(ca,forgedFrame),"recibo de terceiro aceito");
        check(!messages(restarted,id).getJSONObject(0).optBoolean("read"),"recibo forjado marcou mensagem");
        BackendTest.waitFor(()->messages(b,id).getJSONObject(0).optLong("edit_revision",0)==1,"edição não chegou");
        b.call("mark_read",read(id,target,0));
        check(!messages(restarted,id).getJSONObject(0).optBoolean("read"),"UI antiga marcou revisão nova");
        b.call("mark_read",read(id,target,1)); wake(b,id);
        BackendTest.waitFor(()->messages(restarted,id).getJSONObject(0).optBoolean("read"),"leitura da nova revisão não entregue");
        legacy(args[0]); nostr(args[0]);
        TorBackend.closeContext(ca); TorBackend.closeContext(cb);
        outOfOrder(args[0]);
        System.out.println("PASS: recibos autenticados, idempotência, ACK perdido, reinício e versões de edição (GnuPG real; transporte simulado)");
    }
    // Delivery may reach the recipient even when its ACK is lost. A displayed
    // receipt can therefore arrive before the sender receives the delivery ACK.
    private static void outOfOrder(String root) throws Exception {
        Context ca=new Context(new File(root,"read-order-a")), cb=new Context(new File(root,"read-order-b"));
        AndroidBackend a=new AndroidBackend(ca), b=new AndroidBackend(cb);
        a.call("create_profile",new JSONObject()); b.call("create_profile",new JSONObject());
        String invite=a.call("create_invite",new JSONObject().put("alias","B")).getString("invite");
        String id=b.call("accept_invite",new JSONObject().put("invite",invite)).getString("relation");
        BackendTest.waitFor(()->!BackendTest.conversation(a,id).optString("peer_fingerprint").isEmpty(),"join do teste de ordem incompleto");
        a.call("confirm_fingerprints",req(id)); b.call("confirm_fingerprints",req(id));
        BackendTest.waitFor(()->BackendTest.conversation(a,id).optBoolean("peer_verified") && BackendTest.conversation(b,id).optBoolean("peer_verified"),"verificação do teste de ordem incompleta");

        TorBackend.networkSuspended=true;
        a.call("send_message",req(id).put("text","mensagem de ordem"));
        JSONObject queued=messages(a,id).getJSONObject(0);
        String target=queued.getString("id"), messageCipher=queued.getString("cipher");
        check("queued".equals(queued.optString("delivery")) && !queued.optBoolean("read"),"fila marcada como entregue ou visualizada");
        CountDownLatch lost=new CountDownLatch(1);
        TorBackend.loseCondition=packet->{if(!messageCipher.equals(packet.optString("payload")))return false;TorBackend.networkSuspended=true;lost.countDown();return true;};
        TorBackend.loseNextReply=true; TorBackend.networkSuspended=false; wake(a,id);
        check(lost.await(30,TimeUnit.SECONDS),"perda do recibo de entrega não ocorreu");
        BackendTest.waitFor(()->messages(b,id).length()==1,"destinatário não guardou a mensagem");
        check("queued".equals(messages(a,id).getJSONObject(0).optString("delivery")),"ACK perdido marcou entregue");
        check(!messages(a,id).getJSONObject(0).optBoolean("read"),"recepção sem exibição marcou visualização");

        b.call("mark_read",read(id,target,0));
        JSONObject stored=new SecureStore(cb).load().getJSONObject("contacts").getJSONObject(id);
        String readCipher=stored.getJSONArray("pending_reads").getJSONObject(0).getString("cipher");
        byte[] packet=new JSONObject().put("kind","message").put("payload",readCipher).toString().getBytes(StandardCharsets.UTF_8);
        TorBackend.inject(ca,packet);
        check(messages(a,id).getJSONObject(0).optBoolean("read"),"recibo autenticado antecipado não foi preservado");
        check("queued".equals(messages(a,id).getJSONObject(0).optString("delivery")),"visualização antecipada falsificou ACK de entrega");
        TorBackend.inject(ca,packet);
        check(messages(a,id).getJSONObject(0).optBoolean("read"),"duplicata apagou visualização antecipada");

        TorBackend.loseCondition=null; TorBackend.networkSuspended=false; wake(a,id);
        BackendTest.waitFor(()->"delivered".equals(messages(a,id).getJSONObject(0).optString("delivery")),"reenvio não confirmou entrega");
        check(messages(a,id).getJSONObject(0).optBoolean("read"),"ACK de entrega posterior apagou visualização");
        TorBackend.inject(ca,packet);
        check(messages(a,id).getJSONObject(0).optBoolean("read"),"recibo duplicado posterior regrediu visualização");
        TorBackend.closeContext(ca); TorBackend.closeContext(cb);
        System.out.println("PASS: ACK perdido, visualização antecipada e recibos duplicados não regridem estado");
    }
    private static void nostr(String root) throws Exception {
        Context ca=new Context(new File(root,"read-nostr-a")), cb=new Context(new File(root,"read-nostr-b"));
        AndroidBackend a=new AndroidBackend(ca), b=new AndroidBackend(cb);
        a.call("create_profile",new JSONObject()); b.call("create_profile",new JSONObject());
        String invite=a.call("create_invite_v3",new JSONObject().put("alias","B").put("relay","wss://relay.nostr.net")).getString("invite");
        String id=b.call("accept_invite_v3",new JSONObject().put("invite",invite)).getString("relation");
        BackendNostrTest.until(()->!BackendTest.conversation(a,id).optString("peer_fingerprint").isEmpty(),"join Nostr não concluído");
        a.call("confirm_fingerprints",req(id)); b.call("confirm_fingerprints",req(id));
        BackendNostrTest.until(()->BackendTest.conversation(a,id).optBoolean("peer_verified") && BackendTest.conversation(b,id).optBoolean("peer_verified"),"confirmação Nostr não concluída");
        a.call("send_message",req(id).put("text","mensagem Nostr"));
        BackendNostrTest.until(()->messages(b,id).length()==1 && "delivered".equals(messages(a,id).getJSONObject(0).optString("delivery")),"mensagem Nostr não entregue");
        String target=messages(a,id).getJSONObject(0).getString("id");
        check(!messages(a,id).getJSONObject(0).optBoolean("read"),"recepção Nostr marcou leitura");
        b.call("mark_read",read(id,target,0));
        BackendNostrTest.until(()->messages(a,id).getJSONObject(0).optBoolean("read"),"leitura Nostr não entregue");
        System.out.println("PASS: recibo Nostr autenticado (GnuPG real, relay simulado)");
    }
    private static void legacy(String root) throws Exception {
        Context co=new Context(new File(root,"read-old")), cn=new Context(new File(root,"read-new"));
        PrivmsgBackend old=new LegacyBackend(co); AndroidBackend current=new AndroidBackend(cn);
        old.call("create_profile",new JSONObject()); current.call("create_profile",new JSONObject());
        String invite=old.call("create_invite",new JSONObject().put("alias","Novo")).getString("invite");
        String id=current.call("accept_invite",new JSONObject().put("invite",invite)).getString("relation");
        BackendTest.waitFor(()->!old.call("get_conversation",req(id)).optString("peer_fingerprint").isEmpty(),"join legado não concluído");
        old.call("confirm_fingerprints",req(id)); current.call("confirm_fingerprints",req(id));
        BackendTest.waitFor(()->old.call("get_conversation",req(id)).optBoolean("peer_verified") && BackendTest.conversation(current,id).optBoolean("peer_verified"),"confirmação legada incompleta");
        old.call("send_message",req(id).put("text","texto antigo"));
        BackendTest.waitFor(()->messages(current,id).length()==1,"texto legado não entregue");
        String target=messages(current,id).getJSONObject(0).getString("id"); current.call("mark_read",read(id,target,0));
        current.call("send_message",req(id).put("text","texto posterior"));
        BackendTest.waitFor(()->old.call("get_conversation",req(id)).getJSONArray("messages").length()==2 && "delivered".equals(messages(current,id).getJSONObject(1).optString("delivery")),"recibo incompatível bloqueou texto posterior");
        check(new SecureStore(cn).load().getJSONObject("contacts").getJSONObject(id).has("pending_reads"),"par antigo confirmou leitura indevidamente");
        TorBackend.closeContext(co); TorBackend.closeContext(cn);
    }
}
