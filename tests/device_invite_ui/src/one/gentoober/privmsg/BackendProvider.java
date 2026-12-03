package one.gentoober.privmsg;
import android.content.Context;
import org.json.JSONObject;
import org.json.JSONArray;
final class BackendProvider {
    static volatile int acceptCalls;
    static volatile String lastAction;
    static volatile boolean oversized;
    static String syntheticInvite(String prefix) {
        String alphabet="ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";
        StringBuilder value=new StringBuilder(prefix); int state=17;
        for(int i=0;i<1400;i++) { state=state*1103515245+12345; value.append(alphabet.charAt((state>>>16)&63)); }
        return value.toString();
    }
    static PrivmsgBackend create(Context context) {
        return (action, args) -> {
            if (action.equals("status")) return new JSONObject().put("ok",true).put("profile",true).put("contacts",new JSONArray());
            if (action.equals("create_invite") || action.equals("create_invite_v2"))
                return new JSONObject().put("ok",true).put("invite",syntheticInvite(action.endsWith("_v2") ? "privmsg2:" : "privmsg1:") + (oversized ? syntheticInvite("") + syntheticInvite("") : ""));
            if (action.equals("accept_invite") || action.equals("accept_invite_v2")) {
                lastAction=action;
                if (++acceptCalls == 1) throw new Exception("synthetic failure");
                return new JSONObject().put("ok",true);
            }
            throw new Exception("unexpected action");
        };
    }
}
