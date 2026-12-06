package one.gentoober.privmsg;

import android.content.Context;
import java.io.File;
import org.json.JSONObject;
import static one.gentoober.privmsg.BackendNostrTest.*;

/** The peer is the unmodified Nostr v3 coordinator captured before mailbox support. */
public final class MixedMailboxCompatibility {
    private static JSONObject chatOf(PrivmsgBackend peer,String id) throws Exception {
        return peer.call("get_conversation",args(id));
    }
    public static void main(String[] argv) throws Exception {
        AndroidBackend modern=new AndroidBackend(new Context(new File(argv[0],"new")));
        PreMailboxBackend original=new PreMailboxBackend(new Context(new File(argv[0],"old")));
        modern.call("create_profile",new JSONObject()); original.call("create_profile",new JSONObject());
        modern.call("configure_mailbox",new JSONObject().put("relay",System.getenv("PRIVMSG_TEST_MAILBOX_URL")));
        for(boolean modernInvites : new boolean[]{true,false}) {
            PrivmsgBackend creator=modernInvites ? modern : original;
            PrivmsgBackend acceptor=modernInvites ? original : modern;
            String invite=creator.call("create_invite_v3",new JSONObject().put("alias","Teste").put("relay","wss://relay.nostr.net")).getString("invite");
            String id=acceptor.call("accept_invite_v3",new JSONObject().put("invite",invite)).getString("relation");
            BackendTest.awaitComparison(creator,id); BackendTest.awaitComparison(acceptor,id);
            creator.call("confirm_fingerprints",args(id)); acceptor.call("confirm_fingerprints",args(id));
            until(() -> chatOf(creator,id).optBoolean("peer_verified") && chatOf(acceptor,id).optBoolean("peer_verified"),"verificação de versões mistas");
            check("nostr".equals(chatOf(modern,id).getString("transport")),"modo de caixa postal ativado com versão antiga");
            modern.call("send_message",args(id).put("text","texto descartável"));
            until(() -> "delivered".equals(chatOf(modern,id).getJSONArray("messages").getJSONObject(0).optString("delivery")),"envio à versão anterior");
            check(chatOf(original,id).getJSONArray("messages").length()==1,"entrega na versão anterior");
        }
        System.out.println("PASS backend pré-caixa-postal e atual nos dois sentidos do convite, com entrega Nostr ao vivo simulada");
    }
}
