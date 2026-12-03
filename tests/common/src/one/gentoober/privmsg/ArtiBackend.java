package one.gentoober.privmsg;

import android.content.Context;
import java.io.IOException;
import java.util.Collection;

/** Adapter for preexisting host tests; networking here is deliberately simulated
 * or supplied by the fixture's C Tor backend. Real Arti tests use the production class. */
public final class ArtiBackend implements AutoCloseable {
    public interface Handler { byte[] receive(byte[] request) throws Exception; }
    private final TorBackend delegate;
    public ArtiBackend(Context context, String id, Handler handler) {
        delegate = new TorBackend(context, id, handler::receive);
    }
    public static void registerKnownRelations(Context context, Collection<String> ids) { }
    public static boolean identityUnavailable(String id) { return false; }
    public void start() throws Exception { delegate.start(); }
    public String getOnion() throws IOException { return delegate.getOnion(); }
    public byte[] send(String host, byte[] payload) throws Exception { return delegate.send(host, payload); }
    public void close() { delegate.close(); }
    public static void deleteRelation(Context context, String id) throws IOException { TorBackend.deleteRelation(context, id); }
}
