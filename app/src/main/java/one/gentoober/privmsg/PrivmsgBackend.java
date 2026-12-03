package one.gentoober.privmsg;

import org.json.JSONObject;

/** Synchronous interface; the UI invokes it exclusively on a worker thread. */
public interface PrivmsgBackend {
    final class InviteException extends Exception {
        public final String code;
        public InviteException(String code) { super(code); this.code = code; }
    }
    JSONObject call(String action, JSONObject args) throws Exception;
}
