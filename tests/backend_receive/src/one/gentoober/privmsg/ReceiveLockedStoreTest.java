package one.gentoober.privmsg;

import android.content.Context;
import org.json.JSONObject;
import java.io.File;
import java.nio.file.Files;
import java.util.concurrent.Future;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.lang.reflect.*;
import java.util.Map;

/** Synthetic locked Keystore and real GnuPG: never ACK memory-only state. */
public final class ReceiveLockedStoreTest {
    private static void check(boolean value,String message){if(!value)throw new AssertionError(message);}
    private static void quiescePump(AndroidBackend backend,String id) throws Exception {
        Method cancel=AndroidBackend.class.getDeclaredMethod("cancelPump",String.class); cancel.setAccessible(true);
        Field field=AndroidBackend.class.getDeclaredField("delivery"); field.setAccessible(true);
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(30);
        while(System.nanoTime()<deadline) {
            synchronized(backend) {
                Map<?,?> slots=(Map<?,?>)field.get(backend); Object slot=slots.get(id);
                if(slot==null) return;
                Field running=slot.getClass().getDeclaredField("running"); running.setAccessible(true);
                if(!running.getBoolean(slot)) { cancel.invoke(backend,id); return; }
            }
            Thread.sleep(20);
        }
        throw new AssertionError("agendador não ficou ocioso antes da barreira");
    }
    private static void lockedScenario(AndroidBackend receiver, Context context, ReceiveRaceTest.Pair sender, int serial, boolean committed) throws Exception {
        byte[] frame=sender.frame(serial);
        String path=context.getFilesDir().toString();
        SecureStore.persistBeforeLockedFailure=committed;
        SecureStore.lockedPath=path;
        try {
            BackendTest.reject(()->ReceiveRaceTest.receive(receiver,sender.id,frame),"falha dupla retornou ACK");
            BackendTest.reject(()->receiver.call("get_conversation",BackendTest.request(sender.id)),"estado não confirmado foi exposto");
            BackendTest.reject(()->ReceiveRaceTest.receive(receiver,sender.id,frame),"duplicata retornou ACK com chave indisponível");
        } finally { SecureStore.lockedPath=null; SecureStore.persistBeforeLockedFailure=false; }
        byte[] ack=ReceiveRaceTest.receive(receiver,sender.id,frame);
        sender.verifyAck(ack,serial);
        AndroidBackend restarted=new AndroidBackend(context);
        JSONObject durable=ReceiveRaceTest.state(restarted).getJSONObject("contacts").getJSONObject(sender.id);
        check(durable.getJSONObject("seen").has(ReceiveRaceTest.hex(serial)),"ACK sem deduplicação persistida");
        int count=0;
        for(int i=0;i<durable.getJSONArray("messages").length();i++)
            if(ReceiveRaceTest.hex(serial).equals(durable.getJSONArray("messages").getJSONObject(i).optString("id"))) count++;
        check(count==1,"ACK sem mensagem persistida exatamente uma vez");
        sender.verifyAck(ReceiveRaceTest.receive(receiver,sender.id,frame),serial);
    }
    private static void attachmentScenario(AndroidBackend backend, Context context, ReceiveRaceTest.Pair peer, File dir, boolean committed) throws Exception {
        File source=new File(dir,committed ? "committed.bin" : "not-committed.bin"); Files.write(source.toPath(),new byte[]{1,2,3,4,5});
        File chunks=new File(context.getFilesDir(),"attachments");
        int before=chunks.list().length;
        SecureStore.persistBeforeLockedFailure=committed; SecureStore.lockedPath=context.getFilesDir().toString();
        try {
            BackendTest.reject(()->backend.call("send_attachment",BackendTest.request(peer.id).put("name",source.getName()).put("mime","application/octet-stream").put("uri",source.toString())),"envio com escrita indisponível aceito");
            check(chunks.list().length==before+1,"fragmento removido apesar de estado incerto");
        } finally { SecureStore.lockedPath=null; SecureStore.persistBeforeLockedFailure=false; }
        BackendTest.conversation(backend,peer.id); // resolve the ambiguous write first
        AndroidBackend reopened=new AndroidBackend(context); // startup sweeps only unreferenced chunks
        check(chunks.list().length==before+(committed ? 1 : 0),"fragmentos não correspondem ao estado persistido");
        if(committed) {
            JSONObject conversation=BackendTest.conversation(reopened,peer.id);
            boolean found=false;
            for(int i=0;i<conversation.getJSONArray("messages").length();i++) {
                JSONObject item=conversation.getJSONArray("messages").getJSONObject(i);
                if(source.getName().equals(item.optString("name"))) {found=true; break;}
            }
            check(found,"fila de anexo persistida desapareceu");
        }
    }
    private static void stalePumpScenario(AndroidBackend backend, Context context, ReceiveRaceTest.Pair peer) throws Exception {
        Method cancel=AndroidBackend.class.getDeclaredMethod("cancelPump",String.class); cancel.setAccessible(true); cancel.invoke(backend,peer.id);
        Field field=AndroidBackend.class.getDeclaredField("connections"); field.setAccessible(true);
        synchronized(backend) {
            @SuppressWarnings("unchecked") Map<String,Object> connections=(Map<String,Object>)field.get(backend);
            Object old=connections.remove(peer.id);
            if(old!=null) { Method close=old.getClass().getDeclaredMethod("close"); close.setAccessible(true); close.invoke(old); }
        }
        TorBackend.networkSuspended=false; TorBackend.stallStartContext=context;
        TorBackend.stallStartEntered=new CountDownLatch(1); TorBackend.stallStartRelease=new CountDownLatch(1);
        Method pump=AndroidBackend.class.getDeclaredMethod("pump",String.class); pump.setAccessible(true);
        Future<?> inFlight=ReceiveRaceTest.workers.submit(()->{try{pump.invoke(backend,peer.id);}catch(Exception e){throw new RuntimeException(e);}});
        try {
            check(TorBackend.stallStartEntered.await(10,TimeUnit.SECONDS),"pump não iniciou Tor");
            SecureStore.lockedPath=context.getFilesDir().toString(); SecureStore.persistBeforeLockedFailure=false;
            BackendTest.reject(()->backend.call("send_message",BackendTest.request(peer.id).put("text","nao persistida")),"escrita indisponível aceita");
            SecureStore.lockedPath=null;
            TorBackend.stallStartContext=null; TorBackend.stallStartRelease.countDown();
            inFlight.get(15,TimeUnit.SECONDS);
            Thread.sleep(500);
            JSONObject remote=BackendTest.conversation(peer.sender,peer.id);
            for(int i=0;i<remote.getJSONArray("messages").length();i++)
                check(!"nao persistida".equals(remote.getJSONArray("messages").getJSONObject(i).optString("text")),"pump transmitiu fila não persistida após reload");
        } finally { SecureStore.lockedPath=null; TorBackend.stallStartContext=null; TorBackend.stallStartRelease.countDown(); TorBackend.networkSuspended=true; }
    }
    public static void main(String[] args) throws Exception {
        File dir=new File(args[0],"locked-store");
        Context ctx=new Context(new File(dir,"receiver")); AndroidBackend receiver=new AndroidBackend(ctx);
        receiver.call("create_profile",new JSONObject()); ReceiveRaceTest.Pair sender=new ReceiveRaceTest.Pair(dir,receiver,"sender");
        TorBackend.networkSuspended=true;
        lockedScenario(receiver,ctx,sender,310,false);
        lockedScenario(receiver,ctx,sender,311,true);
        // Failure after another message is durable but while its ACK is sealed:
        // returning that ACK is prohibited until state is readable again.
        quiescePump(receiver,sender.id);
        byte[] first=sender.frame(312),second=sender.frame(313);
        java.util.concurrent.atomic.AtomicReference<Thread> receivingThread=new java.util.concurrent.atomic.AtomicReference<>();
        ReceiveRaceTest.Gate gate=new ReceiveRaceTest.Gate(ctx,sender.id,"--encrypt",60,receivingThread);
        Future<byte[]> inFlight=ReceiveRaceTest.workers.submit(()->{receivingThread.set(Thread.currentThread());return ReceiveRaceTest.receive(receiver,sender.id,first);});
        gate.waitEntered(); SecureStore.lockedPath=ctx.getFilesDir().toString();
        try {
            check(!inFlight.isDone(),"barreira não capturou a geração do ACK em teste");
            int savesBefore=SecureStore.lockedSaveAttempts.get();
            BackendTest.reject(()->ReceiveRaceTest.receive(receiver,sender.id,second),"falha concorrente devolveu ACK");
            check(SecureStore.lockedSaveAttempts.get()>savesBefore,"segunda recepção não chegou à falha de persistência");
            Field uncertain=AndroidBackend.class.getDeclaredField("stateUncertain"); uncertain.setAccessible(true);
            synchronized(receiver) { check(uncertain.getBoolean(receiver),"falha concorrente não deixou o estado incerto"); }
            gate.free(); ReceiveRaceTest.rejected(inFlight);
        } finally {gate.free(); SecureStore.lockedPath=null;}
        sender.verifyAck(ReceiveRaceTest.receive(receiver,sender.id,first),312);
        stalePumpScenario(receiver,ctx,sender);
        attachmentScenario(receiver,ctx,sender,dir,false);
        attachmentScenario(receiver,ctx,sender,dir,true);
        ReceiveRaceTest.workers.shutdownNow();
        System.out.println("PASS: falha de save e load, recuperação antes do ACK, commits ambíguos e reinício");
    }
}
