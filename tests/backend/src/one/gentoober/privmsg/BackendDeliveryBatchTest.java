package one.gentoober.privmsg;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.lang.reflect.Method;
import java.util.concurrent.TimeUnit;

/** Real GnuPG, synthetic onion network and persistent snapshots. */
public final class BackendDeliveryBatchTest {
    private static void check(boolean condition,String message) { BackendTest.check(condition,message); }
    private static JSONObject req(String id) throws Exception { return BackendTest.request(id); }
    private static JSONArray messages(AndroidBackend b,String id) throws Exception { return BackendTest.conversation(b,id).getJSONArray("messages"); }
    private static void wake(AndroidBackend b,String id) throws Exception {
        Method m=AndroidBackend.class.getDeclaredMethod("schedulePump",String.class);
        m.setAccessible(true); m.invoke(b,id);
    }
    private static int saves(Context c) { return SecureStore.saves.get(c.getFilesDir().toString()).get(); }
    private static boolean delivered(JSONArray list,int start,int count) throws Exception {
        if(list.length()<start+count) return false;
        for(int n=start;n<start+count;n++) if(!"delivered".equals(list.getJSONObject(n).optString("delivery"))) return false;
        return true;
    }
    public static void main(String[] args) throws Exception {
        Context ca=new Context(new File(args[0],"batch-a")), cb=new Context(new File(args[0],"batch-b"));
        AndroidBackend a=new AndroidBackend(ca), b=new AndroidBackend(cb);
        a.call("create_profile",new JSONObject()); b.call("create_profile",new JSONObject());
        String invite=a.call("create_invite",new JSONObject().put("alias","B")).getString("invite");
        String id=b.call("accept_invite",new JSONObject().put("alias","A").put("invite",invite)).getString("relation");
        BackendTest.waitFor(()->!BackendTest.conversation(a,id).optString("peer_fingerprint").isEmpty(),"join não concluído");
        BackendTest.awaitComparison(b,id);
        a.call("confirm_fingerprints",req(id)); b.call("confirm_fingerprints",req(id));
        BackendTest.waitFor(()->BackendTest.conversation(a,id).optBoolean("peer_verified") && BackendTest.conversation(b,id).optBoolean("peer_verified"),"confirmação não concluída");
        Thread.sleep(500);

        // Queue all messages before waking the sender; the receiver still saves
        // every incoming message before issuing its individual GPG-signed ACK.
        TorBackend.networkSuspended=true;
        for(int i=0;i<4;i++) a.call("send_message",req(id).put("text","lote-"+i));
        Thread.sleep(1000);
        int before=saves(ca), receiverBefore=saves(cb);
        TorBackend.networkSuspended=false; wake(a,id);
        BackendTest.waitFor(()->delivered(messages(a,id),0,4),"lote não entregue");
        check(saves(ca)-before==1,"quatro recibos não foram persistidos em um lote");
        check(saves(cb)-receiverBefore>=4,"destinatário não persistiu cada mensagem antes do recibo");
        check(messages(b,id).length()==4,"mensagens do lote não recebidas");

        // The recipient persists each message even if the sender's batch
        // commit fails. After recovery no queued text or receipt may be lost.
        TorBackend.networkSuspended=true;
        for(int i=0;i<4;i++) a.call("send_message",req(id).put("text","falha-local-"+i));
        Thread.sleep(1000);
        SecureStore.failPath=ca.getFilesDir().toString();
        TorBackend.networkSuspended=false; wake(a,id);
        check(SecureStore.failure.await(20,TimeUnit.SECONDS),"falha de gravação do lote não injetada");
        TorBackend.networkSuspended=false; wake(a,id);
        BackendTest.waitFor(()->delivered(messages(a,id),4,4),"lote não recuperado após falha de gravação");
        check(messages(b,id).length()==8,"duplicata ou perda após falha de gravação");

        // Lose the second response and stop the network at that exact point.
        // The first validated ACK must be committed even though pump exits by exception.
        TorBackend.networkSuspended=true;
        a.call("send_message",req(id).put("text","antes-da-falha"));
        a.call("send_message",req(id).put("text","recibo-perdido"));
        Thread.sleep(1000);
        String secondCipher=messages(a,id).getJSONObject(9).getString("cipher");
        java.util.concurrent.CountDownLatch lost=new java.util.concurrent.CountDownLatch(1);
        TorBackend.loseCondition=packet->{
            if(!secondCipher.equals(packet.optString("payload"))) return false;
            TorBackend.networkSuspended=true; lost.countDown(); return true;
        };
        TorBackend.loseNextReply=true;
        TorBackend.networkSuspended=false; wake(a,id);
        check(lost.await(20,TimeUnit.SECONDS),"perda de recibo não injetada");
        BackendTest.waitFor(()->"delivered".equals(messages(a,id).getJSONObject(8).optString("delivery")),"ACK anterior à falha não persistido");
        check("queued".equals(messages(a,id).getJSONObject(9).optString("delivery")),"recibo perdido marcado como entregue");
        check(messages(b,id).length()==10,"destinatário não persistiu antes da perda");
        TorBackend.loseCondition=null;
        TorBackend.closeContext(cb);
        AndroidBackend restarted=new AndroidBackend(cb);
        BackendTest.conversation(restarted,id); // Start its synthetic listener.
        TorBackend.networkSuspended=false; wake(a,id);
        BackendTest.waitFor(()->delivered(messages(a,id),8,2),"recibo perdido não foi recuperado");
        check(messages(restarted,id).length()==10,"duplicata após reinício");

        // Block while the second send waits: the first ACK is already valid but
        // its uncommitted batch must not override the newly blocked relation.
        TorBackend.networkSuspended=true;
        a.call("send_message",req(id).put("text","antes-do-bloqueio"));
        a.call("send_message",req(id).put("text","em-transito"));
        Thread.sleep(1000);
        String firstCipher=messages(a,id).getJSONObject(10).getString("cipher");
        TorBackend.stallEntered=new java.util.concurrent.CountDownLatch(1);
        TorBackend.stallRelease=new java.util.concurrent.CountDownLatch(1);
        TorBackend.loseCondition=packet->{
            if(firstCipher.equals(packet.optString("payload"))) TorBackend.stallNextSend=true;
            return false;
        };
        TorBackend.loseNextReply=true;
        TorBackend.networkSuspended=false; wake(a,id);
        check(TorBackend.stallEntered.await(20,TimeUnit.SECONDS),"segundo envio não foi pausado");
        a.call("block",req(id)); TorBackend.stallRelease.countDown();
        Thread.sleep(1000);
        check("queued".equals(messages(a,id).getJSONObject(10).optString("delivery")),"lote aplicou recibo após bloqueio");
        TorBackend.loseNextReply=false; TorBackend.loseCondition=null;
        a.call("end",req(id)); restarted.call("end",req(id));
        System.out.println("PASS: lote, flush após falha, recibo perdido, deduplicação e bloqueio em trânsito (GnuPG real)");
    }
}
