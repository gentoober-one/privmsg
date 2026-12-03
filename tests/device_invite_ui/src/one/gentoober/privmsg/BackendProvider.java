package one.gentoober.privmsg;
import android.content.Context;
import org.json.JSONObject;
import org.json.JSONArray;
final class BackendProvider {
    static volatile int acceptCalls;
    static volatile String lastAction;
    static PrivmsgBackend create(Context context) {
        return (action, args) -> {
            if (action.equals("status")) return new JSONObject().put("ok",true).put("profile",true).put("contacts",new JSONArray());
            if (action.equals("accept_invite") || action.equals("accept_invite_v2")) {
                lastAction=action;
                if (++acceptCalls == 1) throw new Exception("synthetic failure");
                return new JSONObject().put("ok",true);
            }
            throw new Exception("unexpected action");
        };
    }
}
