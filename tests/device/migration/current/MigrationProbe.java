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
                step="keystore"; SecureStore store=new SecureStore(getApplicationContext()); JSONObject state=store.load();
                JSONObject c=state.getJSONObject("contacts").getJSONObject(ID); check(state.optBoolean("profile") && "Contato sintético".equals(c.getString("alias")));
                check(repeat('A',40).equals(c.getString("local_fpr")) && repeat('B',40).equals(c.getString("peer_fpr")));
                step="backend"; AndroidBackend backend=new AndroidBackend(getApplicationContext());
                JSONObject status=backend.call("status",new JSONObject()); check(status.optBoolean("profile") && status.getJSONArray("contacts").length()==1);
                JSONObject conversation=backend.call("get_conversation",new JSONObject().put("relation",ID));
                check("blocked".equals(conversation.getString("state")) && "Contato sintético".equals(conversation.getString("alias")));
                JSONArray messages=conversation.getJSONArray("messages"); check(messages.length()==2);
                check(repeat('b',64).equals(messages.getJSONObject(0).getString("id")) && "mensagem sintética recebida".equals(messages.getJSONObject(0).getString("text")));
                JSONObject queued=messages.getJSONObject(1); check(repeat('c',64).equals(queued.getString("id")) && "queued".equals(queued.getString("delivery")) && "Y2lwaGVy".equals(queued.getString("cipher")));
                step="read-only"; check(Arrays.equals(hash,MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file.toPath()))));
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
