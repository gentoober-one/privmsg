package one.gentoober.privmsg;

import org.json.JSONObject;

/** Synchronous interface; the UI invokes it exclusively on a worker thread. */
public interface PrivmsgBackend {
    JSONObject call(String action, JSONObject args) throws Exception;
}
