package one.gentoober.privmsg;
import android.content.Context;
import org.json.JSONObject;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
/** Test only: local simulated onion network. */
public class TorBackend {
    interface Handler { byte[] receive(byte[] request) throws Exception; }
    static final ConcurrentHashMap<String,TorBackend> NETWORK = new ConcurrentHashMap<>();
    static final AtomicInteger COUNTER = new AtomicInteger();
    static volatile CountDownLatch barrier;
    static volatile boolean loseNextReply;
    static volatile boolean networkSuspended;
    static boolean failDelete;
    static volatile boolean stallNextSend;
    static volatile CountDownLatch stallEntered;
    static volatile CountDownLatch stallRelease;
    static volatile CountDownLatch sentFrames;
    static final CountDownLatch loss = new CountDownLatch(1);
    static final ConcurrentHashMap<String,String> IDENTITIES = new ConcurrentHashMap<>();
    private final Context context;
    private final String relation;
    private final Handler receiver;
    private String onion;
    public TorBackend(Context c,String relation,Handler h) {context=c;this.relation=relation;receiver=h;}
    public void start() {
        int n=COUNTER.getAndIncrement();
        String candidate = SyntheticOnions.create(n);
        onion = IDENTITIES.computeIfAbsent(context.getFilesDir().toString() + relation, x -> candidate);
        NETWORK.put(onion,this);
    }
    public String getOnion() throws java.io.IOException { if (onion == null) throw new java.io.IOException("offline"); return onion; }
    public static void deleteRelation(Context c, String relation) throws java.io.IOException { if(failDelete){failDelete=false;throw new java.io.IOException("synthetic Tor delete failure");} IDENTITIES.remove(c.getFilesDir().toString() + relation); }
    public void close() { if (onion != null) NETWORK.remove(onion,this); }
    public static byte[] inject(Context c, byte[] frame) throws Exception {
        for (TorBackend endpoint : NETWORK.values()) if(endpoint.context == c) return endpoint.receiver.receive(frame);
        throw new Exception("offline");
    }
    public static void closeContext(Context c) { for(TorBackend t:NETWORK.values()) if(t.context==c) t.close(); }
    public byte[] send(String host,byte[] payload) throws Exception {
        return send(host,payload,null);
    }
    public byte[] send(String host,byte[] payload,Runnable submitted) throws Exception {
        if (networkSuspended) throw new Exception("offline");
        if (stallNextSend) {
            stallNextSend = false;
            stallEntered.countDown();
            if (!stallRelease.await(10, TimeUnit.SECONDS)) throw new Exception("stall timeout");
        }
        TorBackend dest=NETWORK.get(host);
        if(dest==null) throw new Exception("offline");
        if(submitted!=null)submitted.run();
        JSONObject packet=new JSONObject(new String(payload,java.nio.charset.StandardCharsets.UTF_8));
        CountDownLatch gate=barrier;
        if(gate!=null && "message".equals(packet.optString("kind"))) {
            gate.countDown(); if(!gate.await(5,TimeUnit.SECONDS)) throw new Exception("barrier timeout");
        }
        FutureTask<byte[]> task = new FutureTask<>(() -> dest.receiver.receive(payload));
        Thread thread=new Thread(task); thread.setDaemon(true); thread.start();
        byte[] result=task.get(5,TimeUnit.SECONDS);
        CountDownLatch sent=sentFrames; if(sent!=null) sent.countDown();
        if(loseNextReply) { loseNextReply=false; loss.countDown(); throw new Exception("reply lost"); }
        return result;
    }
}
