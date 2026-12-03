package one.gentoober.privmsg;
import android.app.Activity;
import android.os.Bundle;
import android.util.Log;
import java.io.File;
import java.nio.file.Files;
import java.security.MessageDigest;
import org.json.JSONArray;
import org.json.JSONObject;

/** Synthetic state written by the unmodified v0.4 SecureStore. */
public final class MigrationProbe extends Activity {
    private static final String TAG="PrivmsgMigrationProbe";
    private static final String ID="aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    private static String repeat(char ch,int n) { char[] a=new char[n]; java.util.Arrays.fill(a,ch); return new String(a); }
    @Override public void onCreate(Bundle unused) {
        super.onCreate(unused);
        final String run=getIntent().getStringExtra("run_id");
        if(run==null || !run.matches("[a-f0-9]{16}")) {finish();return;}
        new Thread(() -> {
            String step="initial";
            try {
                File file=new File(getFilesDir(),"state.bin");
                if(file.exists() || new File(file+".new").exists() || new File(file+".bak").exists()) throw new IllegalStateException("estado anterior");
                JSONArray messages=new JSONArray()
                    .put(new JSONObject().put("id",repeat('b',64)).put("direction","in").put("text","mensagem sintética recebida"))
                    .put(new JSONObject().put("id",repeat('c',64)).put("direction","out").put("text","mensagem sintética pendente").put("delivery","queued").put("cipher","Y2lwaGVy").put("expires",2000000000L));
                JSONObject c=new JSONObject().put("alias","Contato sintético").put("local_verified",true).put("peer_verified",true)
                    .put("local_fpr",repeat('A',40)).put("peer_fpr",repeat('B',40)).put("peer_onion",repeat('a',55)+"d.onion")
                    .put("blocked",true).put("key_changed",false).put("messages",messages).put("seen",new JSONObject().put(repeat('b',64),2000000000L));
                JSONObject state=new JSONObject().put("profile",true).put("contacts",new JSONObject().put(ID,c));
                step="write"; SecureStore store=new SecureStore(getApplicationContext()); store.save(state);
                if(!"Contato sintético".equals(store.load().getJSONObject("contacts").getJSONObject(ID).getString("alias"))) throw new Exception();
                java.security.KeyStore keys=java.security.KeyStore.getInstance("AndroidKeyStore"); keys.load(null);
                javax.crypto.SecretKey key=(javax.crypto.SecretKey)keys.getKey("privmsg-state-v1",null);
                AttachmentStore chunks=new AttachmentStore(new File(getFilesDir(),"attachments"),key);
                chunks.put(ID,repeat('d',64),0,"fragmento legado zero".getBytes(java.nio.charset.StandardCharsets.UTF_8));
                chunks.put(ID,repeat('e',64),1,"fragmento legado um".getBytes(java.nio.charset.StandardCharsets.UTF_8));
                chunks.sync();
                byte[] hash=MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file.toPath()));
                StringBuilder hex=new StringBuilder(); for(byte b:hash) hex.append(String.format(java.util.Locale.ROOT,"%02x",b&255));
                if(!getSharedPreferences("probe",0).edit().putString("hash",hex.toString()).putString("run",run).commit()) throw new Exception();
                Log.i(TAG,"RUN="+run+" LEGACY PASS");
            } catch(Throwable e) {Log.e(TAG,"RUN="+run+" LEGACY FAIL step="+step+" type="+e.getClass().getSimpleName());}
            finish();
        },"migration-probe").start();
    }
}
