package one.gentoober.privmsg;
import android.app.Activity;
import android.os.Bundle;
import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.system.Os;
import android.system.OsConstants;
import android.util.Log;
import android.widget.TextView;
import java.io.File;
import java.io.IOException;

/** Isolated diagnostic; logs only phases and synthetic state, never GPG output or identifiers. */
public final class GpgRestartProbe extends Activity {
    private static final String TAG="PrivmsgGpgRestart";
    private TextView view;
    private String run;
    private void report(String s) {
        String line="RUN="+run+" "+s;
        Log.i(TAG,line);
        runOnUiThread(() -> view.setText(line));
    }
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        run=getIntent().getStringExtra("run_id");
        if(run == null || !run.matches("[a-f0-9]{16}")) { finish(); return; }
        String phase=getIntent().getStringExtra("phase");
        view=new TextView(this); view.setText("Sonda sintética GPG"); setContentView(view);
        final String relation=run+new String(new char[48]).replace('\0','a');
        new Thread(() -> {
            try {
                if("create".equals(phase)) {
                    GpgEngine engine=new GpgEngine(this,relation);
                    new OpenPgp(engine).generate();
                    report("CREATE PASS");
                } else if("reactivate".equals(phase)) {
                    GpgEngine engine=new GpgEngine(this,relation);
                    GpgEngine.Result listed=engine.run(java.util.Arrays.asList("--with-colons","--fingerprint","--list-secret-keys"),new byte[0],65536);
                    if(listed.exitCode!=0) throw new IOException("list failed");
                    String fpr=null;
                    for(String line:new String(listed.stdout,java.nio.charset.StandardCharsets.UTF_8).split("\\n")) {
                        String[] fields=line.split(":",-1);
                        if(fields.length>9 && "fpr".equals(fields[0]) && fields[9].matches("[A-F0-9]{40,64}")) {fpr=fields[9];break;}
                    }
                    if(fpr==null) throw new IOException("key missing");
                    GpgEngine.Result signed=engine.run(java.util.Arrays.asList("--pinentry-mode","loopback","--passphrase","","--local-user",fpr,"--sign"),
                            "synthetic".getBytes(java.nio.charset.StandardCharsets.UTF_8),65536);
                    if(signed.exitCode!=0 || signed.stdout.length==0) throw new IOException("sign failed");
                    report("REACTIVATE PASS");
                } else if("delete".equals(phase)) {
                    File home=new File(getDir("gpg",MODE_PRIVATE),relation.substring(0,32));
                    File agentSocket=new File(home,"S.gpg-agent");
                    try {
                        if(OsConstants.S_ISSOCK(Os.lstat(agentSocket.getAbsolutePath()).st_mode)) {
                            try(LocalSocket socket=new LocalSocket()) {
                                socket.connect(new LocalSocketAddress(agentSocket.getAbsolutePath(), LocalSocketAddress.Namespace.FILESYSTEM));
                                socket.setSoTimeout(2000);
                                report("SOCKET CONNECTED");
                            } catch (IOException e) {
                                String message=e.getMessage();
                                if (android.system.Os.strerror(OsConstants.ECONNREFUSED).equals(message)) report("SOCKET ECONNREFUSED");
                                else if (android.system.Os.strerror(OsConstants.ENOENT).equals(message)) report("SOCKET ENOENT");
                                else if (android.system.Os.strerror(OsConstants.EACCES).equals(message)) report("SOCKET EACCES");
                                else report("SOCKET OTHER_ERROR");
                            }
                        } else report("SOCKET OTHER");
                    } catch(android.system.ErrnoException e) { report("SOCKET ABSENT"); }
                    GpgEngine.deleteRelation(this,relation);
                    if(home.exists()) throw new IOException("not removed");
                    report("DELETE PASS");
                } else report("FAIL invalid_phase");
            } catch(Exception e) { report((phase == null ? "PHASE" : phase.toUpperCase(java.util.Locale.ROOT))+" FAIL class="+e.getClass().getSimpleName()); }
        },"gpg-restart-probe").start();
    }
}
