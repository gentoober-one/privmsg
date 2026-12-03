package one.gentoober.privmsg;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

/** Testa formato SOCKS e limites sem Android, Tor ou rede externa. */
public final class TorBackendTest {
    public static void main(String[] args) throws Exception {
        if (TorBackend.parseSocksPort("\"127.0.0.1:9050\"") != 9050) throw new AssertionError("loopback listener not parsed");
        for (String listener : new String[]{"", "\"0.0.0.0:9050\"", "\"127.0.0.1:99999\"", "\"127.0.0.1:1\" \"127.0.0.1:2\""})
            if (TorBackend.parseSocksPort(listener) != 0) throw new AssertionError("unsafe listener accepted");
        final String host = "d573yaiy5tu4qm777cyzcui7gf5jaa5jspe5lk3dbd5pv5lyxcvgy4yd.onion";
        final AtomicReference<Throwable> error = new AtomicReference<Throwable>();
        final ServerSocket proxy = new ServerSocket(0, 1, InetAddress.getByAddress(new byte[]{127,0,0,1}));
        Thread thread = new Thread(new Runnable() { public void run() {
            try (Socket socket = proxy.accept()) {
                DataInputStream in = new DataInputStream(socket.getInputStream());
                DataOutputStream out = new DataOutputStream(socket.getOutputStream());
                if(in.readUnsignedByte()!=5 || in.readUnsignedByte()!=1 || in.readUnsignedByte()!=0) throw new Exception("SOCKS greeting");
                out.write(new byte[]{5,0}); out.flush();
                if(in.readUnsignedByte()!=5 || in.readUnsignedByte()!=1 || in.readUnsignedByte()!=0 || in.readUnsignedByte()!=3) throw new Exception("SOCKS address type");
                byte[] name=new byte[in.readUnsignedByte()]; in.readFully(name);
                if(!host.equals(new String(name,StandardCharsets.US_ASCII)) || in.readUnsignedShort()!=80) throw new Exception("SOCKS host");
                out.write(new byte[]{5,0,0,1,0,0,0,0,0,0}); out.flush();
                int n=in.readInt(); byte[] data=new byte[n]; in.readFully(data);
                if(!"cifra".equals(new String(data,StandardCharsets.US_ASCII))) throw new Exception("frame");
                out.writeInt(2); out.write(new byte[]{'o','k'}); out.flush();
            } catch(Throwable t) { error.set(t); } finally { try { proxy.close(); } catch(IOException ignored) {} }
        }});
        thread.start();
        byte[] response=TorBackend.sendToSocks(host,"cifra".getBytes(StandardCharsets.US_ASCII),proxy.getLocalPort());
        thread.join(3000);
        if(error.get()!=null) throw new AssertionError(error.get());
        if(!"ok".equals(new String(response,StandardCharsets.US_ASCII))) throw new AssertionError("response");
        for(String invalid : new String[]{"example.com", "127.0.0.1", new String(new char[56]).replace('\0','a')+".onion"}) {
            try { TorBackend.sendToSocks(invalid,new byte[]{1}, 1); throw new AssertionError("destination accepted"); }
            catch(IOException expected) {}
        }
        try { TorBackend.sendToSocks(host,new byte[1024*1024+1],1); throw new AssertionError("oversize accepted"); }
        catch(IOException expected) {}
        System.out.println("SOCKS ATYP=3, loopback, limites: OK");
    }
}
