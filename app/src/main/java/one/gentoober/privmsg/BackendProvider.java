package one.gentoober.privmsg;

import android.content.Context;

/** One backend owns the store, Tor listener and GnuPG instances in this process. */
public final class BackendProvider {
    private static PrivmsgBackend instance;
    private BackendProvider() { }
    public static synchronized PrivmsgBackend create(Context context) {
        if (instance == null) {
            try { instance = new AndroidBackend(context.getApplicationContext()); }
            catch (Exception e) {
                instance = (action, args) -> { throw new IllegalStateException("Estado privado indisponível"); };
            }
        }
        return instance;
    }
}
