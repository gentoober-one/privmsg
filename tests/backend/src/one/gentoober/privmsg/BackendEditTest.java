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

/** Real GnuPG and independent persistent profiles over synthetic transports. */
public final class BackendEditTest {
    private static JSONObject req(String id) throws Exception { return BackendTest.request(id); }
    private static JSONArray messages(AndroidBackend b,String id) throws Exception { return BackendTest.conversation(b,id).getJSONArray("messages"); }
    private static void check(boolean value,String message) { BackendTest.check(value,message); }
    private static void wake(AndroidBackend b,String id) throws Exception {
        Method m=AndroidBackend.class.getDeclaredMethod("schedulePump",String.class); m.setAccessible(true); m.invoke(b,id);
    }
    private static JSONObject contactState(AndroidBackend b,String id) throws Exception {
        java.lang.reflect.Field field=AndroidBackend.class.getDeclaredField("state"); field.setAccessible(true);
        return ((JSONObject)field.get(b)).getJSONObject("contacts").getJSONObject(id);
    }
    private static byte[] frame(OpenPgp pgp,JSONObject body,String from,String to) throws Exception {
        return new JSONObject().put("kind","message").put("payload",Base64.getUrlEncoder().encodeToString(pgp.seal(body,from,to))).toString().getBytes(StandardCharsets.UTF_8);
    }
    private static JSONObject edit(String relation,String id,String from,String to,String target,int revision,String text) throws Exception {
        long created=System.currentTimeMillis()/1000;
        return new JSONObject().put("v",1).put("conversation",relation).put("id",id).put("sender",from).put("recipient",to)
            .put("type","text_edit").put("target",target).put("revision",revision).put("text",text).put("created",created).put("expires",created+7L*86400);
    }
    public static void main(String[] args) throws Exception {
        Context ca=new Context(new File(args[0],"edit-a")), cb=new Context(new File(args[0],"edit-b"));
        AndroidBackend a=new AndroidBackend(ca), b=new AndroidBackend(cb);
        a.call("create_profile",new JSONObject()); b.call("create_profile",new JSONObject());
        String invitation=a.call("create_invite",new JSONObject().put("alias","B")).getString("invite");
        String id=b.call("accept_invite",new JSONObject().put("alias","A").put("invite",invitation)).getString("relation");
        BackendTest.waitFor(()->!BackendTest.conversation(a,id).optString("peer_fingerprint").isEmpty(),"join não concluído");
        BackendTest.awaitComparison(b,id);
        a.call("confirm_fingerprints",req(id)); b.call("confirm_fingerprints",req(id));
        BackendTest.waitFor(()->BackendTest.conversation(a,id).optBoolean("peer_verified") && BackendTest.conversation(b,id).optBoolean("peer_verified"),"confirmação não concluída");
        TorBackend.networkSuspended=true;
        a.call("send_message",req(id).put("text","original"));
        String target=messages(a,id).getJSONObject(0).getString("id");
        String originalCipher=messages(a,id).getJSONObject(0).getString("cipher");
        a.call("edit_message",req(id).put("id",target).put("text","primeira"));
        a.call("edit_message",req(id).put("id",target).put("text","segunda"));
        check(originalCipher.equals(messages(a,id).getJSONObject(0).getString("cipher")),"edição substituiu mensagem em trânsito");
        check("queued".equals(messages(a,id).getJSONObject(0).getString("edit_delivery")),"edição não ficou pendente");
        BackendTest.reject(()->b.call("edit_message",req(id).put("id",target).put("text","indevida")),"edição de mensagem alheia aceita");
        TorBackend.networkSuspended=false; wake(a,id);
        BackendTest.waitFor(()->messages(b,id).length()==1 && "segunda".equals(messages(b,id).getJSONObject(0).optString("text")) && "delivered".equals(messages(a,id).getJSONObject(0).optString("edit_delivery")),"edições sucessivas não foram entregues");
        check(messages(b,id).getJSONObject(0).optBoolean("edited"),"marcador de edição ausente");
        // Lose the ACK only after the recipient has durably stored the edit.
        TorBackend.networkSuspended=true;
        a.call("edit_message",req(id).put("id",target).put("text","terceira"));
        JSONObject pending=new SecureStore(ca).load().getJSONObject("contacts").getJSONObject(id).getJSONArray("pending_edits").getJSONObject(0);
        String cipher=pending.getString("cipher"); CountDownLatch lost=new CountDownLatch(1);
        TorBackend.loseCondition=packet->{ if(!cipher.equals(packet.optString("payload"))) return false; TorBackend.networkSuspended=true; lost.countDown(); return true; };
        TorBackend.loseNextReply=true; TorBackend.networkSuspended=false; wake(a,id);
        check(lost.await(30,TimeUnit.SECONDS),"perda de ACK da edição não injetada");
        check("terceira".equals(messages(b,id).getJSONObject(0).getString("text")),"edição não persistida antes do ACK");
        check("queued".equals(messages(a,id).getJSONObject(0).getString("edit_delivery")),"edição com ACK perdido marcada entregue");
        TorBackend.loseCondition=null; TorBackend.closeContext(cb);
        AndroidBackend restarted=new AndroidBackend(cb); BackendTest.conversation(restarted,id);
        TorBackend.networkSuspended=false; wake(a,id);
        BackendTest.waitFor(()->"delivered".equals(messages(a,id).getJSONObject(0).optString("edit_delivery")),"reenvio da edição não confirmado");
        check(messages(restarted,id).length()==1 && "terceira".equals(messages(restarted,id).getJSONObject(0).getString("text")),"duplicata ou perda após reinício");

        String from=BackendTest.conversation(a,id).getString("local_fingerprint"), to=BackendTest.conversation(restarted,id).getString("local_fingerprint");
        OpenPgp pgp=new OpenPgp(new GpgEngine(ca,id));
        pgp.setPassphrase(new SecureStore(ca).load().getJSONObject("contacts").getJSONObject(id).getString("gpg_passphrase").getBytes(StandardCharsets.US_ASCII));
        byte[] stale=frame(pgp,edit(id,"a".repeat(64),from,to,target,1,"antiga"),from,to);
        TorBackend.inject(cb,stale); TorBackend.inject(cb,stale);
        check("terceira".equals(messages(restarted,id).getJSONObject(0).getString("text")),"revisão antiga reverteu edição");
        restarted.call("send_message",req(id).put("text","resposta"));
        BackendTest.waitFor(()->messages(a,id).length()==2,"resposta não entregue");
        String other=messages(restarted,id).getJSONObject(1).getString("id");
        byte[] wrong=frame(pgp,edit(id,"b".repeat(64),from,to,other,4,"adulteração"),from,to);
        BackendTest.reject(()->TorBackend.inject(cb,wrong),"edição de texto do destinatário aceita");
        check("resposta".equals(messages(restarted,id).getJSONObject(1).getString("text")),"mensagem alheia alterada");
        byte[] absent=frame(pgp,edit(id,"c".repeat(64),from,to,"d".repeat(64),4,"inexistente"),from,to);
        BackendTest.reject(()->TorBackend.inject(cb,absent),"edição sem mensagem original recebeu ACK");
        BackendTest.reject(()->restarted.call("edit_message",req(id).put("id",target).put("text","roubo")),"edição de mensagem recebida aceita");
        JSONObject wrongConversation=edit("f".repeat(64),"e".repeat(64),from,to,target,4,"fora de contexto");
        BackendTest.reject(()->TorBackend.inject(cb,frame(pgp,wrongConversation,from,to)),"edição de outra conversa aceita");
        Context evilContext=new Context(new File(args[0],"edit-third-party"));
        GpgEngine evilEngine=new GpgEngine(evilContext,"f".repeat(64)); OpenPgp evil=new OpenPgp(evilEngine);
        String evilFpr=evil.generate(); evil.importPublic(new OpenPgp(new GpgEngine(cb,id)).exportPublic(to));
        JSONObject forged=edit(id,"f".repeat(64),from,to,target,4,"terceiro");
        byte[] forgedCipher=evilEngine.run(java.util.Arrays.asList("--trust-model","always","--local-user",evilFpr,"--recipient",to,"--sign","--encrypt"),forged.toString().getBytes(StandardCharsets.UTF_8),131072).stdout;
        byte[] forgedFrame=new JSONObject().put("kind","message").put("payload",Base64.getUrlEncoder().encodeToString(forgedCipher)).toString().getBytes(StandardCharsets.UTF_8);
        BackendTest.reject(()->TorBackend.inject(cb,forgedFrame),"edição assinada por terceiro aceita");
        check("terceira".equals(messages(restarted,id).getJSONObject(0).getString("text")),"edição forjada mudou texto");
        // Fill the queue with synthetic copies without expensive GPG operations.
        // A full queue must reject without changing the visible message.
        TorBackend.networkSuspended=true;
        a.call("edit_message",req(id).put("id",target).put("text","quarta"));
        synchronized(a) {
            JSONArray queue=contactState(a,id).getJSONArray("pending_edits");
            JSONObject first=queue.getJSONObject(0);
            while(queue.length()<100) queue.put(new JSONObject(first.toString()));
        }
        BackendTest.reject(()->a.call("edit_message",req(id).put("id",target).put("text","fila cheia")),"limite da fila de edições ignorado");
        check("quarta".equals(messages(a,id).getJSONObject(0).getString("text")),"falha de fila mudou o texto");
        synchronized(a) {
            JSONArray queue=contactState(a,id).getJSONArray("pending_edits");
            while(queue.length()>1) queue.remove(queue.length()-1);
            queue.getJSONObject(0).put("expires",1);
            SecureStore store=new SecureStore(ca); JSONObject snapshot=store.load();
            snapshot.getJSONObject("contacts").getJSONObject(id).getJSONArray("pending_edits").getJSONObject(0).put("expires",1);
            store.save(snapshot); SecureStore.failPath=ca.getFilesDir().toString();
        }
        wake(a,id);
        check(SecureStore.failure.await(20,TimeUnit.SECONDS),"falha de persistência da limpeza não injetada");
        check(new SecureStore(ca).load().getJSONObject("contacts").getJSONObject(id).getJSONArray("pending_edits").length()==1,"falha de save apagou edição persistida");
        wake(a,id);
        BackendTest.waitFor(()->"expired".equals(messages(a,id).getJSONObject(0).optString("edit_delivery")),"edição offline expirada não sinalizada");
        check(!new SecureStore(ca).load().getJSONObject("contacts").getJSONObject(id).has("pending_edits"),"edição offline expirada não foi removida de estado persistido");
        TorBackend.networkSuspended=false;
        check("terceira".equals(messages(restarted,id).getJSONObject(0).getString("text")),"edição expirada transmitida");
        // If the queued original expires, no edit may be sent as if delivered.
        TorBackend.networkSuspended=true;
        a.call("send_message",req(id).put("text","original que vai expirar"));
        String expiring=messages(a,id).getJSONObject(2).getString("id");
        a.call("edit_message",req(id).put("id",expiring).put("text","alteração expirada"));
        synchronized(a) { contactState(a,id).getJSONArray("messages").getJSONObject(2).put("expires",1); }
        wake(a,id);
        BackendTest.waitFor(()->"expired".equals(messages(a,id).getJSONObject(2).optString("delivery")) && "expired".equals(messages(a,id).getJSONObject(2).optString("edit_delivery")),"expiração offline da original não cancelou edição");
        TorBackend.networkSuspended=false;
        // Edit while the original packet is already in flight. Its ACK must
        // still match the immutable original ciphertext, followed by the edit.
        TorBackend.networkSuspended=true;
        a.call("send_message",req(id).put("text","original em trânsito"));
        String inFlight=messages(a,id).getJSONObject(3).getString("id");
        Thread.sleep(300);
        TorBackend.stallEntered=new CountDownLatch(1); TorBackend.stallRelease=new CountDownLatch(1); TorBackend.stallNextSend=true;
        TorBackend.networkSuspended=false; wake(a,id);
        check(TorBackend.stallEntered.await(20,TimeUnit.SECONDS),"envio original não foi pausado");
        a.call("edit_message",req(id).put("id",inFlight).put("text","edição durante envio"));
        TorBackend.stallRelease.countDown();
        BackendTest.waitFor(()->messages(restarted,id).length()==3 && "edição durante envio".equals(messages(restarted,id).getJSONObject(2).optString("text")) && "delivered".equals(messages(a,id).getJSONObject(3).optString("edit_delivery")),"edição durante envio não entregue");
        // Two concurrent user actions get unique ordered revisions under the
        // backend monitor, irrespective of which thread wins.
        TorBackend.networkSuspended=true;
        java.util.concurrent.ExecutorService threads=java.util.concurrent.Executors.newFixedThreadPool(2);
        java.util.concurrent.Future<?> one=threads.submit(()->{try {a.call("edit_message",req(id).put("id",inFlight).put("text","edição concorrente A"));} catch(Exception e) {throw new RuntimeException(e);} });
        java.util.concurrent.Future<?> two=threads.submit(()->{try {a.call("edit_message",req(id).put("id",inFlight).put("text","edição concorrente B"));} catch(Exception e) {throw new RuntimeException(e);} });
        one.get(30,TimeUnit.SECONDS); two.get(30,TimeUnit.SECONDS); threads.shutdown();
        JSONObject latest=messages(a,id).getJSONObject(3); String latestText=latest.getString("text");
        check(latest.getLong("edit_revision")==3,"revisões concorrentes não foram serializadas");
        TorBackend.networkSuspended=false; wake(a,id);
        BackendTest.waitFor(()->latestText.equals(messages(restarted,id).getJSONObject(2).optString("text")) && "delivered".equals(messages(a,id).getJSONObject(3).optString("edit_delivery")),"edições concorrentes não convergiram");
        legacy(args[0]); nostr(args[0]);
        System.out.println("PASS: edição cifrada, ordem, ACK perdido, reinício, deduplicação e autoria (GnuPG real; Tor simulado)");
    }
    private static void legacy(String root) throws Exception {
        Context oldContext=new Context(new File(root,"edit-legacy")), newContext=new Context(new File(root,"edit-new"));
        PrivmsgBackend old=new LegacyBackend(oldContext); AndroidBackend current=new AndroidBackend(newContext);
        old.call("create_profile",new JSONObject()); current.call("create_profile",new JSONObject());
        String invite=old.call("create_invite",new JSONObject().put("alias","Novo")).getString("invite");
        String id=current.call("accept_invite",new JSONObject().put("alias","Antigo").put("invite",invite)).getString("relation");
        BackendTest.waitFor(()->!old.call("get_conversation",req(id)).optString("peer_fingerprint").isEmpty(),"join legado não concluído");
        BackendTest.awaitComparison(current,id);
        old.call("confirm_fingerprints",req(id)); current.call("confirm_fingerprints",req(id));
        BackendTest.waitFor(()->old.call("get_conversation",req(id)).optBoolean("peer_verified") && BackendTest.conversation(current,id).optBoolean("peer_verified"),"confirmação legada incompleta");
        current.call("send_message",req(id).put("text","antes"));
        BackendTest.waitFor(()->"delivered".equals(messages(current,id).getJSONObject(0).optString("delivery")),"original legado não entregue");
        String original=messages(current,id).getJSONObject(0).getString("id");
        current.call("edit_message",req(id).put("id",original).put("text","nova versão"));
        current.call("send_message",req(id).put("text","mensagem posterior"));
        BackendTest.waitFor(()->old.call("get_conversation",req(id)).getJSONArray("messages").length()==2 && "delivered".equals(messages(current,id).getJSONObject(1).optString("delivery")),"edição incompatível bloqueou texto posterior");
        check("queued".equals(messages(current,id).getJSONObject(0).getString("edit_delivery")),"par antigo confirmou edição indevidamente");
        check("antes".equals(old.call("get_conversation",req(id)).getJSONArray("messages").getJSONObject(0).getString("text")),"versão antiga não manteve texto original");
    }
    private static void nostr(String root) throws Exception {
        Context ca=new Context(new File(root,"edit-nostr-a")), cb=new Context(new File(root,"edit-nostr-b"));
        AndroidBackend a=new AndroidBackend(ca), b=new AndroidBackend(cb);
        a.call("create_profile",new JSONObject()); b.call("create_profile",new JSONObject());
        String invite=a.call("create_invite_v3",new JSONObject().put("alias","B").put("relay","wss://relay.nostr.net")).getString("invite");
        String id=b.call("accept_invite_v3",new JSONObject().put("invite",invite)).getString("relation");
        BackendNostrTest.until(()->!BackendTest.conversation(a,id).optString("peer_fingerprint").isEmpty(),"join Nostr não concluído");
        BackendTest.awaitComparison(b,id);
        a.call("confirm_fingerprints",req(id)); b.call("confirm_fingerprints",req(id));
        BackendNostrTest.until(()->BackendTest.conversation(a,id).optBoolean("peer_verified") && BackendTest.conversation(b,id).optBoolean("peer_verified"),"confirmação Nostr não concluída");
        a.call("send_message",req(id).put("text","Nostr original"));
        BackendNostrTest.until(()->messages(b,id).length()==1 && "delivered".equals(messages(a,id).getJSONObject(0).optString("delivery")),"texto Nostr não entregue");
        String first=messages(a,id).getJSONObject(0).getString("id");
        a.call("edit_message",req(id).put("id",first).put("text","Nostr editada"));
        BackendNostrTest.until(()->"Nostr editada".equals(messages(b,id).getJSONObject(0).optString("text")) && "delivered".equals(messages(a,id).getJSONObject(0).optString("edit_delivery")),"edição Nostr não entregue");
        b.call("send_message",req(id).put("text","Nostr retorno"));
        BackendNostrTest.until(()->messages(a,id).length()==2 && "delivered".equals(messages(b,id).getJSONObject(1).optString("delivery")),"retorno Nostr não entregue");
        String second=messages(b,id).getJSONObject(1).getString("id");
        b.call("edit_message",req(id).put("id",second).put("text","Nostr retorno editado"));
        BackendNostrTest.until(()->"Nostr retorno editado".equals(messages(a,id).getJSONObject(1).optString("text")) && "delivered".equals(messages(b,id).getJSONObject(1).optString("edit_delivery")),"edição Nostr inversa não entregue");
        check(messages(b,id).getJSONObject(0).optBoolean("edited") && messages(a,id).getJSONObject(1).optBoolean("edited"),"marcador Nostr ausente");
        System.out.println("PASS: edições Nostr bidirecionais com recibos autenticados (GnuPG real, relay simulado)");
    }
}
