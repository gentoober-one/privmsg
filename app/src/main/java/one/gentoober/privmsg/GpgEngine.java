package one.gentoober.privmsg;

import android.content.Context;
import android.system.Os;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.locks.ReentrantLock;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/** Adaptador de processo GnuPG: não registra nem grava entrada e saída em claro.
 * A disponibilidade dos executáveis e a correção dos fluxos devem ser verificadas no aparelho.
 */
public final class GpgEngine {
    // Contamos também quem aguarda o lock: só removemos uma entrada quando não
    // há titulares nem esperadores. Convites usam chaveiros temporários; manter
    // todos os caminhos para sempre faria o registro crescer sem limite.
    private static final HashMap<String, HomeLock> HOME_LOCKS = new HashMap<>();
    private static final class HomeLock {
        final ReentrantLock lock = new ReentrantLock(true);
        int users;
    }
    // Cada processo reserva três trabalhadores antes de abrir seus pipes. Isso
    // também continua seguro quando relações diferentes rodarem em paralelo.
    private static final int MAX_PROCESSES = 8;
    private static final Semaphore PROCESS_SLOTS = new Semaphore(MAX_PROCESSES, true);
    private static final ExecutorService IO = Executors.newFixedThreadPool(MAX_PROCESSES * 3,
        new ThreadFactory() {
            public Thread newThread(Runnable task) {
                Thread thread = new Thread(task, "gpg-io");
                thread.setDaemon(true);
                return thread;
            }
        });
    private static final int INPUT_MAX = 512 * 1024;
    private static final int STATUS_MAX = 128 * 1024;
    private static final long TIMEOUT_MS = 60000;
    private final File home;
    private final String gpg;
    private final String agent;
    private final String libraryDir;

    public static final class Result {
        public final int exitCode;
        public final byte[] stdout;
        public final String status;
        Result(int code, byte[] output, String statusText) {
            exitCode = code; stdout = output; status = statusText;
        }
    }

    /** relation: identificador aleatório com 64 caracteres hexadecimais minúsculos. */
    public GpgEngine(Context context, String relation) throws IOException {
        if (relation == null || !relation.matches("[0-9a-f]{64}")) throw new IOException("Relação inválida");
        // 128 bits do identificador evitam caminhos longos demais para socket Unix.
        File base = context.getDir("gpg", Context.MODE_PRIVATE);
        home = new File(base, relation.substring(0, 32));
        HomeLock homeLock = acquire(home);
        try {
            if (!home.isDirectory() && !home.mkdirs()) throw new IOException("Chaveiro indisponível");
            try { Os.chmod(home.getAbsolutePath(), 0700); } catch (Exception e) { throw new IOException("Chaveiro indisponível"); }
        } finally { release(home, homeLock); }
        libraryDir = context.getApplicationInfo().nativeLibraryDir;
        gpg = new File(libraryDir, "libgpg.so").getAbsolutePath();
        agent = new File(libraryDir, "libgpg-agent.so").getAbsolutePath();
    }

    public boolean available() {
        return new File(gpg).canExecute() && new File(agent).canExecute();
    }

    /** O chamador deve verificar exitCode, status estruturado e contexto antes de usar stdout. */
    public Result run(List<String> args, byte[] input, int outputLimit) throws IOException {
        HomeLock homeLock = acquire(home);
        try { return runLocked(args, input, outputLimit); }
        finally { release(home, homeLock); }
    }

    /** Passphrases go through a private FIFO; neither argv nor regular files carry them. */
    public Result runWithPassphrase(List<String> args, byte[] input, int outputLimit, byte[] passphrase) throws IOException {
        if (passphrase == null || passphrase.length > 128) throw new IOException("Senha indisponível");
        for(byte b:passphrase) if (b == '\n' || b == '\r' || b == 0) throw new IOException("Senha inválida");
        HomeLock homeLock = acquire(home);
        File fifo=null;
        final AtomicBoolean cancelled=new AtomicBoolean(false);
        final java.util.concurrent.atomic.AtomicReference<Throwable> writerError=new java.util.concurrent.atomic.AtomicReference<>();
        Thread writer=null;
        try {
            File tmp=new File(home,"tmp");
            if(!tmp.isDirectory() && !tmp.mkdir()) throw new IOException("Diretório temporário indisponível");
            try { Os.chmod(tmp.getAbsolutePath(),0700); } catch(Exception e) { throw new IOException("Diretório temporário indisponível"); }
            fifo=new File(tmp,"privmsg-pass-"+java.util.UUID.randomUUID().toString());
            try { Os.mkfifo(fifo.getAbsolutePath(),0600); }
            catch(android.system.ErrnoException e) { throw new IOException("Canal privado indisponível",e); }
            final File channel=fifo;
            writer=new Thread(() -> {
                java.io.FileDescriptor fd=null;
                byte[] line=java.util.Arrays.copyOf(passphrase,passphrase.length+1); line[line.length-1]='\n';
                try {
                    long end=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(TIMEOUT_MS);
                    while(!cancelled.get() && System.nanoTime()<end) {
                        try { fd=Os.open(channel.getAbsolutePath(),android.system.OsConstants.O_WRONLY|android.system.OsConstants.O_NONBLOCK,0); break; }
                        catch(android.system.ErrnoException e) {
                            if(e.errno!=android.system.OsConstants.ENXIO) throw e;
                            Thread.sleep(10);
                        }
                    }
                    if(fd==null) { if(!cancelled.get()) throw new IOException("Canal privado indisponível"); return; }
                    int off=0; while(off<line.length) off+=Os.write(fd,line,off,line.length-off);
                } catch(Throwable e) { if(!cancelled.get()) writerError.set(e); }
                finally { java.util.Arrays.fill(line,(byte)0); if(fd!=null) try { Os.close(fd); } catch(Exception ignored) {} }
            },"gpg-passphrase-fifo");
            writer.setDaemon(true);writer.start();
            List<String> command=new ArrayList<>();
            command.add("--pinentry-mode");command.add("loopback");command.add("--passphrase-file");command.add(fifo.getAbsolutePath());command.addAll(args);
            Result result=runLocked(command,input,outputLimit);
            try { writer.join(5000); } catch(InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException("Operação interrompida",e); }
            if(writer.isAlive() || writerError.get()!=null) throw new IOException("Canal privado indisponível");
            return result;
        } finally {
            cancelled.set(true);
            if(writer!=null && writer.isAlive()) {
                writer.interrupt();
                try { writer.join(5000); } catch(InterruptedException e) { Thread.currentThread().interrupt(); }
            }
            try { if(fifo!=null) java.nio.file.Files.deleteIfExists(fifo.toPath()); }
            finally { release(home,homeLock); }
        }
    }

    private static String lockPath(File home) {
        // O nome usa 128 bits do ID: IDs que colidem nesse prefixo compartilham o lock.
        return home.getAbsoluteFile().toPath().normalize().toString();
    }

    private static HomeLock acquire(File home) throws IOException {
        String path = lockPath(home);
        HomeLock entry;
        synchronized (HOME_LOCKS) {
            entry = HOME_LOCKS.get(path);
            if (entry == null) { entry = new HomeLock(); HOME_LOCKS.put(path, entry); }
            entry.users++;
        }
        try { entry.lock.lockInterruptibly(); return entry; }
        catch (InterruptedException e) {
            unregister(path, entry);
            Thread.currentThread().interrupt();
            throw new IOException("Operação interrompida", e);
        }
    }

    private static void unregister(String path, HomeLock entry) {
        synchronized (HOME_LOCKS) {
            if (--entry.users == 0) HOME_LOCKS.remove(path);
        }
    }

    private static void release(File home, HomeLock entry) {
        entry.lock.unlock();
        unregister(lockPath(home), entry);
    }

    /** Called only after the passphrase and pending marker are durably saved.
     * Retrying uses the same passphrase, including after a partial --passwd. */
    void protectSecretKeys(String fpr,byte[] secret) throws IOException {
        if(fpr==null || !fpr.matches("(?:[A-F0-9]{40}|[A-F0-9]{64})") || secret==null || secret.length!=43)
            throw new IOException("Proteção de chave indisponível");
        HomeLock lock=acquire(home);
        try {
            byte[] challenge="privmsg-key-protection-check".getBytes(StandardCharsets.US_ASCII);
            Result encryption=runLocked(java.util.Arrays.asList("--trust-model","always","--recipient",fpr,"--encrypt"),challenge,65536);
            if(encryption.exitCode!=0) throw new IOException("Chave pública indisponível");
            byte[] encrypted=encryption.stdout;
            Result listed=runLocked(java.util.Arrays.asList("--with-colons","--with-keygrip","--list-secret-keys",fpr),new byte[0],65536);
            if(listed.exitCode!=0) throw new IOException("Chave secreta indisponível");
            java.util.Set<String> grips=new java.util.HashSet<>();
            for(String line:new String(listed.stdout,StandardCharsets.UTF_8).split("\\r?\\n")) {
                String[] fields=line.split(":",-1);
                if(fields.length>9 && "grp".equals(fields[0]) && fields[9].matches("[A-F0-9]{40}")) grips.add(fields[9]);
            }
            if(grips.size()<2) throw new IOException("Subchave indisponível");
            File privateDir=new File(home,"private-keys-v1.d");
            File[] temporary=privateDir.listFiles((directory,name)->name.endsWith(".key.tmp"));
            if(temporary==null) throw new IOException("Chaveiro indisponível");
            if(temporary.length!=0) {
                // A stale GnuPG temporary can represent an interrupted write.
                // Authenticate BOTH final keys first using either the journaled
                // passphrase or the old empty passphrase, then remove only a
                // known regular .tmp alongside its existing final key.
                if(!keyOperationWorks(java.util.Arrays.asList("--local-user",fpr,"--sign"),challenge,null,secret)
                   || !keyOperationWorks(java.util.Arrays.asList("--decrypt"),encrypted,challenge,secret))
                    throw new IOException("Migração de chave requer recuperação");
                for(File item:temporary) {
                    String name=item.getName();
                    String grip=name.length()==48 ? name.substring(0,40) : "";
                    File original=new File(privateDir,grip+".key");
                    if(!grips.contains(grip) || !name.equals(grip+".key.tmp")
                        || !java.nio.file.Files.isRegularFile(item.toPath(),java.nio.file.LinkOption.NOFOLLOW_LINKS)
                        || !java.nio.file.Files.isRegularFile(original.toPath(),java.nio.file.LinkOption.NOFOLLOW_LINKS))
                        throw new IOException("Migração de chave requer recuperação");
                }
                for(File item:temporary) java.nio.file.Files.delete(item.toPath());
                DirectorySync.sync(privateDir);
            }
            // New keys already have this passphrase. Do not rewrite them with
            // --passwd unless at least one of the final keys is still clear.
            if(!allKeysProtected(privateDir,grips)) {
                Result changed=runWithPassphrase(java.util.Arrays.asList("--passwd",fpr),new byte[0],65536,secret);
                if(changed.exitCode!=0) throw new IOException("Alteração de senha indisponível");
            }
            if(!allKeysProtected(privateDir,grips)) throw new IOException("Chave ainda sem proteção");
            byte[] wrong="privmsg-senha-incorreta".getBytes(StandardCharsets.US_ASCII);
            stopAgent(home);
            if(runWithPassphrase(java.util.Arrays.asList("--local-user",fpr,"--sign"),challenge,65536,wrong).exitCode==0) throw new IOException("Chave sem proteção");
            stopAgent(home);
            if(runWithPassphrase(java.util.Arrays.asList("--local-user",fpr,"--sign"),challenge,65536,secret).exitCode!=0) throw new IOException("Assinatura de verificação indisponível");
            stopAgent(home);
            if(runWithPassphrase(java.util.Arrays.asList("--decrypt"),encrypted,65536,wrong).exitCode==0) throw new IOException("Subchave sem proteção");
            stopAgent(home);
            Result opened=runWithPassphrase(java.util.Arrays.asList("--decrypt"),encrypted,65536,secret);
            if(opened.exitCode!=0) throw new IOException("Decifragem de verificação indisponível");
            if(!java.util.Arrays.equals(opened.stdout,challenge)) throw new IOException("Subchave indisponível");
            for(String grip:grips) try(java.io.RandomAccessFile keyFile=new java.io.RandomAccessFile(new File(privateDir,grip+".key"),"rw")) { keyFile.getFD().sync(); }
            DirectorySync.sync(privateDir);
        } finally { release(home,lock); }
    }

    private boolean allKeysProtected(File privateDir,java.util.Set<String> grips) throws IOException {
        boolean all=true;
        for(String grip:grips) {
            File keyFile=new File(privateDir,grip+".key");
            if(!java.nio.file.Files.isRegularFile(keyFile.toPath(),java.nio.file.LinkOption.NOFOLLOW_LINKS) || keyFile.length()<1 || keyFile.length()>1024*1024)
                throw new IOException("Chave local inválida");
            byte[] encoded=java.nio.file.Files.readAllBytes(keyFile.toPath());
            try { if(!new String(encoded,StandardCharsets.US_ASCII).contains("protected-private-key")) all=false; }
            finally { java.util.Arrays.fill(encoded,(byte)0); }
        }
        return all;
    }

    private boolean keyOperationWorks(List<String> args,byte[] input,byte[] expected,byte[] secret) throws IOException {
        for(byte[] attempt:new byte[][]{secret,new byte[0]}) {
            stopAgent(home);
            Result result=runWithPassphrase(args,input,65536,attempt);
            if(result.exitCode==0 && (expected==null || java.util.Arrays.equals(expected,result.stdout))) return true;
        }
        return false;
    }

    private static void stopAgent(File target) throws IOException {
        File socketFile=new File(target,"S.gpg-agent");
        boolean exists;
        try { exists=android.system.OsConstants.S_ISSOCK(Os.lstat(socketFile.getAbsolutePath()).st_mode); }
        catch(android.system.ErrnoException e) {
            if(e.errno==android.system.OsConstants.ENOENT) return;
            throw new IOException("Não foi possível consultar o agente",e);
        }
        if(!exists) throw new IOException("Agente inválido");
        try(android.net.LocalSocket socket=new android.net.LocalSocket()) {
            try { socket.connect(new android.net.LocalSocketAddress(socketFile.getAbsolutePath(),android.net.LocalSocketAddress.Namespace.FILESYSTEM)); }
            catch(IOException e) {
                if(SocketFailureClassifier.isAbsent(e.getMessage(),Os.strerror(android.system.OsConstants.ECONNREFUSED),Os.strerror(android.system.OsConstants.ENOENT))) return;
                throw e;
            }
            socket.setSoTimeout(3000);
            java.io.BufferedReader input=new java.io.BufferedReader(new java.io.InputStreamReader(socket.getInputStream(),StandardCharsets.US_ASCII));
            String greeting=input.readLine(); if(greeting==null || !greeting.startsWith("OK")) throw new IOException("Agente indisponível");
            socket.getOutputStream().write("KILLAGENT\n".getBytes(StandardCharsets.US_ASCII));socket.getOutputStream().flush();
            try { input.readLine(); } catch(IOException ignored) {}
        }
        long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
        while(socketFile.exists() && System.nanoTime()<until) {
            try { Thread.sleep(20); } catch(InterruptedException e) { Thread.currentThread().interrupt();throw new IOException("Operação interrompida",e); }
        }
        if(socketFile.exists()) throw new IOException("Agente ainda ativo");
    }

    private Result runLocked(List<String> args, byte[] input, int outputLimit) throws IOException {
        if (!available()) throw new IOException("GnuPG não disponível neste aparelho");
        if (args == null || input == null || input.length > INPUT_MAX || outputLimit < 1 || outputLimit > 16 * 1024 * 1024)
            throw new IOException("Operação inválida");
        List<String> cmd = new ArrayList<>();
        cmd.add(gpg);
        cmd.add("--homedir"); cmd.add(home.getAbsolutePath());
        cmd.add("--no-options"); cmd.add("--batch"); cmd.add("--no-tty");
        cmd.add("--no-auto-key-retrieve"); cmd.add("--auto-key-locate"); cmd.add("clear");
        cmd.add("--status-fd"); cmd.add("2"); cmd.add("--max-output"); cmd.add(Integer.toString(outputLimit));
        cmd.add("--agent-program"); cmd.add(agent);
        cmd.addAll(args);
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.environment().put("GNUPGHOME", home.getAbsolutePath());
        pb.environment().put("HOME", home.getAbsolutePath());
        File tmpDir = new File(home, "tmp");
        if (!tmpDir.isDirectory() && !tmpDir.mkdir()) throw new IOException("Diretório temporário indisponível");
        try { Os.chmod(tmpDir.getAbsolutePath(), 0700); } catch (Exception e) { throw new IOException("Diretório temporário indisponível"); }
        pb.environment().put("TMPDIR", tmpDir.getAbsolutePath());
        // ELF binaries carry RUNPATH=$ORIGIN; a forced library path can break Android native bridges.
        pb.environment().remove("LD_LIBRARY_PATH");
        pb.environment().put("LC_ALL", "C");
        return runProcess(pb, input, outputLimit, TIMEOUT_MS);
    }

    // Isolado para permitir testar os pipes e o prazo com subprocessos reais no host.
    static Result runProcess(ProcessBuilder builder, final byte[] input, int outputLimit, long timeoutMs) throws IOException {
        final long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        Process started = null;
        boolean submitted = false;
        boolean acquired = false;
        boolean interrupted = false;
        try {
            if (!PROCESS_SLOTS.tryAcquire(remaining(deadline), TimeUnit.NANOSECONDS))
                throw new IOException("Tempo limite de GnuPG");
            acquired = true;
            started = builder.start();
            final Process process = started;
            final AtomicBoolean failed = new AtomicBoolean(false);
            final Sink out = new Sink(process.getInputStream(), outputLimit, process, failed);
            final Sink err = new Sink(process.getErrorStream(), STATUS_MAX, process, failed);
            final AtomicInteger tasks = new AtomicInteger(3);
            Future<?> stdout = IO.submit(releaseWhenDone(out, tasks));
            Future<?> stderr = IO.submit(releaseWhenDone(err, tasks));
            Future<?> stdin = IO.submit(releaseWhenDone(new Runnable() {
                public void run() {
                    try (OutputStream stream = process.getOutputStream()) { stream.write(input); }
                    catch (IOException e) { failed.set(true); }
                }
            }, tasks));
            submitted = true;
            if (!process.waitFor(remaining(deadline), TimeUnit.NANOSECONDS))
                throw new TimeoutException();
            int code = process.exitValue();
            stdin.get(remaining(deadline), TimeUnit.NANOSECONDS);
            stdout.get(remaining(deadline), TimeUnit.NANOSECONDS);
            stderr.get(remaining(deadline), TimeUnit.NANOSECONDS);
            if (failed.get()) throw new IOException("Falha de comunicação com GnuPG");
            StringBuilder status = new StringBuilder();
            for (String line : new String(err.bytes(), StandardCharsets.UTF_8).split("\\r?\\n"))
                if (line.startsWith("[GNUPG:] ")) status.append(line).append('\n');
            return new Result(code, out.bytes(), status.toString());
        } catch (TimeoutException e) {
            throw new IOException("Tempo limite de GnuPG");
        } catch (InterruptedException e) {
            interrupted = true;
            throw new IOException("Operação interrompida");
        } catch (ExecutionException e) {
            throw new IOException("Falha de comunicação com GnuPG");
        } finally {
            if (started != null) {
                // Evite deixar o processo vivo após falha ou interrupção. A espera
                // é limitada inclusive quando um processo ignora o encerramento.
                started.destroy();
                try {
                    if (!started.waitFor(2, TimeUnit.SECONDS)) {
                        started.destroyForcibly();
                        started.waitFor(2, TimeUnit.SECONDS);
                    }
                } catch (InterruptedException e) {
                    interrupted = true;
                    started.destroyForcibly();
                    try { started.waitFor(2, TimeUnit.SECONDS); }
                    catch (InterruptedException ignored) { interrupted = true; }
                }
            }
            if (acquired && !submitted) PROCESS_SLOTS.release();
            if (interrupted) Thread.currentThread().interrupt();
        }
    }

    private static long remaining(long deadline) throws TimeoutException {
        long left = deadline - System.nanoTime();
        if (left <= 0) throw new TimeoutException();
        return left;
    }

    private static Runnable releaseWhenDone(final Runnable task, final AtomicInteger tasks) {
        return new Runnable() {
            public void run() {
                try { task.run(); }
                finally { if (tasks.decrementAndGet() == 0) PROCESS_SLOTS.release(); }
            }
        };
    }

    /** Exclui apenas o chaveiro privado dessa relação. Não garante exclusão física. */
    public static void deleteRelation(Context context, String relation) throws IOException {
        if (relation == null || !relation.matches("[0-9a-f]{64}")) throw new IOException("Relação inválida");
        File base = context.getDir("gpg", Context.MODE_PRIVATE);
        File target = new File(base, relation.substring(0, 32));
        HomeLock lock = acquire(target);
        try {
            try {
                android.system.StructStat st = Os.lstat(target.getAbsolutePath());
                if (!android.system.OsConstants.S_ISDIR(st.st_mode)) { deleteTree(target); return; }
            } catch (android.system.ErrnoException e) {
                if (e.errno == android.system.OsConstants.ENOENT) return;
                throw new IOException("Não foi possível consultar a relação", e);
            }
            File socketFile = new File(target, "S.gpg-agent");
            boolean agentSocket = false;
            try { agentSocket = android.system.OsConstants.S_ISSOCK(Os.lstat(socketFile.getAbsolutePath()).st_mode); }
            catch (android.system.ErrnoException e) { if (e.errno != android.system.OsConstants.ENOENT) throw new IOException("Não foi possível consultar o agente", e); }
            if (agentSocket) {
                // Peça ao agente desta relação que descarte chaves em cache antes da remoção.
                try (android.net.LocalSocket socket = new android.net.LocalSocket()) {
                    boolean agentAbsent = false;
                    try {
                        socket.connect(new android.net.LocalSocketAddress(socketFile.getAbsolutePath(),
                            android.net.LocalSocketAddress.Namespace.FILESYSTEM));
                    } catch (IOException connectFailure) {
                        // Android LocalSocket's JNI turns errno into strerror and
                        // discards its typed cause. Classify only this call, and
                        // only exact values obtained from this device's libc.
                        agentAbsent = SocketFailureClassifier.isAbsent(connectFailure.getMessage(),
                            Os.strerror(android.system.OsConstants.ECONNREFUSED),
                            Os.strerror(android.system.OsConstants.ENOENT));
                        if (!agentAbsent) throw connectFailure;
                    }
                    if (!agentAbsent) {
                        // LocalSocket creates its descriptor on connect.
                        socket.setSoTimeout(3000);
                        java.io.BufferedReader reader = new java.io.BufferedReader(new java.io.InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
                        String greeting = reader.readLine();
                        if (greeting == null || !greeting.startsWith("OK")) throw new IOException("Agente indisponível");
                        socket.getOutputStream().write("KILLAGENT\n".getBytes(StandardCharsets.US_ASCII));
                        socket.getOutputStream().flush();
                        String reply = reader.readLine();
                        if (reply != null && !reply.startsWith("OK")) throw new IOException("Agente não encerrou");
                    }
                } catch (IOException e) { throw new IOException("Não foi possível encerrar o agente da relação", e); }
            }
            deleteTree(target);
        } finally { release(target, lock); }
    }

    private static void deleteTree(File item) throws IOException {
        try {
            android.system.StructStat st = Os.lstat(item.getAbsolutePath());
            if (android.system.OsConstants.S_ISDIR(st.st_mode)) {
                File[] children = item.listFiles();
                if (children == null) throw new IOException("Diretório indisponível");
                for (File child : children) deleteTree(child);
            }
            if (!item.delete()) {
                // The agent may unlink its socket after lstat but before delete.
                try { Os.lstat(item.getAbsolutePath()); }
                catch (android.system.ErrnoException e) {
                    if (e.errno == android.system.OsConstants.ENOENT) return;
                    throw e;
                }
                throw new IOException("Não foi possível apagar a relação");
            }
        } catch (android.system.ErrnoException e) {
            if (e.errno != android.system.OsConstants.ENOENT) throw new IOException("Não foi possível apagar a relação", e);
        }
    }

    private static final class Sink implements Runnable {
        private final InputStream input;
        private final int limit;
        private final Process process;
        private final AtomicBoolean failed;
        private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        Sink(InputStream in, int max, Process p, AtomicBoolean fail) { input = in; limit = max; process = p; failed = fail; }
        public void run() {
            try (InputStream in = input) {
                byte[] chunk = new byte[4096]; int n;
                while ((n = in.read(chunk)) != -1) {
                    if (n > limit - buffer.size()) { failed.set(true); process.destroy(); return; }
                    buffer.write(chunk, 0, n);
                }
            } catch (IOException e) { failed.set(true); }
        }
        byte[] bytes() { return buffer.toByteArray(); }
    }
}
