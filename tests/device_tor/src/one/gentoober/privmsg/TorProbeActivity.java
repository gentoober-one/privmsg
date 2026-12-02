package one.gentoober.privmsg;

import android.app.Activity;
import android.os.Bundle;
import android.util.Log;
import android.widget.TextView;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** Disposable synthetic integration probe; no contacts or private messages. */
public final class TorProbeActivity extends Activity {
    private volatile TorBackend tor;
    private static void report(String text) { Log.i("PrivmsgTorProbe", text); }
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        TextView view = new TextView(this);
        view.setText("Teste isolado do Tor. Consulte o log da sonda.");
        setContentView(view);
        final String mode = getIntent().getStringExtra("mode");
        Thread worker = new Thread(new Runnable() { public void run() {
            final String relation="aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
            try {
                report("STARTING");
                tor = new TorBackend(getApplicationContext(), relation, new TorBackend.Handler() {
                    @Override public byte[] receive(byte[] request) { return request; }
                });
                tor.start();
                report("BOOTSTRAPPED_AND_ONION_CREATED");
                if ("hold".equals(mode) || "restart".equals(mode)) {
                    java.io.File marker = new java.io.File(getFilesDir(), "synthetic-onion-hash");
                    byte[] digest = java.security.MessageDigest.getInstance("SHA-256").digest(tor.getOnion().getBytes(StandardCharsets.US_ASCII));
                    if ("hold".equals(mode)) {
                        try (java.io.FileOutputStream out = new java.io.FileOutputStream(marker)) { out.write(digest); out.getFD().sync(); }
                        report("IDENTITY_SAVED");
                        for (;;) Thread.sleep(1000);
                    }
                    byte[] old = new byte[32];
                    try (java.io.FileInputStream in = new java.io.FileInputStream(marker)) {
                        if (in.read(old) != old.length || in.read() != -1) throw new java.io.IOException("hash inválido");
                    }
                    if (!java.security.MessageDigest.isEqual(old, digest)) throw new java.io.IOException("onion alterado");
                    report("IDENTITY_PRESERVED");
                    tor.close(); report("CLOSE_RETURNED");
                    TorBackend.deleteRelation(getApplicationContext(), relation); report("DELETE_RETURNED");
                    if (!marker.delete()) throw new java.io.IOException("limpeza falhou");
                    return;
                }
                byte[] message="synthetic-tor-test".getBytes(StandardCharsets.US_ASCII);
                long deadline=System.currentTimeMillis()+180_000;
                while(System.currentTimeMillis()<deadline) {
                    try {
                        if(!Arrays.equals(message,tor.send(tor.getOnion(),message))) throw new Exception("wrong response");
                        report("ONION_ROUND_TRIP_OK");
                        report("CLOSE_STARTED");
                        tor.close();
                        report("CLOSE_RETURNED");
                        TorBackend.deleteRelation(getApplicationContext(), relation);
                        report("DELETE_RETURNED");
                        return;
                    } catch (java.io.IOException unavailable) { Thread.sleep(2000); }
                }
                report("ONION_ROUND_TRIP_TIMEOUT");
            } catch (Throwable error) {
                // Exception content is omitted to avoid paths and network identifiers in logs.
                String category = error.getClass().getSimpleName();
                String detail = error.getMessage();
                if (error instanceof java.io.IOException && "Tor ainda está encerrando".equals(detail)) category="TOR_STILL_SHUTTING_DOWN";
                else if (error instanceof java.io.IOException && "Não foi possível confirmar a parada do Tor; reinicie o aplicativo".equals(detail)) category="TOR_STOP_UNKNOWN";
                else if (error instanceof java.io.IOException && "Feche a conexão antes de encerrar a relação".equals(detail)) category="TOR_STILL_ACTIVE";
                report("FAILED_" + category);
            } finally {
                if (tor != null) tor.close();
            }
        }}, "privmsg-tor-probe");
        worker.setDaemon(true); worker.start();
    }
    @Override protected void onDestroy() { if (tor != null) tor.close(); super.onDestroy(); }
}
