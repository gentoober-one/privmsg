package one.gentoober.privmsg;

import android.content.Context;

/** One backend owns the store, Tor listener and GnuPG instances in this process. */
public final class BackendProvider {
    interface MailboxWake { void wakeMailbox(); }
    private static PrivmsgBackend instance;
    private BackendProvider() { }
    private static synchronized PrivmsgBackend resolve(Context context) throws Exception {
        if (instance == null) instance = new AndroidBackend(context);
        return instance;
    }
    public static PrivmsgBackend create(Context context) {
        final Context application = context.getApplicationContext();
        // Resolve on the backend worker, not Activity.onCreate: key migration
        // can read and re-encrypt many attachment chunks. In Android 15+ the
        // Keystore can also be unavailable while the device is locked. Retry
        // initialization on later calls; never create an empty profile after
        // failure. Once open, all callers share the synchronized instance.
        return (action, args) -> {
            final PrivmsgBackend backend;
            try { backend = resolve(application); }
            catch (Exception unavailable) { throw new IllegalStateException("Estado privado indisponível"); }
            org.json.JSONObject result=backend.call(action, args);
            if(application instanceof MailboxWake && ("send_message".equals(action) || "send_attachment".equals(action) || "send_voice".equals(action) || "retry_mailbox".equals(action) || "mark_read".equals(action))) {
                // A scheduling failure cannot undo a durable local write. Periodic work catches up.
                try { ((MailboxWake)application).wakeMailbox(); } catch(RuntimeException unavailable) { }
            }
            return result;
        };
    }
}
