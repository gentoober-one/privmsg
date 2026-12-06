package one.gentoober.privmsg;

import android.content.Context;
import android.util.Base64;
import org.json.JSONObject;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.concurrent.*;

/** Private relation transport over one explicitly selected public Nostr relay.
 * All protocol content is encrypted by the native NIP-44 implementation. */
public final class NostrBackend implements AutoCloseable {
    public interface Handler { byte[] receive(String authorPublicHex, byte[] frame) throws Exception; }
    public static final String RELAY = "wss://relay.nostr.net";
    private static final int MAX_FRAME = 1024 * 1024;
    private static final long START_TIMEOUT_SECONDS = 60, SEND_TIMEOUT_SECONDS = 180;
    private final Context context;
    private final String privateKey, publicPeer;
    private volatile String peer, publicKey;
    private final Handler handler;
    private final ConcurrentHashMap<String, ArrayBlockingQueue<JSONObject>> pending = new ConcurrentHashMap<>();
    private final ArrayBlockingQueue<JSONObject> ready = new ArrayBlockingQueue<>(1);
    private final ArrayBlockingQueue<JSONObject> peerSet = new ArrayBlockingQueue<>(1);
    private final ThreadLocal<Boolean> inCallback = new ThreadLocal<>();
    private final ThreadLocal<String> lastRequest = new ThreadLocal<>();
    private final ThreadPoolExecutor incoming = new ThreadPoolExecutor(0, 8, 60, TimeUnit.SECONDS,
        new SynchronousQueue<Runnable>(), r -> { Thread t = new Thread(r, "privmsg-nostr-incoming"); t.setDaemon(true); return t; },
        new ThreadPoolExecutor.AbortPolicy());
    private final Object outputLock = new Object();
    private volatile boolean closed, available;
    private Process process;
    private BufferedWriter writer;

    private static boolean validId(String value) { return value != null && value.matches("[a-f0-9]{64}"); }
    private static String b64(byte[] data) { return Base64.encodeToString(data, Base64.NO_WRAP); }
    private static byte[] un64(String value) throws IOException {
        if (value == null || value.length() > ((MAX_FRAME + 2) / 3) * 4) throw new IOException("Quadro indisponível");
        try { return Base64.decode(value, Base64.NO_WRAP); } catch (IllegalArgumentException error) { throw new IOException("Quadro indisponível"); }
    }
    private static Process launch(Context context) throws IOException {
        File binary = new File(context.getApplicationInfo().nativeLibraryDir, "libnostr-transport.so");
        return new ProcessBuilder(binary.getAbsolutePath()).redirectError(new File("/dev/null")).start();
    }
    /** Generate and return the relation's secret and public key via a private pipe. */
    public static String[] generateKeys(Context context) throws IOException {
        Process p=launch(context);
        ExecutorService reader=Executors.newSingleThreadExecutor(r->{Thread t=new Thread(r,"privmsg-nostr-keygen");t.setDaemon(true);return t;});
        try {
            try (BufferedWriter out=new BufferedWriter(new OutputStreamWriter(p.getOutputStream(),StandardCharsets.UTF_8))) {
                out.write("{\"op\":\"keygen\"}\n"); out.flush();
            }
            Future<String> line=reader.submit(() -> { try (BufferedReader in = new BufferedReader(new InputStreamReader(p.getInputStream(),StandardCharsets.UTF_8))) { return in.readLine(); } });
            String value=line.get(15,TimeUnit.SECONDS);
            JSONObject keys=new JSONObject(value);
            String secret=keys.getString("private"), pub=keys.getString("public");
            if(!"keys".equals(keys.optString("op")) || !validId(secret) || !validId(pub)) throw new IOException("Identidade indisponível");
            return new String[]{secret,pub};
        } catch (Exception error) { if(error instanceof InterruptedException)Thread.currentThread().interrupt();throw new IOException("Identidade indisponível"); }
        finally { reader.shutdownNow();p.destroyForcibly(); }
    }
    public NostrBackend(Context context,String relation,String relay,String secret,String peerPublicHex,Handler handler) {
        if(context==null || !validId(relation) || !RELAY.equals(relay) || !validId(secret) || (peerPublicHex!=null && !validId(peerPublicHex)) || handler==null)
            throw new IllegalArgumentException("Relação indisponível");
        this.context=context.getApplicationContext();this.privateKey=secret;this.publicPeer=peerPublicHex;this.peer=peerPublicHex;this.handler=handler;
    }
    private static String randomId() { byte[] b=new byte[16];new SecureRandom().nextBytes(b);StringBuilder out=new StringBuilder(32);for(byte n:b)out.append(String.format(java.util.Locale.ROOT,"%02x",n & 255));return out.toString(); }
    private void write(JSONObject command) throws IOException {
        synchronized(outputLock) {
            if(closed || writer==null || process==null || !process.isAlive())throw new IOException("Conexão indisponível");
            writer.write(command.toString());writer.newLine();writer.flush();
        }
    }
    public synchronized void start() throws IOException {
        if(closed || process!=null)throw new IOException("Conexão indisponível");
        process=launch(context);
        writer=new BufferedWriter(new OutputStreamWriter(process.getOutputStream(),StandardCharsets.UTF_8));
        Thread monitor=new Thread(() -> readEvents(),"privmsg-nostr-reader");monitor.setDaemon(true);monitor.start();
        try {
            JSONObject init=new JSONObject().put("op","init").put("relay",RELAY).put("private",privateKey);
            if(peer!=null)init.put("peer",peer);
            write(init);
            JSONObject result=ready.poll(START_TIMEOUT_SECONDS,TimeUnit.SECONDS);
            if(result==null || !"ready".equals(result.optString("op")) || !validId(result.optString("public")) || !available || !process.isAlive())throw new IOException("Relay indisponível");
            publicKey=result.getString("public");
        } catch(Exception error) { close();if(error instanceof InterruptedException)Thread.currentThread().interrupt();throw new IOException("Relay indisponível"); }
    }
    public String localAddress() throws IOException { if(closed || !available || publicKey==null || process==null || !process.isAlive())throw new IOException("Conexão indisponível");return publicKey; }
    public synchronized void setPeer(String value) throws IOException {
        if(!validId(value) || (publicPeer!=null && !publicPeer.equals(value)) || (peer!=null && !peer.equals(value)))throw new IOException("Identidade alterada");
        if(value.equals(peer))return;
        try {
            peerSet.clear();write(new JSONObject().put("op","peer").put("peer",value));
            JSONObject reply=peerSet.poll(10,TimeUnit.SECONDS);
            if(reply==null || !value.equals(reply.optString("peer")))throw new IOException("Identidade indisponível");
            peer=value;
        } catch(Exception error) { if(error instanceof InterruptedException)Thread.currentThread().interrupt();throw new IOException("Identidade indisponível"); }
    }
    public byte[] send(String target,byte[] frame) throws IOException {
        return send(target,frame,null);
    }
    /** Callback confirms only handoff to the local helper's pipe, not relay
     * publication or delivery to the recipient. */
    public byte[] send(String target,byte[] frame,Runnable submitted) throws IOException {
        if(!validId(target) || (peer!=null && !peer.equals(target)) || frame==null || frame.length==0 || frame.length>MAX_FRAME) throw new IOException("Quadro indisponível");
        String previous=lastRequest.get();lastRequest.remove();
        if(previous!=null) try { write(new JSONObject().put("op","cancel").put("id",previous)); } catch(Exception ignored) { }
        String id=randomId(); ArrayBlockingQueue<JSONObject> queue=new ArrayBlockingQueue<>(1);pending.put(id,queue);
        try {
            write(new JSONObject().put("op","send").put("id",id).put("peer",target).put("data",b64(frame)));
            if(submitted!=null)submitted.run();
            JSONObject result=queue.poll(SEND_TIMEOUT_SECONDS,TimeUnit.SECONDS);
            if(result==null || !"response".equals(result.optString("op")) || !target.equals(result.optString("author")))throw new IOException("Resposta indisponível");
            byte[] answer=un64(result.getString("data"));if(answer.length==0 || answer.length>MAX_FRAME)throw new IOException("Resposta indisponível");
            lastRequest.set(id);return answer;
        } catch(Exception error) {
            try { write(new JSONObject().put("op","cancel").put("id",id)); } catch(Exception ignored) { }
            if(error instanceof InterruptedException)Thread.currentThread().interrupt();throw new IOException("Resposta indisponível");
        } finally { pending.remove(id); }
    }
    /** Abandon an unauthenticated response without asking the relay to delete it. */
    public void cancel() {
        String id=lastRequest.get();lastRequest.remove();
        if(id!=null) try { write(new JSONObject().put("op","cancel").put("id",id)); } catch(Exception ignored) { }
    }
    /** Called after the backend validates the peer's GPG receipt. */
    public void acknowledge() throws IOException {
        String id=lastRequest.get();lastRequest.remove();
        if(id==null)throw new IOException("Recibo indisponível");
        try { write(new JSONObject().put("op","ack").put("id",id)); } catch(org.json.JSONException error) { throw new IOException("Recibo indisponível"); }
    }
    private void readEvents() {
        try(BufferedReader input=new BufferedReader(new InputStreamReader(process.getInputStream(),StandardCharsets.UTF_8))) {
            String line;
            while((line=input.readLine())!=null) {
                if(line.length()>2*MAX_FRAME)break;
                JSONObject value=new JSONObject(line);String op=value.optString("op");
                if("ready".equals(op)) { available=true;ready.offer(value); }
                else if("peer_set".equals(op)) peerSet.offer(value);
                else if("response".equals(op) || "error".equals(op)) { ArrayBlockingQueue<JSONObject> q=pending.get(value.optString("id"));if(q!=null)q.offer(value); }
                else if("request".equals(op)) {
                    String id=value.optString("id"), author=value.optString("author");byte[] frame=un64(value.optString("data"));
                    if(!id.matches("[a-f0-9]{32}") || !validId(author) || frame.length==0 || frame.length>MAX_FRAME)continue;
                    try { incoming.execute(() -> reply(id,author,frame)); } catch(RejectedExecutionException error) { Arrays.fill(frame,(byte)0); }
                }
            }
        } catch(Exception ignored) { }
        available=false;incoming.shutdownNow();
        if(process!=null && process.isAlive())process.destroy();
        ready.offer(new JSONObject());peerSet.offer(new JSONObject());
        for(ArrayBlockingQueue<JSONObject> queue:pending.values())queue.offer(new JSONObject());
    }
    private void reply(String id,String author,byte[] frame) {
        byte[] answer=null;inCallback.set(Boolean.TRUE);
        try {
            answer=handler.receive(author,frame);
            if(answer!=null && answer.length>0 && answer.length<=MAX_FRAME)
                write(new JSONObject().put("op","reply").put("id",id).put("peer",author).put("data",b64(answer)));
        } catch(Exception ignored) { }
        finally { inCallback.remove();Arrays.fill(frame,(byte)0);if(answer!=null)Arrays.fill(answer,(byte)0); }
    }
    /** Close the listener and await callbacks before relation keys are deleted. */
    public void closeAndAwait() throws IOException {
        if(Boolean.TRUE.equals(inCallback.get()))throw new IOException("Callback ainda ativo");
        synchronized(this) {
            if(!closed) {
                // Do not acquire outputLock here: a writer may be blocked on a
                // full pipe while the helper has stopped reading. Killing the
                // helper first releases that write and lets callbacks drain.
                closed=true;available=false;incoming.shutdownNow();
                if(process!=null)process.destroy();
                ready.offer(new JSONObject());peerSet.offer(new JSONObject());
                for(ArrayBlockingQueue<JSONObject> q:pending.values())q.offer(new JSONObject());
            }
        }
        try {
            if(process!=null && !process.waitFor(5,TimeUnit.SECONDS)) {
                process.destroyForcibly();
                if(!process.waitFor(5,TimeUnit.SECONDS))throw new IOException("Processo ainda ativo");
            }
            if(!incoming.awaitTermination(90,TimeUnit.SECONDS))throw new IOException("Callbacks ainda ativos");
        } catch(InterruptedException error) { Thread.currentThread().interrupt();throw new IOException("Encerramento interrompido"); }
    }
    @Override public void close() { try { closeAndAwait(); } catch(IOException ignored) { } }
}
