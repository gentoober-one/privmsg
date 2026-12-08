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
    // Host tests use the JDK implementation; production uses a native helper.
    public static String[] generateClientAuth(Context context) throws Exception {
        java.security.KeyPair pair=java.security.KeyPairGenerator.getInstance("X25519").generateKeyPair();
        byte[] secret=((java.security.interfaces.XECPrivateKey)pair.getPrivate()).getScalar().orElseThrow();
        byte[] big=((java.security.interfaces.XECPublicKey)pair.getPublic()).getU().toByteArray();
        byte[] pub=new byte[32];
        for(int i=0;i<32 && i<big.length;i++) pub[i]=big[big.length-1-i];
        return new String[]{base32(secret),base32(pub)};
    }
    private static String base32(byte[] value) {
        String alphabet="ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"; StringBuilder out=new StringBuilder();
        int bits=0,buffer=0;
        for(byte b:value) {buffer=(buffer<<8)|(b&255);bits+=8;while(bits>=5){bits-=5;out.append(alphabet.charAt((buffer>>bits)&31));}}
        if(bits>0) out.append(alphabet.charAt((buffer<<(5-bits))&31));
        return out.toString();
    }
    public ArtiBackend(Context context, String id, Handler handler, String localPublic, String peerOnion, String peerPrivate) throws Exception {
        try {
            java.lang.reflect.Constructor<TorBackend> constructor=TorBackend.class.getDeclaredConstructor(Context.class,String.class,TorBackend.Handler.class,String.class,String.class,String.class);
            delegate=constructor.newInstance(context,id,(TorBackend.Handler)handler::receive,localPublic,peerOnion,peerPrivate);
        } catch(java.lang.reflect.InvocationTargetException e) {
            throw new java.io.IOException("adaptador v2 indisponível",e.getCause());
        }
    }
    public void setPeerAuth(String onion,String privateKey) throws Exception {
        try { TorBackend.class.getDeclaredMethod("setPeerAuth",String.class,String.class).invoke(delegate,onion,privateKey); }
        catch(java.lang.reflect.InvocationTargetException e) { throw new java.io.IOException("autorização indisponível",e.getCause()); }
    }
    public static void registerKnownRelations(Context context, Collection<String> ids) { }
    public static String createLocalIdentity(Context context,String id) throws Exception {
        try {
            java.lang.reflect.Method method=TorBackend.class.getDeclaredMethod("prepareLocal",Context.class,String.class);
            method.setAccessible(true);
            return (String)method.invoke(null,context,id);
        } catch(NoSuchMethodException unavailable) {
            // Some integration fixtures exercise the real C Tor process.
            TorBackend backend=new TorBackend(context,id,data -> data);
            try { backend.start(); return backend.getOnion(); }
            finally { backend.close(); }
        } catch(java.lang.reflect.InvocationTargetException failure) {
            throw new IOException("identidade indisponível",failure.getCause());
        }
    }
    public static boolean identityUnavailable(String id) { return false; }
    public void start() throws Exception { delegate.start(); }
    public String getOnion() throws IOException { return delegate.getOnion(); }
    public byte[] send(String host, byte[] payload) throws Exception { return delegate.send(host, payload); }
    public byte[] send(String host, byte[] payload, Runnable submitted) throws Exception {
        return delegate.send(host,payload,submitted);
    }
    public void close() { delegate.close(); }
    public static void deleteRelation(Context context, String id) throws IOException { TorBackend.deleteRelation(context, id); }
}
