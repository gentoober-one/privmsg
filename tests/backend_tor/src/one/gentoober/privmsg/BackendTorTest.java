package one.gentoober.privmsg;
import android.content.Context;
import org.json.JSONObject;
import java.io.File;
import java.util.concurrent.*;

/** GnuPG e Tor Linux reais; Android keystore e JNI são simulados. */
public class BackendTorTest {
    interface Condition { boolean okay() throws Exception; }
    // A Tor bootstrap can take 180 seconds and publication of the onion is
    // asynchronous. The production retry delay can reach five minutes.
    // Keep the real-network deadline above both bounds without weakening any
    // delivery/deduplication assertion; diagnostics never print contact data.
    static void waitFor(Condition condition,String phase) throws Exception {
        long started=System.nanoTime();
        long deadline=started+TimeUnit.MINUTES.toNanos(10);
        long nextReport=started+TimeUnit.SECONDS.toNanos(45);
        System.out.println("Tor real: aguardando " + phase);
        while(System.nanoTime()-deadline<0) {
            if(condition.okay()) {
                System.out.println("Tor real: " + phase + " concluída em " + TimeUnit.NANOSECONDS.toSeconds(System.nanoTime()-started) + " s");
                return;
            }
            if(System.nanoTime()-nextReport>=0) {
                System.out.println("Tor real: ainda aguardando " + phase + " (" + TimeUnit.NANOSECONDS.toSeconds(System.nanoTime()-started) + " s)");
                nextReport=System.nanoTime()+TimeUnit.SECONDS.toNanos(45);
            }
            Thread.sleep(500);
        }
        throw new AssertionError(phase + ": prazo excedido");
    }
    static JSONObject req(String id)throws Exception{return new JSONObject().put("relation",id);}
    static JSONObject chat(AndroidBackend b,String id)throws Exception{return b.call("get_conversation",req(id));}
    // This host test creates two backends in one JVM, so the discarded one
    // does not lose its static-executor timers as a killed Android process
    // would. After closing/draining its transport, remove its timer while its
    // worker is idle; otherwise it could write stale data into the test store.
    static void cancelRetiredTimer(AndroidBackend backend,String id) throws Exception {
        java.lang.reflect.Field field=AndroidBackend.class.getDeclaredField("delivery"); field.setAccessible(true);
        java.lang.reflect.Method cancel=AndroidBackend.class.getDeclaredMethod("cancelPump",String.class); cancel.setAccessible(true);
        waitFor(() -> {
            synchronized(backend) {
                java.util.Map<?,?> delivery=(java.util.Map<?,?>)field.get(backend);
                Object slot=delivery.get(id);
                if(slot==null) return true;
                java.lang.reflect.Field running=slot.getClass().getDeclaredField("running"); running.setAccessible(true);
                if(running.getBoolean(slot)) return false;
                cancel.invoke(backend,id); return true;
            }
        },"encerramento do agendador anterior");
    }
    public static void main(String[] args)throws Exception {
        try {
            Context ca=new Context(new File(args[0],"a")), cb=new Context(new File(args[0],"b"));
            AndroidBackend a=new AndroidBackend(ca), b=new AndroidBackend(cb);
            a.call("create_profile",new JSONObject());b.call("create_profile",new JSONObject());
            String invite=a.call("create_invite",new JSONObject().put("alias","B")).getString("invite");
            String id=b.call("accept_invite",new JSONObject().put("alias","A").put("invite",invite)).getString("relation");
            // The creator can learn the peer key before the join receipt has
            // reached the accepting side. Both sides must reach the real
            // comparison-ready state before either comparison is confirmed.
            waitFor(() -> "ready_to_compare".equals(chat(a,id).optString("state"))
                && "ready_to_compare".equals(chat(b,id).optString("state")),"aceitação do convite e identidades prontas");
            a.call("confirm_fingerprints",req(id));b.call("confirm_fingerprints",req(id));
            waitFor(() -> chat(a,id).optBoolean("peer_verified")&&chat(b,id).optBoolean("peer_verified"),"confirmação bilateral");
            // Let any already-scheduled confirmation request finish before targeting the receipt.
            Thread.sleep(6000);
            TorBackend.dropCondition = () -> { try { return chat(b,id).getJSONArray("messages").length() > 0; } catch(Exception e) { return false; } };
            TorBackend.dropNext.set(true);
            a.call("send_message",req(id).put("text","mensagem sintética real via Tor"));
            waitFor(() -> TorBackend.lost.getCount()==0,"descarte controlado do recibo");
            if(chat(b,id).getJSONArray("messages").length()!=1)throw new AssertionError("mensagem não persistida");
            // This fixture closes the Tor process and constructs a second
            // backend in the same JVM. The first backend's scheduled tasks can
            // still exist; retire its transport and cancel its idle timer. This
            // is not a full process restart. The Android instrumentation
            // separately force-stops its own isolated package.
            System.out.println("Tor real: recriando o backend após parar o transporte (mesma JVM)");
            TorBackend.closeContext(cb);
            cancelRetiredTimer(b,id);
            TorBackend.beginRestartTrace();
            TorBackend.trace("reinício do destinatário solicitado");
            Context restoredContext=new Context(cb.getFilesDir());
            AndroidBackend restarted = new AndroidBackend(restoredContext);
            waitFor(() -> {chat(restarted,id); return "delivered".equals(chat(a,id).getJSONArray("messages").getJSONObject(0).optString("delivery"));},"reenvio após reinício");
            TorBackend.trace("emissor validou o recibo autenticado e persistiu Entregue");
            TorBackend.endRestartTrace();
            if(chat(restarted,id).getJSONArray("messages").length()!=1)throw new AssertionError("duplicata");
            restarted.call("send_message",req(id).put("text","resposta sintética"));
            waitFor(() -> "delivered".equals(chat(restarted,id).getJSONArray("messages").getJSONObject(1).optString("delivery")),"entrega na direção oposta");
            if(chat(a,id).getJSONArray("messages").length()!=2)throw new AssertionError("resposta ausente");
            System.out.println("OK: convite, confirmação bilateral, mensagens e recibos em dois sentidos, recibo perdido, reinício e deduplicação; GnuPG e Tor Linux reais, Android simulado");
        } finally {TorBackend.closeAll();}
    }
}
