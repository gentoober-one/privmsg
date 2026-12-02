package one.gentoober.privmsg;
import org.json.JSONObject;
interface PrivmsgBackend { JSONObject call(String action, JSONObject args) throws Exception; }
