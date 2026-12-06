package one.gentoober.privmsg;

import android.content.Context;
import java.io.IOException;
import java.util.Collection;

/** Test-only: this probe exercises Nostr and intentionally never starts Tor. */
public final class ArtiBackend implements AutoCloseable {
    public interface Handler { byte[] receive(byte[] frame) throws Exception; }
    public ArtiBackend(Context context,String id,Handler handler) { }
    public ArtiBackend(Context context,String id,Handler handler,String localPublic,String peerOnion,String peerPrivate) { }
    public static void registerKnownRelations(Context context,Collection<String> ids) throws IOException {
        if(context==null || ids==null || !ids.isEmpty()) throw new IOException("Tor não está disponível na sonda Nostr");
    }
    public static boolean identityUnavailable(String id) { return false; }
    public static String[] generateClientAuth(Context context) throws IOException { throw new IOException("Tor indisponível"); }
    public void start() throws IOException { throw new IOException("Tor indisponível"); }
    public String getOnion() throws IOException { throw new IOException("Tor indisponível"); }
    public byte[] send(String peer,byte[] packet) throws IOException { throw new IOException("Tor indisponível"); }
    public byte[] send(String peer,byte[] packet,Runnable submitted) throws IOException { throw new IOException("Tor indisponível"); }
    public void setPeerAuth(String peer,String key) throws IOException { throw new IOException("Tor indisponível"); }
    public static void deleteRelation(Context context,String id) { }
    @Override public void close() { }
}
