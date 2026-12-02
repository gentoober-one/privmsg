package one.gentoober.privmsg;

import android.app.Activity;
import android.os.Bundle;
import android.util.Log;
import android.widget.TextView;
import java.util.Arrays;
import java.util.Collections;
import org.json.JSONObject;

/** APK de teste isolado. Todos os dados usados aqui são sintéticos. */
public final class GpgProbe extends Activity {
    private static final String TAG = "PrivmsgGpgProbe";
    private String runId, phase = "inicio";
    private TextView view;
    private void report(final String status) {
        final String line = "RUN=" + runId + " " + status;
        Log.i(TAG, line);
        runOnUiThread(new Runnable() { public void run() { view.setText(line); }});
    }
    private static void check(boolean ok) throws Exception { if (!ok) throw new Exception("assert"); }
    private static final class ProbeFailure extends Exception {
        final int code; final String tags;
        ProbeFailure(GpgEngine.Result result) {
            code = result.exitCode;
            StringBuilder names = new StringBuilder();
            for (String line : result.status.split("\\n")) {
                String[] parts = line.split(" +");
                if (parts.length > 1 && parts[1].matches("[A-Z_]{1,40}")) {
                    if (names.length() > 0) names.append(',');
                    names.append(parts[1]);
                }
            }
            tags = names.toString();
        }
    }
    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        String requested = getIntent().getStringExtra("run_id");
        runId = requested != null && requested.matches("[a-f0-9]{16}") ? requested : "0000000000000000";
        view = new TextView(this); view.setText("Teste GnuPG em execução"); setContentView(view);
        Thread worker = new Thread(new Runnable() { public void run() {
            String a = runId + new String(new char[48]).replace('\0', 'a');
            String b = runId + new String(new char[48]).replace('\0', 'b');
            String relation = new String(new char[64]).replace('\0', 'c');
            try {
                phase = "engines";
                GpgEngine ga = new GpgEngine(GpgProbe.this,a), gb = new GpgEngine(GpgProbe.this,b);
                check(ga.available() && gb.available());
                phase = "version";
                GpgEngine.Result version = ga.run(Arrays.asList("--version"),new byte[0],65536);
                check(version.exitCode == 0 && new String(version.stdout,"UTF-8").contains("GnuPG"));
                phase = "keygen_a";
                OpenPgp pa = new OpenPgp(ga), pb = new OpenPgp(gb);
                GpgEngine.Result key = ga.run(Arrays.asList("--pinentry-mode", "loopback", "--passphrase", "",
                    "--quick-generate-key", "Perfil Sintetico", "ed25519", "sign", "1y"),new byte[0],65536);
                if (key.exitCode != 0) throw new ProbeFailure(key);
                String af = null;
                for (String line : key.status.split("\\n"))
                    if (line.startsWith("[GNUPG:] KEY_CREATED ")) af = line.split(" +")[3];
                check(af != null && af.matches("[A-F0-9]{40}"));
                phase = "subkey_a";
                GpgEngine.Result subkey = ga.run(Arrays.asList("--pinentry-mode", "loopback", "--passphrase", "",
                    "--quick-add-key", af, "cv25519", "encrypt", "1y"),new byte[0],65536);
                if (subkey.exitCode != 0) throw new ProbeFailure(subkey);
                phase = "keygen_b";
                String bf = pb.generate();
                phase = "import";
                check(af.equals(pb.importPublic(pa.exportPublic(af))));
                check(bf.equals(pa.importPublic(pb.exportPublic(bf))));
                phase = "signed_encryption";
                JSONObject envelope = new JSONObject().put("v",1).put("conversation",relation)
                    .put("id",relation).put("sender",af).put("recipient",bf).put("type","text").put("text","synthetic");
                byte[] sealed = pa.seal(envelope,af,bf);
                check("synthetic".equals(pb.open(sealed,af,bf,relation,Collections.singleton("text")).getString("text")));
                phase = "bad_context";
                boolean rejected = false;
                try { pb.open(sealed,af,bf,a,Collections.singleton("text")); }
                catch (java.io.IOException expected) { rejected = true; }
                check(rejected);
                phase = "cleanup";
                GpgEngine.deleteRelation(GpgProbe.this,a);
                check(new java.io.File(getDir("gpg",MODE_PRIVATE),b.substring(0,32)).isDirectory());
                GpgEngine.deleteRelation(GpgProbe.this,b);
                report("PASS");
            } catch (Throwable e) {
                // Exception messages and GPG output can contain data: never log them.
                String extra = e instanceof ProbeFailure ? " code=" + ((ProbeFailure)e).code + " tags=" + ((ProbeFailure)e).tags : "";
                report("FAIL phase=" + phase + " class=" + e.getClass().getSimpleName() + extra);
            }
        }}, "probe"); worker.start();
    }
}
