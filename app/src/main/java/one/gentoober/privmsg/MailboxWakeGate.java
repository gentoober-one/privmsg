package one.gentoober.privmsg;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

/** Coalesces wake requests while allowing one successor to a running sync. */
final class MailboxWakeGate {
    private final AtomicReference<String> queued = new AtomicReference<>();

    String request() {
        String ticket = UUID.randomUUID().toString();
        return queued.compareAndSet(null, ticket) ? ticket : null;
    }
    void started(String ticket) {
        if (ticket == null) return;
        for (;;) {
            String current = queued.get();
            if (!ticket.equals(current) || queued.compareAndSet(current, null)) return;
        }
    }
    void reset() { queued.set(null); }
}
