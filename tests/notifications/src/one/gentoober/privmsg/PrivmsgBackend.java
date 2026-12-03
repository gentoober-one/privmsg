package one.gentoober.privmsg;
import org.json.JSONObject;
interface PrivmsgBackend {
    final class InviteException extends Exception {
        final String code;
        InviteException(String code) { this.code = code; }
    }
    JSONObject call(String action, JSONObject args) throws Exception;
}
