package one.gentoober.privmsg;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.util.HashSet;
import java.util.Set;

/** Three profiles, real isolated GnuPG keyrings, simulated onion transport and storage. */
public final class BackendMultiContactTest {
    interface Condition { boolean ready() throws Exception; }
    static void check(boolean value,String why) { if (!value) throw new AssertionError(why); }
    static void waitFor(Condition condition,String why) throws Exception {
        long until=System.currentTimeMillis()+45000;
        while(System.currentTimeMillis()<until) { if(condition.ready()) return; Thread.sleep(100); }
        throw new AssertionError(why);
    }
    static JSONObject relation(String id) throws Exception { return new JSONObject().put("relation",id); }
    static JSONObject chat(AndroidBackend backend,String id) throws Exception { return backend.call("get_conversation",relation(id)); }
    static void send(AndroidBackend backend,String id,String text) throws Exception { backend.call("send_message",relation(id).put("text",text)); }
    static boolean contains(JSONObject chat,String text,String direction) throws Exception {
        JSONArray messages=chat.getJSONArray("messages");
        for(int i=0;i<messages.length();i++) {
            JSONObject m=messages.getJSONObject(i);
            if(text.equals(m.optString("text")) && direction.equals(m.optString("direction"))) return true;
        }
        return false;
    }
    static boolean delivered(JSONObject chat,String text) throws Exception {
        JSONArray messages=chat.getJSONArray("messages");
        for(int i=0;i<messages.length();i++) {
            JSONObject m=messages.getJSONObject(i);
            if(text.equals(m.optString("text"))) return "delivered".equals(m.optString("delivery"));
        }
        return false;
    }
    static void waitDelivery(AndroidBackend sender,String id,String text,AndroidBackend receiver) throws Exception {
        waitFor(() -> delivered(chat(sender,id),text) && contains(chat(receiver,id),text,"in"),"mensagem não entregue: "+text);
    }
    static String onion(Context c,String id) { return TorBackend.IDENTITIES.get(c.getFilesDir().toString()+id); }
    public static void main(String[] args) throws Exception {
        Context ca=new Context(new File(args[0],"multi-a"));
        Context cb=new Context(new File(args[0],"multi-b"));
        Context cc=new Context(new File(args[0],"multi-c"));
        AndroidBackend a=new AndroidBackend(ca), b=new AndroidBackend(cb), c=new AndroidBackend(cc);
        a.call("create_profile",new JSONObject()); b.call("create_profile",new JSONObject()); c.call("create_profile",new JSONObject());
        String inviteB=a.call("create_invite",new JSONObject().put("alias","B")).getString("invite");
        String ab=b.call("accept_invite",new JSONObject().put("alias","A").put("invite",inviteB)).getString("relation");
        String inviteC=a.call("create_invite",new JSONObject().put("alias","C")).getString("invite");
        String ac=c.call("accept_invite",new JSONObject().put("alias","A").put("invite",inviteC)).getString("relation");
        check(!ab.equals(ac),"conversas compartilham identificador");
        waitFor(() -> !chat(a,ab).optString("peer_fingerprint").isEmpty() && !chat(a,ac).optString("peer_fingerprint").isEmpty(),"convites não aceitos");
        check(a.call("status",new JSONObject()).getJSONArray("contacts").length()==2,"dois contatos não mantidos");
        String acFingerprint=chat(a,ac).getString("local_fingerprint");
        Set<String> fingerprints=new HashSet<>();
        fingerprints.add(chat(a,ab).getString("local_fingerprint")); fingerprints.add(chat(a,ac).getString("local_fingerprint"));
        fingerprints.add(chat(b,ab).getString("local_fingerprint")); fingerprints.add(chat(c,ac).getString("local_fingerprint"));
        check(fingerprints.size()==4,"chaves compartilhadas entre perfis/relações");
        check(chat(a,ab).getString("peer_fingerprint").equals(chat(b,ab).getString("local_fingerprint")),"chave incorreta B");
        check(chat(a,ac).getString("peer_fingerprint").equals(chat(c,ac).getString("local_fingerprint")),"chave incorreta C");
        String abOnion=onion(ca,ab), acOnion=onion(ca,ac);
        Set<String> onions=new HashSet<>(); onions.add(abOnion); onions.add(acOnion); onions.add(onion(cb,ab)); onions.add(onion(cc,ac));
        check(!onions.contains(null) && onions.size()==4,"onions compartilhados entre perfis/relações");
        BackendTest.awaitComparison(b,ab); BackendTest.awaitComparison(c,ac);
        a.call("confirm_fingerprints",relation(ab)); b.call("confirm_fingerprints",relation(ab));
        a.call("confirm_fingerprints",relation(ac)); c.call("confirm_fingerprints",relation(ac));
        waitFor(() -> chat(a,ab).optBoolean("peer_verified") && chat(b,ab).optBoolean("peer_verified") &&
                      chat(a,ac).optBoolean("peer_verified") && chat(c,ac).optBoolean("peer_verified"),"confirmações incompletas");
        send(a,ab,"A para B"); send(a,ac,"A para C");
        send(b,ab,"B para A"); send(c,ac,"C para A");
        waitDelivery(a,ab,"A para B",b); waitDelivery(a,ac,"A para C",c);
        waitDelivery(b,ab,"B para A",a); waitDelivery(c,ac,"C para A",a);
        check(!contains(chat(c,ac),"A para B","in") && !contains(chat(b,ab),"A para C","in"),"mensagem vazou entre relações");
        a.call("block",relation(ab));
        try { send(a,ab,"bloqueada"); throw new AssertionError("envio após bloqueio"); } catch(AssertionError e) { throw e; } catch(Exception expected) { }
        send(c,ac,"C após bloqueio"); waitDelivery(c,ac,"C após bloqueio",a);
        a.call("end",relation(ab));
        check(!new File(ca.getFilesDir(),"gpg-"+ab).exists(),"chaveiro da relação encerrada permaneceu");
        check(new File(ca.getFilesDir(),"gpg-"+ac).exists(),"chaveiro da outra relação foi apagado");
        waitFor(() -> acOnion.equals(onion(ca,ac)) && TorBackend.NETWORK.containsKey(acOnion),"outra relação não foi reativada");
        send(a,ac,"A após encerramento"); waitDelivery(a,ac,"A após encerramento",c);
        // Simulate process death: discard the old instance and its endpoints, then load its persisted snapshot.
        Thread.sleep(1000); TorBackend.closeContext(ca);
        AndroidBackend restarted=new AndroidBackend(ca);
        waitFor(() -> { chat(restarted,ac); return TorBackend.NETWORK.containsKey(acOnion); },"relação não reativada após reinício");
        check(acOnion.equals(onion(ca,ac)),"onion mudou após reinício");
        check(acFingerprint.equals(chat(restarted,ac).getString("local_fingerprint")),"fingerprint mudou após reinício");
        check(restarted.call("status",new JSONObject()).getJSONArray("contacts").length()==1,"contato encerrado reapareceu");
        send(c,ac,"C após reinício"); waitDelivery(c,ac,"C após reinício",restarted);
        send(restarted,ac,"A após reinício"); waitDelivery(restarted,ac,"A após reinício",c);
        System.out.println("OK: três perfis, duas relações distintas, mensagens bidirecionais, bloqueio, encerramento e reinício (GnuPG real; Tor/Android simulados)");
    }
}
