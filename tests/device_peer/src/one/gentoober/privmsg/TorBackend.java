package one.gentoober.privmsg;
import android.content.Context;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Host-only adapter for real Linux Tor. NOT the Android JNI integration. */
public class TorBackend {
    interface Handler { byte[] receive(byte[] request) throws Exception; }
    static volatile boolean networkSuspended;
    static final java.util.Set<TorBackend> instances = ConcurrentHashMap.newKeySet();
    static final CountDownLatch lost = new CountDownLatch(1);
    static final AtomicBoolean dropNext = new AtomicBoolean(false);
    static volatile java.util.function.BooleanSupplier dropCondition;
    static final Object gate = new Object();
    static volatile boolean holdNetwork;
    static volatile String dropPayload;
    private final Context context; private final String relation; private final Handler receiver;
    private volatile boolean closed; private ServerSocket server; private Process tor; private int socks; private String onion;
    public TorBackend(Context c,String id,Handler h) {context=c;relation=id;receiver=h;}
    public void start() throws Exception {
        File root = new File(context.getFilesDir(),"tor-"+relation), data=new File(root,"data"), hidden=new File(root,"onion");
        if(!data.isDirectory() && !data.mkdirs()) throw new IOException("tor data");
        server = new ServerSocket(0,8,InetAddress.getByAddress(new byte[]{127,0,0,1}));
        try(ServerSocket reserve=new ServerSocket(0,1,InetAddress.getByAddress(new byte[]{127,0,0,1}))) { socks=reserve.getLocalPort(); }
        File config = new File(root,"torrc");
        try(FileWriter writer=new FileWriter(config)) {writer.write("SocksPort 127.0.0.1:"+socks+"\nDataDirectory "+data+"\nHiddenServiceDir "+hidden+"\nHiddenServiceVersion 3\nHiddenServicePort 80 127.0.0.1:"+server.getLocalPort()+"\nAvoidDiskWrites 1\nLog notice stdout\n");}
        tor=new ProcessBuilder("tor","-f",config.getAbsolutePath()).redirectErrorStream(true).start(); instances.add(this);
        CountDownLatch boot=new CountDownLatch(1);
        Thread reader=new Thread(() -> {try(BufferedReader input=new BufferedReader(new InputStreamReader(tor.getInputStream(),StandardCharsets.UTF_8))){String line;while((line=input.readLine())!=null){if(line.contains("Bootstrapped 100%")) boot.countDown();}}catch(IOException ignored){}});reader.setDaemon(true);reader.start();
        Thread listen=new Thread(() -> {while(!closed){try { Socket socket=server.accept();Thread worker=new Thread(() -> handle(socket));worker.setDaemon(true);worker.start(); }catch(IOException e){break;}}});listen.setDaemon(true);listen.start();
        if(!boot.await(180,TimeUnit.SECONDS)) { close(); throw new IOException("Tor bootstrap timeout"); }
        File hostname=new File(hidden,"hostname"); long deadline=System.currentTimeMillis()+10000;
        while(!hostname.isFile() && System.currentTimeMillis()<deadline) Thread.sleep(50);
        onion=Files.readString(hostname.toPath(),StandardCharsets.US_ASCII).trim();
        if(!onion.matches("[a-z2-7]{55}d\\.onion")) throw new IOException("bad onion");
    }
    private void handle(Socket s) { try(Socket socket=s){socket.setSoTimeout(20000);DataInputStream in=new DataInputStream(socket.getInputStream());int n=in.readInt();if(n<1||n>1024*1024)throw new IOException();byte[] body=new byte[n];in.readFully(body);byte[] reply=receiver.receive(body);DataOutputStream out=new DataOutputStream(socket.getOutputStream());out.writeInt(reply.length);out.write(reply);out.flush();}catch(Exception ignored){} }
    public String getOnion() throws java.io.IOException { if (onion == null) throw new java.io.IOException("offline"); return onion; }
    public byte[] send(String host,byte[] payload) throws Exception {
        if(!host.matches("[a-z2-7]{55}d\\.onion")||payload.length==0||payload.length>1024*1024)throw new IOException("invalid");
        synchronized (gate) {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(120);
            while (holdNetwork && System.nanoTime() < deadline) {
                try { gate.wait(1000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException("test interrupted"); }
            }
            if (holdNetwork) throw new IOException("test gate timeout");
        }
        try(Socket socket=new Socket()) {
            socket.connect(new InetSocketAddress(InetAddress.getByAddress(new byte[]{127,0,0,1}),socks),20000);socket.setSoTimeout(20000);
            DataInputStream in=new DataInputStream(socket.getInputStream());DataOutputStream out=new DataOutputStream(socket.getOutputStream());
            out.write(new byte[]{5,1,0});out.flush();if(in.readUnsignedByte()!=5||in.readUnsignedByte()!=0)throw new IOException("socks greeting");
            byte[] address=host.getBytes(StandardCharsets.US_ASCII);out.write(new byte[]{5,1,0,3,(byte)address.length});out.write(address);out.writeShort(80);out.flush();
            if(in.readUnsignedByte()!=5||in.readUnsignedByte()!=0||in.readUnsignedByte()!=0)throw new IOException("onion unavailable");
            int atyp=in.readUnsignedByte();int n=atyp==1?4:atyp==4?16:atyp==3?in.readUnsignedByte():-1;if(n<0)throw new IOException("socks response");byte[] skip=new byte[n];in.readFully(skip);in.readUnsignedShort();
            out.writeInt(payload.length);out.write(payload);out.flush();int len=in.readInt();if(len<1||len>1024*1024)throw new IOException("frame");byte[] answer=new byte[len];in.readFully(answer);
            boolean target = false;
            if (dropPayload != null) {
                try {
                    org.json.JSONObject packet = new org.json.JSONObject(new String(payload, StandardCharsets.UTF_8));
                    target = "__next_message__".equals(dropPayload) ? "message".equals(packet.optString("kind")) : dropPayload.equals(packet.optString("payload"));
                } catch (Exception ignored) { }
            }
            if(target && dropNext.compareAndSet(true,false)){lost.countDown();throw new IOException("synthetic lost receipt");}return answer;
        }
    }
    public static void deleteRelation(Context c,String id) { }
    public void close() { closed=true;try{if(server!=null)server.close();}catch(IOException ignored){} if(tor!=null){tor.destroy();try{if(!tor.waitFor(5,TimeUnit.SECONDS))tor.destroyForcibly();}catch(InterruptedException e){Thread.currentThread().interrupt();}}instances.remove(this); }
    public static void closeContext(Context context) { for(TorBackend b:instances.toArray(new TorBackend[0])) if(b.context==context) b.close(); }
    public static void closeAll(){ for(TorBackend b:instances.toArray(new TorBackend[0])) b.close(); }
}
