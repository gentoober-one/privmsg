package one.gentoober.privmsg;

import android.content.Context;
import org.torproject.jni.TorService;
import net.freehaven.tor.control.TorControlConnection;
import java.io.File;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.InvocationTargetException;
import java.nio.file.Files;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/** Exercises the production SETCONF builder against an isolated real Tor. */
public final class TorDynamicTest {
    @SuppressWarnings("unchecked")
    public static void main(String[] args) throws Exception {
        File base = new File(args[0]);
        Context context = new Context(base);
        String first = new String(new char[64]).replace('\0', 'a');
        String second = new String(new char[64]).replace('\0', 'b');
        String bad = new String(new char[64]).replace('\0', 'c');
        TorBackend a = new TorBackend(context, first, data -> data);
        TorBackend b = new TorBackend(context, second, data -> data);
        TorBackend c = new TorBackend(context, bad, data -> data);
        Field field = TorBackend.class.getDeclaredField("RELATIONS"); field.setAccessible(true);
        Map<String,TorBackend> relations = (Map<String,TorBackend>) field.get(null);
        Field socketField = TorBackend.class.getDeclaredField("listener"); socketField.setAccessible(true);
        Field activeField = TorBackend.class.getDeclaredField("ACTIVE"); activeField.setAccessible(true);
        Method apply = TorBackend.class.getDeclaredMethod("applyRelations", TorService.class); apply.setAccessible(true);
        byte[] loopback = {127,0,0,1};
        try (Socket socket = new Socket(InetAddress.getByAddress(loopback),Integer.parseInt(args[1]));
             ServerSocket sa = new ServerSocket(0,8,InetAddress.getByAddress(loopback));
             ServerSocket sb = new ServerSocket(0,8,InetAddress.getByAddress(loopback));
             ServerSocket sc = new ServerSocket(0,8,InetAddress.getByAddress(loopback))) {
            TorControlConnection control = new TorControlConnection(socket);
            control.launchThread(true); control.authenticate(new byte[0]);
            TorService service = new TorService(control);
            TorBackend.secureHiddenDirectory(context.getDir("onion-"+first,0));
            TorBackend.secureHiddenDirectory(context.getDir("onion-"+second,0));
            socketField.set(a,sa); socketField.set(b,sb); socketField.set(c,sc);
            relations.put(first,a); relations.put(second,b); ((AtomicBoolean)activeField.get(null)).set(true);
            apply.invoke(null,service);
            File h1=new File(context.getDir("onion-"+first,0),"hostname");
            File h2=new File(context.getDir("onion-"+second,0),"hostname");
            String onion1=new String(Files.readAllBytes(h1.toPath()),"US-ASCII");
            String onion2=new String(Files.readAllBytes(h2.toPath()),"US-ASCII");
            if (onion1.equals(onion2)) throw new AssertionError("shared identity");
            try { TorBackend.deleteRelation(context,first); throw new AssertionError("deleted while Tor active"); }
            catch (java.io.IOException expected) { }
            // Make a third service invalid; failed SETCONF must preserve both existing services.
            Files.createFile(new File(base,"onion-"+bad).toPath()); relations.put(bad,c);
            try { apply.invoke(null,service); throw new AssertionError("invalid hidden-service directory accepted"); }
            catch (InvocationTargetException expected) { if (!(expected.getCause() instanceof java.io.IOException)) throw expected; }
            relations.remove(bad);
            String configured=control.getConf("HiddenServiceOptions").toString();
            if (!configured.contains("onion-"+first) || !configured.contains("onion-"+second))
                throw new AssertionError("failed update removed active services: "+configured);
            relations.remove(first); apply.invoke(null,service);
            relations.put(first,a); apply.invoke(null,service);
            if (!onion1.equals(new String(Files.readAllBytes(h1.toPath()),"US-ASCII")) ||
                !onion2.equals(new String(Files.readAllBytes(h2.toPath()),"US-ASCII")))
                throw new AssertionError("onion identity changed after reconfiguration");
            System.out.println("OK: Tor real, múltiplos onions, falha atômica e exclusão bloqueada");
        } finally { relations.clear(); ((AtomicBoolean)activeField.get(null)).set(false); }
    }
}
