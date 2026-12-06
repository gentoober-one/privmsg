package one.gentoober.privmsg;

import android.content.Context;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import org.json.JSONArray;
import org.json.JSONObject;

/** Signed reply references over the host harness, using real GnuPG. */
public final class BackendReplyTest {
    private static JSONObject req(String relation) throws Exception { return new JSONObject().put("relation",relation); }
    private static JSONArray messages(AndroidBackend b,String id) throws Exception { return BackendTest.conversation(b,id).getJSONArray("messages"); }
    private static byte[] frame(OpenPgp sender, JSONObject message, String from, String to) throws Exception {
        byte[] ciphertext=sender.seal(message,from,to);
        return new JSONObject().put("kind","message").put("payload",Base64.getUrlEncoder().encodeToString(ciphertext)).toString().getBytes(StandardCharsets.UTF_8);
    }
    public static void main(String[] args) throws Exception {
        Context ca=new Context(new File(args[0],"reply-a")), cb=new Context(new File(args[0],"reply-b"));
        AndroidBackend a=new AndroidBackend(ca), b=new AndroidBackend(cb);
        a.call("create_profile",new JSONObject()); b.call("create_profile",new JSONObject());
        String invite=a.call("create_invite",new JSONObject().put("alias","Contato B")).getString("invite");
        String relation=b.call("accept_invite",new JSONObject().put("alias","Contato A").put("invite",invite)).getString("relation");
        BackendTest.waitFor(() -> !BackendTest.conversation(a,relation).optString("peer_fingerprint").isEmpty(),"convite não entregue");
        BackendTest.awaitComparison(b,relation);
        a.call("confirm_fingerprints",req(relation)); b.call("confirm_fingerprints",req(relation));
        BackendTest.waitFor(() -> BackendTest.conversation(a,relation).optBoolean("peer_verified") && BackendTest.conversation(b,relation).optBoolean("peer_verified"),"confirmação não concluída");
        a.call("send_message",req(relation).put("text","texto anterior sintético"));
        BackendTest.waitFor(() -> messages(b,relation).length()==1,"mensagem original ausente");
        String original=messages(b,relation).getJSONObject(0).getString("id");
        BackendTest.check(original.equals(messages(a,relation).getJSONObject(0).getString("id")),"IDs não coincidem");
        BackendTest.reject(() -> b.call("send_message",req(relation).put("text","inválida").put("reply_to","invalid")),"referência malformada aceita no envio");
        BackendTest.reject(() -> b.call("send_message",req(relation).put("text","inválida").put("reply_to","a".repeat(64))),"referência inexistente aceita no envio");
        BackendTest.reject(() -> b.call("send_message",req(relation).put("text","inválida").put("reply_to",123)),"referência numérica aceita no envio");
        b.call("send_message",req(relation).put("text","resposta sintética").put("reply_to",original));
        BackendTest.waitFor(() -> messages(a,relation).length()==2 && "delivered".equals(messages(b,relation).getJSONObject(1).optString("delivery")),"resposta não entregue");
        BackendTest.check(original.equals(messages(a,relation).getJSONObject(1).getString("reply_to")),"referência recebida ausente");
        BackendTest.check(original.equals(messages(b,relation).getJSONObject(1).getString("reply_to")),"referência enviada ausente");
        TorBackend.closeContext(ca);
        AndroidBackend restarted=new AndroidBackend(ca);
        BackendTest.check(original.equals(messages(restarted,relation).getJSONObject(1).getString("reply_to")),"referência perdida após reinício");
        BackendTest.waitFor(() -> { BackendTest.conversation(restarted,relation); try { TorBackend.inject(ca,new byte[]{'x'}); } catch(Exception e) { return !"offline".equals(e.getMessage()); } return true; },"listener não retomou");

        String sender=BackendTest.conversation(b,relation).getString("local_fingerprint");
        String recipient=BackendTest.conversation(restarted,relation).getString("local_fingerprint");
        OpenPgp pgp=new OpenPgp(new GpgEngine(cb,relation));
        long created=System.currentTimeMillis()/1000;
        String messageId="c".repeat(64);
        JSONObject message=new JSONObject().put("v",1).put("conversation",relation).put("id",messageId)
            .put("sender",sender).put("recipient",recipient).put("type","text").put("text","teste sintético")
            .put("created",created).put("expires",created+7L*86400);
        message.put("reply_to","not-an-id");
        byte[] malformed=frame(pgp,message,sender,recipient);
        BackendTest.reject(() -> TorBackend.inject(ca,malformed),"referência malformada aceita no recebimento");
        message.put("reply_to",42); byte[] numeric=frame(pgp,message,sender,recipient);
        BackendTest.reject(() -> TorBackend.inject(ca,numeric),"referência numérica aceita no recebimento");
        message.put("reply_to",messageId); byte[] self=frame(pgp,message,sender,recipient);
        BackendTest.reject(() -> TorBackend.inject(ca,self),"referência circular aceita");
        BackendTest.check(messages(restarted,relation).length()==2,"mensagem inválida foi exibida");
        // A valid reference may not be in local history (deletion, old version or reordering).
        // It is preserved but never used to import a peer-supplied quote.
        message.put("reply_to","f".repeat(64)); byte[] missing=frame(pgp,message,sender,recipient);
        TorBackend.inject(ca,missing); TorBackend.inject(ca,missing);
        BackendTest.check(messages(restarted,relation).length()==3,"duplicata não foi suprimida");
        BackendTest.check("f".repeat(64).equals(messages(restarted,relation).getJSONObject(2).getString("reply_to")),"referência desconhecida perdida");
        // A reply may also reference the shared ID of an attachment.
        File attachment=new File(args[0],"reply-synthetic.bin");
        java.nio.file.Files.write(attachment.toPath(),new byte[] {1,2,3,4});
        b.call("send_attachment",req(relation).put("name","amostra.bin").put("mime","application/octet-stream").put("uri",attachment.getAbsolutePath()));
        BackendTest.waitFor(() -> messages(restarted,relation).length()==4,"anexo não recebido");
        String attachmentId=messages(restarted,relation).getJSONObject(3).getString("id");
        restarted.call("send_message",req(relation).put("text","resposta ao arquivo").put("reply_to",attachmentId));
        BackendTest.waitFor(() -> messages(b,relation).length()==4,"resposta ao anexo não recebida");
        BackendTest.check(attachmentId.equals(messages(b,relation).getJSONObject(3).getString("reply_to")),"referência ao anexo incorreta");
        System.out.println("OK: resposta autenticada, referência local e ausente, entrada malformada, reinício e deduplicação (Tor/Android simulados, GnuPG real)");
    }
}
