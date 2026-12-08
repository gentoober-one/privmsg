package one.gentoober.privmsg;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

public final class MailboxWakeGateTest {
    private static void check(boolean result) {
        if (!result) throw new AssertionError();
    }

    public static void main(String[] args) throws Exception {
        MailboxWakeGate gate = new MailboxWakeGate();
        String first = gate.request();
        check(first != null);
        check(gate.request() == null);

        // A message saved after a worker starts must schedule a successor.
        // WorkManager serializes Data and returns a distinct String instance.
        gate.started(new String(first));
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger winners = new AtomicInteger();
        Thread[] threads = new Thread[32];
        for (int i = 0; i < threads.length; i++) {
            threads[i] = new Thread(() -> {
                try {
                    start.await();
                    if (gate.request() != null) winners.incrementAndGet();
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            });
            threads[i].start();
        }
        start.countDown();
        for (Thread thread : threads) thread.join();
        check(winners.get() == 1);
        check(gate.request() == null);
        // An old worker or late enqueue failure must not clear the successor.
        gate.started(first);
        check(gate.request() == null);
        gate.reset();
        String next = gate.request();
        check(next != null);
        gate.started(first);
        check(gate.request() == null);
        gate.started(next);
        check(gate.request() != null);
        // A worker persisted across process death may start in a new process.
        MailboxWakeGate restarted = new MailboxWakeGate();
        String afterRestart = restarted.request();
        check(afterRestart != null);
        restarted.started(first);
        check(restarted.request() == null);
        restarted.started(new String(afterRestart));
        check(restarted.request() != null);
        System.out.println("PASS: sincronização ativa recebe sucessor, com solicitações concorrentes agrupadas");
    }
}
