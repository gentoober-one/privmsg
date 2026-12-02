package one.gentoober.privmsg;

import android.content.Context;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.IBinder;

import org.torproject.jni.TorService;

import java.io.BufferedReader;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** Onion-only framing. Caller must authenticate ciphertext and persist before acknowledging.
 * start() and send() block and must never run on Android's main thread.
 * One Tor process is shared; every relation has its own onion and local listener. */
public final class TorBackend implements AutoCloseable {
    public interface Handler { byte[] receive(byte[] request) throws Exception; }
    private static final int MAX_FRAME = 1024 * 1024;
    private static final int TIMEOUT = 20_000;
    private static final AtomicBoolean ACTIVE = new AtomicBoolean(false);
    private static final Object NETWORK_LOCK = new Object();
    private static final Semaphore GLOBAL_SLOTS = new Semaphore(16);
    private static final java.util.LinkedHashMap<String, TorBackend> RELATIONS = new java.util.LinkedHashMap<>();
    // TorService 0.4.9.17.1 reports OFF before its native Tor thread exits.
    // Capture and join that pinned implementation's thread before deleting onion keys.
    private static final Object STOP_LOCK = new Object();
    private static volatile Thread stoppingThread;
    private static volatile boolean stopUnknown;
    private static final byte[] LOOPBACK = new byte[] {127, 0, 0, 1};
    private final Context context;
    private final String relation;
    private final Handler handler;
    private final CountDownLatch boundLatch = new CountDownLatch(1);
    private final Semaphore slots = new Semaphore(8);
    private volatile boolean closed;
    private volatile boolean claimed;
    private boolean starting;
    private volatile TorService service;
    private volatile ServerSocket listener;
    private volatile boolean bound;
    private volatile String onion;
    private volatile int socksPort;
    private final ServiceConnection connection = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder binder) {
            service = ((TorService.LocalBinder) binder).getService();
            boundLatch.countDown();
        }
        @Override public void onServiceDisconnected(ComponentName name) { service = null; }
        @Override public void onBindingDied(ComponentName name) { service = null; }
    };

    public TorBackend(Context context, String relation, Handler handler) {
        if (context == null || handler == null || relation == null || !relation.matches("[0-9a-f]{64}"))
            throw new IllegalArgumentException("Relação inválida");
        this.context = context.getApplicationContext();
        this.relation = relation;
        this.handler = handler;
    }

    /** Starts local listener and Tor; waits for bootstrap, SOCKS, and onion hostname. */
    public void start() throws IOException, InterruptedException {
        synchronized (NETWORK_LOCK) { startLocked(); }
    }
    private void startLocked() throws IOException, InterruptedException {
        if (closed || RELATIONS.containsKey(relation)) throw new IOException("Relação já ativa ou encerrada");
        boolean first = RELATIONS.isEmpty();
        if (first && !ACTIVE.compareAndSet(false, true)) throw new IOException("Tor está encerrando");
        claimed = true;
        starting = true;
        RELATIONS.put(relation, this);
        boolean complete = false;
        try {
            if (first) awaitStopped();
            ServerSocket newListener = new ServerSocket();
            synchronized (this) {
                if (closed) { newListener.close(); throw new IOException("Conexão encerrada"); }
                listener = newListener;
            }
            newListener.bind(new InetSocketAddress(InetAddress.getByAddress(LOOPBACK), 0), 8);
            final File hidden = context.getDir("onion-" + relation, Context.MODE_PRIVATE);
            secureHiddenDirectory(hidden);
            // Configure the first relation before the shared Tor service starts.
            if (first) {
                final File torrc = TorService.getTorrc(context);
                final String config = "SocksPort 127.0.0.1:auto\nHTTPTunnelPort 0\nAvoidDiskWrites 1\n" +
                        "HiddenServiceDir " + hidden.getAbsolutePath() + "\nHiddenServiceVersion 3\n" +
                        "HiddenServicePort 80 127.0.0.1:" + listener.getLocalPort() + "\n";
                try (FileOutputStream out = new FileOutputStream(torrc, false)) {
                    out.write(config.getBytes(StandardCharsets.UTF_8));
                    out.getFD().sync();
                }
            }
            synchronized (this) {
                if (closed) throw new IOException("Conexão encerrada");
                bound = context.bindService(new Intent(context, TorService.class), connection, Context.BIND_AUTO_CREATE);
            }
            if (!bound || !boundLatch.await(15, TimeUnit.SECONDS)) throw new IOException("Não foi possível iniciar Tor");
            final long deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(3);
            if (!first) {
                while (!closed && service != null && service.getTorControlConnection() == null && System.nanoTime() < deadline)
                    Thread.sleep(250);
                applyRelations(service);
            }
            final File hostname = new File(hidden, "hostname");
            while (!closed && System.nanoTime() < deadline) {
                TorService current = service;
                if (current != null && hostname.isFile()) {
                    String status = current.getInfo("status/bootstrap-phase");
                    int currentSocksPort = parseSocksPort(current.getInfo("net/listeners/socks"));
                    if (status != null && status.contains("PROGRESS=100") && currentSocksPort > 0) {
                        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(hostname), StandardCharsets.US_ASCII))) {
                            String value = r.readLine();
                            if (!validOnion(value)) throw new IOException("Onion inválido");
                            synchronized (this) {
                                if (closed) throw new IOException("Conexão encerrada");
                                socksPort = currentSocksPort;
                                onion = value;
                            }
                        }
                        Thread server = new Thread(new Runnable() { @Override public void run() { serve(); } }, "privmsg-onion-listener");
                        server.setDaemon(true);
                        server.start();
                        complete = true;
                        return;
                    }
                }
                Thread.sleep(250);
            }
            throw new IOException("Aguardando conexão Tor");
        } finally {
            if (!complete) close();
            synchronized (this) {
                starting = false;
                if (closed && claimed) { claimed = false; if (RELATIONS.isEmpty()) ACTIVE.set(false); }
            }
        }
    }

    public String getOnion() throws IOException {
        if (closed || onion == null || service == null) throw new IOException("Aguardando conexão Tor");
        return onion;
    }

    // Android's Context.getDir() can create mode 0771 even for MODE_PRIVATE.
    // Tor refuses to start if its hidden-service directory is group-accessible.
    static void secureHiddenDirectory(File dir) throws IOException {
        try {
            if (!android.system.OsConstants.S_ISDIR(android.system.Os.lstat(dir.getAbsolutePath()).st_mode))
                throw new IOException("Diretório onion inválido");
            android.system.Os.chmod(dir.getAbsolutePath(), 0700);
            int mode = android.system.Os.lstat(dir.getAbsolutePath()).st_mode;
            if (!android.system.OsConstants.S_ISDIR(mode) || (mode & 0777) != 0700)
                throw new IOException("Permissões onion inválidas");
        } catch (android.system.ErrnoException e) {
            throw new IOException("Não foi possível proteger o diretório onion", e);
        }
    }

    // Tor control GETINFO returns a quoted list. Refuse any non-loopback or ambiguous listener.
    static int parseSocksPort(String listeners) {
        if (listeners == null) return 0;
        java.util.regex.Matcher match = java.util.regex.Pattern.compile("\"127\\.0\\.0\\.1:([0-9]{1,5})\"").matcher(listeners.trim());
        if (!match.matches()) return 0;
        int port = Integer.parseInt(match.group(1));
        return port >= 1 && port <= 65535 ? port : 0;
    }

    private static boolean validOnion(String host) {
        return host != null && host.matches("[a-z2-7]{55}d\\.onion");
    }

    /** SOCKS5 ATYP=3; the onion name is sent to Tor without local DNS. */
    public byte[] send(String host, byte[] payload) throws IOException {
        if (!validOnion(host) || payload == null || payload.length == 0 || payload.length > MAX_FRAME)
            throw new IOException("Destino ou mensagem inválidos");
        TorService tor = service;
        int port = socksPort;
        if (closed || onion == null || tor == null || port <= 0) throw new IOException("Aguardando conexão Tor");
        return sendToSocks(host, payload, port);
    }
    // Visible to host-side protocol tests; always connects to numeric loopback.
    static byte[] sendToSocks(String host, byte[] payload, int port) throws IOException {
        if (!validOnion(host) || payload == null || payload.length == 0 || payload.length > MAX_FRAME || port < 1 || port > 65535)
            throw new IOException("Destino ou mensagem inválidos");
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(InetAddress.getByAddress(LOOPBACK), port), TIMEOUT);
            socket.setSoTimeout(TIMEOUT);
            DataInputStream in = new DataInputStream(socket.getInputStream());
            DataOutputStream out = new DataOutputStream(socket.getOutputStream());
            out.write(new byte[] {5, 1, 0}); out.flush();
            if (in.readUnsignedByte() != 5 || in.readUnsignedByte() != 0) throw new IOException("Proxy Tor indisponível");
            byte[] name = host.getBytes(StandardCharsets.US_ASCII);
            out.write(new byte[] {5, 1, 0, 3, (byte) name.length}); out.write(name); out.writeShort(80); out.flush();
            if (in.readUnsignedByte() != 5 || in.readUnsignedByte() != 0 || in.readUnsignedByte() != 0) throw new IOException("Conexão onion indisponível");
            int atyp = in.readUnsignedByte();
            int size = atyp == 1 ? 4 : atyp == 4 ? 16 : atyp == 3 ? in.readUnsignedByte() : -1;
            if (size < 0) throw new IOException("Resposta Tor inválida");
            byte[] address = new byte[size]; in.readFully(address); in.readUnsignedShort();
            writeFrame(out, payload);
            return readFrame(in);
        }
    }

    private static void writeFrame(DataOutputStream out, byte[] data) throws IOException {
        if (data == null || data.length == 0 || data.length > MAX_FRAME) throw new IOException("Quadro inválido");
        out.writeInt(data.length); out.write(data); out.flush();
    }
    private static byte[] readFrame(DataInputStream in) throws IOException {
        int size = in.readInt();
        if (size <= 0 || size > MAX_FRAME) throw new IOException("Quadro inválido");
        byte[] data = new byte[size]; in.readFully(data); return data;
    }
    // Both limits are nonblocking; every successful acquisition must be released.
    boolean tryAcquireSlot() {
        if (!slots.tryAcquire()) return false;
        if (GLOBAL_SLOTS.tryAcquire()) return true;
        slots.release();
        return false;
    }
    void releaseSlot() { GLOBAL_SLOTS.release(); slots.release(); }
    private void serve() {
        while (!closed) {
            try {
                final Socket socket = listener.accept();
                if (!tryAcquireSlot()) { socket.close(); continue; }
                Thread worker = new Thread(new Runnable() { @Override public void run() {
                    try (Socket s = socket) {
                        s.setSoTimeout(TIMEOUT);
                        byte[] request = readFrame(new DataInputStream(s.getInputStream()));
                        byte[] reply = handler.receive(request);
                        writeFrame(new DataOutputStream(s.getOutputStream()), reply);
                    } catch (Exception ignored) {
                        // No untrusted input, plaintext or exception details in logs.
                    } finally { releaseSlot(); }
                } }, "privmsg-onion-connection");
                try { worker.setDaemon(true); worker.start(); }
                catch (RuntimeException | Error failure) {
                    try { socket.close(); } catch (IOException ignored) { }
                    releaseSlot();
                    throw failure;
                }
            } catch (IOException ignored) { if (!closed) close(); break; }
        }
    }
    /** Removes one onion identity only after closing all Tor backends. No physical erasure guarantee. */
    public static void deleteRelation(Context context, String relation) throws IOException {
        if (context == null || relation == null || !relation.matches("[0-9a-f]{64}"))
            throw new IOException("Relação inválida");
        if (!ACTIVE.compareAndSet(false, true)) throw new IOException("Feche a conexão antes de encerrar a relação");
        try {
            try { awaitStopped(); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException("Parada de Tor interrompida", e); }
            File root = context.getApplicationContext().getDir("onion-" + relation, Context.MODE_PRIVATE);
            deleteTree(root);
        } finally { ACTIVE.set(false); }
    }
    private static void awaitStopped() throws IOException, InterruptedException {
        final Thread thread;
        synchronized (STOP_LOCK) {
            if (stopUnknown) throw new IOException("Não foi possível confirmar a parada do Tor; reinicie o aplicativo");
            thread = stoppingThread;
        }
        if (thread != null) {
            thread.join(45_000);
            if (thread.isAlive()) throw new IOException("Tor ainda está encerrando");
            synchronized (STOP_LOCK) { if (stoppingThread == thread) stoppingThread = null; }
        }
    }
    private static void rememberStoppingThread(TorService previous) {
        synchronized (STOP_LOCK) {
            try {
                if (previous == null) throw new IllegalStateException();
                java.lang.reflect.Field field = TorService.class.getDeclaredField("torThread");
                field.setAccessible(true);
                Object value = field.get(previous);
                if (!(value instanceof Thread)) throw new IllegalStateException();
                stoppingThread = (Thread) value;
            } catch (ReflectiveOperationException | RuntimeException e) { stopUnknown = true; }
        }
    }
    private static void deleteTree(File file) throws IOException {
        if (Files.isSymbolicLink(file.toPath())) {
            if (!file.delete()) throw new IOException("Falha ao apagar a relação");
            return;
        }
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children == null) throw new IOException("Falha ao acessar a relação");
            for (File child : children) deleteTree(child);
        }
        if (file.exists() && !file.delete()) throw new IOException("Falha ao apagar a relação");
    }
    // Tor's SETCONF replaces all hidden-service declarations atomically. Keep
    // the values ordered, because each port belongs to the preceding directory.
    private static void applyRelations(TorService tor) throws IOException {
        if (tor == null || tor.getTorControlConnection() == null) throw new IOException("Controle Tor indisponível");
        java.util.ArrayList<String> lines = new java.util.ArrayList<>();
        for (TorBackend backend : RELATIONS.values()) {
            File dir = backend.context.getDir("onion-" + backend.relation, Context.MODE_PRIVATE);
            // The control library accepts "key value" and performs the quoting.
            lines.add("HiddenServiceDir " + dir.getAbsolutePath());
            lines.add("HiddenServiceVersion 3");
            lines.add("HiddenServicePort 80 127.0.0.1:" + backend.listener.getLocalPort());
        }
        if (!lines.isEmpty()) tor.getTorControlConnection().setConf(lines);
    }
    @Override public void close() {
        synchronized (NETWORK_LOCK) {
            if (closed) return;
            closed = true;
            onion = null;
            socksPort = 0;
            if (listener != null) try { listener.close(); } catch (IOException ignored) { }
            RELATIONS.remove(relation, this);
            if (bound && !RELATIONS.isEmpty()) {
                try { applyRelations(service); }
                catch (IOException ignored) {
                    // The local listener is already closed. Do not delete onion keys
                    // until the entire Tor process has stopped (deleteRelation).
                }
            }
            if (bound && RELATIONS.isEmpty()) rememberStoppingThread(service);
            if (bound) { try { context.unbindService(connection); } catch (IllegalArgumentException ignored) { } bound = false; }
            service = null;
            if (claimed && !starting) { claimed = false; if (RELATIONS.isEmpty()) ACTIVE.set(false); }
        }
    }
}
