package one.gentoober.privmsg;

import android.content.Context;
import org.json.JSONObject;
import java.io.File;

/** Synthetic transport, real GnuPG. Does not prove Tor client authorization. */
public final class BackendV2Test {
    interface Condition { boolean ready() throws Exception; }
    interface Work { void run() throws Exception; }
    static void check(boolean value,String message) { if(!value) throw new AssertionError(message); }
    static void reject(Work work,String message) throws Exception {
        try { work.run(); } catch(Exception expected) { return; }
        throw new AssertionError(message);
    }
    static void until(Condition condition,String message) throws Exception {
        long limit=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(45);
        while(System.nanoTime()-limit<0) { if(condition.ready()) return; Thread.sleep(100); }
        throw new AssertionError(message);
    }
    static JSONObject args(String id) throws Exception { return new JSONObject().put("relation",id); }
    static JSONObject chat(AndroidBackend b,String id) throws Exception { return b.call("get_conversation",args(id)); }
    static JSONObject contact(Context context,String id) throws Exception { return new SecureStore(context).load().getJSONObject("contacts").getJSONObject(id); }
    public static void main(String[] argv) throws Exception {
        Context firstContext=new Context(new File(argv[0],"v2-first")), secondContext=new Context(new File(argv[0],"v2-second"));
        File abandoned=new File(firstContext.getFilesDir(),"join-keybox-123");
        File unrelated=new File(firstContext.getFilesDir(),"join-keybox-unrelated");
        check(abandoned.mkdirs() && unrelated.mkdirs(),"fixtures de limpeza indisponíveis");
        java.nio.file.Files.writeString(new File(abandoned,"public.kbx").toPath(),"fixture sintética");
        AndroidBackend first=new AndroidBackend(firstContext), second=new AndroidBackend(secondContext);
        check(!abandoned.exists() && unrelated.isDirectory(),"limpeza de keybox após reinício não foi restrita");
        first.call("create_profile",new JSONObject()); second.call("create_profile",new JSONObject());
        String invite=first.call("create_invite_v2",new JSONObject().put("alias","Segundo")).getString("invite");
        check(invite.startsWith("privmsg2:"),"prefixo v2 ausente");
        check(InviteInput.looksComplete(invite),"interface rejeitou convite v2 completo");
        String id=first.call("status",new JSONObject()).getJSONArray("contacts").getJSONObject(0).getString("id");
        check("tor_restricted".equals(chat(first,id).optString("transport")),"transporte Tor restrito não exposto à interface");
        JSONObject initial=contact(firstContext,id);
        String firstGrant=initial.getString("grant_auth_private");
        check(initial.getInt("protocol_v")==2,"versão v2 ausente");
        check(!first.call("status",new JSONObject()).toString().contains(firstGrant) && !chat(first,id).toString().contains(firstGrant),"segredo foi exposto pela interface");
        reject(() -> second.call("accept_invite",new JSONObject().put("alias","Primeiro").put("invite",invite)),"aceitou v2 na ação v1");
        String legacy=first.call("create_invite",new JSONObject().put("alias","Legado")).getString("invite");
        reject(() -> second.call("accept_invite_v2",new JSONObject().put("alias","Primeiro").put("invite",legacy)),"aceitou v1 na ação v2");
        JSONObject wrapper=new JSONObject(new String(java.util.Base64.getUrlDecoder().decode(invite.substring(9)),java.nio.charset.StandardCharsets.UTF_8));
        OpenPgp inviteOwner=new OpenPgp(new GpgEngine(firstContext,id));
        String issuer=chat(first,id).getString("local_fingerprint");
        JSONObject signedBody=new JSONObject(new String(inviteOwner.verifySigned(java.util.Base64.getUrlDecoder().decode(wrapper.getString("signed")),issuer),java.nio.charset.StandardCharsets.UTF_8));
        check(initial.getString("local_onion").equals(signedBody.getString("onion")),"onion assinado não corresponde à identidade persistida");
        signedBody.put("auth_private","B".repeat(52)); // invalid final Base32 bits
        wrapper.put("signed",java.util.Base64.getUrlEncoder().encodeToString(inviteOwner.sign(signedBody.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8),issuer)));
        String invalidAuth="privmsg2:"+java.util.Base64.getUrlEncoder().encodeToString(wrapper.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        reject(() -> second.call("accept_invite_v2",new JSONObject().put("alias","Primeiro").put("invite",invalidAuth)),"chave de autorização não canônica aceita");
        String accepted=second.call("accept_invite_v2",new JSONObject().put("alias","Primeiro").put("invite",invite)).getString("relation");
        check(id.equals(accepted),"relação divergente");
        until(() -> !chat(first,id).optString("peer_fingerprint").isEmpty(),"join v2 não concluído");
        JSONObject received=contact(firstContext,id), acceptedState=contact(secondContext,id);
        check(firstGrant.equals(acceptedState.getString("peer_auth_private")),"credencial do convite não vinculada");
        check(received.getString("peer_auth_private").matches("[A-Z2-7]{51}[AQ]"),"credencial do join ausente");
        check(!received.has("grant_auth_private") && !acceptedState.has("grant_auth_private"),"segredo de concessão retido desnecessariamente");
        BackendTest.awaitComparison(second,id);
        first.call("confirm_fingerprints",args(id)); second.call("confirm_fingerprints",args(id));
        until(() -> chat(first,id).optBoolean("peer_verified") && chat(second,id).optBoolean("peer_verified"),"confirmação bilateral v2 não concluída");
        TorBackend.loseCondition=packet -> {
            try { return chat(second,id).getJSONArray("messages").length()==1; }
            catch(Exception ignored) { return false; }
        };
        TorBackend.loseNextReply=true;
        first.call("send_message",args(id).put("text","texto sintético v2"));
        check(TorBackend.loss.await(30,java.util.concurrent.TimeUnit.SECONDS),"recibo v2 não descartado");
        TorBackend.loseCondition=null;
        TorBackend.closeContext(secondContext);
        AndroidBackend restarted=new AndroidBackend(secondContext);
        until(() -> chat(restarted,id).getJSONArray("messages").length()==1 && "delivered".equals(chat(first,id).getJSONArray("messages").getJSONObject(0).optString("delivery")),"mensagem v2 não retomou após reinício");
        check(chat(restarted,id).getJSONArray("messages").length()==1,"mensagem v2 duplicada após reinício");
        String from=chat(first,id).getString("local_fingerprint"), to=chat(restarted,id).getString("local_fingerprint");
        OpenPgp sender=new OpenPgp(new GpgEngine(firstContext,id));
        JSONObject wrongVersion=new JSONObject().put("v",1).put("conversation",id).put("sender",from).put("recipient",to)
            .put("type","confirm").put("id","a".repeat(64));
        byte[] cipher=sender.seal(wrongVersion,from,to);
        byte[] frame=new JSONObject().put("kind","message").put("payload",java.util.Base64.getUrlEncoder().encodeToString(cipher)).toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
        reject(() -> TorBackend.inject(secondContext,frame),"relação v2 aceitou envelope v1");
        System.out.println("PASS: fluxo v2 isolado, credenciais, recusa de downgrade, perda de recibo e reinício (Tor simulado; GnuPG real)");
    }
}
