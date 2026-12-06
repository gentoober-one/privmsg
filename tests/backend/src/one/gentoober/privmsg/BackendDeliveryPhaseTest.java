package one.gentoober.privmsg;

import android.content.Context;
import java.io.File;
import java.lang.reflect.Method;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.json.JSONObject;

/** Real OpenPGP with a synthetic onion network and controlled send/ACK timing. */
public final class BackendDeliveryPhaseTest {
    private static void check(boolean value,String message) { BackendTest.check(value,message); }
    private static JSONObject req(String id) throws Exception { return BackendTest.request(id); }
    private static JSONObject conversation(AndroidBackend b,String id) throws Exception { return BackendTest.conversation(b,id); }
    private static void wake(AndroidBackend b,String id) throws Exception {
        Method m=AndroidBackend.class.getDeclaredMethod("schedulePump",String.class);
        m.setAccessible(true); m.invoke(b,id);
    }
    private static String phase(AndroidBackend b,String id,String mid) throws Exception {
        return conversation(b,id).getJSONObject("delivery_phases").optString(mid,"");
    }
    public static void main(String[] args) throws Exception {
        Context ca=new Context(new File(args[0],"phase-a")), cb=new Context(new File(args[0],"phase-b"));
        AndroidBackend a=new AndroidBackend(ca), b=new AndroidBackend(cb);
        a.call("create_profile",new JSONObject()); b.call("create_profile",new JSONObject());
        String invite=a.call("create_invite",new JSONObject().put("alias","B")).getString("invite");
        String id=b.call("accept_invite",new JSONObject().put("alias","A").put("invite",invite)).getString("relation");
        BackendTest.waitFor(()->"ready_to_compare".equals(conversation(a,id).optString("state")) && "ready_to_compare".equals(conversation(b,id).optString("state")),"join não concluído");
        a.call("confirm_fingerprints",req(id)); b.call("confirm_fingerprints",req(id));
        BackendTest.waitFor(()->conversation(a,id).optBoolean("peer_verified") && conversation(b,id).optBoolean("peer_verified"),"confirmação não concluída");
        Thread.sleep(500);
        TorBackend.networkSuspended=true;
        a.call("send_message",req(id).put("text","fase sintética"));
        Thread.sleep(1000);
        JSONObject pending=conversation(a,id).getJSONArray("messages").getJSONObject(0);
        String mid=pending.getString("id");
        check("queued".equals(pending.getString("delivery")),"fila não preservada após falha de transporte");
        check("".equals(phase(a,id,mid)),"fase transitória preservada após falha");

        TorBackend.stallEntered=new CountDownLatch(1); TorBackend.stallRelease=new CountDownLatch(1);
        TorBackend.submittedEntered=new CountDownLatch(1); TorBackend.submittedRelease=new CountDownLatch(1);
        TorBackend.stallNextSend=true; TorBackend.stallAfterSubmitted=true;
        TorBackend.networkSuspended=false; wake(a,id);
        check(TorBackend.stallEntered.await(20,TimeUnit.SECONDS),"envio não iniciado");
        check("sending".equals(phase(a,id,mid)),"fase enviando não observada");
        TorBackend.stallRelease.countDown();
        check(TorBackend.submittedEntered.await(20,TimeUnit.SECONDS),"quadro não submetido");
        check("awaiting_ack".equals(phase(a,id,mid)),"espera de recibo não observada");
        check("queued".equals(conversation(a,id).getJSONArray("messages").getJSONObject(0).getString("delivery")),"entrega indicada sem recibo autenticado");
        check(conversation(b,id).getJSONArray("messages").length()==0,"destinatário recebeu antes da liberação simulada");
        TorBackend.submittedRelease.countDown();
        BackendTest.waitFor(()->"delivered".equals(conversation(a,id).getJSONArray("messages").getJSONObject(0).optString("delivery")),"recibo autenticado não aplicado");
        check("".equals(phase(a,id,mid)),"fase transitória não removida após recibo");
        check(conversation(b,id).getJSONArray("messages").length()==1,"entrega inesperada");
        a.call("end",req(id)); b.call("end",req(id));
        System.out.println("PASS: fila, enviando, aguardar recibo, recibo autenticado e fase transitória (GnuPG real)");
    }
}
