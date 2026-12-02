package one.gentoober.privmsg;

import android.app.Activity;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.widget.TextView;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** Disposable separate-package test: synthetic messages, no real profile or keyring. */
public final class MultiTorProbeActivity extends Activity {
    private static final String A = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    private static final String B = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb";
    private volatile TorBackend first, second;
    private static void report(String text) { Log.i("PrivmsgMultiTorProbe",text); }
    private static long elapsed(long start) { return SystemClock.elapsedRealtime()-start; }
    private static void ping(TorBackend via,String destination,String label) throws Exception {
        byte[] data=("synthetic-"+label).getBytes(StandardCharsets.US_ASCII);
        long start=SystemClock.elapsedRealtime(), deadline=start+240_000L;
        while(SystemClock.elapsedRealtime()<deadline) {
            try {
                if(!Arrays.equals(data,via.send(destination,data))) throw new IllegalStateException("unexpected synthetic response");
                report(label+"_OK_MS="+elapsed(start)); return;
            } catch(IOException offline) {
                String reason=offline instanceof java.net.SocketTimeoutException ? "SOCKET_TIMEOUT" :
                    offline instanceof java.io.EOFException ? "EOF" :
                    "Conexão onion indisponível".equals(offline.getMessage()) ? "ONION_UNAVAILABLE" :
                    "Proxy Tor indisponível".equals(offline.getMessage()) ? "SOCKS_UNAVAILABLE" : "IO";
                report(label+"_RETRY_"+reason); Thread.sleep(2000);
            }
        }
        throw new IOException("onion retry timeout");
    }
    private static void reportDescriptorEvent(String body) {
        // Tor event bodies contain synthetic onion and relay identifiers; report only action.
        String[] words=body.split(" ");
        String action=words.length==0 ? "OTHER" : words[0];
        if(!java.util.Arrays.asList("UPLOAD","UPLOADED","FAILED","REQUESTED","RECEIVED","CREATED","IGNORE").contains(action)) action="OTHER";
        if ("FAILED".equals(action)) {
            for(String word:words) if(word.startsWith("REASON=")) {
                String reason=word.substring(7);
                if(reason.matches("[A-Z_]{1,48}")) { report("SECOND_HS_DESC_FAILED_REASON_"+reason); return; }
            }
        }
        report("SECOND_HS_DESC_"+action);
    }
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        TextView view=new TextView(this); view.setText("Sonda Tor isolada: teste de duas relações. Consulte o log da sonda."); setContentView(view);
        Thread worker=new Thread(() -> {
            try {
                report("START");
                first=new TorBackend(getApplicationContext(),A,data -> data);
                long time=SystemClock.elapsedRealtime(); first.start(); report("FIRST_START_MS="+elapsed(time));
                String a=first.getOnion();
                java.lang.reflect.Field serviceField=TorBackend.class.getDeclaredField("service"); serviceField.setAccessible(true);
                org.torproject.jni.TorService service=(org.torproject.jni.TorService)serviceField.get(first);
                net.freehaven.tor.control.TorControlConnection control=service.getTorControlConnection();
                final java.util.List<String> events=java.util.Collections.synchronizedList(new java.util.ArrayList<String>());
                final java.util.concurrent.atomic.AtomicReference<String> newHost=new java.util.concurrent.atomic.AtomicReference<String>();
                control.addRawEventListener((kind,body) -> {
                    if (!"HS_DESC".equals(kind)) return;
                    events.add(body);
                    String host=newHost.get();
                    if(host!=null && body.contains(host)) reportDescriptorEvent(body);
                });
                control.setEvents(java.util.Arrays.asList("HS_DESC"));
                report("HS_EVENTS_ENABLED");
                second=new TorBackend(getApplicationContext(),B,data -> data);
                time=SystemClock.elapsedRealtime(); second.start(); report("SECOND_START_MS="+elapsed(time));
                String b=second.getOnion();
                newHost.set(b.substring(0,b.length()-6));
                synchronized(events) { for(String event:events) if(event.contains(newHost.get())) reportDescriptorEvent(event); }
                String configured=control.getConf("HiddenServiceOptions").toString();
                boolean configA=configured.contains("onion-"+A), configB=configured.contains("onion-"+B);
                report("CONFIG_FIRST_"+(configA ? "OK" : "MISSING"));
                report("CONFIG_SECOND_"+(configB ? "OK" : "MISSING"));
                if (!configA || !configB) throw new IllegalStateException("hidden-service configuration missing");
                if(a.equals(b)) throw new IllegalStateException("onions identical");
                report("DISTINCT_ONIONS_OK");
                // Both checks run after the second service is configured. They exercise
                // both listeners via Tor's SOCKS proxy and the onion network.
                ping(second,a,"FIRST_AFTER_SECOND_START");
                ping(first,b,"SECOND_AFTER_SECOND_START");
                second.close(); second=null; report("SECOND_CLOSED");
                ping(first,a,"FIRST_AFTER_SECOND_CLOSED");
                first.close(); first=null; report("FIRST_CLOSED");
                TorBackend.deleteRelation(getApplicationContext(),A);
                TorBackend.deleteRelation(getApplicationContext(),B);
                report("CLEANUP_OK"); report("PASS");
            } catch(Throwable error) {
                // No onion names, payloads, local paths or exception details in logs.
                report("FAILED_"+error.getClass().getSimpleName());
            } finally {
                if(second!=null) second.close();
                if(first!=null) first.close();
            }
        },"privmsg-multitor-probe");
        worker.setDaemon(true); worker.start();
    }
    @Override protected void onDestroy() { if(second!=null) second.close(); if(first!=null) first.close(); super.onDestroy(); }
}
