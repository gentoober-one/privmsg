package one.gentoober.privmsg;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;

public class GpgProcessTest {
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
    private static ProcessBuilder child(String mode, File marker) {
        return new ProcessBuilder(System.getProperty("java.home") + "/bin/java", "-cp",
            System.getProperty("java.class.path"), GpgProcessTest.class.getName(), mode,
            marker.getAbsolutePath());
    }
    private static void expectFailure(ProcessBuilder command, long timeout) throws Exception {
        try { GpgEngine.runProcess(command, new byte[262144], 200000, timeout); }
        catch (IOException expected) { return; }
        throw new AssertionError("process should fail");
    }
    public static void main(String[] args) throws Exception {
        if (args.length != 0) {
            File marker = new File(args[1]);
            Files.write(marker.toPath(), new File("/proc/self").getCanonicalPath().getBytes("UTF-8"));
            if (args[0].equals("sleep")) { Thread.sleep(30000); return; }
            if (args[0].equals("overflow")) {
                byte[] block = new byte[4096];
                for (int i=0; i<100; i++) System.out.write(block);
                System.out.flush(); return;
            }
            byte[] block = new byte[4096]; Arrays.fill(block, (byte)'x');
            for (int i=0; i<24; i++) { System.out.write(block); System.err.write(block); }
            System.err.println("\n[GNUPG:] TEST_OK");
            System.err.flush(); System.out.flush();
            ByteArrayOutputStream input = new ByteArrayOutputStream();
            int n; while ((n = System.in.read(block)) != -1) input.write(block, 0, n);
            System.out.write(input.size() == 262144 ? 1 : 0); System.out.flush();
            return;
        }
        File dir = Files.createTempDirectory("gpg-process-test-").toFile();
        File marker = new File(dir, "pid");
        GpgEngine.Result normal = GpgEngine.runProcess(child("normal", marker), new byte[262144], 200000, 10000);
        check(normal.exitCode == 0 && normal.stdout.length == 98305 && normal.stdout[98304] == 1, "pipe concurrency code=" + normal.exitCode + " length=" + normal.stdout.length + " status=" + normal.status);
        check(normal.status.equals("[GNUPG:] TEST_OK\n"), "filtered status");
        expectFailure(child("overflow", marker), 10000);
        long start = System.nanoTime();
        expectFailure(child("sleep", marker), 400);
        check((System.nanoTime() - start) / 1000000 < 5000, "timeout did not stop process");
        String pid = new String(Files.readAllBytes(marker.toPath()), "UTF-8");
        check(!new File(pid).exists(), "timeout left process alive");
        AtomicReference<Throwable> error = new AtomicReference<>();
        CountDownLatch started = new CountDownLatch(1);
        File interruptedPid = new File(dir, "interrupted");
        Thread thread = new Thread(() -> {
            started.countDown();
            try { GpgEngine.runProcess(child("sleep", interruptedPid), new byte[0], 1000, 10000); error.set(new AssertionError("no interruption")); }
            catch (IOException expected) { if (!Thread.currentThread().isInterrupted()) error.set(new AssertionError("interrupt lost")); }
        });
        thread.start(); started.await();
        for (int i=0; i<100 && !interruptedPid.exists(); i++) Thread.sleep(20);
        check(interruptedPid.exists(), "child failed to start");
        thread.interrupt(); thread.join(5000);
        check(!thread.isAlive() && error.get() == null, "interrupted operation failed");
        check(!new File(new String(Files.readAllBytes(interruptedPid.toPath()), "UTF-8")).exists(), "interrupt left process alive");
        AtomicReference<Throwable> concurrentError = new AtomicReference<>();
        Thread[] workers = new Thread[12];
        for (int i=0; i<workers.length; i++) {
            final File m = new File(dir, "parallel-" + i);
            workers[i] = new Thread(() -> {
                try { GpgEngine.Result r = GpgEngine.runProcess(child("normal", m), new byte[262144], 200000, 20000); if (r.stdout.length != 98305) throw new AssertionError(); }
                catch (Throwable e) { concurrentError.compareAndSet(null, e); }
            });
            workers[i].start();
        }
        for (Thread worker : workers) worker.join(25000);
        for (Thread worker : workers) check(!worker.isAlive(), "parallel deadlock");
        if (concurrentError.get() != null) throw new AssertionError("parallel failure", concurrentError.get());
        for (File f : dir.listFiles()) f.delete(); dir.delete();
        System.out.println("GpgEngine process tests: PASS");
    }
}
