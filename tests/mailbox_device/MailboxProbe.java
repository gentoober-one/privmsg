package one.gentoober.privmsg;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.os.Bundle;
import java.util.Base64;
import java.util.Collections;
import java.util.UUID;
import org.json.JSONObject;

/** One-device smoke test restricted to the lab UID. Never open a real profile. */
public final class MailboxProbe extends Instrumentation {
    private String endpoint;
    private static String id() { return UUID.randomUUID().toString().replace("-",""); }
    @Override public void onCreate(Bundle args) { super.onCreate(args); endpoint=args.getString("relay"); start(); }

    private static class Queue implements MailboxTransport.Queue {
        JSONObject batch = new JSONObject();
        boolean stored;
        public boolean enabled() { return true; }
        public JSONObject outgoing() { return batch; }
        public void result(String id,String cipher,boolean ok,String code) { stored=ok; }
        public String receive(String id,byte[] cipher) throws Exception { return null; }
    }
    private void exchange(Context c,String homeA,String homeB) throws Exception {
        String[] a=NostrBackend.generateKeys(c), b=NostrBackend.generateKeys(c);
        OpenPgp first=new OpenPgp(new GpgEngine(c,homeA)), second=new OpenPgp(new GpgEngine(c,homeB));
        String af=first.generate(), bf=second.generate();
        first.importPublic(second.exportPublic(bf)); second.importPublic(first.exportPublic(af));
        String logical=id(), full=logical+id(), relation=id()+id();
        JSONObject text=new JSONObject().put("v",3).put("conversation",relation).put("id",full)
            .put("sender",af).put("recipient",bf).put("type","text").put("text","teste descartável");
        Queue send=new Queue();
        send.batch.put(logical,Base64.getUrlEncoder().encodeToString(first.seal(text,af,bf)));
        MailboxTransport.sync(NostrBackend.launch(c),endpoint,a[0],a[1],b[1],send);
        if(!send.stored) throw new IllegalStateException("publicação");
        boolean[] received={false};
        Queue receive=new Queue() {
            @Override public String receive(String id,byte[] cipher) throws Exception {
                JSONObject opened=second.open(cipher,af,bf,relation,Collections.singleton("text"),3);
                received[0]=logical.equals(id) && full.equals(opened.getString("id")) && text.getString("text").equals(opened.getString("text"));
                return received[0] ? "" : null;
            }
        };
        MailboxTransport.sync(NostrBackend.launch(c),endpoint,b[0],b[1],a[1],receive);
        if(!received[0]) throw new IllegalStateException("recepção");
    }
    private android.widget.EditText relayField(android.view.View view) {
        if(view instanceof android.widget.EditText && "ws://127.0.0.1:7447".contentEquals(((android.widget.EditText)view).getHint()))
            return (android.widget.EditText)view;
        if(view instanceof android.view.ViewGroup) {
            android.view.ViewGroup children=(android.view.ViewGroup)view;
            for(int i=0;i<children.getChildCount();i++) {
                android.widget.EditText field=relayField(children.getChildAt(i));
                if(field!=null) return field;
            }
        }
        return null;
    }
    private void setRelay(Activity activity,String relay) throws Exception {
        boolean[] clicked={false};
        for(int i=0;i<100 && !clicked[0];i++) {
            runOnMainSync(() -> {
                android.widget.EditText field=relayField(activity.getWindow().getDecorView());
                if(field==null || !field.isEnabled()) return;
                android.view.ViewGroup card=(android.view.ViewGroup)field.getParent();
                for(int j=0;j<card.getChildCount();j++) {
                    android.view.View button=card.getChildAt(j);
                    if(button instanceof android.widget.Button && button.isEnabled()) {
                        field.setText(relay); clicked[0]=button.performClick(); break;
                    }
                }
            });
            Thread.sleep(100);
        }
        if(!clicked[0]) throw new IllegalStateException("campo de caixa postal");
        for(int i=0;i<100;i++) {
            if(relay.equals(BackendProvider.create(getTargetContext()).call("mailbox_settings",new JSONObject()).getString("relay"))) return;
            Thread.sleep(100);
        }
        throw new IllegalStateException("configuração não persistida");
    }
    private void settingsAndNotification(Context c) throws Exception {
        if(!BackendProvider.create(c).call("mailbox_settings",new JSONObject()).getString("relay").isEmpty())
            throw new IllegalStateException("perfil de teste já configurado");
        Activity screen=startActivitySync(new android.content.Intent(c,SettingsActivity.class).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
        try {
            setRelay(screen,endpoint);
            android.app.job.JobScheduler jobs=c.getSystemService(android.app.job.JobScheduler.class);
            boolean scheduled=false;
            for(int i=0;i<100 && !scheduled;i++) {
                for(android.app.job.JobInfo job:jobs.getAllPendingJobs())
                    if(job.getService().getClassName().endsWith("SystemJobService") && job.getRequiredNetwork()!=null) scheduled=true;
                Thread.sleep(100);
            }
            if(!scheduled) throw new IllegalStateException("trabalho com rede ausente");
        } finally { try { setRelay(screen,""); } finally { runOnMainSync(screen::finish); } }
        android.app.NotificationManager manager=c.getSystemService(android.app.NotificationManager.class);
        MessageNotifications.received(c);
        boolean found=false;
        try {
            for(int i=0;i<50 && !found;i++) {
                for(android.service.notification.StatusBarNotification sbn:manager.getActiveNotifications()) {
                    android.app.Notification n=sbn.getNotification();
                    String detail=String.valueOf(n.extras.getCharSequence(android.app.Notification.EXTRA_TEXT));
                    if(sbn.getId()==1 && n.visibility==android.app.Notification.VISIBILITY_SECRET &&
                            ("Nova mensagem".equals(detail) || "New message".equals(detail))) found=true;
                }
                Thread.sleep(100);
            }
            if(!found) throw new IllegalStateException("notificação genérica ausente");
        } finally { manager.cancel(1); }
    }
    @Override public void onStart() {
        Context c=getTargetContext();
        Bundle out=new Bundle();
        if(!"one.gentoober.privmsg.mailboxlab".equals(c.getPackageName()) || !MailboxTransport.validRelay(endpoint)) {
            finish(Activity.RESULT_CANCELED,out); return;
        }
        String homeA=id()+id(),homeB=id()+id(); boolean ok=false;
        try {
            exchange(c,homeA,homeB); settingsAndNotification(c); ok=true;
        } catch(Exception failure) { out.putString("falha",failure.getClass().getSimpleName()); }
        finally {
            try { GpgEngine.deleteRelation(c,homeA); GpgEngine.deleteRelation(c,homeB); }
            catch(Exception e) {ok=false;}
        }
        out.putString("resultado",ok ? "PASS OpenPGP, caixa postal ARM64, configuração, trabalho com rede e notificação genérica" : "FAIL");
        finish(ok ? Activity.RESULT_OK : Activity.RESULT_CANCELED,out);
    }
}
