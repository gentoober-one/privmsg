package one.gentoober.privmsg;
import android.content.Context;
import org.json.JSONObject;
import java.io.File;
import java.util.concurrent.*;

/** GnuPG e Tor Linux reais; Android keystore e JNI são simulados. */
public class BackendTorTest {
    interface Condition { boolean okay() throws Exception; }
    static void waitFor(Condition condition,String why) throws Exception { long end=System.currentTimeMillis()+120000; while(System.currentTimeMillis()<end){if(condition.okay())return;Thread.sleep(500);}throw new AssertionError(why); }
    static JSONObject req(String id)throws Exception{return new JSONObject().put("relation",id);}
    static JSONObject chat(AndroidBackend b,String id)throws Exception{return b.call("get_conversation",req(id));}
    public static void main(String[] args)throws Exception {
        try {
            Context ca=new Context(new File(args[0],"a")), cb=new Context(new File(args[0],"b"));
            AndroidBackend a=new AndroidBackend(ca), b=new AndroidBackend(cb);
            a.call("create_profile",new JSONObject());b.call("create_profile",new JSONObject());
            String invite=a.call("create_invite",new JSONObject().put("alias","B")).getString("invite");
            String id=b.call("accept_invite",new JSONObject().put("alias","A").put("invite",invite)).getString("relation");
            waitFor(() -> !chat(a,id).optString("peer_fingerprint").isEmpty(),"join timeout");
            a.call("confirm_fingerprints",req(id));b.call("confirm_fingerprints",req(id));
            waitFor(() -> chat(a,id).optBoolean("peer_verified")&&chat(b,id).optBoolean("peer_verified"),"verification timeout");
            // Let any already-scheduled confirmation request finish before targeting the receipt.
            Thread.sleep(6000);
            TorBackend.dropCondition = () -> { try { return chat(b,id).getJSONArray("messages").length() > 0; } catch(Exception e) { return false; } };
            TorBackend.dropNext.set(true);
            a.call("send_message",req(id).put("text","mensagem sintética real via Tor"));
            if(!TorBackend.lost.await(90,TimeUnit.SECONDS))throw new AssertionError("recibo não descartado");
            if(chat(b,id).getJSONArray("messages").length()!=1)throw new AssertionError("mensagem não persistida");
            TorBackend.closeContext(cb);
            AndroidBackend restarted = new AndroidBackend(cb);
            waitFor(() -> {chat(restarted,id); return "delivered".equals(chat(a,id).getJSONArray("messages").getJSONObject(0).optString("delivery"));},"delivery timeout");
            if(chat(restarted,id).getJSONArray("messages").length()!=1)throw new AssertionError("duplicata");
            restarted.call("send_message",req(id).put("text","resposta sintética"));
            waitFor(() -> "delivered".equals(chat(restarted,id).getJSONArray("messages").getJSONObject(1).optString("delivery")),"reverse timeout");
            if(chat(a,id).getJSONArray("messages").length()!=2)throw new AssertionError("resposta ausente");
            System.out.println("OK: convite, confirmação bilateral, mensagens e recibos em dois sentidos, recibo perdido, reinício e deduplicação; GnuPG e Tor Linux reais, Android simulado");
        } finally {TorBackend.closeAll();}
    }
}
