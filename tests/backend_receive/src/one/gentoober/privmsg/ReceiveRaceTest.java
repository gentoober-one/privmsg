package one.gentoober.privmsg;

import android.content.Context;
import org.json.*;
import java.io.*;
import java.lang.reflect.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Real GnuPG, synthetic identities, local transport and storage. */
public final class ReceiveRaceTest {
    static final ExecutorService workers=Executors.newCachedThreadPool();
    static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    static String hex(int n){return String.format(Locale.ROOT,"%064x",n);}
    static JSONObject state(AndroidBackend b)throws Exception{Field f=AndroidBackend.class.getDeclaredField("state");f.setAccessible(true);return (JSONObject)f.get(b);}
    static byte[] receive(AndroidBackend b,String id,byte[] packet)throws Exception{
        Method m=AndroidBackend.class.getDeclaredMethod("receive",String.class,byte[].class);m.setAccessible(true);
        try{return (byte[])m.invoke(b,id,packet);}catch(InvocationTargetException e){throw (Exception)e.getCause();}
    }
    static class Pair {
        Context senderContext; AndroidBackend sender; String id,senderFpr,recipientFpr; OpenPgp pgp;
        Pair(File dir,AndroidBackend receiver,String name)throws Exception{
            senderContext=new Context(new File(dir,name));sender=new AndroidBackend(senderContext);sender.call("create_profile",new JSONObject());
            String invite=receiver.call("create_invite",new JSONObject().put("alias",name)).getString("invite");
            id=sender.call("accept_invite",new JSONObject().put("alias","R").put("invite",invite)).getString("relation");
            BackendTest.waitFor(()->"ready_to_compare".equals(BackendTest.conversation(receiver,id).optString("state")) &&
                "ready_to_compare".equals(BackendTest.conversation(sender,id).optString("state")),"identities or join receipt unavailable");
            receiver.call("confirm_fingerprints",BackendTest.request(id));sender.call("confirm_fingerprints",BackendTest.request(id));
            BackendTest.waitFor(()->BackendTest.conversation(receiver,id).optBoolean("peer_verified") && BackendTest.conversation(sender,id).optBoolean("peer_verified"),"confirm");
            senderFpr=BackendTest.conversation(sender,id).getString("local_fingerprint");recipientFpr=BackendTest.conversation(receiver,id).getString("local_fingerprint");
            pgp=new OpenPgp(new GpgEngine(senderContext,id));
        }
        byte[] frame(int serial)throws Exception{
            long now=System.currentTimeMillis()/1000;
            JSONObject msg=new JSONObject().put("v",1).put("conversation",id).put("sender",senderFpr).put("recipient",recipientFpr).put("type","text").put("id",hex(serial)).put("text","synthetic "+serial).put("created",now).put("expires",now+7L*86400);
            return new JSONObject().put("kind","message").put("payload",Base64.getUrlEncoder().encodeToString(pgp.seal(msg,senderFpr,recipientFpr))).toString().getBytes(StandardCharsets.UTF_8);
        }
        void verifyAck(byte[] response,int serial)throws Exception{
            byte[] cipher=Base64.getUrlDecoder().decode(new JSONObject(new String(response,StandardCharsets.UTF_8)).getString("payload"));
            JSONObject ack=pgp.open(cipher,recipientFpr,senderFpr,id,Collections.singleton("ack"));
            check(hex(serial).equals(ack.getString("reference")),"recibo incorreto");
        }
    }
    static class Gate {
        final CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1);final AtomicBoolean first=new AtomicBoolean();
        Gate(Context receiver,String id,String command){
            this(receiver,id,command,15);
        }
        Gate(Context receiver,String id,String command,int seconds){
            this(receiver,id,command,seconds,null);
        }
        Gate(Context receiver,String id,String command,int seconds,java.util.concurrent.atomic.AtomicReference<Thread> targetThread){
            String target=new File(receiver.getFilesDir(),"gpg-"+id).getAbsolutePath();
            GpgEngine.afterRun=(home,args)->{
                if(home.equals(target)&&args.contains(command)&&(targetThread==null || targetThread.get()==Thread.currentThread())&&first.compareAndSet(false,true)){
                    entered.countDown();try{if(!release.await(seconds,TimeUnit.SECONDS))throw new IOException("gate timeout");}catch(InterruptedException e){Thread.currentThread().interrupt();throw new IOException(e);}
                }
            };
        }
        void waitEntered()throws Exception{check(entered.await(10,TimeUnit.SECONDS),"GPG não alcançou barreira");}
        void free(){GpgEngine.afterRun=null;release.countDown();}
    }
    static void rejected(Future<byte[]> f)throws Exception{
        try{f.get(15,TimeUnit.SECONDS);throw new AssertionError("recepção retornou confirmação após mudança de estado");}
        catch(ExecutionException expected){}
    }
    static int messages(AndroidBackend b,String id)throws Exception{return BackendTest.conversation(b,id).getJSONArray("messages").length();}
    public static void main(String[] args)throws Exception{
        File dir=new File(args[0],"races");Context ctx=new Context(new File(dir,"receiver"));AndroidBackend r=new AndroidBackend(ctx);r.call("create_profile",new JSONObject());
        Pair a=new Pair(dir,r,"a"), b=new Pair(dir,r,"b"), c=new Pair(dir,r,"c");
        Thread.sleep(1000);TorBackend.networkSuspended=true;
        // Two identical frames racing must persist once and both return valid acknowledgments.
        byte[] duplicate=a.frame(1);Future<byte[]> d1=workers.submit(()->receive(r,a.id,duplicate)),d2=workers.submit(()->receive(r,a.id,duplicate));
        a.verifyAck(d1.get(20,TimeUnit.SECONDS),1);a.verifyAck(d2.get(20,TimeUnit.SECONDS),1);
        check(messages(r,a.id)==1,"duplicata concorrente persistida duas vezes");
        // An acknowledged message exists in the persisted snapshot, including deduplication.
        AndroidBackend restarted=new AndroidBackend(ctx);check(messages(restarted,a.id)==1,"ACK antes da persistência do histórico");
        check(state(restarted).getJSONObject("contacts").getJSONObject(a.id).getJSONObject("seen").has(hex(1)),"ACK antes do registro de deduplicação");
        byte[] a2=a.frame(2),b2=b.frame(3);Gate progress=new Gate(ctx,a.id,"--decrypt");
        Future<byte[]> stalled=workers.submit(()->receive(r,a.id,a2));progress.waitEntered();
        Future<byte[]> other=workers.submit(()->receive(r,b.id,b2));b.verifyAck(other.get(8,TimeUnit.SECONDS),3);
        progress.free();a.verifyAck(stalled.get(15,TimeUnit.SECONDS),2);
        // Prepare a genuinely signed replacement join for this exact relation.
        Context evilContext=new Context(new File(dir,"replacement"));
        OpenPgp evil=new OpenPgp(new GpgEngine(evilContext,hex(999)));
        String evilFpr=evil.generate();
        OpenPgp receiverPgp=new OpenPgp(new GpgEngine(ctx,a.id));
        evil.importPublic(receiverPgp.exportPublic(a.recipientFpr));
        JSONObject replacement=new JSONObject().put("v",1).put("conversation",a.id).put("id",hex(998)).put("sender",evilFpr).put("recipient",a.recipientFpr).put("type","join").put("token",hex(997)).put("onion","d573yaiy5tu4qm777cyzcui7gf5jaa5jspe5lk3dbd5pv5lyxcvgy4yd.onion");
        byte[] replacementFrame=new JSONObject().put("kind","join").put("public_key",Base64.getUrlEncoder().encodeToString(evil.exportPublic(evilFpr))).put("payload",Base64.getUrlEncoder().encodeToString(evil.seal(replacement,evilFpr,a.recipientFpr))).toString().getBytes(StandardCharsets.UTF_8);
        // A forged replacement must not disrupt an in-flight legitimate message.
        byte[] changing=a.frame(4);Gate change=new Gate(ctx,a.id,"--decrypt");Future<byte[]> f=workers.submit(()->receive(r,a.id,changing));change.waitEntered();
        BackendTest.reject(()->receive(r,a.id,replacementFrame),"join com chave substituta foi aceito");
        check(!"key_changed".equals(BackendTest.conversation(r,a.id).getString("state")),"join não autenticado suspendeu a relação");
        change.free();a.verifyAck(f.get(15,TimeUnit.SECONDS),4);check(messages(r,a.id)==3,"mensagem legítima perdida após join substituto");
        // Recheck still rejects an actual state change occurring during decrypt.
        byte[] stateChange=a.frame(8);Gate stateGate=new Gate(ctx,a.id,"--decrypt");Future<byte[]> stateFuture=workers.submit(()->receive(r,a.id,stateChange));stateGate.waitEntered();
        synchronized(r){state(r).getJSONObject("contacts").getJSONObject(a.id).put("key_changed",true);}
        stateGate.free();rejected(stateFuture);check(messages(r,a.id)==3,"mensagem persistida após mudança de estado");
        synchronized(r){state(r).getJSONObject("contacts").getJSONObject(a.id).put("key_changed",false).put("local_verified",true).put("peer_verified",true);}
        // Blocking while validation is outside the monitor discards the message.
        byte[] blocking=c.frame(7);Gate block=new Gate(ctx,c.id,"--decrypt");Future<byte[]> blocked=workers.submit(()->receive(r,c.id,blocking));block.waitEntered();
        r.call("block",BackendTest.request(c.id));block.free();rejected(blocked);check(messages(r,c.id)==0,"mensagem persistida após bloqueio");
        // Ending another relationship while GPG has completed must not publish the message.
        byte[] ending=b.frame(5);Gate end=new Gate(ctx,b.id,"--decrypt");Future<byte[]> e=workers.submit(()->receive(r,b.id,ending));end.waitEntered();
        r.call("end",BackendTest.request(b.id));end.free();rejected(e);
        check(!state(r).getJSONObject("contacts").has(b.id),"contato encerrado reapareceu");
        // A block after commit but before ACK encryption finishes suppresses the ACK.
        byte[] beforeAck=a.frame(6);Gate seal=new Gate(ctx,a.id,"--encrypt");Future<byte[]> s=workers.submit(()->receive(r,a.id,beforeAck));seal.waitEntered();
        r.call("block",BackendTest.request(a.id));seal.free();rejected(s);
        check(messages(r,a.id)==4,"mensagem já persistida antes do bloqueio desapareceu");
        workers.shutdownNow();System.out.println("PASS: duplicata, persistência antes do ACK, progresso de outro contato e corridas de troca, encerramento e bloqueio");
    }
}
