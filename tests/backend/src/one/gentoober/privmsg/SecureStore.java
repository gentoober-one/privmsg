package one.gentoober.privmsg;
import android.content.Context;
import org.json.JSONObject;
import java.util.concurrent.ConcurrentHashMap;
/** Test only: simulates persistent atomic snapshots, no encryption. */
public final class SecureStore {
    private static final ConcurrentHashMap<String,String> files = new ConcurrentHashMap<>();
    static final ConcurrentHashMap<String,java.util.concurrent.atomic.AtomicInteger> saves = new ConcurrentHashMap<>();
    private final String path;
    void sync() throws Exception { DirectorySync.sync(new java.io.File(path)); }
    private static final ConcurrentHashMap<String,javax.crypto.SecretKey> keys = new ConcurrentHashMap<>();
    AttachmentStore attachmentStore(Context c) throws Exception {
        javax.crypto.SecretKey key=keys.get(path);
        if(key==null) {
            // Like the Android Keystore, the key must survive a process restart
            // (fresh JVM per phase). Test-only plaintext key file in the profile.
            java.io.File saved=new java.io.File(c.getFilesDir(),"test-attachment.key");
            if(saved.exists()) key=new javax.crypto.spec.SecretKeySpec(java.nio.file.Files.readAllBytes(saved.toPath()),"AES");
            else { javax.crypto.KeyGenerator g=javax.crypto.KeyGenerator.getInstance("AES"); g.init(256); key=g.generateKey();
                saved.getParentFile().mkdirs(); java.nio.file.Files.write(saved.toPath(),key.getEncoded()); }
            javax.crypto.SecretKey existing=keys.putIfAbsent(path,key); if(existing!=null) key=existing;
        }
        return new AttachmentStore(new java.io.File(c.getFilesDir(),"attachments"),key);
    }
    static volatile String failPath;
    static volatile String lockedPath;
    static volatile boolean persistBeforeLockedFailure;
    static final java.util.concurrent.atomic.AtomicInteger lockedSaveAttempts=new java.util.concurrent.atomic.AtomicInteger();
    static volatile String failMigrationPath, failMigrationRelation;
    static volatile boolean persistBeforeMigrationFailure;
    static final java.util.concurrent.CountDownLatch failure = new java.util.concurrent.CountDownLatch(1);
    public SecureStore(Context c) { path = c.getFilesDir().toString(); }
    public JSONObject load() throws Exception {
        if (path.equals(lockedPath)) throw new java.io.IOException("synthetic locked store");
        if (System.getenv("PRIVMSG_TEST_MAILBOX_HELPER") != null) {
            java.nio.file.Path snapshot=new java.io.File(path,"synthetic-state.json").toPath();
            if(java.nio.file.Files.exists(snapshot)) return new JSONObject(java.nio.file.Files.readString(snapshot));
        }
        return new JSONObject(files.getOrDefault(path, "{}"));
    }
    public void save(JSONObject state) throws Exception {
        if(path.equals(failMigrationPath)) {
            JSONObject contacts=state.optJSONObject("contacts");
            JSONObject relation=contacts==null ? null : contacts.optJSONObject(failMigrationRelation);
            if(relation!=null && relation.has("gpg_migration_pending") && !relation.optBoolean("gpg_migration_pending",true)) {
                failMigrationPath=null;failMigrationRelation=null;
                if(persistBeforeMigrationFailure) files.put(path,state.toString());
                throw new java.io.IOException("synthetic migration commit failure");
            }
        }
        if (path.equals(lockedPath)) {
            lockedSaveAttempts.incrementAndGet();
            if (persistBeforeLockedFailure) files.put(path,state.toString());
            throw new java.io.IOException("synthetic locked store");
        }
        if (path.equals(failPath)) {
            failPath=null; TorBackend.networkSuspended=true; failure.countDown();
            throw new java.io.IOException("synthetic persistence failure");
        }
        if (System.getenv("PRIVMSG_TEST_MAILBOX_HELPER") != null) {
            java.nio.file.Path dir=new java.io.File(path).toPath();
            java.nio.file.Path tmp=java.nio.file.Files.createTempFile(dir,"synthetic-", ".tmp");
            java.nio.file.Files.writeString(tmp,state.toString());
            java.nio.file.Files.move(tmp,dir.resolve("synthetic-state.json"),java.nio.file.StandardCopyOption.ATOMIC_MOVE);
        }
        files.put(path, state.toString());
        sync();
        saves.computeIfAbsent(path, ignored -> new java.util.concurrent.atomic.AtomicInteger()).incrementAndGet();
    }
}
