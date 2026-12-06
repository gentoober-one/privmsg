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
    // Host fixture only: retirement prevents an obsolete AndroidBackend from
    // recreating Tor after the simulated process has been stopped.
    static final java.util.Set<Context> retiredContexts = ConcurrentHashMap.newKeySet();
    static final CountDownLatch lost = new CountDownLatch(1);
    static final AtomicBoolean dropNext = new AtomicBoolean(false);
    static volatile java.util.function.BooleanSupplier dropCondition;
    // Only elapsed times and generic transport stages are emitted. The trace
    // never includes an onion, message ID, ciphertext, key, or content.
    private static volatile long restartTraceStart;
    static void beginRestartTrace() { restartTraceStart=System.nanoTime(); }
    static void endRestartTrace() { restartTraceStart=0; }
    static void trace(String stage) {
        long start=restartTraceStart;
        if(start!=0) System.out.println("Tor real: diagnóstico t=" + TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start) + " ms: " + stage);
    }
    private final Context context; private final String relation; private final Handler receiver;
    private volatile boolean closed; private ServerSocket server; private Process tor; private int socks; private String onion;
    private final java.util.Set<Socket> clients = ConcurrentHashMap.newKeySet();
    private final Object handlersLock = new Object();
    private int handlers;
    private String label() { return "a".equals(context.getFilesDir().getName()) ? "emissor" : "destinatário"; }
    public TorBackend(Context c,String id,Handler h) {context=c;relation=id;receiver=h;}
    public void start() throws Exception {
        synchronized(context) {
        if(retiredContexts.contains(context)) throw new IOException("context retired");
        File root = new File(context.getFilesDir(),"tor-"+relation), data=new File(root,"data"), hidden=new File(root,"onion");
        if(!data.isDirectory() && !data.mkdirs()) throw new IOException("tor data");
        server = new ServerSocket(0,8,InetAddress.getByAddress(new byte[]{127,0,0,1}));
        try(ServerSocket reserve=new ServerSocket(0,1,InetAddress.getByAddress(new byte[]{127,0,0,1}))) { socks=reserve.getLocalPort(); }
        File config = new File(root,"torrc");
        try(FileWriter writer=new FileWriter(config)) {writer.write("SocksPort 127.0.0.1:"+socks+"\nDataDirectory "+data+"\nHiddenServiceDir "+hidden+"\nHiddenServiceVersion 3\nHiddenServicePort 80 127.0.0.1:"+server.getLocalPort()+"\nAvoidDiskWrites 1\nLog info stdout\n");}
        tor=new ProcessBuilder("tor","-f",config.getAbsolutePath()).redirectErrorStream(true).start(); instances.add(this);
        CountDownLatch boot=new CountDownLatch(1);
        Thread reader=new Thread(() -> {try(BufferedReader input=new BufferedReader(new InputStreamReader(tor.getInputStream(),StandardCharsets.UTF_8))){
            String line; boolean uploadReported=false;
            while((line=input.readLine())!=null){
                if(line.contains("Bootstrapped 100%")) { System.out.println("Tor real: bootstrap do " + label() + " concluído"); if("destinatário".equals(label())) trace("bootstrap do destinatário concluído"); boot.countDown(); }
                // Never emit raw Tor logs: they can contain addresses and IDs.
                if(!uploadReported && (line.contains("Uploaded hidden service descriptor (status 200") || line.contains("Uploading hidden service descriptor: finished with status 200"))) {
                    System.out.println("Tor real: publicação do serviço do " + label() + " confirmada"); if("destinatário".equals(label())) trace("descritor do destinatário publicado; acessibilidade ainda não comprovada"); uploadReported=true;
                }
            }
        }catch(IOException ignored){}});reader.setDaemon(true);reader.start();
        Thread listen=new Thread(() -> {while(!closed){try {
            Socket socket=server.accept();
            synchronized(handlersLock) {
                if(closed) { socket.close(); continue; }
                clients.add(socket); handlers++;
            }
            Thread worker=new Thread(() -> {
                try { handle(socket); }
                finally { synchronized(handlersLock) { clients.remove(socket); handlers--; handlersLock.notifyAll(); } }
            });worker.setDaemon(true);worker.start();
        }catch(IOException e){break;}}});listen.setDaemon(true);listen.start();
        if(!boot.await(180,TimeUnit.SECONDS)) { close(); throw new IOException("Tor bootstrap timeout"); }
        File hostname=new File(hidden,"hostname"); long deadline=System.currentTimeMillis()+10000;
        while(!hostname.isFile() && System.currentTimeMillis()<deadline) Thread.sleep(50);
        onion=Files.readString(hostname.toPath(),StandardCharsets.US_ASCII).trim();
        if(!onion.matches("[a-z2-7]{55}d\\.onion")) throw new IOException("bad onion");
        }
    }
    private void handle(Socket s) { try(Socket socket=s){socket.setSoTimeout(20000);DataInputStream in=new DataInputStream(socket.getInputStream());int n=in.readInt();if(n<1||n>262144)throw new IOException();byte[] body=new byte[n];in.readFully(body);if("destinatário".equals(label()))trace("listener do destinatário recebeu quadro");byte[] reply=receiver.receive(body);if("destinatário".equals(label()))trace("destinatário processou quadro e preparou resposta cifrada");DataOutputStream out=new DataOutputStream(socket.getOutputStream());out.writeInt(reply.length);out.write(reply);out.flush();}catch(Exception ignored){} }
    public String getOnion() throws java.io.IOException { if (closed || tor==null || !tor.isAlive() || onion == null) throw new java.io.IOException("offline"); return onion; }
    public byte[] send(String host,byte[] payload) throws Exception {
        return send(host,payload,null);
    }
    public byte[] send(String host,byte[] payload,Runnable submitted) throws Exception {
        if(!host.matches("[a-z2-7]{55}d\\.onion")||payload.length==0||payload.length>262144)throw new IOException("invalid");
        if("emissor".equals(label())) trace("emissor iniciou tentativa da fila");
        String phase="conexão local com proxy";
        try(Socket socket=new Socket()) {
            socket.connect(new InetSocketAddress(InetAddress.getByAddress(new byte[]{127,0,0,1}),socks),20000);socket.setSoTimeout(20000);
            DataInputStream in=new DataInputStream(socket.getInputStream());DataOutputStream out=new DataOutputStream(socket.getOutputStream());
            phase="negociação SOCKS";
            out.write(new byte[]{5,1,0});out.flush();if(in.readUnsignedByte()!=5||in.readUnsignedByte()!=0)throw new IOException("socks greeting");
            byte[] address=host.getBytes(StandardCharsets.US_ASCII);out.write(new byte[]{5,1,0,3,(byte)address.length});out.write(address);out.writeShort(80);out.flush();
            phase="estabelecimento do circuito onion";
            if(in.readUnsignedByte()!=5||in.readUnsignedByte()!=0||in.readUnsignedByte()!=0)throw new IOException("onion unavailable");
            int atyp=in.readUnsignedByte();int n=atyp==1?4:atyp==4?16:atyp==3?in.readUnsignedByte():-1;if(n<0)throw new IOException("socks response");byte[] skip=new byte[n];in.readFully(skip);in.readUnsignedShort();
            if("emissor".equals(label())) trace("circuito SOCKS/onion estabelecido");
            phase="resposta do destinatário";
            out.writeInt(payload.length);out.write(payload);out.flush();if(submitted!=null)submitted.run();int len=in.readInt();if(len<1||len>262144)throw new IOException("frame");byte[] answer=new byte[len];in.readFully(answer);
            if("emissor".equals(label())) trace("resposta cifrada recebida, ainda não validada");
            if(dropNext.get() && (dropCondition == null || dropCondition.getAsBoolean()) && dropNext.compareAndSet(true,false)){lost.countDown();throw new IOException("synthetic lost receipt");}return answer;
        } catch(Exception error) {
            String category=error instanceof SocketTimeoutException ? "tempo de socket" :
                error instanceof EOFException ? "conexão encerrada" :
                "synthetic lost receipt".equals(error.getMessage()) ? "recibo descartado no ensaio" :
                "onion unavailable".equals(error.getMessage()) ? "onion indisponível" : "falha de transporte";
            System.out.println("Tor real: tentativa do " + label() + ": " + category);
            if("emissor".equals(label())) trace("tentativa terminou: " + category + " em " + phase);
            throw error;
        }
    }
    public static void deleteRelation(Context c,String id) { }
    public void close() {
        synchronized(handlersLock) { closed=true; }
        try{if(server!=null)server.close();}catch(IOException ignored){}
        for(Socket client:clients.toArray(new Socket[0]))try{client.close();}catch(IOException ignored){}
        if(tor!=null){tor.destroy();try{if(!tor.waitFor(5,TimeUnit.SECONDS))tor.destroyForcibly();}catch(InterruptedException e){Thread.currentThread().interrupt();}}
        // Wait for fixture callbacks to finish, so a retired backend cannot
        // mutate the shared synthetic store after its replacement is opened.
        synchronized(handlersLock) {
            long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(90);
            while(handlers!=0 && System.nanoTime()-deadline<0)try{handlersLock.wait(200);}catch(InterruptedException e){Thread.currentThread().interrupt();break;}
            if(handlers!=0)throw new IllegalStateException("callbacks still active");
        }
        instances.remove(this);
    }
    public static void closeContext(Context context) {
        synchronized(context) {
            retiredContexts.add(context);
            for(TorBackend b:instances.toArray(new TorBackend[0])) if(b.context==context) b.close();
        }
    }
    public static void closeAll(){ for(TorBackend b:instances.toArray(new TorBackend[0])) b.close(); }
}
