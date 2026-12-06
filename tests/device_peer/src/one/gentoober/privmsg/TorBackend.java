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
    private final String localPublic, initialPeerOnion, initialPeerPrivate;
    private volatile String authorizedPeer, authorizedKey;
    private File authDirectory;
    private volatile boolean closed; private ServerSocket server; private Process tor; private int socks; private String onion;
    public TorBackend(Context c,String id,Handler h) {this(c,id,h,null,null,null);}
    public TorBackend(Context c,String id,Handler h,String localPublic,String peerOnion,String peerPrivate) {
        context=c;relation=id;receiver=h;this.localPublic=localPublic;initialPeerOnion=peerOnion;initialPeerPrivate=peerPrivate;
    }
    private static void privateDirectory(File path) throws IOException {
        Files.createDirectories(path.toPath());
        Files.setPosixFilePermissions(path.toPath(),java.nio.file.attribute.PosixFilePermissions.fromString("rwx------"));
    }
    private static void privateFile(File path,String text) throws IOException {
        java.nio.file.Path temporary=Files.createTempFile(path.getParentFile().toPath(),"auth-",".tmp");
        try {
            Files.setPosixFilePermissions(temporary,java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"));
            Files.writeString(temporary,text,StandardCharsets.US_ASCII);
            Files.move(temporary,path.toPath(),java.nio.file.StandardCopyOption.ATOMIC_MOVE,java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } finally { Files.deleteIfExists(temporary); }
    }
    private void writePeerAuth(String host,String key) throws Exception {
        if(host==null || !host.matches("[a-z2-7]{55}d\\.onion") || key==null || !key.matches("[A-Z2-7]{51}[AQ]")) throw new IOException("auth invalid");
        privateFile(new File(authDirectory,"peer.auth_private"),host.substring(0,56)+":descriptor:x25519:"+key+"\n");
        authorizedPeer=host; authorizedKey=key;
    }
    public synchronized void setPeerAuth(String host,String key) throws Exception {
        if(localPublic==null) throw new IOException("auth unavailable");
        if(host!=null && host.equals(authorizedPeer) && key!=null && key.equals(authorizedKey)) return;
        writePeerAuth(host,key);
        if(tor!=null && tor.isAlive()) {
            Process hup=new ProcessBuilder("kill","-HUP",Long.toString(tor.pid())).start();
            if(!hup.waitFor(5,TimeUnit.SECONDS) || hup.exitValue()!=0) throw new IOException("auth reload failed");
            Thread.sleep(500);
        }
    }
    public void start() throws Exception {
        File root = new File(context.getFilesDir(),"tor-"+relation), data=new File(root,"data"), hidden=new File(root,"onion");
        privateDirectory(root); privateDirectory(data);
        if(localPublic!=null) {
            if(!localPublic.matches("[A-Z2-7]{51}[AQ]")) throw new IOException("auth invalid");
            privateDirectory(hidden); File clients=new File(hidden,"authorized_clients"); privateDirectory(clients);
            privateFile(new File(clients,"peer.auth"),"descriptor:x25519:"+localPublic+"\n");
            authDirectory=new File(root,"clients"); privateDirectory(authDirectory);
            if(initialPeerOnion!=null || initialPeerPrivate!=null) writePeerAuth(initialPeerOnion,initialPeerPrivate);
        }
        server = new ServerSocket(0,8,InetAddress.getByAddress(new byte[]{127,0,0,1}));
        try(ServerSocket reserve=new ServerSocket(0,1,InetAddress.getByAddress(new byte[]{127,0,0,1}))) { socks=reserve.getLocalPort(); }
        File config = new File(root,"torrc");
        try(FileWriter writer=new FileWriter(config)) {writer.write("SocksPort 127.0.0.1:"+socks+"\nDataDirectory "+data+"\n"+(authDirectory==null ? "" : "ClientOnionAuthDir "+authDirectory+"\n")+"HiddenServiceDir "+hidden+"\nHiddenServiceVersion 3\nHiddenServicePort 80 127.0.0.1:"+server.getLocalPort()+"\nAvoidDiskWrites 1\nLog notice stdout\n");}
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
        return send(host,payload,null);
    }
    public byte[] send(String host,byte[] payload,Runnable submitted) throws Exception {
        if(!host.matches("[a-z2-7]{55}d\\.onion")||payload.length==0||payload.length>1024*1024)throw new IOException("invalid");
        if(localPublic!=null && !host.equals(authorizedPeer)) throw new IOException("auth unavailable");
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
            out.writeInt(payload.length);out.write(payload);out.flush();if(submitted!=null)submitted.run();int len=in.readInt();if(len<1||len>1024*1024)throw new IOException("frame");byte[] answer=new byte[len];in.readFully(answer);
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
