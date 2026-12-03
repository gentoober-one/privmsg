package one.gentoober.privmsg;
import android.content.Context;
import org.json.JSONObject;
public class AndroidBackend implements PrivmsgBackend {
    static volatile boolean unavailable = true;
    static int attempts, created;
    static Thread constructorThread;
    public AndroidBackend(Context ignored) throws Exception {
        attempts++; constructorThread = Thread.currentThread();
        if (unavailable) throw new Exception("unavailable or corrupted");
        created++;
    }
    @Override public JSONObject call(String action, JSONObject args) throws Exception {
        if ("failure".equals(action)) throw new IllegalArgumentException("backend failure");
        return args;
    }
}
