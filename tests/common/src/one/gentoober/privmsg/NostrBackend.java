package one.gentoober.privmsg;

import android.content.Context;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/** In-process fixture only; signatures, NIP-44 and relay are tested separately. */
public final class NostrBackend {
    static Process launch(android.content.Context context) throws java.io.IOException {
        String helper = System.getenv("PRIVMSG_TEST_MAILBOX_HELPER");
        if (helper == null) throw new java.io.IOException("Helper de teste ausente");
        return new ProcessBuilder(helper).redirectError(new java.io.File("/dev/null")).start();
    }

    interface Handler { byte[] receive(String author, byte[] frame) throws Exception; }
    private static final ConcurrentHashMap<String,NostrBackend> ACTIVE=new ConcurrentHashMap<>();
    static final AtomicInteger deletionRequests=new AtomicInteger();
    static final java.util.Set<String> deletedPayloads=ConcurrentHashMap.newKeySet();
    static volatile boolean dropNext;
    static volatile java.util.function.Predicate<byte[]> dropCondition;
    static volatile java.util.concurrent.CountDownLatch loss=new java.util.concurrent.CountDownLatch(1);
    static volatile long closeTimeoutMillis=5000;
    static volatile java.util.function.Predicate<byte[]> failSaveCondition;
    static volatile String failSavePath;
    static final java.util.concurrent.atomic.AtomicBoolean pauseNextStart=new java.util.concurrent.atomic.AtomicBoolean();
    static final java.util.concurrent.atomic.AtomicBoolean failNextClose=new java.util.concurrent.atomic.AtomicBoolean();
    static volatile java.util.concurrent.CountDownLatch startEntered,startRelease;
    private final String address;
    private final Context context;
    private final Handler handler;
    private volatile boolean running;
    private volatile String lastPayload;
    private final Object callbackLock=new Object();
    private int callbacks;

    public NostrBackend(Context context,String relation,String relay,String privateHex,String peer,Handler handler) throws Exception {
        if(!"wss://relay.nostr.net".equals(relay)) throw new IOException("relay inválido");
        this.address=publicFor(privateHex); this.handler=handler; this.context=context;
    }
    private static String hex(byte[] bytes) {
        StringBuilder result=new StringBuilder();
        for(byte value:bytes) result.append(String.format(java.util.Locale.ROOT,"%02x",value&255));
        return result.toString();
    }
    private static final java.util.Map<String,String> realKeys=new ConcurrentHashMap<>();
    static void restoreTestPair(String secret,String pub) { realKeys.put(secret,pub); }
    private static String publicFor(String secret) throws Exception {
        String real=realKeys.get(secret);
        if(real!=null) return real;
        return hex(MessageDigest.getInstance("SHA-256").digest(secret.getBytes(java.nio.charset.StandardCharsets.US_ASCII)));
    }
    public static String[] generateKeys(Context context) throws Exception {
        if(System.getenv("PRIVMSG_TEST_MAILBOX_HELPER")!=null) {
            Process p=launch(context);
            try {
                p.getOutputStream().write("{\"op\":\"keygen\"}\n".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
                p.getOutputStream().close();
                if(!p.waitFor(15,java.util.concurrent.TimeUnit.SECONDS)) throw new IOException("keygen timeout");
                java.io.BufferedReader in=new java.io.BufferedReader(new java.io.InputStreamReader(p.getInputStream()));
                org.json.JSONObject keys=new org.json.JSONObject(in.readLine());
                restoreTestPair(keys.getString("private"),keys.getString("public"));
                return new String[]{keys.getString("private"),keys.getString("public")};
            } finally { p.destroyForcibly(); }
        }
        byte[] secret=new byte[32]; new SecureRandom().nextBytes(secret);
        String privateKey=hex(secret); java.util.Arrays.fill(secret,(byte)0);
        return new String[]{privateKey,publicFor(privateKey)};
    }
    public void start() throws IOException {
        if(pauseNextStart.compareAndSet(true,false)) {
            startEntered.countDown();
            try { if(!startRelease.await(60,java.util.concurrent.TimeUnit.SECONDS)) throw new IOException("tempo esgotado"); }
            catch(InterruptedException error) { Thread.currentThread().interrupt(); throw new IOException("interrompido"); }
        }
        if(ACTIVE.putIfAbsent(address,this)!=null) throw new IOException("fixture em uso");
        running=true;
    }
    public String localAddress() throws IOException { if(!running) throw new IOException("offline"); return address; }
    public void setPeer(String peer) { }
    public byte[] send(String peer,byte[] frame) throws Exception {
        return send(peer,frame,null);
    }
    public byte[] send(String peer,byte[] frame,Runnable submitted) throws Exception {
        if(!running) throw new IOException("offline");
        NostrBackend remote=ACTIVE.get(peer);
        if(remote==null || !remote.running) throw new IOException("offline");
        if(submitted!=null)submitted.run();
        byte[] reply;
        synchronized(remote.callbackLock) {
            if(!remote.running) throw new IOException("offline");
            remote.callbacks++;
        }
        try { reply=remote.handler.receive(address,frame); }
        finally { synchronized(remote.callbackLock) { remote.callbacks--; remote.callbackLock.notifyAll(); } }
        if(dropNext && (dropCondition==null || dropCondition.test(frame))) {
            dropNext=false; loss.countDown(); throw new IOException("recibo perdido");
        }
        if(failSavePath!=null && failSaveCondition!=null && failSaveCondition.test(frame)) {
            SecureStore.failPath=failSavePath; failSavePath=null; failSaveCondition=null;
        }
        lastPayload=new org.json.JSONObject(new String(frame,java.nio.charset.StandardCharsets.UTF_8)).optString("payload","");
        return reply;
    }
    public void acknowledge() { deletionRequests.incrementAndGet(); if(lastPayload!=null) deletedPayloads.add(lastPayload); lastPayload=null; }
    public void cancel() { lastPayload=null; }
    public void close() { running=false; ACTIVE.remove(address,this); }
    public void closeAndAwait() throws IOException {
        if(failNextClose.compareAndSet(true,false)) throw new IOException("falha de fechamento sintética");
        synchronized(callbackLock) {
            close(); long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(closeTimeoutMillis);
            while(callbacks!=0) {
                long remaining=deadline-System.nanoTime(); if(remaining<=0) throw new IOException("callbacks ativos");
                try { java.util.concurrent.TimeUnit.NANOSECONDS.timedWait(callbackLock,remaining); }
                catch(InterruptedException error) { Thread.currentThread().interrupt(); throw new IOException("interrompido"); }
            }
        }
    }
    static void closeContext(Context context) {
        for(NostrBackend backend:ACTIVE.values()) if(backend.context==context) backend.close();
    }
    static boolean isActive(String address) {
        NostrBackend backend=ACTIVE.get(address);
        return backend!=null && backend.running;
    }
    static byte[] inject(String peer,String author,byte[] frame) throws Exception {
        NostrBackend remote=ACTIVE.get(peer);
        if(remote==null || !remote.running) throw new IOException("offline");
        return remote.handler.receive(author,frame);
    }
}
