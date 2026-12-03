package one.gentoober.privmsg;
import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;
final class BackendProvider {
    static PrivmsgBackend create(Context context) {
        return (action, args) -> {
            if (action.equals("status")) return new JSONObject().put("ok",true).put("profile",true).put("contacts",new JSONArray());
            if (action.equals("get_conversation")) return new JSONObject().put("ok",true).put("state","pending").put("messages",new JSONArray());
            throw new Exception("unexpected action");
        };
    }
}
