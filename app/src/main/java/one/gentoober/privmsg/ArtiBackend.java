package one.gentoober.privmsg;

import android.content.Context;
import android.system.Os;
import android.system.OsConstants;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.*;
import java.util.concurrent.Semaphore;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Arti onion-only transport. Identity and all operations are per relation;
 * one supervised process is shared. Never run start/send on the main thread. */
public final class ArtiBackend implements AutoCloseable {
    public interface Handler { byte[] receive(byte[] request) throws Exception; }
    private static final Object LOCK = new Object();
    private static final int MAX_FRAME=1024*1024, TIMEOUT=20000;
    // Reaching an onion service (descriptor fetch, introduction and rendezvous)
    // often exceeds 20 s on mobile, especially right after publication. Closing
    // the SOCKS stream earlier discards the circuit being built and the retry
    // starts from scratch. The reply may need GnuPG work on the peer (join),
    // so it gets its own budget, kept below the peer's 60 s connection deadline.
    private static final int ONION_CONNECT_TIMEOUT=60000, RESPONSE_TIMEOUT=50000;
    // Bound the complete inbound exchange, not just each individual read. Allow
    // time for a Tor stream to carry an attachment part and a GnuPG response.
    private static final long CONNECTION_DEADLINE_MS=60000;
    private static final byte[] LOOPBACK={127,0,0,1};
    private static final Semaphore GLOBAL_SLOTS=new Semaphore(16);
    // No queue: overload closes the incoming socket instead of accumulating
    // requests. The pool is shared, while each relationship keeps its own cap.
    private static final ThreadPoolExecutor CONNECTIONS=new ThreadPoolExecutor(
        0,16,60,TimeUnit.SECONDS,new SynchronousQueue<Runnable>(),task->{
            Thread thread=new Thread(task,"privmsg-arti-connection");thread.setDaemon(true);return thread;
        },new ThreadPoolExecutor.AbortPolicy());
    private static final ScheduledThreadPoolExecutor DEADLINES=new ScheduledThreadPoolExecutor(1,task->{
        Thread thread=new Thread(task,"privmsg-arti-deadline");thread.setDaemon(true);return thread;
    });
    static { DEADLINES.setRemoveOnCancelPolicy(true); }
    private static final LinkedHashMap<String,ArtiBackend> RELATIONS=new LinkedHashMap<>();
    private static final Set<String> KNOWN=new HashSet<>();
    // Status reads must not wait for the transport lock while another onion
    // service is starting. Mutations remain serialized by LOCK.
    private static final Set<String> UNUSABLE=java.util.concurrent.ConcurrentHashMap.newKeySet();
    // A legacy validation can fail for a transient process/IO error; retry at
    // most once per app process to avoid cycling other contacts indefinitely.
    private static final Map<String,Long> RETRY_VALIDATION=new HashMap<>();
    private static final long VALIDATION_RETRY_DELAY_NANOS=TimeUnit.SECONDS.toNanos(60);
    private static final LinkedHashMap<String,File> LEGACY=new LinkedHashMap<>();
    private static Context app;
    private static File root,state,cache,conf,portFile,binary,supervisor,lockFile,clientAuthDir;
    private static volatile RuntimeState runtime;
    private final Context context;
    private final String relation;
    private final Handler handler;
    private final String localAuthPublic;
    private String peerAuthOnion, peerAuthPrivate;
    private final long connectionDeadlineMs;
    private final String isolationToken=randomToken();
    private final Semaphore slots=new Semaphore(8);
    private final Set<Socket> sockets=Collections.synchronizedSet(new HashSet<Socket>());
    private volatile boolean closed;
    private volatile String onion;
    private ServerSocket listener;

    private static final class RuntimeState {
        final Process process;
        final Map<String,Integer> identities=new HashMap<>();
        final Set<String> failures=new HashSet<>();
        volatile int childPid;
        int reloads;
        boolean bootstrapped;
        volatile int socksPort;
        RuntimeState(Process process) { this.process=process; }
    }
    public ArtiBackend(Context context,String relation,Handler handler) {
        this(context,relation,handler,CONNECTION_DEADLINE_MS,null,null,null);
    }
    // Package-private deadline override keeps slow-client tests fast; production
    // always uses the public constructor and its fixed deadline.
    ArtiBackend(Context context,String relation,Handler handler,long deadlineMs) {
        this(context,relation,handler,deadlineMs,null,null,null);
    }
    /** Restricted discovery is opt-in per relation; existing v1 contacts remain unchanged. */
    public ArtiBackend(Context context,String relation,Handler handler,String localPublic,String peerOnion,String peerPrivate) {
        this(context,relation,handler,CONNECTION_DEADLINE_MS,localPublic,peerOnion,peerPrivate);
    }
    private ArtiBackend(Context context,String relation,Handler handler,long deadlineMs,String localPublic,String peerOnion,String peerPrivate) {
        if(context==null || handler==null || !validId(relation) || deadlineMs<=0 ||
           (localPublic!=null && !validAuthKey(localPublic)) ||
           ((peerOnion==null)!=(peerPrivate==null)) ||
           (peerOnion!=null && (localPublic==null || !validOnion(peerOnion) || !validAuthKey(peerPrivate))))
            throw new IllegalArgumentException("Relação inválida");
        this.context=context.getApplicationContext();this.relation=relation;this.handler=handler;this.connectionDeadlineMs=deadlineMs;
        this.localAuthPublic=localPublic;this.peerAuthOnion=peerOnion;this.peerAuthPrivate=peerPrivate;
    }
    private static String randomToken() {
        byte[] value=new byte[32];new java.security.SecureRandom().nextBytes(value);StringBuilder out=new StringBuilder();
        for(byte b:value)out.append(String.format(java.util.Locale.ROOT,"%02x",b & 255));return out.toString();
    }
    private static boolean validId(String id) {return id!=null && id.matches("[a-f0-9]{64}");}
    private static boolean validOnion(String host) {return OnionAddress.valid(host);}
    private static boolean validAuthKey(String value) {return value!=null && value.matches("[A-Z2-7]{51}[AQ]");}

    private static String base32(byte[] bytes,int offset,int length) {
        final char[] alphabet="ABCDEFGHIJKLMNOPQRSTUVWXYZ234567".toCharArray();
        StringBuilder out=new StringBuilder((length*8+4)/5);int bits=0,acc=0;
        for(int i=0;i<length;i++) {
            acc=(acc<<8)|(bytes[offset+i]&255);bits+=8;
            while(bits>=5){bits-=5;out.append(alphabet[(acc>>>bits)&31]);}
        }
        if(bits>0)out.append(alphabet[(acc<<(5-bits))&31]);
        return out.toString();
    }
    /** Generate a fresh discovery keypair without placing secrets in argv or logs. */
    public static String[] generateClientAuth(Context context) throws IOException {
        if(context==null)throw new IOException("Contexto indisponível");
        File helper=new File(context.getApplicationInfo().nativeLibraryDir,"libonion-auth.so");
        Process process=new ProcessBuilder(helper.getAbsolutePath()).redirectError(new File("/dev/null")).start();
        byte[] material=new byte[65];
        try {
            boolean done;
            try { done=process.waitFor(30,TimeUnit.SECONDS); }
            catch(InterruptedException e){Thread.currentThread().interrupt();throw new IOException("Operação interrompida",e);}
            if(!done){process.destroyForcibly();throw new IOException("Geração de chave indisponível");}
            if(process.exitValue()!=0)throw new IOException("Geração de chave indisponível");
            int used=0,n;
            try(InputStream in=process.getInputStream()) {
                while(used<material.length && (n=in.read(material,used,material.length-used))!=-1)used+=n;
            }
            if(used!=64)throw new IOException("Chave inválida");
            return new String[]{base32(material,0,32),base32(material,32,32)};
        } finally { Arrays.fill(material,(byte)0);if(process.isAlive())process.destroyForcibly(); }
    }

    // Arti's CLI C Tor keystore consumes regular files on demand. These files
    // are private app data, not a replacement for the Keystore-encrypted state;
    // flash storage may retain deleted blocks. See the documented limitation.
    private static void cleanupClientAuth() throws IOException {
        File[] files=clientAuthDir.listFiles();if(files==null)throw new IOException("Armazenamento indisponível");
        boolean changed=false;
        for(File f:files) {
            if(!f.getName().matches("(?:[a-f0-9]{64}\\.auth_private|auth-[A-Za-z0-9-]+\\.new)"))
                throw new IOException("Arquivo de autorização inválido");
            if(Files.isDirectory(f.toPath(),java.nio.file.LinkOption.NOFOLLOW_LINKS))throw new IOException("Arquivo de autorização inválido");
            changed|=Files.deleteIfExists(f.toPath());
        }
        if(changed)DirectorySync.sync(clientAuthDir);
    }
    private static void removeClientAuth(String id) throws IOException {
        if(clientAuthDir==null)return;
        if(Files.deleteIfExists(new File(clientAuthDir,id+".auth_private").toPath()))DirectorySync.sync(clientAuthDir);
    }
    private boolean clientAuthMatches(String peer,String secret) throws IOException {
        File target=new File(clientAuthDir,relation+".auth_private");
        if(!Files.isRegularFile(target.toPath(),java.nio.file.LinkOption.NOFOLLOW_LINKS) || target.length()>256)return false;
        byte[] wanted=(peer.substring(0,56)+":descriptor:x25519:"+secret+"\n").getBytes(StandardCharsets.US_ASCII);
        byte[] existing=null;
        try { existing=Files.readAllBytes(target.toPath());return java.security.MessageDigest.isEqual(wanted,existing); }
        finally { Arrays.fill(wanted,(byte)0);if(existing!=null)Arrays.fill(existing,(byte)0); }
    }
    private void writeClientAuth(String peer,String secret) throws IOException {
        if(!validOnion(peer)||!validAuthKey(secret)||clientAuthDir==null)throw new IOException("Autorização inválida");
        File target=new File(clientAuthDir,relation+".auth_private");
        File temporary=File.createTempFile("auth-",".new",clientAuthDir);
        try {
            try { Os.chmod(temporary.getAbsolutePath(),0600); }
            catch(android.system.ErrnoException e){throw new IOException("Autorização indisponível",e);}
            byte[] content=(peer.substring(0,56)+":descriptor:x25519:"+secret+"\n").getBytes(StandardCharsets.US_ASCII);
            try(FileOutputStream out=new FileOutputStream(temporary)){out.write(content);out.getFD().sync();}
            finally { Arrays.fill(content,(byte)0); }
            Files.move(temporary.toPath(),target.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            DirectorySync.sync(clientAuthDir);
        } finally { Files.deleteIfExists(temporary.toPath()); }
    }
    /** Provision a verified peer credential without restarting the shared Arti process. */
    public void setPeerAuth(String peer,String secret) throws IOException {
        synchronized(LOCK) {
            if(localAuthPublic==null||closed||RELATIONS.get(relation)!=this||!processAlive(runtime)||!validOnion(peer)||!validAuthKey(secret))
                throw new IOException("Autorização indisponível");
            if(peerAuthOnion!=null && (!peerAuthOnion.equals(peer)||!peerAuthPrivate.equals(secret)))throw new IOException("Autorização alterada");
            for(ArtiBackend other:RELATIONS.values())if(other!=this && peer.equals(other.peerAuthOnion))throw new IOException("Destino já utilizado");
            if(peerAuthOnion!=null && clientAuthMatches(peer,secret))return;
            writeClientAuth(peer,secret);peerAuthOnion=peer;peerAuthPrivate=secret;
        }
    }
    private static void privateDir(File dir) throws IOException {
        try {
            if(!dir.exists() && !dir.mkdirs())throw new IOException("Diretório indisponível");
            if(!OsConstants.S_ISDIR(Os.lstat(dir.getAbsolutePath()).st_mode))throw new IOException("Diretório inválido");
            Os.chmod(dir.getAbsolutePath(),0700);
            if((Os.lstat(dir.getAbsolutePath()).st_mode & 0777)!=0700)throw new IOException("Diretório inseguro");
        } catch(android.system.ErrnoException e){throw new IOException("Diretório indisponível",e);}
    }
    /** Register every persisted contact before starting any service. This ensures
     * the running Arti KeyMgr sees all existing C Tor keystores at construction. */
    public static void registerKnownRelations(Context context,Collection<String> ids) throws IOException {
        synchronized(LOCK){
            if(context==null || ids==null)throw new IOException("Relações inválidas");
            Context c=context.getApplicationContext();
            if(app!=null && !app.getFilesDir().equals(c.getFilesDir()))throw new IOException("Contexto incompatível");
            if(runtime!=null && runtime.process.isAlive())throw new IOException("Arti já está ativo");
            app=c;KNOWN.clear();UNUSABLE.clear();RETRY_VALIDATION.clear();LEGACY.clear();
            root=c.getDir("privmsg-arti",Context.MODE_PRIVATE);privateDir(root);
            state=new File(root,"state");cache=new File(root,"cache");privateDir(state);privateDir(cache);
            clientAuthDir=new File(root,"client-auth");privateDir(clientAuthDir);
            conf=new File(root,"active.toml");
            binary=new File(c.getApplicationInfo().nativeLibraryDir,"libarti.so");
            supervisor=new File(c.getApplicationInfo().nativeLibraryDir,"libarti-supervisor.so");lockFile=new File(root,"runtime.lock");
            try(StateLock ignored=new StateLock()) { cleanupOrphanValidations(); cleanupClientAuth(); for(String id:ids){
                if(!validId(id))throw new IOException("Relação inválida");
                KNOWN.add(id);
                File legacy=c.getDir("onion-"+id,Context.MODE_PRIVATE);
                File host=new File(legacy,"hostname"), key=new File(legacy,"hs_ed25519_secret_key");
                File nativeKey=new File(state,"keystore/hss/"+id+"/ks_hs_id.ed25519_expanded_private");
                if(host.isFile() && key.isFile()){
                    privateDir(legacy);
                    if(nativeKey.exists()) UNUSABLE.add(id);
                    else {
                        try { validateLegacy(id,legacy); LEGACY.put(id,legacy); }
                        catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); throw new IOException("Validação interrompida",interrupted); }
                        catch (Exception invalid) { UNUSABLE.add(id); RETRY_VALIDATION.put(id,System.nanoTime()+VALIDATION_RETRY_DELAY_NANOS); }
                    }
                }else if(host.exists()||key.exists()||!Files.isRegularFile(nativeKey.toPath(),java.nio.file.LinkOption.NOFOLLOW_LINKS))UNUSABLE.add(id);
            }}
        }
    }
    /** Exclusive fcntl lock is also held by the supervisor across exec. */
    private static final class StateLock implements AutoCloseable {
        private final java.nio.channels.FileChannel channel;
        private final java.nio.channels.FileLock lock;
        StateLock() throws IOException {
            java.nio.channels.FileChannel c=java.nio.channels.FileChannel.open(lockFile.toPath(),java.nio.file.StandardOpenOption.CREATE,java.nio.file.StandardOpenOption.WRITE,java.nio.file.LinkOption.NOFOLLOW_LINKS);
            java.nio.channels.FileLock l=null;
            try { l=c.tryLock();if(l==null)throw new IOException("Arti ainda está ativo"); }
            catch(java.nio.channels.OverlappingFileLockException e){c.close();throw new IOException("Arti ainda está ativo",e);}
            catch(IOException e){c.close();throw e;}
            channel=c;lock=l;
        }
        public void close() throws IOException {try{lock.release();}finally{channel.close();}}
    }
    /** Only called while holding the process-wide exclusive state lock. */
    private static void cleanupOrphanValidations() throws IOException {
        File[] children=root.listFiles();if(children==null)throw new IOException("Armazenamento indisponível");
        boolean changed=false;
        for(File child:children){
            if(!child.getName().matches("validate-[a-zA-Z0-9_-]{1,128}"))continue;
            if(Files.isSymbolicLink(child.toPath()) || Files.isDirectory(child.toPath(),java.nio.file.LinkOption.NOFOLLOW_LINKS)){
                deleteTree(child);changed=true;
            }
        }
        if(changed)DirectorySync.sync(root);
    }
    /** Whether a persisted relation needs identity verification or recovery. */
    public static boolean identityUnavailable(String id) {
        return validId(id) && UNUSABLE.contains(id);
    }
    private static void retryLegacyValidation(String id) throws Exception {
        Long after=RETRY_VALIDATION.get(id);
        if(after==null || System.nanoTime()-after<0)throw new IOException("Identidade local indisponível");
        // No other process may use either keystore while ctor-migrate runs.
        if(runtime!=null || !RELATIONS.isEmpty())stopAll();
        StateLock guard;
        try { guard=new StateLock(); }
        catch(IOException busy) { RETRY_VALIDATION.put(id,System.nanoTime()+VALIDATION_RETRY_DELAY_NANOS); throw busy; }
        try(StateLock ignored=guard) {
            cleanupOrphanValidations();
            // Consume the one automatic retry even on validation failure.
            RETRY_VALIDATION.remove(id);
            File legacy=app.getDir("onion-"+id,Context.MODE_PRIVATE);
            try { validateLegacy(id,legacy); }
            catch(InterruptedException interrupted) {
                RETRY_VALIDATION.put(id,System.nanoTime()+VALIDATION_RETRY_DELAY_NANOS);
                Thread.currentThread().interrupt();throw interrupted;
            }
            LEGACY.put(id,legacy);UNUSABLE.remove(id);
        }
    }
    private static String esc(File file) throws IOException {
        String path=file.getAbsolutePath();
        if(path.indexOf('\n')>=0||path.indexOf('\r')>=0||path.indexOf('\0')>=0)throw new IOException("Caminho inválido");
        return path.replace("\\","\\\\").replace("\"","\\\"");
    }
    private static String config(Map<String,ArtiBackend> relations,File portInfo) throws IOException {
        StringBuilder out=new StringBuilder();
        out.append("[storage]\nstate_dir=\"").append(esc(state)).append("\"\ncache_dir=\"").append(esc(cache)).append("\"\nport_info_file=\"").append(esc(portInfo)).append("\"\n")
           .append("[proxy]\nsocks_listen=\"127.0.0.1:auto\"\ndns_listen=[]\n[address_filter]\nallow_onion_addrs=true\n[logging]\nconsole=\"info\"\n");
        // Installed once at startup: Arti reads client keys on demand, so a
        // validated join can add a key without restarting other relations.
        out.append("[[storage.keystore.ctor.clients]]\nid=\"privmsg-clients\"\npath=\"").append(esc(clientAuthDir)).append("\"\n");
        for(Map.Entry<String,File> e:LEGACY.entrySet())out.append("[storage.keystore.ctor.services.\"").append(e.getKey()).append("\"]\npath=\"").append(esc(e.getValue())).append("\"\nid=\"legacy-").append(e.getKey()).append("\"\n");
        for(ArtiBackend b:relations.values()) {
            out.append("[onion_services.\"").append(b.relation).append("\"]\nproxy_ports=[[\"80\",\"127.0.0.1:").append(b.listener.getLocalPort()).append("\"]]\n")
            // Closing an overloaded rendezvous circuit complements the local
            // connection cap. Intro limits are a request to the intro relay;
            // Arti itself does not enforce them.
            .append("max_concurrent_streams_per_circuit=8\nrate_limit_at_intro=[25,200]\n");
            if(b.localAuthPublic!=null)out.append("[onion_services.\"").append(b.relation).append("\".restricted_discovery]\nenabled=true\n")
                .append("[onion_services.\"").append(b.relation).append("\".restricted_discovery.static_keys]\npeer=\"descriptor:x25519:").append(b.localAuthPublic).append("\"\n");
        }
        return out.toString();
    }
    private static void writeAtomically(File target,String value) throws IOException {
        File tmp=File.createTempFile("config-", ".tmp",root);
        try {
            try(FileOutputStream out=new FileOutputStream(tmp)){out.write(value.getBytes(StandardCharsets.UTF_8));out.getFD().sync();}
            Files.move(tmp.toPath(),target.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            DirectorySync.sync(root);
        } finally { Files.deleteIfExists(tmp.toPath()); }
    }
    private static void monitor(final RuntimeState r){
        Thread t=new Thread(()->{
            try(Reader in=new InputStreamReader(r.process.getInputStream(),StandardCharsets.UTF_8)){
                StringBuilder line=new StringBuilder(); int ch;
                while((ch=in.read())!=-1){
                    if(ch=='\n'){
                        String s=line.toString();line.setLength(0);
                        synchronized(r){
                            if(r.childPid==0) r.childPid=supervisorPid(s);
                            if(s.contains("Sufficiently bootstrapped; proxy now functional."))r.bootstrapped=true;
                            if(s.contains("Successfully reloaded configuration."))r.reloads++;
                            java.util.regex.Matcher id=java.util.regex.Pattern.compile("Using existing identity for service ([a-f0-9]{64}):").matcher(s);
                            if(id.find()){String value=id.group(1);r.identities.put(value,r.identities.getOrDefault(value,0)+1);}
                            java.util.regex.Matcher fail=java.util.regex.Pattern.compile("Unable to launch onion service ([a-f0-9]{64})(?:[^a-f0-9]|$)").matcher(s);
                            if(fail.find())r.failures.add(fail.group(1));
                            r.notifyAll();
                        }
                    }else if(line.length()<4096)line.append((char)ch);
                }
            }catch(IOException ignored){}finally{synchronized(r){r.notifyAll();}}
        },"privmsg-arti-monitor");t.setDaemon(true);t.start();
    }
    static int supervisorPid(String line) {
        final String prefix="privmsg-child ";
        if(!line.startsWith(prefix)) return 0;
        String pid=line.substring(prefix.length());
        return pid.matches("[1-9][0-9]{0,6}") ? Integer.parseInt(pid) : 0;
    }
    private static void reloadRuntime(RuntimeState r) throws IOException, android.system.ErrnoException {
        if(r.childPid<=1 || !processAlive(r)) throw new IOException("Arti indisponível");
        Os.kill(r.childPid,OsConstants.SIGHUP);
    }
    private static boolean processAlive(RuntimeState r){return r!=null&&r.process.isAlive();}
    // The upstream reload can report overall success even if any service failed.
    // The caller holds LOCK and the runtime monitor while inspecting the set.
    static boolean anyActiveFailure(Set<String> failed, Collection<String> active) {
        for (String id : active) if (failed.contains(id)) return true;
        return false;
    }
    private static int portInfo(File f) throws Exception {
        if(!f.isFile()||f.length()>8192) return 0;
        String raw=new String(Files.readAllBytes(f.toPath()),StandardCharsets.UTF_8);
        JSONArray entries=new JSONObject(raw).getJSONArray("ports");int port=0;
        for(int i=0;i<entries.length();i++){
            JSONObject entry=entries.getJSONObject(i);
            if(!"socks".equals(entry.optString("protocol")))continue;
            String a=entry.optString("address");if(port!=0||!a.matches("inet:127\\.0\\.0\\.1:[0-9]{1,5}"))throw new IOException("Proxy inválido");
            port=Integer.parseInt(a.substring(a.lastIndexOf(':')+1));if(port<1||port>65535)throw new IOException("Proxy inválido");
        }
        return port;
    }
    private static void checkSocks(int port) throws IOException {
        try(Socket socket=new Socket()){
            socket.connect(new InetSocketAddress(InetAddress.getByAddress(LOOPBACK),port),3000);socket.setSoTimeout(3000);
            DataOutputStream out=new DataOutputStream(socket.getOutputStream());DataInputStream in=new DataInputStream(socket.getInputStream());
            out.write(new byte[]{5,1,0});out.flush();if(in.readUnsignedByte()!=5||in.readUnsignedByte()!=0)throw new IOException("Proxy inválido");
        }
    }
    // Wait for native helpers to exit before releasing StateLock or deleting a
    // temporary keystore, even if the Android worker was interrupted.
    private static int awaitCommand(Process p) throws Exception {
        try {
            if(!p.waitFor(45,TimeUnit.SECONDS))throw new IOException("Identidade indisponível");
            return p.exitValue();
        } catch(InterruptedException interrupted) {
            Thread.currentThread().interrupt();throw interrupted;
        } finally {
            if(p.isAlive()) {
                p.destroyForcibly();boolean interrupted=Thread.interrupted();
                for(;;)try{p.waitFor();break;}catch(InterruptedException ignored){interrupted=true;}
                if(interrupted)Thread.currentThread().interrupt();
            }
        }
    }
    private static String hss(File config,String id,boolean generate) throws Exception {
        List<String> args=new ArrayList<>(Arrays.asList(supervisor.getAbsolutePath(),"-",binary.getAbsolutePath(),"-c",config.getAbsolutePath(),"hss","-n",id,"onion-address"));
        if(generate){args.add("--generate");args.add("if-needed");}
        Process p=new ProcessBuilder(args).redirectError(new File("/dev/null")).start();
        int exit=awaitCommand(p);
        byte[] b;
        try(InputStream in=p.getInputStream()){ByteArrayOutputStream data=new ByteArrayOutputStream();byte[] block=new byte[128];int n;while((n=in.read(block))!=-1){if(data.size()+n>1024)throw new IOException("Identidade inválida");data.write(block,0,n);}b=data.toByteArray();}
        String value=new String(b,StandardCharsets.US_ASCII).trim();
        if(exit!=0 || !validOnion(value))throw new IOException("Identidade indisponível");return value;
    }
    /** Create a new service identity without starting a Tor connection. */
    public static String createLocalIdentity(Context context,String id) throws Exception {
        synchronized(LOCK) {
            if(context==null || app==null || !app.getFilesDir().equals(context.getApplicationContext().getFilesDir())
                    || !validId(id) || KNOWN.contains(id) || RELATIONS.containsKey(id))
                throw new IOException("Relação indisponível");
            if ((runtime != null && !processAlive(runtime)) || (runtime == null && !RELATIONS.isEmpty())) stopAll();
            File staged=File.createTempFile("identity-", ".toml",root);
            try {
                String config="[storage]\nstate_dir=\""+esc(state)+"\"\ncache_dir=\""+esc(cache)+"\"\n"
                    +"[proxy]\nsocks_listen=[]\ndns_listen=[]\n[logging]\nconsole=\"error\"\n"
                    +"[onion_services.\""+id+"\"]\nproxy_ports=[[\"*\",\"destroy\"]]\n";
                writeAtomically(staged,config);
                String address;
                if(RELATIONS.isEmpty()) { try(StateLock ignored=new StateLock()) { address=hss(staged,id,true); } }
                else address=hss(staged,id,true);
                KNOWN.add(id);
                return address;
            } finally { Files.deleteIfExists(staged.toPath()); }
        }
    }
    // Ask Arti's own importer to parse the legacy private key into a disposable
    // keystore; with the legacy provider removed, the derived native address
    // must equal the old hostname. Never mutate the actual native keystore.
    private static void validateLegacy(String id,File legacy) throws Exception {
        File temporary=Files.createTempDirectory(root.toPath(),"validate-").toFile();
        try {
            privateDir(temporary);File ts=new File(temporary,"state"),tc=new File(temporary,"cache");privateDir(ts);privateDir(tc);
            File c=new File(temporary,"check.toml");
            String base="[storage]\nstate_dir=\""+esc(ts)+"\"\ncache_dir=\""+esc(tc)+"\"\n[proxy]\nsocks_listen=[]\ndns_listen=[]\n[logging]\nconsole=\"error\"\n[onion_services.\""+id+"\"]\nproxy_ports=[[\"*\",\"destroy\"]]\n";
            String mapping="[storage.keystore.ctor.services.\""+id+"\"]\npath=\""+esc(legacy)+"\"\nid=\"check\"\n";
            writeAtomically(c,base+mapping);
            Process check=new ProcessBuilder(supervisor.getAbsolutePath(),"-",binary.getAbsolutePath(),"-c",c.getAbsolutePath(),"hss","-n",id,"ctor-migrate","--batch")
                    .redirectOutput(new File("/dev/null")).redirectError(new File("/dev/null")).start();
            if(awaitCommand(check)!=0)throw new IOException("Identidade inválida");
            writeAtomically(c,base);
            if(!readLegacyHostname(legacy).equals(hss(c,id,false)))throw new IOException("Identidade divergente");
        } finally {deleteTree(temporary);DirectorySync.sync(root);}
    }
    private static String readLegacyHostname(File dir) throws IOException {
        File f=new File(dir,"hostname");if(f.length()>80)throw new IOException("Identidade inválida");
        String s=new String(Files.readAllBytes(f.toPath()),StandardCharsets.US_ASCII).trim();if(!validOnion(s))throw new IOException("Identidade inválida");return s;
    }
    private static final class LaunchState { Process process; Exception error; boolean cancelled; }
    // Linux PDEATHSIG is associated with the creating thread, not merely the
    // process. Keep this dedicated thread alive until the child has exited.
    private static Process launchRuntime() throws Exception {
        final LaunchState result=new LaunchState();
        Thread owner=new Thread(()->{
            Process child=null;
            try {
                ProcessBuilder builder=new ProcessBuilder(supervisor.getAbsolutePath(),lockFile.getAbsolutePath(),binary.getAbsolutePath(),"-c",conf.getAbsolutePath(),"proxy").redirectErrorStream(true);
                builder.environment().put("PRIVMSG_REPORT_CHILD_PID","1");
                child=builder.start();
                synchronized(result){if(result.cancelled){child.destroyForcibly();}else result.process=child;result.notifyAll();}
                boolean interrupted=false;
                while(child.isAlive())try{child.waitFor();}catch(InterruptedException e){interrupted=true;}
                if(interrupted)Thread.currentThread().interrupt();
            }catch(Exception e){synchronized(result){result.error=e;result.notifyAll();}}
        },"privmsg-arti-owner");
        owner.setDaemon(true);owner.start();
        synchronized(result){
            long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(30);
            while(result.process==null&&result.error==null){
                long left=deadline-System.nanoTime();if(left<=0){result.cancelled=true;throw new IOException("Arti indisponível");}
                try{TimeUnit.NANOSECONDS.timedWait(result,left);}catch(InterruptedException e){result.cancelled=true;if(result.process!=null)result.process.destroyForcibly();throw e;}
            }
            if(result.error!=null)throw new IOException("Arti indisponível",result.error);
            return result.process;
        }
    }
    public void start() throws Exception {
        synchronized(LOCK){
            if(app==null||!app.getFilesDir().equals(context.getFilesDir())||closed||RELATIONS.containsKey(relation))throw new IOException("Relação indisponível");
            if(peerAuthOnion!=null)for(ArtiBackend other:RELATIONS.values())if(peerAuthOnion.equals(other.peerAuthOnion))throw new IOException("Destino já utilizado");
            if(UNUSABLE.contains(relation))retryLegacyValidation(relation);
            // A stopped Arti can leave relation objects behind. Close those
            // listeners as well before treating the next start as a fresh runtime.
            if ((runtime != null && !processAlive(runtime)) || (runtime == null && !RELATIONS.isEmpty())) stopAll();
            listener=new ServerSocket();listener.bind(new InetSocketAddress(InetAddress.getByAddress(LOOPBACK),0),8);
            boolean first=RELATIONS.isEmpty();RELATIONS.put(relation,this);boolean complete=false,reconfigured=false;File staged=null;
            try {
                if(peerAuthOnion!=null)writeClientAuth(peerAuthOnion,peerAuthPrivate);
                if(first)portFile=new File(root,"ports-"+UUID.randomUUID().toString()+".json");
                staged=File.createTempFile("pending-", ".toml",root);writeAtomically(staged,config(RELATIONS,portFile));
                boolean mayGenerate=!KNOWN.contains(relation);
                if(first) { try(StateLock ignored=new StateLock()){ onion=hss(staged,relation,mayGenerate); } }
                else onion=hss(staged,relation,mayGenerate);
                if(LEGACY.containsKey(relation)&&!onion.equals(readLegacyHostname(LEGACY.get(relation))))throw new IOException("Identidade onion alterada");
                if(first){
                    writeAtomically(conf,config(RELATIONS,portFile));
                    Process p=launchRuntime();
                    RuntimeState r=new RuntimeState(p);runtime=r;monitor(r);
                    long end=System.nanoTime()+TimeUnit.MINUTES.toNanos(3);
                    while(System.nanoTime()<end){
                        if(!processAlive(r))throw new IOException("Arti indisponível");
                        int port=0;try{port=portInfo(portFile);}catch(org.json.JSONException ignored){}
                        synchronized(r){if(anyActiveFailure(r.failures, RELATIONS.keySet()))throw new IOException("Serviço onion indisponível");if(r.bootstrapped&&r.identities.getOrDefault(relation,0)>0&&port>0){checkSocks(port);r.socksPort=port;break;}}
                        Thread.sleep(200);
                    }
                    if(r.socksPort==0)throw new IOException("Aguardando conexão Tor");
                }else{
                    RuntimeState r=runtime;int before,events;
                    synchronized(r){before=r.reloads;events=r.identities.getOrDefault(relation,0);r.failures.remove(relation);}
                    writeAtomically(conf,config(RELATIONS,portFile));reconfigured=true;
                    try{reloadRuntime(r);}catch(android.system.ErrnoException e){throw new IOException("Falha de reconfiguração",e);}
                    long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(30);boolean ready=false;
                    while(System.nanoTime()<end){
                        if(!processAlive(r))throw new IOException("Arti indisponível");
                        synchronized(r){if(anyActiveFailure(r.failures, RELATIONS.keySet()))throw new IOException("Serviço onion indisponível");if(r.reloads>before&&r.identities.getOrDefault(relation,0)>events){ready=true;break;}}
                        Thread.sleep(100);
                    }
                    if(!ready)throw new IOException("Serviço onion indisponível");
                }
                KNOWN.add(relation);Thread server=new Thread(this::serve,"privmsg-arti-listener");server.setDaemon(true);server.start();complete=true;
            }finally{
                if(staged!=null)Files.deleteIfExists(staged.toPath());
                if(!complete){RELATIONS.remove(relation,this);closed=true;if(listener!=null)try{listener.close();}catch(IOException ignored){};try{removeClientAuth(relation);}catch(IOException ignored){}if(first||reconfigured)stopAll();}
            }
        }
    }
    public String getOnion() throws IOException {
        RuntimeState r=runtime;if(closed||onion==null||!processAlive(r))throw new IOException("Aguardando conexão Tor");return onion;
    }
    public byte[] send(String host,byte[] payload) throws IOException {
        return send(host,payload,null);
    }
    /** Callback means the framed ciphertext was flushed to the Tor stream;
     * it is not evidence that the peer received or persisted it. */
    public byte[] send(String host,byte[] payload,Runnable submitted) throws IOException {
        RuntimeState r=runtime;if(closed||onion==null||!processAlive(r))throw new IOException("Aguardando conexão Tor");
        if(localAuthPublic!=null) synchronized(LOCK) {
            if(peerAuthOnion==null || !peerAuthOnion.equals(host) ||
               !Files.isRegularFile(new File(clientAuthDir,relation+".auth_private").toPath(),java.nio.file.LinkOption.NOFOLLOW_LINKS))
                throw new IOException("Autorização indisponível");
        }
        return sendToSocks(host,payload,r.socksPort,isolationToken,this,submitted);
    }
    /** Username/password act as a stream-isolation token in Arti, not access control. */
    static byte[] sendToSocks(String host,byte[] payload,int port,String token)throws IOException {
        return sendToSocks(host,payload,port,token,null);
    }
    static byte[] sendToSocks(String host,byte[] payload,int port,String token,ArtiBackend owner)throws IOException {
        return sendToSocks(host,payload,port,token,owner,null);
    }
    static byte[] sendToSocks(String host,byte[] payload,int port,String token,ArtiBackend owner,Runnable submitted)throws IOException {
        if(!validOnion(host)||payload==null||payload.length==0||payload.length>MAX_FRAME||port<1||port>65535||!validId(token))throw new IOException("Destino ou mensagem inválidos");
        try(Socket socket=new Socket()){
            if(owner!=null)synchronized(owner.sockets){if(owner.closed)throw new IOException("Conexão encerrada");owner.sockets.add(socket);}
            try {
            socket.connect(new InetSocketAddress(InetAddress.getByAddress(LOOPBACK),port),TIMEOUT);socket.setSoTimeout(TIMEOUT);
            DataInputStream in=new DataInputStream(socket.getInputStream());DataOutputStream out=new DataOutputStream(socket.getOutputStream());
            out.write(new byte[]{5,1,2});out.flush();if(in.readUnsignedByte()!=5||in.readUnsignedByte()!=2)throw new IOException("Proxy indisponível");
            byte[] user=token.getBytes(StandardCharsets.US_ASCII);out.writeByte(1);out.writeByte(user.length);out.write(user);out.writeByte(1);out.writeByte('x');out.flush();
            if(in.readUnsignedByte()!=1||in.readUnsignedByte()!=0)throw new IOException("Proxy indisponível");
            byte[] name=host.getBytes(StandardCharsets.US_ASCII);out.write(new byte[]{5,1,0,3,(byte)name.length});out.write(name);out.writeShort(80);out.flush();
            socket.setSoTimeout(ONION_CONNECT_TIMEOUT);
            if(in.readUnsignedByte()!=5||in.readUnsignedByte()!=0||in.readUnsignedByte()!=0)throw new IOException("Conexão onion indisponível");
            int atyp=in.readUnsignedByte(),len=atyp==1?4:atyp==4?16:atyp==3?in.readUnsignedByte():-1;if(len<0)throw new IOException("Resposta inválida");
            byte[] addr=new byte[len];in.readFully(addr);in.readUnsignedShort();
            socket.setSoTimeout(TIMEOUT);writeFrame(out,payload);
            if(submitted!=null)submitted.run();
            socket.setSoTimeout(RESPONSE_TIMEOUT);return readFrame(in);
            } finally {if(owner!=null)owner.sockets.remove(socket);}
        }
    }
    private static void writeFrame(DataOutputStream out,byte[] data)throws IOException{if(data==null||data.length==0||data.length>MAX_FRAME)throw new IOException("Quadro inválido");out.writeInt(data.length);out.write(data);out.flush();}
    private static byte[] readFrame(DataInputStream in)throws IOException{int n=in.readInt();if(n<=0||n>MAX_FRAME)throw new IOException("Quadro inválido");byte[] data=new byte[n];in.readFully(data);return data;}
    private void serve(){
        while(!closed){try{
            final Socket socket=listener.accept();
            if(!slots.tryAcquire()){socket.close();continue;}if(!GLOBAL_SLOTS.tryAcquire()){slots.release();socket.close();continue;}
            synchronized(sockets){
                if(closed){GLOBAL_SLOTS.release();slots.release();socket.close();continue;}
                sockets.add(socket);
            }
            final ScheduledFuture<?> deadline;
            try {
                deadline=DEADLINES.schedule(()->{try{socket.close();}catch(IOException ignored){}},connectionDeadlineMs,TimeUnit.MILLISECONDS);
            } catch(RuntimeException|Error failure) {
                sockets.remove(socket);try{socket.close();}finally{GLOBAL_SLOTS.release();slots.release();}
                throw failure;
            }
            // Closing a socket releases a blocked read/write. A handler already
            // doing cryptographic work must finish independently; its slot is
            // held until then and no ACK is sent on the expired connection.
            Runnable worker=()->{try(Socket s=socket){s.setSoTimeout(TIMEOUT);byte[] req=readFrame(new DataInputStream(s.getInputStream()));byte[] reply=handler.receive(req);writeFrame(new DataOutputStream(s.getOutputStream()),reply);}catch(Exception ignored){}finally{deadline.cancel(false);sockets.remove(socket);GLOBAL_SLOTS.release();slots.release();}};
            try{CONNECTIONS.execute(worker);}
            catch(RejectedExecutionException rejected){
                deadline.cancel(false);sockets.remove(socket);try{socket.close();}finally{GLOBAL_SLOTS.release();slots.release();}
            }catch(RuntimeException|Error failure){
                deadline.cancel(false);sockets.remove(socket);try{socket.close();}finally{GLOBAL_SLOTS.release();slots.release();}
                throw failure;
            }
        }catch(IOException ignored){if(!closed)close();break;}}
    }
    private void closeLocal(){closed=true;onion=null;if(listener!=null)try{listener.close();}catch(IOException ignored){}synchronized(sockets){for(Socket s:sockets)try{s.close();}catch(IOException ignored){}sockets.clear();}}
    private static void stopRuntime() throws IOException {
        RuntimeState r=runtime;if(r==null)return;
        r.process.destroy();try{if(!r.process.waitFor(45,TimeUnit.SECONDS)){r.process.destroyForcibly();if(!r.process.waitFor(15,TimeUnit.SECONDS))throw new IOException("Arti ainda está encerrando");}}catch(InterruptedException e){Thread.currentThread().interrupt();throw new IOException("Parada interrompida",e);}
        runtime=null;if(portFile!=null)Files.deleteIfExists(portFile.toPath());
    }
    private static void stopAll() throws IOException {
        IOException failure=null;
        for(ArtiBackend b:new ArrayList<>(RELATIONS.values())){b.closeLocal();try{removeClientAuth(b.relation);}catch(IOException e){failure=e;}}
        RELATIONS.clear();try{stopRuntime();}catch(IOException e){failure=e;}
        if(failure!=null)throw failure;
    }
    @Override public void close(){synchronized(LOCK){if(closed)return;closeLocal();RELATIONS.remove(relation,this);try{
        removeClientAuth(relation);
        if(RELATIONS.isEmpty()){stopRuntime();return;}
        RuntimeState r=runtime;if(!processAlive(r)){stopAll();return;}int count;synchronized(r){count=r.reloads;}
        writeAtomically(conf,config(RELATIONS,portFile));reloadRuntime(r);
        long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(30);boolean done=false;
        while(System.nanoTime()<until){if(!processAlive(r))break;synchronized(r){if(anyActiveFailure(r.failures, RELATIONS.keySet()))break;if(r.reloads>count){done=true;break;}}Thread.sleep(100);}
        if(!done)stopAll();
    }catch(Exception error){try{stopAll();}catch(IOException ignored){}}}}
    /** Requires every relation to be closed and the Arti process stopped. */
    public static void deleteRelation(Context context,String id)throws IOException{synchronized(LOCK){
        if(context==null||!validId(id))throw new IOException("Relação inválida");
        if(!RELATIONS.isEmpty()||processAlive(runtime))throw new IOException("Feche conexões antes de encerrar");
        if(runtime!=null)stopRuntime();
        try(StateLock ignored=new StateLock()) {
            cleanupOrphanValidations();
            removeClientAuth(id);
            deleteTree(new File(state,"keystore/hss/"+id));deleteTree(new File(state,"hss/"+id));deleteTree(new File(state,"hss/"+id+".lock"));
            File legacy=LEGACY.remove(id);if(legacy==null)legacy=context.getApplicationContext().getDir("onion-"+id,Context.MODE_PRIVATE);deleteTree(legacy);KNOWN.remove(id);UNUSABLE.remove(id);RETRY_VALIDATION.remove(id);
            DirectorySync.sync(root);
        }
    }}
    private static void deleteTree(File file)throws IOException{
        if(Files.isSymbolicLink(file.toPath())){Files.deleteIfExists(file.toPath());return;}
        if(Files.isDirectory(file.toPath(),java.nio.file.LinkOption.NOFOLLOW_LINKS)){File[] children=file.listFiles();if(children==null)throw new IOException("Falha ao acessar dados");for(File child:children)deleteTree(child);}
        Files.deleteIfExists(file.toPath());
    }
}
