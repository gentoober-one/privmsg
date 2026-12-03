package one.gentoober.artiprobe;

import android.app.Activity;
import android.os.Bundle;
import android.os.SystemClock;
import android.system.Os;
import android.util.Log;
import android.widget.TextView;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A disposable package and synthetic identities; never opens the Privmsg package. */
public final class ProbeActivity extends Activity {
    private static final String TAG = "PrivmsgArtiProbe";
    private static final byte[] LOCAL = {127, 0, 0, 1};
    private static volatile String runId = "invalid";
    private volatile Process arti;
    private final List<ServerSocket> listeners = new ArrayList<>();
    private volatile boolean stopping;
    private File data, config;
    private File supervisor, supervisorLock;
    private static void mark(String s) { Log.i(TAG, runId + " " + s); }
    private static File privateDir(File base, String name) throws Exception {
        File dir = new File(base, name);
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("mkdir");
        Os.chmod(dir.getAbsolutePath(), 0700);
        return dir;
    }
    private Process launch(String... args) throws Exception {
        ArrayList<String> cmd = new ArrayList<>();
        if(supervisor.isFile()) { cmd.add(supervisor.getAbsolutePath()); cmd.add(Arrays.asList(args).contains("proxy") ? supervisorLock.getAbsolutePath() : "-"); }
        cmd.add(getApplicationInfo().nativeLibraryDir + "/libarti.so");
        cmd.addAll(Arrays.asList(args));
        ProcessBuilder pb = new ProcessBuilder(cmd).directory(data).redirectErrorStream(true);
        pb.environment().put("HOME", data.getAbsolutePath());
        pb.environment().put("TMPDIR", getCacheDir().getAbsolutePath());
        return pb.start();
    }
    private static void diagnostic(String output) {
        String safe=output.replaceAll("[a-z2-7]{56}\\.onion", "ONION").replaceAll("/data/[^\\s]+", "PATH").replaceAll("[\\r\\n]+", " ");
        if(safe.length()>600) safe=safe.substring(safe.length()-600);
        mark("DIAGNOSTIC_"+safe);
    }
    private String identity(String nickname) throws Exception {
        Process p = launch("-c", config.getAbsolutePath(), "hss", "-n", nickname, "onion-address", "--generate", "if-needed");
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        Thread reader = new Thread(() -> {
            try (InputStream in = p.getInputStream()) {
                byte[] b = new byte[2048]; int n;
                while ((n = in.read(b)) != -1) if (captured.size() < 100000) captured.write(b, 0, n);
            } catch (IOException ignored) { }
        }); reader.start();
        if (!p.waitFor(60, TimeUnit.SECONDS)) { p.destroyForcibly(); p.waitFor(); throw new IOException("identity timeout"); }
        reader.join(3000);
        String output = new String(captured.toByteArray(), StandardCharsets.UTF_8);
        if (p.exitValue() != 0) { mark("IDENTITY_EXIT_" + p.exitValue()); diagnostic(output); throw new IOException("identity failed"); }
        Matcher m = Pattern.compile("[a-z2-7]{56}\\.onion").matcher(output);
        if (!m.find()) throw new IOException("hostname absent");
        return m.group();
    }
    private ServerSocket listener(final String expected) throws Exception {
        ServerSocket server = new ServerSocket();
        server.bind(new InetSocketAddress(InetAddress.getByAddress(LOCAL), 0), 8);
        listeners.add(server);
        Thread thread = new Thread(() -> {
            while (!stopping && !server.isClosed()) {
                try (Socket s = server.accept()) {
                    s.setSoTimeout(10000);
                    DataInputStream in = new DataInputStream(s.getInputStream());
                    DataOutputStream out = new DataOutputStream(s.getOutputStream());
                    int len = in.readInt(); if (len < 1 || len > 128) continue;
                    byte[] message = new byte[len]; in.readFully(message);
                    if (!expected.equals(new String(message, StandardCharsets.US_ASCII))) continue;
                    out.writeInt(len); out.write(message); out.flush();
                } catch (IOException e) { if (!server.isClosed()) mark("LISTENER_IO"); }
            }
        }, "arti-test-listener"); thread.setDaemon(true); thread.start();
        return server;
    }
    private int waitForSocks(File file) throws Exception {
        long until=SystemClock.elapsedRealtime()+180000L;
        while(!stopping && SystemClock.elapsedRealtime()<until) {
            Process process=arti;
            if(process==null || !process.isAlive()) throw new IOException("arti exited");
            if(file.isFile()) {
                byte[] content=Files.readAllBytes(file.toPath());
                if(content.length==0 || content.length>4096) throw new IOException("port info invalid");
                JSONArray ports=new JSONObject(new String(content,StandardCharsets.UTF_8)).getJSONArray("ports");
                if(ports.length()!=1) throw new IOException("ambiguous ports");
                JSONObject item=ports.getJSONObject(0);
                if(!"socks".equals(item.getString("protocol"))) throw new IOException("unexpected proxy");
                Matcher m=Pattern.compile("inet:127\\.0\\.0\\.1:([0-9]{1,5})").matcher(item.getString("address"));
                if(!m.matches()) throw new IOException("non-loopback socks");
                int port=Integer.parseInt(m.group(1)); if(port<1 || port>65535) throw new IOException("bad socks port");
                return port;
            }
            Thread.sleep(250);
        }
        throw new IOException("socks info timeout");
    }
    private static byte[] exchange(int port, String onion, String value) throws Exception {
        if (!onion.matches("[a-z2-7]{56}\\.onion")) throw new IOException("invalid onion");
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(InetAddress.getByAddress(LOCAL), port), 20000); s.setSoTimeout(20000);
            DataInputStream in = new DataInputStream(s.getInputStream()); DataOutputStream out = new DataOutputStream(s.getOutputStream());
            out.write(new byte[]{5,1,0}); out.flush();
            if (in.readUnsignedByte()!=5 || in.readUnsignedByte()!=0) throw new IOException("socks negotiation");
            byte[] dest = onion.getBytes(StandardCharsets.US_ASCII);
            out.write(new byte[]{5,1,0,3,(byte)dest.length}); out.write(dest); out.writeShort(80); out.flush();
            if (in.readUnsignedByte()!=5 || in.readUnsignedByte()!=0 || in.readUnsignedByte()!=0) throw new IOException("onion unavailable");
            int atyp=in.readUnsignedByte(); int size=atyp==1?4:atyp==4?16:atyp==3?in.readUnsignedByte():-1;
            if (size<0) throw new IOException("socks reply"); byte[] address = new byte[size]; in.readFully(address); in.readUnsignedShort();
            byte[] request=value.getBytes(StandardCharsets.US_ASCII); out.writeInt(request.length); out.write(request); out.flush();
            int len=in.readInt(); if(len!=request.length) throw new IOException("bad length"); byte[] answer=new byte[len]; in.readFully(answer); return answer;
        }
    }
    private void waitAndPing(int port, String host, String payload, String label) throws Exception {
        long start=SystemClock.elapsedRealtime(), deadline=start+300000L;
        while (!stopping && SystemClock.elapsedRealtime()<deadline) {
            if (arti == null || !arti.isAlive()) { mark("ARTI_EXIT_"+(arti==null ? "NULL" : arti.exitValue())); throw new IOException("arti exited"); }
            try {
                if(!Arrays.equals(exchange(port,host,payload),payload.getBytes(StandardCharsets.US_ASCII))) throw new IOException("answer mismatch");
                mark(label+"_OK_MS="+(SystemClock.elapsedRealtime()-start)); return;
            } catch (IOException e) { Thread.sleep(2500); }
        }
        throw new IOException("network timeout");
    }
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        String incoming = getIntent().getStringExtra("run_id");
        if (incoming == null || !incoming.matches("[a-f0-9]{16}")) { finish(); return; }
        runId = incoming;
        TextView text = new TextView(this); text.setText("Sonda Arti isolada, usando dados sintéticos."); setContentView(text);
        Thread thread = new Thread(() -> {
            try {
                if (!"one.gentoober.artiprobe".equals(getPackageName())) throw new SecurityException();
                mark("START"); data=privateDir(getFilesDir(),"probe");
                supervisor=new File(getApplicationInfo().nativeLibraryDir,"libarti-supervisor.so");
                supervisorLock=new File(data,"arti.lock");
                File cache=privateDir(data,"cache"), stateDir=privateDir(data,"state");
                ServerSocket first=listener("probe-first"), second=listener("probe-second");
                File ports=new File(data, "ports-"+java.util.UUID.randomUUID()+".json");
                config=new File(data,"arti.toml");
                String conf="[storage]\ncache_dir = \""+cache.getAbsolutePath()+"\"\nstate_dir = \""+stateDir.getAbsolutePath()+"\"\n"+
                    "port_info_file = \""+ports.getAbsolutePath()+"\"\n"+
                    "[proxy]\nsocks_listen = \"127.0.0.1:auto\"\ndns_listen = []\n[logging]\nconsole = \"warn\"\n"+
                    "[address_filter]\nallow_onion_addrs = true\n"+
                    "[onion_services.first]\nproxy_ports = [[\"80\", \"127.0.0.1:"+first.getLocalPort()+"\"]]\n"+
                    "[onion_services.second]\nproxy_ports = [[\"80\", \"127.0.0.1:"+second.getLocalPort()+"\"]]\n";
                Files.write(config.toPath(),conf.getBytes(StandardCharsets.UTF_8)); Os.chmod(config.getAbsolutePath(),0600);
                String one=identity("first"), two=identity("second");
                if (one.equals(two)) throw new IOException("identities collide"); mark("IDENTITIES_DISTINCT");
                arti=launch("-c",config.getAbsolutePath(),"proxy");
                final Process running=arti;
                Thread discard = new Thread(() -> { try (InputStream in=running.getInputStream()) { byte[] b=new byte[2048]; int n; ByteArrayOutputStream last=new ByteArrayOutputStream(); while((n=in.read(b))!=-1) if(last.size()<10000) last.write(b,0,n); if(!stopping && running.exitValue()!=0) diagnostic(new String(last.toByteArray(), StandardCharsets.UTF_8)); } catch (Exception ignored) {} });
                discard.setDaemon(true); discard.start();
                int socks=waitForSocks(ports); mark("SOCKS_LOOPBACK_OK");
                if(supervisor.isFile()) {
                    Process locked=new ProcessBuilder(supervisor.getAbsolutePath(),supervisorLock.getAbsolutePath(),"/system/bin/true").start();
                    if(!locked.waitFor(20,TimeUnit.SECONDS)) { locked.destroyForcibly(); throw new IOException("lock check timeout"); }
                    if(locked.exitValue()!=126 || !running.isAlive()) throw new IOException("lock not enforced");
                    mark("EXCLUSIVE_LOCK_OK");
                }
                if(getIntent().getBooleanExtra("kill_self",false)) {
                    mark("SELF_KILL_READY_"+running.pid());
                    Thread.sleep(12000);
                    android.os.Process.killProcess(android.os.Process.myPid());
                    return;
                }
                waitAndPing(socks,one,"probe-first","FIRST");
                waitAndPing(socks,two,"probe-second","SECOND");
                stopProcess();
                if (!one.equals(identity("first")) || !two.equals(identity("second"))) throw new IOException("identity changed after stop");
                mark("IDENTITIES_PERSIST"); mark("PASS");
            } catch (Throwable error) { mark("FAIL_"+error.getClass().getSimpleName()); }
            finally { stopping=true; stopProcess(); for(ServerSocket s:listeners) try {s.close();} catch(IOException ignored) {} }
        }, "arti-device-probe"); thread.setDaemon(true); thread.start();
    }
    private void stopProcess() {
        Process p=arti; arti=null;
        if(p!=null) {
            p.destroy();
            try { if(!p.waitFor(30,TimeUnit.SECONDS)){p.destroyForcibly(); p.waitFor();} }
            catch(InterruptedException e){Thread.currentThread().interrupt(); p.destroyForcibly();}
        }
    }
    @Override protected void onDestroy() { stopping=true; stopProcess(); for(ServerSocket s:listeners) try{s.close();}catch(IOException ignored){} super.onDestroy(); }
}
