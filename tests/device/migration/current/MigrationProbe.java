package one.gentoober.privmsg;
import android.app.Activity;
import android.os.Bundle;
import android.util.Log;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.Arrays;
import org.json.JSONArray;
import org.json.JSONObject;

/** Opens the legacy snapshot after an in-place package update; uses no real contacts. */
public final class MigrationProbe extends Activity {
    private static final String TAG="PrivmsgMigrationProbe";
    private static final String ID="aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    private static void check(boolean v) { if(!v) throw new IllegalStateException(); }
    private static String repeat(char ch,int n) { char[] a=new char[n]; java.util.Arrays.fill(a,ch); return new String(a); }
    @Override public void onCreate(Bundle unused) {
        super.onCreate(unused);
        final String run=getIntent().getStringExtra("run_id");
        if(run==null || !run.matches("[a-f0-9]{16}")) {finish();return;}
        new Thread(() -> {
            String step="prefs";
            try {
                android.content.SharedPreferences prefs=getSharedPreferences("probe",0);
                check(run.equals(prefs.getString("run","")));
                File file=new File(getFilesDir(),"state.bin");
                byte[] hash=MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file.toPath()));
                StringBuilder hex=new StringBuilder(); for(byte b:hash) hex.append(String.format(java.util.Locale.ROOT,"%02x",b&255));
                check(hex.toString().equals(prefs.getString("hash","")));
                step="interrupted-migration";
                File chunksDir=new File(getFilesDir(),"attachments");
                File badChunk=new File(chunksDir,ID+"-"+repeat('e',64)+"-1");
                byte[] original=Files.readAllBytes(badChunk.toPath()), broken=original.clone(); broken[broken.length-1]^=1;
                Files.write(badChunk.toPath(),broken);
                boolean rejected=false; try { new SecureStore(getApplicationContext()); } catch(Exception expected) { rejected=true; }
                check(rejected);
                java.security.KeyStore keys=java.security.KeyStore.getInstance("AndroidKeyStore"); keys.load(null);
                check(keys.containsAlias("privmsg-state-v1") && keys.containsAlias("privmsg-state-v2"));
                // Ensure the retry sees a mixture of v1/v2 chunks, regardless of directory order.
                AttachmentStore mixed=new AttachmentStore(chunksDir,(javax.crypto.SecretKey)keys.getKey("privmsg-state-v2",null),(javax.crypto.SecretKey)keys.getKey("privmsg-state-v1",null));
                mixed.put(ID,repeat('d',64),0,"fragmento legado zero".getBytes(StandardCharsets.UTF_8));
                Files.write(badChunk.toPath(),original);
                step="keystore"; SecureStore store=new SecureStore(getApplicationContext()); JSONObject state=store.load();
                keys.load(null); check(!keys.containsAlias("privmsg-state-v1") && keys.containsAlias("privmsg-state-v2"));
                check(Files.readAllBytes(file.toPath())[3]==2);
                AttachmentStore migrated=store.attachmentStore(getApplicationContext());
                check(Arrays.equals("fragmento legado zero".getBytes(StandardCharsets.UTF_8),migrated.get(ID,repeat('d',64),0)));
                check(Arrays.equals("fragmento legado um".getBytes(StandardCharsets.UTF_8),migrated.get(ID,repeat('e',64),1)));
                check(Files.readAllBytes(badChunk.toPath())[3]==2);
                SecureStore reopened=new SecureStore(getApplicationContext());
                check(Arrays.equals("fragmento legado um".getBytes(StandardCharsets.UTF_8),reopened.attachmentStore(getApplicationContext()).get(ID,repeat('e',64),1)));
                JSONObject c=state.getJSONObject("contacts").getJSONObject(ID); check(state.optBoolean("profile") && "Contato sintético".equals(c.getString("alias")));
                check(repeat('A',40).equals(c.getString("local_fpr")) && repeat('B',40).equals(c.getString("peer_fpr")));
                step="backend"; AndroidBackend backend=new AndroidBackend(getApplicationContext());
                JSONObject status=backend.call("status",new JSONObject()); check(status.optBoolean("profile") && status.getJSONArray("contacts").length()==1);
                JSONObject conversation=backend.call("get_conversation",new JSONObject().put("relation",ID));
                check("blocked".equals(conversation.getString("state")) && "Contato sintético".equals(conversation.getString("alias")));
                JSONArray messages=conversation.getJSONArray("messages"); check(messages.length()==2);
                check(repeat('b',64).equals(messages.getJSONObject(0).getString("id")) && "mensagem sintética recebida".equals(messages.getJSONObject(0).getString("text")));
                JSONObject queued=messages.getJSONObject(1); check(repeat('c',64).equals(queued.getString("id")) && "queued".equals(queued.getString("delivery")) && "Y2lwaGVy".equals(queued.getString("cipher")));
                step="read-only"; check(Files.readAllBytes(file.toPath())[3]==2);
                step="chunk-sync"; AttachmentStore attachments=store.attachmentStore(getApplicationContext());
                byte[] data="fragmento sintético".getBytes(StandardCharsets.UTF_8); String message=repeat('d',64);
                attachments.put(ID,message,0,data); check(Arrays.equals(data,attachments.get(ID,message,0))); attachments.sync(); attachments.delete(ID,message,1);
                store.sync();
                Log.i(TAG,"RUN="+run+" UPDATED PASS");
            } catch(Throwable e) {Log.e(TAG,"RUN="+run+" UPDATED FAIL step="+step+" type="+e.getClass().getSimpleName());}
            finish();
        },"migration-probe").start();
    }
}
