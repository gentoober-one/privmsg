package one.gentoober.privmsg;
import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;
/** No real Tor, keys, contacts or conversation data are used in this probe. */
final class BackendProvider {
    static PrivmsgBackend create(Context context) {
        return (action, args) -> {
            JSONObject result = new JSONObject().put("ok", true);
            if ("status".equals(action)) return result.put("profile", true).put("contacts", new JSONArray().put(new JSONObject().put("id", "test").put("alias", "Pessoa sintética").put("state", "verified")));
            if ("get_conversation".equals(action)) return result.put("alias", "Pessoa sintética").put("state", "verified").put("local_verified", true).put("peer_verified", true)
                .put("messages", new JSONArray()
                    .put(new JSONObject().put("direction", "out").put("text", "Enviada sintética").put("delivery", "delivered"))
                    .put(new JSONObject().put("direction", "in").put("text", "Recebida sintética"))
                    .put(new JSONObject().put("direction", "in").put("type", "attachment").put("id", "synthetic").put("name", "arquivo.dat").put("mime", "application/octet-stream").put("size", 30)));
            return result;
        };
    }
}
