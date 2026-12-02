package one.gentoober.privmsg;
import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;
/** No real Tor, keys, contacts or conversation data are used in this probe. */
final class BackendProvider {
    static final String RECEIVED_ID = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb";
    static final String SENT_ID = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    static volatile String lastReply;
    static final JSONArray history = new JSONArray();
    static {
        try {
            for (int i = 0; i < 25; i++) history.put(new JSONObject().put("id", String.format(java.util.Locale.ROOT,"%064x", i + 10)).put("direction", "in").put("text", "Histórico sintético " + i));
            history.put(new JSONObject().put("id", "eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee").put("direction", "in").put("text", "Resposta sem original").put("reply_to", "ffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff"));
            history.put(new JSONObject().put("direction", "in").put("type", "attachment").put("id", "cccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccc").put("name", "arquivo.dat").put("mime", "application/octet-stream").put("size", 30));
            history.put(new JSONObject().put("id", SENT_ID).put("direction", "out").put("text", "Enviada sintética").put("delivery", "delivered"));
            history.put(new JSONObject().put("id", RECEIVED_ID).put("direction", "in").put("text", "Recebida sintética"));
        } catch (Exception e) { throw new IllegalStateException(e); }
    }
    static PrivmsgBackend create(Context context) {
        return (action, args) -> {
            synchronized (history) {
                JSONObject result = new JSONObject().put("ok", true);
                if ("status".equals(action)) return result.put("profile", true).put("contacts", new JSONArray().put(new JSONObject().put("id", "test").put("alias", "Pessoa sintética").put("state", "verified")));
                if ("get_conversation".equals(action)) return result.put("alias", "Pessoa sintética").put("state", "verified").put("local_verified", true).put("peer_verified", true).put("messages", new JSONArray(history.toString()));
                if ("send_message".equals(action)) {
                    lastReply = args.optString("reply_to", "");
                    JSONObject message = new JSONObject().put("id", "dddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddd").put("direction", "out").put("text", args.getString("text")).put("delivery", "queued");
                    if (!lastReply.isEmpty()) message.put("reply_to", lastReply);
                    history.put(message);
                }
                return result;
            }
        };
    }
}
