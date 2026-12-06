package one.gentoober.privmsg;
import android.content.Context;
import org.json.JSONObject;
import org.json.JSONArray;
import java.io.File;
import java.util.concurrent.*;

public class BackendTest {
    interface Condition { boolean okay() throws Exception; }
    interface Work { void run() throws Exception; }
    static void reject(Work work, String message) throws Exception {
        boolean refused=false; try { work.run(); } catch(Exception e) { refused=true; }
        check(refused,message);
    }
    static void check(boolean value,String message) { if(!value) throw new AssertionError(message); }
    static void waitFor(Condition condition,String message) throws Exception {
        long end=System.currentTimeMillis()+30000;
        while(System.currentTimeMillis()<end) { if(condition.okay()) return; Thread.sleep(100); }
        throw new AssertionError(message);
    }
    static JSONObject request(String id) throws Exception {return new JSONObject().put("relation",id);}
    static JSONObject conversation(AndroidBackend backend,String id) throws Exception {return backend.call("get_conversation",request(id));}
    static void awaitComparison(PrivmsgBackend backend,String id) throws Exception {
        waitFor(() -> "ready_to_compare".equals(backend.call("get_conversation",request(id)).optString("state")),"aceite ainda não está pronto para comparação");
    }
    public static void main(String[] argv) throws Exception {
        Context ca=new Context(new File(argv[0],"a")), cb=new Context(new File(argv[0],"b"));
        AndroidBackend a=new AndroidBackend(ca), b=new AndroidBackend(cb);
        a.call("create_profile",new JSONObject()); b.call("create_profile",new JSONObject());
        String invitation=a.call("create_invite",new JSONObject().put("alias","B" )).getString("invite");
        String invitedId=a.call("status",new JSONObject()).getJSONArray("contacts").getJSONObject(0).getString("id");
        check("awaiting_acceptance".equals(conversation(a,invitedId).getString("state")),"convite sem aceite não identificado");
        check("tor".equals(conversation(a,invitedId).optString("transport")) && "tor".equals(a.call("status",new JSONObject()).getJSONArray("contacts").getJSONObject(0).optString("transport")),"transporte Tor v1 não exposto à interface");
        reject(() -> a.call("confirm_fingerprints",request(invitedId)),"confirmação aceita antes da identidade");
        check(InviteInput.looksComplete(invitation), "convite completo recusado pela interface");
        check(InviteInput.looksComplete(invitation.replaceFirst("=+$", "")), "convite sem padding externo recusado");
        JSONObject unpadded = new JSONObject(new String(java.util.Base64.getUrlDecoder().decode(invitation.substring(9)), java.nio.charset.StandardCharsets.UTF_8));
        unpadded.put("public_key", unpadded.getString("public_key").replaceFirst("=+$", ""));
        unpadded.put("signed", unpadded.getString("signed").replaceFirst("=+$", ""));
        String withoutPadding = "privmsg1:" + java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(unpadded.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        check(InviteInput.looksComplete(withoutPadding), "convite sem padding interno recusado");
        JSONObject padded = new JSONObject(new String(java.util.Base64.getUrlDecoder().decode(invitation.substring(9)), java.nio.charset.StandardCharsets.UTF_8));
        padded.put("public_key", java.util.Base64.getUrlEncoder().encodeToString(java.util.Base64.getUrlDecoder().decode(padded.getString("public_key"))));
        padded.put("signed", java.util.Base64.getUrlEncoder().encodeToString(java.util.Base64.getUrlDecoder().decode(padded.getString("signed"))));
        padded.put("test_padding", "");
        while (padded.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8).length % 3 == 0) padded.put("test_padding", padded.getString("test_padding") + "x");
        String withPadding = "privmsg1:" + java.util.Base64.getUrlEncoder().encodeToString(padded.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        check(withPadding.endsWith("=") && InviteInput.looksComplete(withPadding), "convite com padding externo recusado");
        check(!InviteInput.looksComplete(invitation.substring(0, 552)), "convite truncado aceito pela interface");
        check(!InviteInput.looksComplete("privmsg1:"), "convite vazio aceito pela interface");
        String id=b.call("accept_invite",new JSONObject().put("alias","A").put("invite",withoutPadding)).getString("relation");
        waitFor(() -> "ready_to_compare".equals(conversation(a,id).optString("state")) &&
            "ready_to_compare".equals(conversation(b,id).optString("state")),"identidades e recibo de aceite não disponíveis");
        check(!conversation(a,id).optBoolean("peer_verified") && !conversation(b,id).optBoolean("peer_verified"),
            "identidade recebida foi confundida com confirmação");
        TorBackend.barrier=new CountDownLatch(2);
        ExecutorService pool=Executors.newFixedThreadPool(2);
        Future<?> one=pool.submit(() -> {try {a.call("confirm_fingerprints",request(id));}catch(Exception e){throw new RuntimeException(e);}});
        Future<?> two=pool.submit(() -> {try {b.call("confirm_fingerprints",request(id));}catch(Exception e){throw new RuntimeException(e);}});
        one.get(10,TimeUnit.SECONDS); two.get(10,TimeUnit.SECONDS); pool.shutdown();
        waitFor(() -> conversation(a,id).optBoolean("peer_verified") && conversation(b,id).optBoolean("peer_verified"),"confirmação simultânea não concluída");
        check("verified".equals(conversation(a,id).getString("state")) && "verified".equals(conversation(b,id).getString("state")),
            "confirmação bilateral não distinguida da fila de entrega");
        TorBackend.barrier=null;
        TorBackend.loseCondition=(packet) -> { try {
            JSONArray messages=conversation(a,id).getJSONArray("messages");
            return messages.length()>0 && !messages.getJSONObject(0).optString("cipher").isEmpty() &&
                messages.getJSONObject(0).optString("cipher").equals(packet.optString("payload")) &&
                conversation(b,id).getJSONArray("messages").length()>0;
        } catch(Exception e) { return false; } };
        TorBackend.loseNextReply=true;
        a.call("send_message",request(id).put("text","mensagem sintética"));
        check(TorBackend.loss.await(20,TimeUnit.SECONDS),"recibo não interceptado");
        TorBackend.loseCondition=null;
        check(conversation(b,id).getJSONArray("messages").length()==1,"mensagem recebida não persistida");
        // Simulate a receiver process restart after receipt loss.
        TorBackend.closeContext(cb);
        AndroidBackend restarted = new AndroidBackend(cb);
        waitFor(() -> { conversation(restarted,id); JSONObject list=conversation(a,id).getJSONArray("messages").getJSONObject(0); return "delivered".equals(list.optString("delivery")); },"reenvio após reinício não concluído");
        check(conversation(restarted,id).getJSONArray("messages").length()==1,"duplicata após reinício");
        // A malicious third party signs an otherwise well-formed envelope claiming to be A.
        Context evilContext=new Context(new File(argv[0],"evil"));
        GpgEngine evilEngine=new GpgEngine(evilContext,"f".repeat(64));
        OpenPgp evil=new OpenPgp(evilEngine);
        String evilFpr=evil.generate();
        OpenPgp bobPgp=new OpenPgp(new GpgEngine(cb,id));
        String bobFpr=conversation(restarted,id).getString("local_fingerprint");
        String aliceFpr=conversation(a,id).getString("local_fingerprint");
        evil.importPublic(bobPgp.exportPublic(bobFpr));
        long created=System.currentTimeMillis()/1000;
        JSONObject forged=new JSONObject().put("v",1).put("conversation",id).put("id","c".repeat(64))
                .put("sender",aliceFpr).put("recipient",bobFpr).put("type","text")
                .put("text","falso").put("created",created).put("expires",created+7L*86400);
        byte[] forgedCipher=evilEngine.run(java.util.Arrays.asList("--trust-model","always","--local-user",evilFpr,
                "--recipient",bobFpr,"--sign","--encrypt"),forged.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8),131072).stdout;
        byte[] forgedFrame=new JSONObject().put("kind","message").put("payload",java.util.Base64.getUrlEncoder().encodeToString(forgedCipher))
                .toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
        reject(() -> TorBackend.inject(cb,forgedFrame),"mensagem de terceiro aceita");
        check(conversation(restarted,id).getJSONArray("messages").length()==1,"mensagem de terceiro exibida");
        // A storage failure must not yield an authenticated delivery receipt.
        SecureStore.failPath=cb.getFilesDir().toString();
        a.call("send_message",request(id).put("text","falha persistência sintética"));
        waitFor(() -> { conversation(a,id); return SecureStore.failure.getCount()==0; },"falha sintética não acionada");
        check(conversation(restarted,id).getJSONArray("messages").length()==1,"texto publicado após falha de persistência");
        check(!"delivered".equals(conversation(a,id).getJSONArray("messages").getJSONObject(1).optString("delivery")),"recibo após falha de persistência");
        TorBackend.networkSuspended=false;
        waitFor(() -> { conversation(restarted,id); return "delivered".equals(conversation(a,id).getJSONArray("messages").getJSONObject(1).optString("delivery")); },"reenvio após falha de persistência não concluído");
        check(conversation(restarted,id).getJSONArray("messages").length()==2,"reenvio inválido após falha");
        restarted.call("end",request(id));
        check(!new File(cb.getFilesDir(),"gpg-"+id).exists(),"chaveiro persistiu após encerrar");
        reject(() -> restarted.call("accept_invite",new JSONObject().put("alias","A").put("invite",invitation)),"convite repetido aceito após encerrar");
        a.call("block",request(id));
        reject(() -> a.call("send_message",request(id).put("text","não enviar")),"mensagem aceita após bloqueio");
        Context badContext=new Context(new File(argv[0],"bad"));
        AndroidBackend bad=new AndroidBackend(badContext);
        bad.call("create_profile",new JSONObject());
        byte[] wrap=java.util.Base64.getUrlDecoder().decode(invitation.substring(9));
        JSONObject outer=new JSONObject(new String(wrap,java.nio.charset.StandardCharsets.UTF_8));
        byte[] signed=java.util.Base64.getUrlDecoder().decode(outer.getString("signed"));
        signed[signed.length / 2] ^= 1;
        outer.put("signed",java.util.Base64.getUrlEncoder().encodeToString(signed));
        String adulterated="privmsg1:" + java.util.Base64.getUrlEncoder().encodeToString(outer.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        check(InviteInput.looksComplete(adulterated), "pré-validação deve aceitar codificação bem formada, sem alegar autenticidade");
        reject(() -> bad.call("accept_invite",new JSONObject().put("alias","Falso").put("invite",adulterated)),"convite adulterado aceito");
        JSONObject swapped=new JSONObject(new String(wrap,java.nio.charset.StandardCharsets.UTF_8));
        swapped.put("public_key",java.util.Base64.getUrlEncoder().encodeToString(evil.exportPublic(evilFpr)));
        String swappedInvite="privmsg1:" + java.util.Base64.getUrlEncoder().encodeToString(swapped.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        reject(() -> bad.call("accept_invite",new JSONObject().put("alias","Falso").put("invite",swappedInvite)),"chave substituída no convite foi aceita");
        check(!new File(badContext.getFilesDir(),"gpg-"+id).exists(),"chaveiro permaneceu após convite inválido");
        Context cc=new Context(new File(argv[0],"c")), cd=new Context(new File(argv[0],"d"));
        AndroidBackend first=new AndroidBackend(cc), second=new AndroidBackend(cd);
        first.call("create_profile",new JSONObject()); second.call("create_profile",new JSONObject());
        String invite2=first.call("create_invite",new JSONObject().put("alias","Segundo")).getString("invite");
        String rel2=second.call("accept_invite",new JSONObject().put("alias","Primeiro").put("invite",invite2)).getString("relation");
        waitFor(() -> !conversation(first,rel2).optString("peer_fingerprint").isEmpty(),"join serial não concluído");
        first.call("confirm_fingerprints",request(rel2));
        waitFor(() -> { conversation(first,rel2); return conversation(second,rel2).optBoolean("peer_verified"); },"confirmação inicial não recebida");
        check(!conversation(first,rel2).optBoolean("peer_verified"),"confirmação bilateral prematura");
        awaitComparison(second,rel2);
        second.call("confirm_fingerprints",request(rel2));
        waitFor(() -> conversation(first,rel2).optBoolean("peer_verified") && conversation(second,rel2).optBoolean("peer_verified"),"confirmação sequencial não concluída");
        // A new outgoing message arriving during an in-flight send must cause
        // another pump without relying on a later UI status poll.
        Thread.sleep(1000);
        TorBackend.stallEntered = new CountDownLatch(1);
        TorBackend.stallRelease = new CountDownLatch(1);
        TorBackend.sentFrames = new CountDownLatch(2);
        TorBackend.stallNextSend = true;
        first.call("send_message",request(rel2).put("text","primeira mensagem sintética"));
        check(TorBackend.stallEntered.await(10,TimeUnit.SECONDS),"envio não foi pausado");
        first.call("send_message",request(rel2).put("text","segunda mensagem sintética"));
        TorBackend.stallRelease.countDown();
        check(TorBackend.sentFrames.await(20,TimeUnit.SECONDS),"mensagem enfileirada durante envio não foi reenviada sem polling");
        TorBackend.sentFrames = null;
        // A different key in an already used invitation cannot pollute the pinned keyring or suspend the relation.
        String firstFpr=conversation(first,rel2).getString("local_fingerprint");
        GpgEngine firstEngine=new GpgEngine(cc,rel2);
        OpenPgp firstPgp=new OpenPgp(firstEngine);
        evil.importPublic(firstPgp.exportPublic(firstFpr));
        byte[] beforeKeys=firstEngine.run(java.util.Arrays.asList("--export"),new byte[0],65536).stdout;
        byte[] evilKey=evil.exportPublic(evilFpr);
        JSONObject replacement=new JSONObject().put("v",1).put("conversation",rel2).put("id","e".repeat(64))
                .put("sender",evilFpr).put("recipient",firstFpr).put("type","join").put("token","a".repeat(64))
                .put("onion","d573yaiy5tu4qm777cyzcui7gf5jaa5jspe5lk3dbd5pv5lyxcvgy4yd.onion");
        JSONObject wrongContext=new JSONObject(replacement.toString()).put("conversation","d".repeat(64));
        byte[] wrongContextCipher=evil.seal(wrongContext,evilFpr,firstFpr);
        JSONObject packet=new JSONObject().put("kind","join").put("public_key",java.util.Base64.getUrlEncoder().encodeToString(evilKey))
                .put("payload",java.util.Base64.getUrlEncoder().encodeToString(wrongContextCipher));
        byte[] wrongContextFrame=packet.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
        reject(() -> TorBackend.inject(cc,wrongContextFrame),"join de outro contexto aceito");
        check(!"key_changed".equals(conversation(first,rel2).optString("state")),"contexto errado suspendeu conversa");
        byte[] wrongSigned=firstEngine.run(java.util.Arrays.asList("--trust-model","always","--local-user",firstFpr,
                "--recipient",firstFpr,"--sign","--encrypt"),replacement.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8),131072).stdout;
        packet.put("payload",java.util.Base64.getUrlEncoder().encodeToString(wrongSigned));
        byte[] wrongSignatureFrame=packet.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
        reject(() -> TorBackend.inject(cc,wrongSignatureFrame),"join assinado por terceiro aceito");
        check(!"key_changed".equals(conversation(first,rel2).optString("state")),"assinatura errada suspendeu conversa");
        byte[] replacementCipher=evil.seal(replacement,evilFpr,firstFpr);
        packet.put("payload",java.util.Base64.getUrlEncoder().encodeToString(replacementCipher));
        byte[] replacementFrame=packet.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
        reject(() -> TorBackend.inject(cc,replacementFrame),"mudança de chave foi aceita");
        JSONObject unchanged=conversation(first,rel2);
        check(!"key_changed".equals(unchanged.optString("state")),"join não autenticado suspendeu a relação");
        check(unchanged.optBoolean("local_verified") && unchanged.optBoolean("peer_verified"),"confiança legítima alterada");
        byte[] afterKeys=firstEngine.run(java.util.Arrays.asList("--export"),new byte[0],65536).stdout;
        check(java.util.Arrays.equals(beforeKeys,afterKeys),"join substituto poluiu o chaveiro durável");
        first.call("send_message",request(rel2).put("text","relação continua funcional"));
        waitFor(()->conversation(second,rel2).getJSONArray("messages").toString().contains("relação continua funcional"),"mensagem legítima após join substituto");
        System.out.println("OK: convites, confirmação, assinaturas inválidas, substituição rejeitada, falha de persistência, reinício e deduplicação (Tor/Android simulados, GnuPG real)");
    }
}
