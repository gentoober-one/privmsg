package one.gentoober.privmsg;
import android.content.Context;
import org.json.JSONObject;
import java.util.concurrent.ConcurrentHashMap;
/** Test only: simulates persistent atomic snapshots, no encryption. */
public final class SecureStore {
    private static final ConcurrentHashMap<String,String> files = new ConcurrentHashMap<>();
    private final String path;
    void sync() throws Exception { DirectorySync.sync(new java.io.File(path)); }
    private static final ConcurrentHashMap<String,javax.crypto.SecretKey> keys = new ConcurrentHashMap<>();
    AttachmentStore attachmentStore(Context c) throws Exception {
        javax.crypto.SecretKey key=keys.get(path);
        if(key==null) { javax.crypto.KeyGenerator g=javax.crypto.KeyGenerator.getInstance("AES"); g.init(256); key=g.generateKey(); javax.crypto.SecretKey existing=keys.putIfAbsent(path,key); if(existing!=null) key=existing; }
        return new AttachmentStore(new java.io.File(c.getFilesDir(),"attachments"),key);
    }
    static volatile String failPath;
    static final java.util.concurrent.CountDownLatch failure = new java.util.concurrent.CountDownLatch(1);
    public SecureStore(Context c) { path = c.getFilesDir().toString(); }
    public JSONObject load() throws Exception { return new JSONObject(files.getOrDefault(path, "{}")); }
    public void save(JSONObject state) throws Exception {
        if (path.equals(failPath)) {
            failPath=null; TorBackend.networkSuspended=true; failure.countDown();
            throw new java.io.IOException("synthetic persistence failure");
        }
        files.put(path, state.toString());
        sync();
    }
}
