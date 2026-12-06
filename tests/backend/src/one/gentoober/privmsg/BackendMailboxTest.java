package one.gentoober.privmsg;

import android.content.Context;
import java.io.File;
import org.json.JSONArray;
import org.json.JSONObject;
import static one.gentoober.privmsg.BackendNostrTest.*;

/** Each phase starts in a fresh JVM. Only the explicitly named disposable profile is opened. */
public final class BackendMailboxTest {
    static JSONObject empty() { return new JSONObject(); }
    static void configure(AndroidBackend app,String endpoint) throws Exception {
        app.call("configure_mailbox",empty().put("relay",endpoint));
    }
    static void sync(AndroidBackend app) throws Exception {
        check(app.call("mailbox_sync",empty()).getBoolean("ok"),"sincronização não concluída");
    }
    static String pair(AndroidBackend a,AndroidBackend b) throws Exception {
        String invitation=a.call("create_invite_v3",empty().put("alias","Teste").put("relay","wss://relay.nostr.net")).getString("invite");
        JSONObject request=empty().put("invite",invitation);
        String mode=b.call("accept_selected_invite",request).getString("consent");
        check(b.call("status",empty()).getJSONArray("contacts").length()==0,"contato criado antes do consentimento");
        String id=b.call("accept_selected_invite",request.put("consent",mode)).getString("relation");
        BackendTest.awaitComparison(a,id); BackendTest.awaitComparison(b,id);
        a.call("confirm_fingerprints",args(id)); b.call("confirm_fingerprints",args(id));
        until(() -> chat(a,id).optBoolean("peer_verified") && chat(b,id).optBoolean("peer_verified"),"confirmação bilateral ausente");
        return id;
    }
    static void run(String[] argv) throws Exception {
        String phase=argv[1], url=System.getenv("PRIVMSG_TEST_MAILBOX_URL");
        Context context=new Context(new File(argv[0],argv[2]));
        SecureStore store=new SecureStore(context);
        JSONObject contacts=store.load().optJSONObject("contacts");
        if(contacts!=null) for(String key:contacts.keySet()) {
            JSONObject c=contacts.getJSONObject(key);
            if(c.has("local_nostr")) NostrBackend.restoreTestPair(c.getString("nostr_private"),c.getString("local_nostr"));
        }
        AndroidBackend app=new AndroidBackend(context);
        if(phase.equals("pair") || phase.equals("mixed")) {
            Context other=new Context(new File(argv[0],argv[2]+"b"));
            AndroidBackend b=new AndroidBackend(other);
            app.call("create_profile",empty()); b.call("create_profile",empty());
            final AndroidBackend settingsApp=app;
            reject(() -> configure(settingsApp,"wss://relay.example"),"relay externo aceito");
            configure(app,url);
            check(b.call("mailbox_settings",empty()).getString("relay").isEmpty(),"opt-in ligado por padrão");
            if(phase.equals("pair")) configure(b,url);
            String id=pair(app,b);
            String expected=phase.equals("mixed")?"nostr":"nostr_mailbox";
            check(expected.equals(chat(app,id).getString("transport")) && expected.equals(chat(b,id).getString("transport")),"negociação divergente");
            if(phase.equals("pair")) {
                for(Object invalid:new Object[]{1.5,"2",0,-1,3,4294967298L})
                    check(AndroidBackend.mailboxReceiptLevel(empty().put("level",invalid).put("revision",0))==0,"nível inválido aceito");
                configure(app,"");
                check("nostr_mailbox_paused".equals(chat(app,id).getString("transport")),"desativação invisível");
                reject(() -> settingsApp.call("send_message",args(id).put("text","sintético")),"desativação permitiu fallback");
                configure(app,url);
            }
            if(phase.equals("mixed")) {
                configure(b,url);
                check("nostr".equals(chat(b,id).getString("transport")),"conversa antiga convertida");
                String tor=app.call("create_invite",empty().put("alias","Tor")).getString("invite");
                String tid=b.call("accept_invite",empty().put("invite",tor)).getString("relation");
                check(!chat(app,tid).getString("transport").contains("nostr") && !chat(b,tid).getString("transport").contains("nostr"),"Tor convertido");
            }
            return;
        }
        String id=contacts.keys().next();
        if(phase.equals("queue")) {
            app.call("send_message",args(id).put("text","teste descartável"));
            check("queued".equals(contact(context,id).getJSONArray("messages").getJSONObject(0).getString("delivery")),"ACK prematuro");
            return;
        }
        if(phase.equals("empty")) {
            sync(app);
            check(contact(context,id).getJSONArray("messages").length()==0,"envelope expirado recebido");
            return;
        }
        if(phase.equals("recv")) {
            sync(app);
            check(contact(context,id).getJSONArray("messages").length()==1,"recepção ausente ou duplicada");
            return;
        }
        JSONObject m=contact(context,id).getJSONArray("messages").getJSONObject(0);
        String full=m.getString("id"), logical=m.getString("mailbox_id");
        check(logical.matches("[a-f0-9]{32}") && full.startsWith(logical),"id inconsistente");
        switch(phase) {
        case "unsigned":
            JSONObject c=contact(context,id);
            String fake=java.util.UUID.randomUUID().toString().replace("-","");
            JSONObject claim=empty().put("v",3).put("conversation",id).put("type","mailbox_receipt").put("id",fake+fake)
                .put("sender",c.getString("local_fpr")).put("recipient",c.getString("peer_fpr")).put("logical",logical)
                .put("reference",full).put("level",2).put("revision",0);
            GpgEngine.Result unsigned=new GpgEngine(context,id).run(java.util.Arrays.asList("--trust-model","always",
                "--recipient",c.getString("peer_fpr"),"--encrypt"),bytes(claim),49152);
            check(unsigned.exitCode==0,"preparação do recibo sem assinatura");
            MailboxTransport.sync(NostrBackend.launch(context),url,c.getString("nostr_private"),c.getString("local_nostr"),
                c.getString("peer_nostr"),new MailboxTransport.Queue() {
                    public boolean enabled() { return true; }
                    public JSONObject outgoing() throws Exception { return empty().put(fake,b64(unsigned.stdout)); }
                    public String receive(String logicalId,byte[] cipher) { return null; }
                    public void result(String rid,String cipher,boolean ok,String code) { check(ok,"injeção de recibo de teste"); }
                });
            break;
        case "expire":
            JSONObject snapshot=store.load();
            snapshot.getJSONObject("contacts").getJSONObject(id).getJSONObject("mailbox_out").getJSONObject(logical).put("expires",1);
            store.save(snapshot);
            app=new AndroidBackend(context);
            m=chat(app,id).getJSONArray("messages").getJSONObject(0);
            check("expired".equals(m.optString("mailbox_issue")) && !"delivered".equals(m.optString("delivery")),"expiração invisível");
            break;
        case "reject":
            sync(app);
            m=contact(context,id).getJSONArray("messages").getJSONObject(0);
            check("rejected".equals(m.optString("mailbox_issue")) && "queued".equals(m.optString("delivery")),"rejeição invisível");
            break;
        case "retry":
            app.call("retry_mailbox",args(id).put("id",full));
            check(contact(context,id).getJSONObject("mailbox_out").has(logical),"id mudou no reenvio");
            // fall through to an actual publication
        case "publish":
            sync(app);
            check("awaiting_recipient".equals(contact(context,id).getJSONArray("messages").getJSONObject(0).getString("delivery")),"ACK do relay incorreto");
            break;
        case "visible":
            app.call("mark_read",args(id).put("items",new JSONArray().put(empty().put("id",full).put("revision",0))));
            check(contact(context,id).getJSONObject("mailbox_receipts").length()>0,"recibo visual não persistido");
            break;
        default:
            sync(app);
            check(phase.equals(contact(context,id).getJSONArray("messages").getJSONObject(0).getString("delivery")),"estado de entrega inesperado");
        }
    }
    public static void main(String[] argv) throws Exception { run(argv); }
}
