package one.gentoober.privmsg;

import android.content.Context;
import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.security.MessageDigest;
import org.json.JSONArray;
import org.json.JSONObject;
import static one.gentoober.privmsg.BackendNostrTest.*;

/** Mailbox files: each phase is a fresh JVM (= app restart) on one disposable profile.
 * Synthetic content only. Hashes of originals are kept in the work directory. */
public final class BackendMailboxFilesTest {
    static JSONObject empty() { return new JSONObject(); }
    static byte[] wav(int rate,int samples,int seed) {
        ByteBuffer w=ByteBuffer.allocate(44+samples*2).order(ByteOrder.LITTLE_ENDIAN);
        w.put(new byte[]{'R','I','F','F'}).putInt(36+samples*2).put(new byte[]{'W','A','V','E','f','m','t',' '});
        w.putInt(16).putShort((short)1).putShort((short)1).putInt(rate).putInt(rate*2).putShort((short)2).putShort((short)16);
        w.put(new byte[]{'d','a','t','a'}).putInt(samples*2);
        for(int i=0;i<samples;i++) w.putShort((short)((i*seed)^(i>>>3)));
        return w.array();
    }
    static String hex(byte[] d) throws Exception {
        StringBuilder b=new StringBuilder(); for(byte x:MessageDigest.getInstance("SHA-256").digest(d)) b.append(String.format("%02x",x&255)); return b.toString();
    }
    static JSONArray files(Context context,String id) throws Exception {
        JSONArray out=new JSONArray(), all=contact(context,id).getJSONArray("messages");
        for(int i=0;i<all.length();i++) if("attachment".equals(all.getJSONObject(i).optString("type"))) out.put(all.getJSONObject(i));
        return out;
    }
    static JSONObject expected(File work) throws Exception {
        File f=new File(work,"expected.json"); return f.exists() ? new JSONObject(new String(Files.readAllBytes(f.toPath()))) : empty();
    }
    static void remember(File work,String name,byte[] data) throws Exception {
        JSONObject e=expected(work); e.put(name,hex(data)); Files.write(new File(work,"expected.json").toPath(),e.toString().getBytes());
    }
    static void sync(AndroidBackend app) throws Exception { app.call("mailbox_sync",empty()); }
    static String sendFile(AndroidBackend app,File work,String id,String name,int size,int seed) throws Exception {
        byte[] data=new byte[size]; new java.util.Random(seed).nextBytes(data);
        File source=new File(work,name); Files.write(source.toPath(),data);
        app.call("send_attachment",args(id).put("name",name).put("mime","application/octet-stream").put("uri",source.getAbsolutePath()));
        source.delete(); remember(work,name,data); return name;
    }

    public static void main(String[] argv) throws Exception {
        File work=new File(argv[0]); String phase=argv[1], who=argv[2], url=System.getenv("PRIVMSG_TEST_MAILBOX_URL");
        Context context=new Context(new File(work,who));
        JSONObject contacts=new SecureStore(context).load().optJSONObject("contacts");
        if(contacts!=null) for(String key:contacts.keySet()) {
            JSONObject c=contacts.getJSONObject(key);
            if(c.has("local_nostr")) NostrBackend.restoreTestPair(c.getString("nostr_private"),c.getString("local_nostr"));
        }
        AndroidBackend app=new AndroidBackend(context);
        if(phase.equals("pair")) {
            AndroidBackend b=new AndroidBackend(new Context(new File(work,who+"b")));
            app.call("create_profile",empty()); b.call("create_profile",empty());
            BackendMailboxTest.configure(app,url); BackendMailboxTest.configure(b,url);
            String id=BackendMailboxTest.pair(app,b);
            check(chat(app,id).optBoolean("mailbox_files") && chat(b,id).optBoolean("mailbox_files"),"capacidade de arquivos não negociada");
            return;
        }
        if(phase.equals("invite")) {
            // The invitation can be shown again until it is accepted.
            AndroidBackend b=new AndroidBackend(new Context(new File(work,who+"b")));
            app.call("create_profile",empty()); b.call("create_profile",empty());
            String invite=app.call("create_invite_v3",empty().put("alias","Teste").put("relay","wss://relay.nostr.net")).getString("invite");
            String rel=app.call("status",empty()).getJSONArray("contacts").getJSONObject(0).getString("id");
            check(invite.equals(app.call("show_invite",args(rel)).getString("invite")),"convite não recuperável");
            check(chat(app,rel).getBoolean("invite_available"),"botão de convite ausente");
            AndroidBackend again=new AndroidBackend(context);
            check(invite.equals(again.call("show_invite",args(rel)).getString("invite")),"convite perdido após reinício");
            JSONObject request=empty().put("invite",invite);
            String mode=b.call("accept_selected_invite",request).getString("consent");
            b.call("accept_selected_invite",request.put("consent",mode));
            BackendTest.awaitComparison(app,rel);
            check(!chat(app,rel).getBoolean("invite_available"),"convite continuou disponível após aceito");
            reject(() -> app.call("show_invite",args(rel)),"convite aceito ainda exibido");
            return;
        }
        String id=contacts.keys().next();
        switch(phase) {
        case "send": {
            // Voice (normal 16 kHz and distorted 12 kHz) and a file larger than one store chunk.
            byte[] normal=wav(16000,16000*6,7919), distorted=wav(12000,12000*5,104729);
            app.call("send_voice",args(id).put("audio",normal)); remember(work,"Áudio.wav#0",normal);
            app.call("send_voice",args(id).put("audio",distorted)); remember(work,"Áudio.wav#1",distorted);
            sendFile(app,work,id,"sintetico-a.bin",300*1024+123,1);
            JSONArray f=files(context,id);
            check(f.length()==3,"itens não enfileirados");
            for(int i=0;i<3;i++) check("queued".equals(f.getJSONObject(i).getString("delivery")) && f.getJSONObject(i).has("mailbox_id")
                && !f.getJSONObject(i).has("part_ids"),"arquivo fora da caixa postal");
            return;
        }
        case "send_small": sendFile(app,work,id,argv.length>3?argv[3]:"sintetico-c.bin",40*1024+7,3); return;
        case "send_large_rejected":
            reject(() -> sendFile(app,work,id,"grande.bin",8*1024*1024+1,9),"arquivo acima do limite aceito");
            return;
        case "publish": sync(app); return;
        case "stored": {
            JSONArray f=files(context,id); int parts=0;
            for(int i=0;i<f.length();i++) {
                JSONObject m=f.getJSONObject(i);
                if(!"out".equals(m.optString("direction"))) continue;
                check("awaiting_recipient".equals(m.getString("delivery")),"relay ainda sem todas as partes ou ✓ prematuro: "+m.optString("delivery"));
                check(m.getInt("mailbox_stored")==m.getInt("mailbox_parts"),"progresso inconsistente");
                parts+=m.getInt("mailbox_parts")+1;
            }
            Files.write(new File(work,"expected-wraps").toPath(),String.valueOf(parts).getBytes());
            return;
        }
        case "partial": {
            JSONArray f=files(context,id); boolean someStored=false, notAll=false;
            for(int i=0;i<f.length();i++) { JSONObject m=f.getJSONObject(i);
                if(m.optInt("mailbox_stored")>0) someStored=true;
                if(!"awaiting_recipient".equals(m.optString("delivery"))) notAll=true; }
            check(someStored && notAll,"queda de rede não interrompeu a publicação no meio");
            return;
        }
        case "recv": sync(app); return;
        case "received": {
            int want=Integer.parseInt(argv[3]);
            JSONArray f=files(context,id); JSONObject e=expected(work);
            check(f.length()==want,"esperado "+want+" arquivos, obtido "+f.length());
            java.util.Map<String,Integer> seen=new java.util.HashMap<>();
            for(int i=0;i<f.length();i++) {
                JSONObject m=f.getJSONObject(i); if(!"in".equals(m.optString("direction"))) continue;
                String name=m.getString("name");
                byte[] got;
                if(name.equals("Áudio.wav")) got=(byte[])app.call("preview_voice",args(id).put("message",m.getString("id"))).get("audio");
                else {
                    File out=new File(work,"out-"+who+"-"+i);
                    app.call("save_attachment",args(id).put("id",m.getString("id")).put("uri",out.getAbsolutePath()));
                    got=Files.readAllBytes(out.toPath()); out.delete();
                }
                String h=hex(got), match=null;
                for(String k:e.keySet()) if((k.equals(name) || k.startsWith(name+"#")) && h.equals(e.getString(k)) && !seen.containsKey(k)) match=k;
                check(match!=null,"hash divergente em "+name); seen.put(match,1);
            }
            JSONObject in=contact(context,id).optJSONObject("mailbox_files_in");
            check(in==null || in.length()==0,"sobras de recepção parcial");
            return;
        }
        case "incomplete": {
            JSONArray p=chat(app,id).getJSONArray("mailbox_incoming");
            // The corrupted envelope can be the manifest or a part, because the
            // publication batch does not promise a stable iteration order.
            check(p.length()==0 || (p.length()==1 && p.getJSONObject(0).getInt("have")<p.getJSONObject(0).getInt("parts")),"envelope corrompido não detectado");
            check(files(context,id).length()==Integer.parseInt(argv[3]),"arquivo incompleto liberado");
            return;
        }
        case "retry_last": {
            JSONArray f=files(context,id); JSONObject last=null;
            for(int i=0;i<f.length();i++) if("out".equals(f.getJSONObject(i).optString("direction"))) last=f.getJSONObject(i);
            app.call("retry_mailbox",args(id).put("id",last.getString("id")));
            return;
        }
        case "expire_out": {
            SecureStore store=new SecureStore(context); JSONObject s=store.load();
            JSONObject jobs=s.getJSONObject("contacts").getJSONObject(id).getJSONObject("mailbox_file_out");
            for(String k:jobs.keySet()) jobs.getJSONObject(k).put("expires",1);
            store.save(s);
            AndroidBackend fresh=new AndroidBackend(context);
            JSONArray msgs=chat(fresh,id).getJSONArray("messages"); boolean shown=false;
            for(int i=0;i<msgs.length();i++) if("expired".equals(msgs.getJSONObject(i).optString("mailbox_issue"))) shown=true;
            check(shown,"vencimento invisível");
            return;
        }
        case "visible": {
            JSONArray f=files(context,id), items=new JSONArray();
            for(int i=0;i<f.length();i++) if("in".equals(f.getJSONObject(i).optString("direction"))) items.put(empty().put("id",f.getJSONObject(i).getString("id")).put("revision",0));
            app.call("mark_read",args(id).put("items",items));
            return;
        }
        case "old_peer": {
            SecureStore store=new SecureStore(context); JSONObject s=store.load();
            s.getJSONObject("contacts").getJSONObject(id).remove("mailbox_files"); store.save(s);
            AndroidBackend fresh=new AndroidBackend(context);
            check(!chat(fresh,id).optBoolean("mailbox_files"),"capacidade não removida");
            File src=new File(work,"old.bin"); Files.write(src.toPath(),new byte[2048]);
            fresh.call("send_attachment",args(id).put("name","old.bin").put("mime","application/octet-stream").put("uri",src.getAbsolutePath()));
            JSONArray f=files(context,id); JSONObject m=f.getJSONObject(f.length()-1);
            check("live_only".equals(m.optString("mailbox_limitation")) && !m.has("mailbox_id"),"limitação não sinalizada");
            check(!contact(context,id).getJSONObject("mailbox_file_out").has(m.getString("id").substring(0,32)),"arquivo enviado pela caixa postal sem capacidade");
            fresh.call("delete_attachment",args(id).put("id",m.getString("id")));
            return;
        }
        default: {
            // A reopens and syncs; expected state for every outgoing file.
            sync(app);
            JSONArray f=files(context,id);
            for(int i=0;i<f.length();i++) { JSONObject m=f.getJSONObject(i); if(!"out".equals(m.optString("direction"))) continue;
                check(phase.equals(m.getString("delivery")),"estado "+m.getString("delivery")+" em vez de "+phase); }
        }
        }
    }
}
