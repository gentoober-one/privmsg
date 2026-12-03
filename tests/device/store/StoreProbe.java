package one.gentoober.privmsg;

import android.app.Activity;
import android.os.Bundle;
import android.util.Log;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** Testes exclusivamente sintéticos, sem conteúdo nos logs. */
public final class StoreProbe extends Activity {
    private static final String TAG="PrivmsgStoreProbe";
    private static final String ALIAS="APELIDO-SINTETICO-PRIVMSG-483A";
    private static final String TEXT="MENSAGEM-SINTETICA-PRIVMSG-2DD9";
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        final String run=getIntent().getStringExtra("run_id");
        final String phase=getIntent().getStringExtra("phase");
        if (run==null || !run.matches("[a-f0-9]{16}") || !("write".equals(phase)||"read".equals(phase))) { finish(); return; }
        new Thread(() -> {
            String step="init";
            try {
                File file=new File(getFilesDir(),"state.bin");
                SecureStore store=new SecureStore(getApplicationContext());
                if ("write".equals(phase)) {
                    step="save";
                    store.save(new JSONObject().put("alias",ALIAS).put("message",TEXT).put("run",run));
                    step="ciphertext";
                    byte[] raw=read(file);
                    assertAbsent(raw,ALIAS); assertAbsent(raw,TEXT);
                    step="readback";
                    JSONObject restored=new SecureStore(getApplicationContext()).load();
                    if(!ALIAS.equals(restored.optString("alias")) || !TEXT.equals(restored.optString("message")) || !run.equals(restored.optString("run"))) throw new Exception();
                } else {
                    step="restart";
                    JSONObject restored=store.load();
                    if(!ALIAS.equals(restored.optString("alias")) || !TEXT.equals(restored.optString("message")) || !run.equals(restored.optString("run"))) throw new Exception();
                    step="legacy-backup";
                    File backup=new File(file.getPath()+".bak");
                    if(!file.renameTo(backup)) throw new Exception();
                    JSONObject recovered=new SecureStore(getApplicationContext()).load();
                    if(!TEXT.equals(recovered.optString("message")) || !file.exists()) throw new Exception();
                    step="tamper";
                    byte[] original=read(file), modified=original.clone();
                    assertAbsent(original,ALIAS); assertAbsent(original,TEXT);
                    modified[modified.length-1]^=1;
                    write(file,modified);
                    boolean rejected=false;
                    try { store.load(); } catch (Exception expected) { rejected=true; }
                    if(!rejected) throw new Exception();
                    step="restore";
                    write(file,original);
                    if(!TEXT.equals(store.load().optString("message"))) throw new Exception();
                    step="delete";
                    store.save(new JSONObject());
                    byte[] erased=read(file);
                    if(Arrays.equals(original,erased) || store.load().has("message")) throw new Exception();
                    assertAbsent(erased,ALIAS); assertAbsent(erased,TEXT);
                    step="incomplete-write";
                    File incomplete=new File(file.getPath()+".new");
                    if(!file.renameTo(incomplete)) throw new Exception();
                    boolean incompleteRejected=false;
                    try { store.load(); } catch (IllegalStateException expected) { incompleteRejected=true; }
                    if(!incompleteRejected || !incomplete.renameTo(file)) throw new Exception();
                    step="key-loss";
                    java.security.KeyStore keys=java.security.KeyStore.getInstance("AndroidKeyStore");
                    keys.load(null); keys.deleteEntry("privmsg-state-v2");
                    boolean keyLossRejected=false;
                    try { new SecureStore(getApplicationContext()); } catch (IllegalStateException expected) { keyLossRejected=true; }
                    if(!keyLossRejected) throw new Exception();
                    step="cleanup";
                    if(!file.delete()) throw new Exception();
                }
                Log.i(TAG,"RUN="+run+" "+phase.toUpperCase(java.util.Locale.ROOT)+" PASS");
            } catch (Throwable e) { Log.e(TAG,"RUN="+run+" "+phase.toUpperCase(java.util.Locale.ROOT)+" FAIL phase="+step+" type="+e.getClass().getSimpleName()); }
            finish();
        },"store-probe").start();
    }
    private static byte[] read(File file) throws Exception {
        try(FileInputStream in=new FileInputStream(file); ByteArrayOutputStream out=new ByteArrayOutputStream()) {
            byte[] b=new byte[8192]; int n; while((n=in.read(b))!=-1) out.write(b,0,n); return out.toByteArray();
        }
    }
    private static void write(File file,byte[] bytes) throws Exception {
        try(FileOutputStream out=new FileOutputStream(file,false)) { out.write(bytes); out.getFD().sync(); }
    }
    private static void assertAbsent(byte[] raw,String value) throws Exception {
        byte[] marker=value.getBytes(StandardCharsets.UTF_8);
        outer: for(int i=0;i+marker.length<=raw.length;i++) {
            for(int j=0;j<marker.length;j++) if(raw[i+j]!=marker[j]) continue outer;
            throw new Exception();
        }
    }
}
