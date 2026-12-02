package one.gentoober.privmsg;

import android.content.Context;
import android.util.Base64;
import org.json.JSONArray;
import org.json.JSONObject;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/** Protocol coordinator. Operations are serialized because network callbacks also mutate state. */
public final class AndroidBackend implements PrivmsgBackend {
    private static final long INVITE_AGE = 86400L, QUEUE_AGE = 7L * 86400, DEDUP_AGE = 9L * 86400;
    private final Context context;
    private final SecureStore store;
    private final SecureRandom random = new SecureRandom();
    private JSONObject state;
    private TorBackend tor;
    private String active;

    public AndroidBackend(Context c) throws Exception {
        context = c;
        store = new SecureStore(c);
        state = store.load();
        if (!state.has("contacts")) state.put("contacts", new JSONObject());
    }
    private static long now() { return System.currentTimeMillis() / 1000; }
    private String randomId() {
        byte[] data = new byte[32]; random.nextBytes(data); StringBuilder b = new StringBuilder();
        for (byte value : data) b.append(String.format(java.util.Locale.ROOT, "%02x", value & 255)); return b.toString();
    }
    private static String b64(byte[] b) { return Base64.encodeToString(b, Base64.NO_WRAP | Base64.URL_SAFE); }
    private static byte[] un64(String s) { return Base64.decode(s, Base64.NO_WRAP | Base64.URL_SAFE); }
    private static byte[] bytes(JSONObject j) { return j.toString().getBytes(StandardCharsets.UTF_8); }
    private static JSONObject object(byte[] b) throws Exception { if (b.length > 256*1024) throw new Exception("dados inválidos"); return new JSONObject(new String(b, StandardCharsets.UTF_8)); }
    private static JSONObject okay() throws Exception { return new JSONObject().put("ok",true); }
    private JSONObject contacts() throws Exception { return state.getJSONObject("contacts"); }
    private JSONObject contact(String id) throws Exception {
        if (id == null || !id.matches("[a-f0-9]{64}")) throw new Exception("relação inválida");
        return contacts().getJSONObject(id);
    }
    private void save() throws Exception { try { store.save(state); } catch (Exception e) { state = store.load(); throw e; } }
    private OpenPgp pgp(String id) throws Exception { return new OpenPgp(new GpgEngine(context,id)); }
    private static String alias(JSONObject args) throws Exception {
        String a = args.getString("alias").trim();
        if (a.isEmpty() || a.length() > 80) throw new Exception("apelido inválido"); return a;
    }
    private JSONObject envelope(String id, JSONObject c, String type) throws Exception {
        return new JSONObject().put("v",1).put("conversation",id).put("sender",c.getString("local_fpr"))
                .put("recipient",c.getString("peer_fpr")).put("type",type).put("id",randomId());
    }
    private synchronized void activate(String id) throws Exception {
        if (tor != null && id.equals(active)) return;
        if (tor != null) { tor.close(); tor = null; active = null; }
        TorBackend candidate = new TorBackend(context,id, data -> receive(id,data));
        try { candidate.start(); tor = candidate; active = id; }
        catch (Exception e) { candidate.close(); throw e; }
    }
    @Override public synchronized JSONObject call(String action, JSONObject args) throws Exception {
        switch (action) {
            case "status": return status();
            case "create_profile": state.put("profile",true); save(); return okay();
            case "create_invite": return createInvite(alias(args));
            case "accept_invite": return acceptInvite(alias(args), args.getString("invite"));
            case "get_conversation": return conversation(args.getString("relation"));
            case "confirm_fingerprints": return confirm(args.getString("relation"));
            case "send_message": return sendMessage(args.getString("relation"), args.getString("text"));
            case "block": return block(args.getString("relation"));
            case "end": return end(args.getString("relation"));
            default: throw new Exception("ação inválida");
        }
    }
    private JSONObject status() throws Exception {
        JSONArray result = new JSONArray(); JSONObject all = contacts();
        for (java.util.Iterator<String> i = all.keys(); i.hasNext();) {
            String id=i.next(); JSONObject c=all.getJSONObject(id);
            result.put(new JSONObject().put("id",id).put("alias",c.getString("alias")).put("state",contactState(c)));
            if (!c.optBoolean("blocked")) schedulePump(id);
        }
        return okay().put("profile",state.optBoolean("profile",false)).put("contacts",result);
    }
    private String contactState(JSONObject c) {
        if (c.optBoolean("blocked")) return "blocked";
        if (c.optBoolean("key_changed")) return "key_changed";
        if (!c.optBoolean("local_verified")) return "pending";
        if (!c.optBoolean("peer_verified")) return "awaiting_peer";
        return "waiting";
    }
    private static JSONObject fresh(String label) throws Exception {
        return new JSONObject().put("alias",label).put("local_verified",false).put("peer_verified",false)
            .put("blocked",false).put("key_changed",false).put("messages",new JSONArray()).put("seen",new JSONObject());
    }
    private JSONObject createInvite(String label) throws Exception {
        if (!state.optBoolean("profile")) throw new Exception("perfil ausente");
        if (contacts().length() != 0) throw new Exception("Esta versão aceita uma relação por vez");
        String id=randomId(); OpenPgp g=pgp(id); String fpr=g.generate();
        JSONObject c=fresh(label).put("local_fpr",fpr).put("token",randomId()).put("invite_expires",now()+INVITE_AGE).put("invite_used",false);
        contacts().put(id,c); save();
        try {
            activate(id);
            JSONObject body=new JSONObject().put("v",1).put("conversation",id).put("onion",tor.getOnion())
                .put("fingerprint",fpr).put("token",c.getString("token")).put("expires",c.getLong("invite_expires"));
            JSONObject wrapper=new JSONObject().put("public_key",b64(g.exportPublic(fpr))).put("signed",b64(g.sign(bytes(body),fpr)));
            return okay().put("invite","privmsg1:"+b64(bytes(wrapper)));
        } catch (Exception e) {
            c.put("blocked",true); save();
            if(id.equals(active) && tor!=null) { tor.close(); tor=null; active=null; }
            try { GpgEngine.deleteRelation(context,id); TorBackend.deleteRelation(context,id); contacts().remove(id); save(); }
            catch(Exception cleanup) { /* Keep blocked state for explicit cleanup. */ }
            throw e;
        }
    }
    private JSONObject acceptInvite(String label,String invite) throws Exception {
        if (!state.optBoolean("profile") || invite == null || !invite.startsWith("privmsg1:") || invite.length()>180000) throw new Exception("convite inválido");
        if (contacts().length() != 0) throw new Exception("Esta versão aceita uma relação por vez");
        JSONObject outer=object(un64(invite.substring(9))); byte[] pub=un64(outer.getString("public_key"));
        // The signed body is first inspected in a throwaway keyring in OpenPgp; not trusted until verified.
        byte[] signed=un64(outer.getString("signed"));
        String scratch=randomId(); byte[] peeked;
        try { peeked=OpenPgp.peekSigned(new GpgEngine(context, scratch), signed); }
        finally { GpgEngine.deleteRelation(context,scratch); }
        String id=object(peeked).getString("conversation");
        if (!id.matches("[a-f0-9]{64}") || contacts().has(id) || state.optJSONObject("ended") != null && state.optJSONObject("ended").optLong(id) > now()) throw new Exception("convite inválido ou repetido");
        JSONObject c=null;
        try {
        OpenPgp g=pgp(id); String peer=g.importPublic(pub);
        byte[] verified=g.verifySigned(signed,peer);
        if (!java.util.Arrays.equals(peeked, verified)) throw new Exception("convite inválido");
        JSONObject body=object(verified);
        if (body.optInt("v")!=1 || !id.equals(body.optString("conversation")) || !peer.equals(body.optString("fingerprint")) ||
            body.optLong("expires")<=now() || body.optLong("expires")>now()+INVITE_AGE+300 ||
            !body.optString("token").matches("[a-f0-9]{64}") || !body.optString("onion").matches("[a-z2-7]{56}\\.onion")) throw new Exception("convite inválido");
        String local=g.generate(); c=fresh(label).put("local_fpr",local).put("peer_fpr",peer).put("peer_onion",body.getString("onion"));
        contacts().put(id,c); save();
            activate(id);
            JSONObject join=envelope(id,c,"join").put("token",body.getString("token")).put("onion",tor.getOnion());
            byte[] cipher=g.seal(join,local,peer);
            JSONObject packet=new JSONObject().put("kind","join").put("public_key",b64(g.exportPublic(local))).put("payload",b64(cipher));
            c.put("pending_join",b64(bytes(packet))).put("join_id",join.getString("id")); save();
            schedulePump(id); return okay().put("relation",id);
        } catch (Exception e) {
            if (c != null) { c.put("blocked",true); save(); }
            if(id.equals(active) && tor!=null) { tor.close(); tor=null; active=null; }
            try { GpgEngine.deleteRelation(context,id); TorBackend.deleteRelation(context,id); contacts().remove(id); save(); }
            catch(Exception cleanup) { /* Keep blocked state for explicit cleanup. */ }
            throw e;
        }
    }

    private JSONObject conversation(String id) throws Exception {
        JSONObject c=contact(id);
        if (!c.optBoolean("blocked")) schedulePump(id);
        return okay().put("alias",c.getString("alias")).put("state",contactState(c))
            .put("local_fingerprint",c.optString("local_fpr","")).put("peer_fingerprint",c.optString("peer_fpr",""))
            .put("local_verified",c.optBoolean("local_verified")).put("peer_verified",c.optBoolean("peer_verified"))
            .put("messages",c.getJSONArray("messages"));
    }
    private JSONObject confirm(String id) throws Exception {
        JSONObject c=contact(id); if (c.optBoolean("blocked") || c.optBoolean("key_changed") || !c.has("peer_fpr")) throw new Exception("contato indisponível");
        c.put("local_verified",true); save();
        // Transmission is scheduled separately to avoid declaring remote confirmation prematurely.
        schedulePump(id); return okay();
    }
    private JSONObject sendMessage(String id,String text) throws Exception {
        JSONObject c=contact(id); if (!c.optBoolean("local_verified") || !c.optBoolean("peer_verified") || c.optBoolean("blocked") || c.optBoolean("key_changed")) throw new Exception("contato não verificado");
        if (text == null || text.isEmpty() || text.getBytes(StandardCharsets.UTF_8).length>12000) throw new Exception("mensagem inválida");
        JSONArray list=c.getJSONArray("messages"); if (list.length()>=500) throw new Exception("limite de mensagens");
        long created=now();
        JSONObject m=envelope(id,c,"text").put("text",text).put("created",created).put("expires",created+QUEUE_AGE);
        byte[] cipher=pgp(id).seal(m,c.getString("local_fpr"),c.getString("peer_fpr"));
        list.put(new JSONObject().put("id",m.getString("id")).put("direction","out").put("text",text).put("delivery","queued").put("cipher",b64(cipher)).put("expires",m.getLong("expires")));
        save(); schedulePump(id); return okay();
    }
    private JSONObject block(String id) throws Exception { JSONObject c=contact(id); c.put("blocked",true); save(); if (id.equals(active) && tor!=null) {tor.close();tor=null;active=null;} return okay(); }
    private JSONObject end(String id) throws Exception {
        contact(id).put("blocked",true); save();
        if(id.equals(active)&&tor!=null){tor.close();tor=null;active=null;}
        GpgEngine.deleteRelation(context,id);
        TorBackend.deleteRelation(context,id);
        JSONObject ended=state.optJSONObject("ended"); if(ended==null){ ended=new JSONObject(); state.put("ended",ended); }
        ended.put(id,now()+INVITE_AGE+300); contacts().remove(id); save(); return okay();
    }
    private final Set<String> pumping = new HashSet<>();
    private final Set<String> pumpRequested = new HashSet<>();
    private synchronized void schedulePump(final String id) {
        if (!pumping.add(id)) { pumpRequested.add(id); return; }
        Thread worker=new Thread(() -> {
            try { pump(id); }
            catch(Exception ignored) { /* retain encrypted queue for retry */ }
            finally { synchronized (AndroidBackend.this) {
                pumping.remove(id);
                // Coalesce requests arriving during an active run into one retry.
                // Without a new request, a failed connection is not retried here.
                if (pumpRequested.remove(id)) schedulePump(id);
            } }
        },"privmsg-delivery");
        worker.setDaemon(true); worker.start();
    }
    private void pump(String id) throws Exception {
        JSONObject c; TorBackend network;
        synchronized (this) {
            c=contact(id);
            if(c.optBoolean("blocked") || c.optBoolean("key_changed")) return;
            activate(id); network=tor;
            c=new JSONObject(c.toString());
        }
        if (!c.has("peer_onion")) return;
        OpenPgp g=pgp(id);
        if (c.has("pending_join")) {
            JSONObject response=object(network.send(c.getString("peer_onion"),un64(c.getString("pending_join"))));
            JSONObject ack=g.open(un64(response.getString("payload")),c.getString("peer_fpr"),c.getString("local_fpr"),id,Collections.singleton("joined"));
            if (!c.getString("join_id").equals(ack.optString("reference"))) throw new Exception("resposta inválida");
            synchronized (this) {
                JSONObject current=contact(id); if(current.optBoolean("blocked") || !c.getString("join_id").equals(current.optString("join_id"))) return;
                current.remove("pending_join"); current.put("joined",true); save(); c=new JSONObject(current.toString());
            }
        }
        if(c.optBoolean("local_verified") && !c.optBoolean("peer_notified")) {
            JSONObject confirmation=envelope(id,c,"confirm");
            byte[] cipher=g.seal(confirmation,c.getString("local_fpr"),c.getString("peer_fpr"));
            JSONObject packet=new JSONObject().put("kind","message").put("payload",b64(cipher));
            JSONObject response=object(network.send(c.getString("peer_onion"),bytes(packet)));
            JSONObject ack=g.open(un64(response.getString("payload")),c.getString("peer_fpr"),c.getString("local_fpr"),id,Collections.singleton("confirm_ack"));
            if (!confirmation.getString("id").equals(ack.optString("reference"))) throw new Exception("resposta inválida");
            synchronized (this) {
                JSONObject current=contact(id); if(current.optBoolean("blocked")) return;
                current.put("peer_notified",true);
                if(ack.optBoolean("confirmed")) current.put("peer_verified",true);
                save();
                c=new JSONObject(current.toString());
            }
        }
        if(!c.optBoolean("local_verified") || !c.optBoolean("peer_verified")) return;
        JSONArray list=c.getJSONArray("messages");
        for(int i=0;i<list.length();i++) {
            JSONObject m=list.getJSONObject(i);
            if(!"out".equals(m.optString("direction")) || !m.has("cipher")) continue;
            if(m.optLong("expires")<=now()) {
                synchronized (this) { JSONObject current=contact(id); JSONArray messages=current.getJSONArray("messages");
                    for(int n=0;n<messages.length();n++) {JSONObject item=messages.getJSONObject(n); if(m.getString("id").equals(item.optString("id"))) {item.remove("cipher");item.put("delivery","expired");save();break;}}
                } continue;
            }
            JSONObject packet=new JSONObject().put("kind","message").put("payload",m.getString("cipher"));
            JSONObject response=object(network.send(c.getString("peer_onion"),bytes(packet)));
            JSONObject ack=g.open(un64(response.getString("payload")),c.getString("peer_fpr"),c.getString("local_fpr"),id,Collections.singleton("ack"));
            if(!m.getString("id").equals(ack.optString("reference"))) throw new Exception("recibo inválido");
            synchronized(this) { JSONObject current=contact(id); if(current.optBoolean("blocked")) return; JSONArray messages=current.getJSONArray("messages");
                for(int n=0;n<messages.length();n++) {JSONObject item=messages.getJSONObject(n); if(m.getString("id").equals(item.optString("id"))) {item.remove("cipher");item.put("delivery","delivered");save();break;}}
            }
        }
    }
    private synchronized byte[] receive(String id,byte[] frame) throws Exception {
        JSONObject c=contact(id); if(c.optBoolean("blocked")||c.optBoolean("key_changed")) throw new Exception("contato indisponível");
        JSONObject packet=object(frame); String kind=packet.optString("kind"); OpenPgp g=pgp(id);
        if("join".equals(kind)) {
            boolean used=c.optBoolean("invite_used",true);
            if(!used && (c.optLong("invite_expires")<=now() || c.optInt("attempts")>=8)) throw new Exception("convite indisponível");
            if(!used) { c.put("attempts",c.optInt("attempts")+1); save(); }
            byte[] incomingKey=un64(packet.getString("public_key"));
            String presented=g.inspectPublic(incomingKey);
            if (used && !c.getString("peer_fpr").equals(presented)) {
                if (c.optInt("replacement_attempts") >= 8) throw new Exception("limite de tentativas");
                c.put("replacement_attempts",c.optInt("replacement_attempts")+1); save();
                g.importPublic(incomingKey,presented);
                g.open(un64(packet.getString("payload")),presented,c.getString("local_fpr"),id,Collections.singleton("join"));
                c.put("key_changed",true).put("local_verified",false).put("peer_verified",false); save();
                throw new Exception("chave alterada");
            }
            String peer=g.importPublic(incomingKey,used ? c.getString("peer_fpr") : null);
            JSONObject msg=g.open(un64(packet.getString("payload")),peer,c.getString("local_fpr"),id,Collections.singleton("join"));
            String onion=msg.optString("onion");
            if (used) {
                if (c.optLong("invite_expires")<=now()) throw new Exception("convite expirado");
                if(!c.optString("accepted_join_id").equals(msg.optString("id")) || !c.optString("peer_onion").equals(onion)) throw new Exception("convite já utilizado");
            } else {
                if(!c.getString("token").equals(msg.optString("token")) || !onion.matches("[a-z2-7]{56}\\.onion")) throw new Exception("convite inválido");
                c.put("peer_fpr",peer).put("peer_onion",onion).put("invite_used",true).put("accepted_join_id",msg.getString("id")).remove("token"); save();
            }
            JSONObject ack=envelope(id,c,"joined").put("reference",msg.getString("id"));
            return bytes(new JSONObject().put("payload",b64(g.seal(ack,c.getString("local_fpr"),peer))));
        }
        if(!"message".equals(kind) || !c.has("peer_fpr")) throw new Exception("mensagem inválida");
        Set<String> types=new HashSet<>(); types.add("confirm"); types.add("text");
        JSONObject msg=g.open(un64(packet.getString("payload")),c.getString("peer_fpr"),c.getString("local_fpr"),id,types);
        JSONObject reply;
        if("confirm".equals(msg.getString("type"))) {
            c.put("peer_verified",true); save();
            reply=envelope(id,c,"confirm_ack").put("reference",msg.getString("id")).put("confirmed",c.optBoolean("local_verified"));
        } else {
            if(!c.optBoolean("local_verified") || !c.optBoolean("peer_verified")) throw new Exception("contato não verificado");
            long created=msg.getLong("created"), expires=msg.getLong("expires"), time=now();
            String text=msg.getString("text");
            if(created>time+86400 || expires!=created+QUEUE_AGE || expires<=time || text.getBytes(StandardCharsets.UTF_8).length>12000) throw new Exception("mensagem inválida");
            JSONObject seen=c.getJSONObject("seen"); String messageId=msg.getString("id");
            if(!seen.has(messageId)) {
                JSONArray history=c.getJSONArray("messages"); if(history.length()>=500) throw new Exception("limite de mensagens");
                history.put(new JSONObject().put("id",messageId).put("direction","in").put("text",text));
                seen.put(messageId,time+DEDUP_AGE);
                java.util.Iterator<String> it=seen.keys(); java.util.ArrayList<String> expired=new java.util.ArrayList<>();
                while(it.hasNext()) { String k=it.next(); if(seen.optLong(k)<=time) expired.add(k); }
                for(String k:expired) seen.remove(k);
                save();
            }
            reply=envelope(id,c,"ack").put("reference",messageId);
        }
        return bytes(new JSONObject().put("payload",b64(g.seal(reply,c.getString("local_fpr"),c.getString("peer_fpr")))));
    }
}
