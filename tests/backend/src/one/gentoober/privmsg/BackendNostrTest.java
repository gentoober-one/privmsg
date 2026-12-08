package one.gentoober.privmsg;

import android.content.Context;
import org.json.JSONObject;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.concurrent.TimeUnit;

/** Synthetic relay, real GnuPG; NIP-44 and relay transport are tested separately. */
public final class BackendNostrTest {
    interface Condition { boolean ready() throws Exception; }
    interface Work { void run() throws Exception; }
    static void check(boolean value,String message) { if(!value) throw new AssertionError(message); }
    static void reject(Work work,String message) throws Exception {
        try { work.run(); } catch(Exception expected) { return; }
        throw new AssertionError(message);
    }
    static void until(Condition condition,String message) throws Exception {
        long limit=System.nanoTime()+TimeUnit.SECONDS.toNanos(120);
        while(System.nanoTime()-limit<0) { if(condition.ready()) return; Thread.sleep(100); }
        throw new AssertionError(message);
    }
    static JSONObject args(String id) throws Exception { return new JSONObject().put("relation",id); }
    static JSONObject chat(AndroidBackend b,String id) throws Exception { return b.call("get_conversation",args(id)); }
    static JSONObject contact(Context context,String id) throws Exception { return new SecureStore(context).load().getJSONObject("contacts").getJSONObject(id); }
    static String b64(byte[] bytes) { return Base64.getUrlEncoder().encodeToString(bytes); }
    static byte[] bytes(JSONObject value) { return value.toString().getBytes(StandardCharsets.UTF_8); }
    static byte[] frame(byte[] cipher) throws Exception { return bytes(new JSONObject().put("kind","message").put("payload",b64(cipher))); }
    static byte[] joinFrame(OpenPgp signer,String sender,String recipient,JSONObject join) throws Exception {
        return bytes(new JSONObject().put("kind","join").put("public_key",b64(signer.exportPublic(sender)))
            .put("payload",b64(signer.seal(join,sender,recipient))));
    }
    static void cancelRetiredTimer(AndroidBackend backend,String id) throws Exception {
        java.lang.reflect.Field field=AndroidBackend.class.getDeclaredField("delivery"); field.setAccessible(true);
        java.lang.reflect.Method cancel=AndroidBackend.class.getDeclaredMethod("cancelPump",String.class); cancel.setAccessible(true);
        until(() -> {
            synchronized(backend) {
                java.util.Map<?,?> delivery=(java.util.Map<?,?>)field.get(backend);
                Object slot=delivery.get(id); if(slot==null) return true;
                java.lang.reflect.Field running=slot.getClass().getDeclaredField("running"); running.setAccessible(true);
                if(running.getBoolean(slot)) return false;
                cancel.invoke(backend,id); return true;
            }
        },"agendador anterior permaneceu ativo");
    }
    public static void main(String[] argv) throws Exception {
        Context aContext=new Context(new File(argv[0],"nostr-first")), bContext=new Context(new File(argv[0],"nostr-second")), cContext=new Context(new File(argv[0],"nostr-third"));
        AndroidBackend a=new AndroidBackend(aContext), b=new AndroidBackend(bContext), third=new AndroidBackend(cContext);
        a.call("create_profile",new JSONObject()); b.call("create_profile",new JSONObject()); third.call("create_profile",new JSONObject());
        reject(() -> a.call("create_invite_v3",new JSONObject().put("alias","B").put("relay","wss://outra.example")),"relay arbitrário permitido");
        check(a.call("status",new JSONObject()).getJSONArray("contacts").length()==0,"relay inválido criou contato");
        String invite=a.call("create_invite_v3",new JSONObject().put("alias","B").put("relay","wss://relay.nostr.net")).getString("invite");
        check(invite.startsWith("privmsg3:") && InviteInput.looksComplete(invite),"convite v3 não reconhecido");
        String id=a.call("status",new JSONObject()).getJSONArray("contacts").getJSONObject(0).getString("id");
        check("nostr".equals(chat(a,id).optString("transport")) && "nostr".equals(a.call("status",new JSONObject()).getJSONArray("contacts").getJSONObject(0).optString("transport")),"transporte Nostr não exposto à interface");
        JSONObject initial=contact(aContext,id), wrapper=new JSONObject(new String(Base64.getUrlDecoder().decode(invite.substring(9)),StandardCharsets.UTF_8));
        until(() -> NostrBackend.isActive(initial.getString("local_nostr")),"listener do convite não iniciou");
        OpenPgp inviter=new OpenPgp(new GpgEngine(aContext,id));
        inviter.setPassphrase(initial.getString("gpg_passphrase").getBytes(StandardCharsets.US_ASCII));
        String af=chat(a,id).getString("local_fingerprint");
        JSONObject body=new JSONObject(new String(inviter.verifySigned(Base64.getUrlDecoder().decode(wrapper.getString("signed")),af),StandardCharsets.UTF_8));
        check("wss://relay.nostr.net".equals(body.getString("relay")) && initial.getString("local_nostr").equals(body.getString("nostr")),"relay e identidade não assinados");
        check(!a.call("status",new JSONObject()).toString().contains(initial.getString("nostr_private")),"privada exposta na interface");
        reject(() -> b.call("accept_invite",new JSONObject().put("invite",invite)),"v3 aceito como v1");
        JSONObject bad=new JSONObject(wrapper.toString());
        byte[] signature=Base64.getUrlDecoder().decode(bad.getString("signed")); signature[signature.length/2]^=1; bad.put("signed",b64(signature));
        String adulterated="privmsg3:"+b64(bytes(bad));
        reject(() -> b.call("accept_invite_v3",new JSONObject().put("invite",adulterated)),"convite adulterado aceito");
        body.put("relay","wss://outra.example");
        bad=new JSONObject(wrapper.toString()); bad.put("signed",b64(inviter.sign(bytes(body),af)));
        String wrongRelay="privmsg3:"+b64(bytes(bad));
        reject(() -> b.call("accept_invite_v3",new JSONObject().put("invite",wrongRelay)),"relay assinado divergente aceito");
        body.put("relay","wss://relay.nostr.net");
        GpgEngine attackerEngine=new GpgEngine(cContext,id); OpenPgp attacker=new OpenPgp(attackerEngine);
        String imported=attacker.importPublic(Base64.getUrlDecoder().decode(wrapper.getString("public_key")));
        String cf=attacker.generate();
        String attackerNostr="a".repeat(64), forgedAuthor="b".repeat(64);
        JSONObject forgedJoin=new JSONObject().put("v",3).put("conversation",id).put("sender",cf).put("recipient",imported)
            .put("type","join").put("id","c".repeat(64)).put("token",body.getString("token")).put("nostr",attackerNostr);
        byte[] forgedPacket=bytes(new JSONObject().put("kind","join").put("public_key",b64(attacker.exportPublic(cf)))
            .put("payload",b64(attacker.seal(forgedJoin,cf,imported))));
        reject(() -> NostrBackend.inject(initial.getString("local_nostr"),forgedAuthor,forgedPacket),"join aceitou autor Nostr divergente da assinatura GPG");
        check(!contact(aContext,id).has("peer_fpr") && !contact(aContext,id).optBoolean("invite_used"),"join fraudulento consumiu convite");
        for(int i=0;i<8;i++) reject(() -> NostrBackend.inject(initial.getString("local_nostr"),forgedAuthor,forgedPacket),"join fraudulento aceito");
        check(contact(aContext,id).optInt("attempts",0)<8,"falhas não autenticadas bloquearam o convite permanentemente");
        // Exercise the temporary cooldown without making this test sleep 30 s.
        java.lang.reflect.Field gatesField=AndroidBackend.class.getDeclaredField("nostrJoinGates"); gatesField.setAccessible(true);
        Object gate=((java.util.Map<?,?>)gatesField.get(a)).get(id);
        java.lang.reflect.Field untilField=gate.getClass().getDeclaredField("blockedUntil"); untilField.setAccessible(true);
        untilField.setLong(gate,System.nanoTime()-1);
        String accepted=b.call("accept_invite_v3",new JSONObject().put("invite",invite)).getString("relation");
        check(id.equals(accepted),"relação divergente");
        until(() -> !chat(a,id).optString("peer_fingerprint").isEmpty(),"join v3 não concluído");
        JSONObject aState=contact(aContext,id), bState=contact(bContext,id);
        check(aState.getString("peer_nostr").equals(bState.getString("local_nostr")) && bState.getString("peer_nostr").equals(aState.getString("local_nostr")),"chaves Nostr não fixadas bilateralmente");
        reject(() -> b.call("accept_invite_v3",new JSONObject().put("invite",invite)),"convite repetido aceito no mesmo aparelho");
        BackendTest.awaitComparison(b,id);
        a.call("confirm_fingerprints",args(id)); b.call("confirm_fingerprints",args(id));
        until(() -> chat(a,id).optBoolean("peer_verified") && chat(b,id).optBoolean("peer_verified"),"confirmação v3 incompleta");
        String bf=chat(b,id).getString("local_fingerprint");
        OpenPgp receiverKeys=new OpenPgp(new GpgEngine(bContext,id));
        attacker.importPublic(receiverKeys.exportPublic(bf));
        JSONObject thirdMessage=new JSONObject().put("v",3).put("conversation",id).put("sender",cf).put("recipient",bf)
            .put("type","text").put("id","d".repeat(64)).put("text","mensagem sintética de terceiro")
            .put("created",System.currentTimeMillis()/1000).put("expires",System.currentTimeMillis()/1000+604800);
        byte[] thirdCipher=attacker.seal(thirdMessage,cf,bf);
        reject(() -> NostrBackend.inject(bState.getString("local_nostr"),aState.getString("local_nostr"),frame(thirdCipher)),"assinatura de terceiro aceita");
        GpgEngine.Result unsigned=attackerEngine.run(java.util.Arrays.asList("--trust-model","always","--recipient",bf,"--encrypt"),bytes(thirdMessage),131072);
        check(unsigned.exitCode==0,"falha ao criar mensagem sintética sem assinatura");
        reject(() -> NostrBackend.inject(bState.getString("local_nostr"),aState.getString("local_nostr"),frame(unsigned.stdout)),"mensagem sem assinatura aceita");
        check(chat(b,id).getJSONArray("messages").length()==0,"mensagem inválida persistida");
        NostrBackend.loss=new java.util.concurrent.CountDownLatch(1);
        NostrBackend.dropCondition=packet -> { try { return chat(b,id).getJSONArray("messages").length()==1; } catch(Exception e) { return false; } };
        NostrBackend.dropNext=true;
        a.call("send_message",args(id).put("text","áudio e texto sintético v3"));
        check(NostrBackend.loss.await(60,TimeUnit.SECONDS),"recibo v3 não descartado");
        String queuedCipher=contact(aContext,id).getJSONArray("messages").getJSONObject(0).getString("cipher");
        check(!NostrBackend.deletedPayloads.contains(queuedCipher),"remoção solicitada sem ACK validado");
        NostrBackend.dropCondition=null;
        NostrBackend.closeContext(bContext); cancelRetiredTimer(b,id);
        AndroidBackend restarted=new AndroidBackend(bContext);
        restarted.call("status",new JSONObject());
        until(() -> chat(restarted,id).getJSONArray("messages").length()==1 && "delivered".equals(chat(a,id).getJSONArray("messages").getJSONObject(0).optString("delivery")),"reenvio v3 após reinício não confirmado");
        check(chat(restarted,id).getJSONArray("messages").length()==1,"reenvio duplicou mensagem após reinício");
        check(NostrBackend.deletedPayloads.contains(queuedCipher),"remoção não solicitada após ACK válido");
        NostrBackend.failSaveCondition=packet -> { try { return chat(restarted,id).getJSONArray("messages").length()==2; } catch(Exception error) { return false; } };
        NostrBackend.failSavePath=aContext.getFilesDir().toString();
        a.call("send_message",args(id).put("text","falha sintética de persistência"));
        check(SecureStore.failure.await(60,TimeUnit.SECONDS),"falha de persistência não acionada");
        String retryCipher=contact(aContext,id).getJSONArray("messages").getJSONObject(1).getString("cipher");
        check(!NostrBackend.deletedPayloads.contains(retryCipher),"remoção solicitada antes de persistir entrega local");
        until(() -> "delivered".equals(chat(a,id).getJSONArray("messages").getJSONObject(1).optString("delivery")),"entrega não recuperou após falha de persistência");
        check(NostrBackend.deletedPayloads.contains(retryCipher),"remoção não solicitada após persistência recuperada");
        third.call("accept_invite_v3",new JSONObject().put("invite",invite));
        until(() -> contact(cContext,id).optBoolean("join_rejected"),"reutilização não recusada autenticadamente");
        check(aState.getString("peer_fpr").equals(contact(aContext,id).getString("peer_fpr")),"reutilização trocou fingerprint fixada");
        JSONObject separateJoin=new JSONObject(forgedJoin.toString()).put("nostr",attackerNostr);
        byte[] separateFrame=joinFrame(attacker,cf,af,separateJoin);
        byte[] usedReply=NostrBackend.inject(initial.getString("local_nostr"),attackerNostr,separateFrame);
        JSONObject usedPacket=new JSONObject(new String(usedReply,StandardCharsets.UTF_8));
        JSONObject usedAck=attacker.open(Base64.getUrlDecoder().decode(usedPacket.getString("payload")),af,cf,id,java.util.Collections.singleton("join_rejected"),3);
        check(separateJoin.getString("id").equals(usedAck.optString("reference")) && !contact(aContext,id).optBoolean("key_changed"),"outro aceitante suspendeu a relação ou não recebeu recusa");
        String boundNostr=bState.getString("local_nostr");
        JSONObject proposal=new JSONObject(forgedJoin.toString()).put("nostr",boundNostr);
        JSONObject badToken=new JSONObject(proposal.toString()).put("token","f".repeat(64));
        byte[] badTokenFrame=joinFrame(attacker,cf,af,badToken);
        reject(() -> NostrBackend.inject(initial.getString("local_nostr"),boundNostr,badTokenFrame),"token incorreto aceito na mudança");
        JSONObject wrongContext=new JSONObject(proposal.toString()).put("conversation","e".repeat(64));
        byte[] wrongContextFrame=joinFrame(attacker,cf,af,wrongContext);
        reject(() -> NostrBackend.inject(initial.getString("local_nostr"),boundNostr,wrongContextFrame),"contexto incorreto aceito na mudança");
        GpgEngine.Result unsignedJoin=attackerEngine.run(java.util.Arrays.asList("--trust-model","always","--recipient",af,"--encrypt"),bytes(proposal),131072);
        check(unsignedJoin.exitCode==0,"falha ao gerar join sem assinatura");
        byte[] unsignedFrame=bytes(new JSONObject().put("kind","join").put("public_key",b64(attacker.exportPublic(cf))).put("payload",b64(unsignedJoin.stdout)));
        reject(() -> NostrBackend.inject(initial.getString("local_nostr"),boundNostr,unsignedFrame),"join sem assinatura suspendeu relação");
        check(!contact(aContext,id).optBoolean("key_changed") && aState.getString("peer_fpr").equals(contact(aContext,id).getString("peer_fpr")),"entrada inválida alterou confiança");
        java.util.concurrent.CountDownLatch entered=new java.util.concurrent.CountDownLatch(1), release=new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.atomic.AtomicBoolean held=new java.util.concurrent.atomic.AtomicBoolean();
        String targetHome=new File(bContext.getFilesDir(),"gpg-"+id).getAbsolutePath();
        GpgEngine.afterRun=(home,command) -> {
            if(home.equals(targetHome) && command.contains("--decrypt") && held.compareAndSet(false,true)) {
                entered.countDown();
                try { if(!release.await(20,TimeUnit.SECONDS)) throw new java.io.IOException("tempo esgotado"); }
                catch(InterruptedException error) { Thread.currentThread().interrupt(); throw new java.io.IOException(error); }
            }
        };
        NostrBackend.closeTimeoutMillis=300;
        try {
            a.call("send_message",args(id).put("text","recepção sintética em andamento"));
            check(entered.await(60,TimeUnit.SECONDS),"recepção concorrente não começou");
            reject(() -> restarted.call("block",args(id)),"bloqueio confirmou fechamento com callback ativo");
            check(contact(bContext,id).optBoolean("blocked") && new File(targetHome).exists(),"bloqueio perdeu estado ou chaveiro");
            reject(() -> restarted.call("end",args(id)),"encerramento apagou chaveiro com callback ativo");
            check(contact(bContext,id).optBoolean("blocked") && new File(targetHome).exists(),"encerramento prematuro destruiu relação");
        } finally { release.countDown(); GpgEngine.afterRun=null; NostrBackend.closeTimeoutMillis=5000; }
        until(() -> { try { restarted.call("end",args(id)); return true; } catch(Exception retry) { return false; } },"encerramento não retomou após callback terminar");
        check(!new File(targetHome).exists(),"chaveiro não removido após encerramento completo");
        cancelRetiredTimer(a,id);
        GpgEngine ownerEngine=new GpgEngine(aContext,id);
        byte[] originalKeyring=ownerEngine.run(java.util.Collections.singletonList("--export"),new byte[0],262144).stdout;
        byte[] proposalFrame=joinFrame(attacker,cf,af,proposal);
        SecureStore.failPath=aContext.getFilesDir().toString();
        reject(() -> NostrBackend.inject(initial.getString("local_nostr"),boundNostr,proposalFrame),"falha de persistência retornou resposta");
        JSONObject afterFailure=contact(aContext,id);
        check(!afterFailure.optBoolean("key_changed") && afterFailure.optBoolean("local_verified") && afterFailure.optBoolean("peer_verified")
            && aState.getString("peer_fpr").equals(afterFailure.getString("peer_fpr")),"falha de save alterou confiança durável");
        AndroidBackend failureRestart=new AndroidBackend(aContext);
        java.lang.reflect.Field stateField=AndroidBackend.class.getDeclaredField("state"); stateField.setAccessible(true);
        check(!((JSONObject)stateField.get(failureRestart)).getJSONObject("contacts").getJSONObject(id).optBoolean("key_changed"),"reinício inventou mudança após falha de save");
        reject(() -> NostrBackend.inject(initial.getString("local_nostr"),boundNostr,proposalFrame),"mudança autenticada recebeu confirmação");
        JSONObject changed=contact(aContext,id);
        check(changed.optBoolean("key_changed") && !changed.optBoolean("local_verified") && !changed.optBoolean("peer_verified")
            && aState.getString("peer_fpr").equals(changed.getString("peer_fpr")),"mudança autenticada não suspendeu a confiança fixada");
        check(java.util.Arrays.equals(originalKeyring,ownerEngine.run(java.util.Collections.singletonList("--export"),new byte[0],262144).stdout),"chave proposta entrou no chaveiro da relação");
        AndroidBackend changedRestart=new AndroidBackend(aContext);
        JSONObject restored=((JSONObject)stateField.get(changedRestart)).getJSONObject("contacts").getJSONObject(id);
        check(restored.optBoolean("key_changed") && !restored.optBoolean("local_verified") && !restored.optBoolean("peer_verified"),"suspensão não sobreviveu ao reinício");
        check("key_changed".equals(chat(a,id).getString("state")),"interface não recebeu estado de chave alterada");
        reject(() -> a.call("confirm_fingerprints",args(id)),"confirmação não deve reativar a relação antiga");
        reject(() -> a.call("send_message",args(id).put("text","não deve ser enviada")),"conversa suspensa ainda envia mensagens");
        Context offlineContext=new Context(new File(argv[0],"nostr-offline-invite"));
        AndroidBackend offlineBackend=new AndroidBackend(offlineContext);
        offlineBackend.call("create_profile",new JSONObject());
        NostrBackend.startEntered=new java.util.concurrent.CountDownLatch(1); NostrBackend.startRelease=new java.util.concurrent.CountDownLatch(1);
        NostrBackend.pauseNextStart.set(true);
        java.util.concurrent.atomic.AtomicReference<JSONObject> offlineResult=new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.atomic.AtomicReference<Throwable> offlineFailure=new java.util.concurrent.atomic.AtomicReference<>();
        Thread offlineCreator=new Thread(() -> {
            try { offlineResult.set(offlineBackend.call("create_invite_v3",new JSONObject().put("alias","Offline").put("relay","wss://relay.nostr.net"))); }
            catch(Throwable error) { offlineFailure.set(error); }
        });
        offlineCreator.start(); offlineCreator.join(45000);
        boolean returnedOffline=!offlineCreator.isAlive();
        if(!returnedOffline) NostrBackend.startRelease.countDown();
        check(returnedOffline && offlineFailure.get()==null && offlineResult.get()!=null,"convite ficou esperando o relay");
        check(NostrBackend.startEntered.await(60,TimeUnit.SECONDS),"listener não tentou reconectar em segundo plano");
        String offlineInvite=offlineResult.get().getString("invite");
        JSONObject offlineState=new SecureStore(offlineContext).load();
        String offlineId=offlineState.getJSONObject("contacts").keys().next();
        JSONObject offlineContact=offlineState.getJSONObject("contacts").getJSONObject(offlineId);
        check(offlineInvite.equals(offlineContact.getString("invite_text")) && !offlineContact.optBoolean("invite_used"),"convite offline não persistiu");
        JSONObject signedWrapper=new JSONObject(new String(Base64.getUrlDecoder().decode(offlineInvite.substring(9)),StandardCharsets.UTF_8));
        OpenPgp offlinePgp=new OpenPgp(new GpgEngine(offlineContext,offlineId));
        JSONObject offlineBody=new JSONObject(new String(offlinePgp.verifySigned(Base64.getUrlDecoder().decode(signedWrapper.getString("signed")),offlineContact.getString("local_fpr")),StandardCharsets.UTF_8));
        check(offlineContact.getString("local_nostr").equals(offlineBody.getString("nostr")),"identidade Nostr do convite divergiu");
        NostrBackend.startRelease.countDown();
        until(() -> NostrBackend.isActive(offlineContact.getString("local_nostr")),"listener não retomou após reconexão");

        Context interruptedContext=new Context(new File(argv[0],"nostr-interrupted"));
        AndroidBackend interruptedBackend=new AndroidBackend(interruptedContext);
        interruptedBackend.call("create_profile",new JSONObject());
        NostrBackend.startEntered=new java.util.concurrent.CountDownLatch(1); NostrBackend.startRelease=new java.util.concurrent.CountDownLatch(1);
        NostrBackend.pauseNextStart.set(true);
        java.util.concurrent.atomic.AtomicBoolean interruptedFlag=new java.util.concurrent.atomic.AtomicBoolean();
        Thread creator=new Thread(() -> {
            try { interruptedBackend.call("accept_invite_v3",new JSONObject().put("alias","Teste").put("invite",offlineInvite)); }
            catch(Exception expected) { }
            finally { interruptedFlag.set(Thread.currentThread().isInterrupted()); }
        });
        creator.start();
        check(NostrBackend.startEntered.await(60,TimeUnit.SECONDS),"inicialização controlada não começou");
        NostrBackend.failNextClose.set(true); creator.interrupt(); NostrBackend.startRelease.countDown();
        creator.join(60000);
        check(!creator.isAlive() && interruptedFlag.get() && !NostrBackend.failNextClose.get(),"interrupção perdida ao falhar o fechamento inicial");
        System.out.println("PASS: Nostr v3 simulado, convites, identidade GPG/Nostr, mudança autenticada de chave, assinaturas inválidas, falha de persistência, ACK perdido, reinício e bloqueio concorrente (GnuPG real)");
    }
}
