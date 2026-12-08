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
    static volatile java.util.function.Predicate<JSONObject> loseCondition;
    static volatile java.util.function.Predicate<JSONObject> loseReplies;
    interface ReplyOverride { byte[] reply(JSONObject packet) throws Exception; }
    static volatile ReplyOverride replyOverride;
    static volatile boolean networkSuspended;
    static volatile boolean stallNextSend;
    static volatile CountDownLatch stallEntered;
    static volatile CountDownLatch stallRelease;
    static volatile boolean stallAfterSubmitted;
    static volatile CountDownLatch submittedEntered;
    static volatile CountDownLatch submittedRelease;
    static volatile CountDownLatch sentFrames;
    static volatile Context stallStartContext;
    static volatile CountDownLatch stallStartEntered;
    static volatile CountDownLatch stallStartRelease;
    static volatile boolean failStalledStart;
    static volatile Context stallCloseContext;
    static volatile CountDownLatch stallCloseEntered;
    static volatile CountDownLatch stallCloseRelease;
    // Simulate a peer that refuses large attachment frames but accepts text
    // and small files, without inspecting encrypted application content.
    static volatile boolean rejectLargePayloads;
    static volatile CountDownLatch largeRejected;
    static final CountDownLatch loss = new CountDownLatch(1);
    static final ConcurrentHashMap<String,String> IDENTITIES = new ConcurrentHashMap<>();
    private final Context context;
    private final String relation;
    private final Handler receiver;
    private String onion;
    public TorBackend(Context c,String relation,Handler h) {context=c;this.relation=relation;receiver=h;}
    // Simulation only: it does not enforce onion client authorization.
    public TorBackend(Context c,String relation,Handler h,String localPublic,String peerOnion,String peerPrivate) {this(c,relation,h);}
    public void setPeerAuth(String onion,String privateKey) { }
    static String prepareLocal(Context context,String relation) {
        return IDENTITIES.computeIfAbsent(context.getFilesDir().toString()+relation,
            ignored -> SyntheticOnions.create(COUNTER.getAndIncrement()));
    }
    public void start() throws Exception {
        if (stallStartContext == context) {
            stallStartEntered.countDown();
            if (!stallStartRelease.await(15, TimeUnit.SECONDS)) throw new Exception("start stall timeout");
            if (failStalledStart) throw new Exception("synthetic start failure");
        }
        onion = prepareLocal(context,relation);
        NETWORK.put(onion,this);
    }
    public String getOnion() throws java.io.IOException { if (onion == null) throw new java.io.IOException("offline"); return onion; }
    public static void deleteRelation(Context c, String relation) { IDENTITIES.remove(c.getFilesDir().toString() + relation); }
    public void close() {
        if (stallCloseContext == context) {
            stallCloseEntered.countDown();
            try { stallCloseRelease.await(15,TimeUnit.SECONDS); } catch(InterruptedException e) { Thread.currentThread().interrupt(); }
        }
        if (onion != null) NETWORK.remove(onion,this);
    }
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
        if (rejectLargePayloads && payload.length > 100000) {
            CountDownLatch rejected=largeRejected; if(rejected!=null) rejected.countDown();
            throw new Exception("unsupported frame");
        }
        if (stallNextSend) {
            stallNextSend = false;
            stallEntered.countDown();
            if (!stallRelease.await(10, TimeUnit.SECONDS)) throw new Exception("stall timeout");
        }
        TorBackend dest=NETWORK.get(host);
        if(dest==null) throw new Exception("offline");
        if(submitted!=null)submitted.run();
        if (submitted!=null && stallAfterSubmitted) {
            stallAfterSubmitted=false;
            submittedEntered.countDown();
            if (!submittedRelease.await(10,TimeUnit.SECONDS)) throw new Exception("submitted stall timeout");
        }
        JSONObject packet=new JSONObject(new String(payload,java.nio.charset.StandardCharsets.UTF_8));
        ReplyOverride override=replyOverride;
        if (override != null) {
            byte[] injected=override.reply(packet);
            if (injected != null) return injected;
        }
        CountDownLatch gate=barrier;
        if(gate!=null && "message".equals(packet.optString("kind"))) {
            gate.countDown(); if(!gate.await(5,TimeUnit.SECONDS)) throw new Exception("barrier timeout");
        }
        FutureTask<byte[]> task = new FutureTask<>(() -> dest.receiver.receive(payload));
        Thread thread=new Thread(task); thread.setDaemon(true); thread.start();
        byte[] result=task.get(5,TimeUnit.SECONDS);
        CountDownLatch sent=sentFrames; if(sent!=null) sent.countDown();
        java.util.function.Predicate<JSONObject> lossFilter=loseReplies;
        if(lossFilter!=null && lossFilter.test(packet)) throw new Exception("reply lost");
        if(loseNextReply && (loseCondition == null || loseCondition.test(packet))) { loseNextReply=false; loss.countDown(); throw new Exception("reply lost"); }
        return result;
    }
}
