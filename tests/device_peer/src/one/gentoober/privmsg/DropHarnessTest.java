package one.gentoober.privmsg;

import android.content.Context;
import java.io.*;
import java.lang.reflect.Field;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Loopback-only test of the test harness, without Tor or Android. */
public final class DropHarnessTest {
    public static void main(String[] args) throws Exception {
        try (ServerSocket server = new ServerSocket(0, 4, InetAddress.getByAddress(new byte[]{127,0,0,1}))) {
            AtomicInteger connections = new AtomicInteger();
            Thread proxy = new Thread(() -> {
                try {
                    while (!server.isClosed()) {
                        try (Socket s=server.accept()) {
                            connections.incrementAndGet();
                            DataInputStream in=new DataInputStream(s.getInputStream());
                            DataOutputStream out=new DataOutputStream(s.getOutputStream());
                            byte[] greeting=new byte[3];in.readFully(greeting);out.write(new byte[]{5,0});out.flush();
                            byte[] header=new byte[4];in.readFully(header);int length=in.readUnsignedByte();
                            byte[] host=new byte[length];in.readFully(host);in.readUnsignedShort();
                            out.write(new byte[]{5,0,0,1,127,0,0,1,0,80});out.flush();
                            int n=in.readInt();byte[] data=new byte[n];in.readFully(data);
                            out.writeInt(2);out.write(new byte[]{'o','k'});out.flush();
                        }
                    }
                } catch (IOException ignored) { }
            });
            proxy.setDaemon(true);proxy.start();
            TorBackend backend=new TorBackend(new Context(new File(args[0],"context")),"a".repeat(64), data -> data);
            Field socks=TorBackend.class.getDeclaredField("socks");socks.setAccessible(true);socks.setInt(backend,server.getLocalPort());
            String host="a".repeat(55)+"d.onion";
            TorBackend.dropPayload="target";TorBackend.dropNext.set(true);
            byte[] normal="{\"payload\":\"other\"}".getBytes(StandardCharsets.UTF_8);
            if(!new String(backend.send(host,normal),StandardCharsets.US_ASCII).equals("ok") || TorBackend.lost.getCount()!=1) throw new AssertionError("incorrect receipt dropped");
            synchronized(TorBackend.gate){TorBackend.holdNetwork=true;}
            ExecutorService pool=Executors.newSingleThreadExecutor();
            Future<?> send=pool.submit(() -> {try {backend.send(host,"{\"payload\":\"target\"}".getBytes(StandardCharsets.UTF_8));throw new AssertionError("target receipt not dropped");} catch(IOException expected) { }catch(Exception e){throw new RuntimeException(e);}});
            Thread.sleep(100);
            if(connections.get()!=1) throw new AssertionError("network not held");
            synchronized(TorBackend.gate){TorBackend.holdNetwork=false;TorBackend.gate.notifyAll();}
            send.get(10,TimeUnit.SECONDS);pool.shutdownNow();
            if(TorBackend.lost.getCount()!=0 || TorBackend.dropNext.get())throw new AssertionError("target receipt not recorded");
            System.out.println("OK: teste identifica mensagem designada, pausa envio e descarta somente seu recibo");
        }
    }
}
