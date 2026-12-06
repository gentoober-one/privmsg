package one.gentoober.privmsg;

import android.content.Context;
import java.io.File;
import org.json.JSONArray;
import org.json.JSONObject;

/** Interoperability with actual v0.5 AndroidBackend source loaded from commit 504e986. */
public final class BackendReplyLegacyTest {
    private static JSONObject req(String relation) throws Exception { return new JSONObject().put("relation",relation); }
    private static JSONObject chat(PrivmsgBackend backend,String relation) throws Exception { return backend.call("get_conversation",req(relation)); }
    private static JSONArray messages(PrivmsgBackend backend,String relation) throws Exception { return chat(backend,relation).getJSONArray("messages"); }
    public static void main(String[] args) throws Exception {
        Context oldContext=new Context(new File(args[0],"legacy-reply")), newContext=new Context(new File(args[0],"current-reply"));
        PrivmsgBackend old=new LegacyBackend(oldContext), current=new AndroidBackend(newContext);
        old.call("create_profile",new JSONObject()); current.call("create_profile",new JSONObject());
        String invite=old.call("create_invite",new JSONObject().put("alias","Novo")).getString("invite");
        String relation=current.call("accept_invite",new JSONObject().put("alias","Antigo").put("invite",invite)).getString("relation");
        BackendTest.waitFor(() -> !chat(old,relation).optString("peer_fingerprint").isEmpty(),"convite não entregue");
        BackendTest.awaitComparison(current,relation);
        old.call("confirm_fingerprints",req(relation)); current.call("confirm_fingerprints",req(relation));
        BackendTest.waitFor(() -> chat(old,relation).optBoolean("peer_verified") && chat(current,relation).optBoolean("peer_verified"),"confirmação não concluída");
        old.call("send_message",req(relation).put("text","mensagem da versão anterior"));
        BackendTest.waitFor(() -> messages(current,relation).length()==1,"mensagem anterior ausente");
        String original=messages(current,relation).getJSONObject(0).getString("id");
        current.call("send_message",req(relation).put("text","resposta para versão anterior").put("reply_to",original));
        BackendTest.waitFor(() -> messages(old,relation).length()==2 && "delivered".equals(messages(current,relation).getJSONObject(1).optString("delivery")),"resposta para v0.5 não entregue");
        JSONObject legacyReceived=messages(old,relation).getJSONObject(1);
        BackendTest.check("resposta para versão anterior".equals(legacyReceived.getString("text")),"texto não foi preservado");
        BackendTest.check(!legacyReceived.has("reply_to"),"esperava-se que v0.5 ignorasse a referência");
        BackendTest.check(original.equals(messages(current,relation).getJSONObject(1).getString("reply_to")),"referência não foi guardada na versão nova");
        System.out.println("OK: interoperabilidade com backend v0.5 real: texto entregue e referência ignorada no destinatário antigo");
    }
}
