package one.gentoober.privmsg;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.ContextWrapper;
import android.os.Bundle;
import android.os.SystemClock;
import android.media.MediaPlayer;
import android.system.Os;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;

/** Two wholly synthetic profiles inside an isolated test UID; never the app UID. */
public final class NostrDeviceProbe extends Instrumentation {
    private static final String PACKAGE = "one.gentoober.nostrprobe";
    private static final String RELAY = "wss://relay.nostr.net";
    private static final String FIRST = "Mensagem sintetica A para B";
    private static final String SECOND = "Mensagem sintetica B para A";
    private static final String FIRST_EDIT = "Edicao sintetica A para B";
    private static final String SECOND_EDIT = "Edicao sintetica B para A";
    private static final String LOST = "Mensagem sintetica com recibo perdido";
    private String phase, stage = "preparação";
    private void progress(String value) { stage=value; Bundle b=new Bundle(); b.putString("phase",value); sendStatus(1,b); }
    @Override public void onCreate(Bundle args) { super.onCreate(args); phase=args==null?"":args.getString("phase",""); start(); }
    private static void check(boolean condition,String message) throws Exception { if(!condition) throw new Exception(message); }
    private static JSONObject rel(String id) throws Exception { return new JSONObject().put("relation",id); }
    private static JSONObject message(String id,String text) throws Exception { return rel(id).put("text",text); }
    private static JSONObject chat(AndroidBackend b,String id) throws Exception { return b.call("get_conversation",rel(id)); }
    private static final class ProfileContext extends ContextWrapper {
        private final File home;
        ProfileContext(Context base,String name) throws Exception {
            super(base);
            if(!name.matches("[ab]")) throw new IllegalArgumentException();
            // Keep the per-profile root short enough for GnuPG's Unix sockets.
            home=new File(base.getFilesDir(),name);
            if(!home.isDirectory() && !home.mkdirs()) throw new IOException("diretório sintético indisponível");
            Os.chmod(home.getAbsolutePath(),0700);
        }
        @Override public Context getApplicationContext() { return this; }
        @Override public File getFilesDir() { return home; }
        @Override public File getDir(String name,int mode) {
            if(name==null || !name.matches("[A-Za-z0-9_-]+")) throw new IllegalArgumentException();
            File dir=new File(home,name);
            if(!dir.isDirectory() && !dir.mkdirs()) throw new IllegalStateException();
            try { Os.chmod(dir.getAbsolutePath(),0700); } catch(Exception error) { throw new IllegalStateException(); }
            return dir;
        }
    }
    private interface Condition { boolean ready() throws Exception; }
    private void await(String label,Condition test,long limit) throws Exception {
        progress("Aguardando " + label);
        long deadline=SystemClock.elapsedRealtime()+limit;
        while(SystemClock.elapsedRealtime()<deadline) {
            if(test.ready()) { progress("PASS: "+label); return; }
            SystemClock.sleep(500);
        }
        throw new Exception("prazo: "+label);
    }
    private static int count(JSONObject c,String direction,String text) throws Exception {
        JSONArray messages=c.getJSONArray("messages"); int n=0;
        for(int i=0;i<messages.length();i++) { JSONObject m=messages.getJSONObject(i); if(direction.equals(m.optString("direction")) && text.equals(m.optString("text"))) n++; }
        return n;
    }
    private static boolean delivered(JSONObject c,String text) throws Exception {
        JSONArray messages=c.getJSONArray("messages");
        for(int i=0;i<messages.length();i++) { JSONObject m=messages.getJSONObject(i); if("out".equals(m.optString("direction")) && text.equals(m.optString("text"))) return "delivered".equals(m.optString("delivery")); }
        return false;
    }
    private static boolean queued(JSONObject c,String text) throws Exception {
        JSONArray messages=c.getJSONArray("messages");
        for(int i=0;i<messages.length();i++) { JSONObject m=messages.getJSONObject(i); if("out".equals(m.optString("direction")) && text.equals(m.optString("text"))) return "queued".equals(m.optString("delivery")); }
        return false;
    }
    private static JSONObject findMessage(JSONObject c,String direction,String text) throws Exception {
        JSONArray messages=c.getJSONArray("messages");
        for(int i=0;i<messages.length();i++) {
            JSONObject item=messages.getJSONObject(i);
            if(direction.equals(item.optString("direction")) && text.equals(item.optString("text"))) return item;
        }
        return null;
    }
    private void exchangeEdit(AndroidBackend sender,AndroidBackend receiver,String relation,String before,String after) throws Exception {
        JSONObject original=findMessage(chat(sender,relation),"out",before);
        check(original!=null,"original sintética ausente");
        String target=original.getString("id");
        sender.call("edit_message",rel(relation).put("id",target).put("text",after));
        await("edição e ACK Nostr",()->{
            JSONObject sent=findMessage(chat(sender,relation),"out",after), received=findMessage(chat(receiver,relation),"in",after);
            return sent!=null && received!=null && target.equals(sent.optString("id")) && target.equals(received.optString("id"))
                && sent.optBoolean("edited") && received.optBoolean("edited") && "delivered".equals(sent.optString("edit_delivery"));
        },600000);
        check(count(chat(receiver,relation),"in",after)==1 && count(chat(receiver,relation),"in",before)==0,"edição gerou duplicata");
    }
    private static void markRead(AndroidBackend receiver,String relation,String message,long revision) throws Exception {
        JSONArray items=new JSONArray().put(new JSONObject().put("id",message).put("revision",revision));
        receiver.call("mark_read",rel(relation).put("items",items));
    }
    private void exchangeReadReceipts(AndroidBackend a,AndroidBackend b,String id) throws Exception {
        JSONObject aOut=findMessage(chat(a,id),"out",FIRST),bOut=findMessage(chat(b,id),"out",SECOND);
        check(aOut!=null && bOut!=null && !aOut.optBoolean("read") && !bOut.optBoolean("read"),"leitura atribuída antes da visualização");
        String aId=aOut.getString("id"), bId=bOut.getString("id");
        markRead(b,id,aId,0);
        await("leitura B confirmada em A",()->findMessage(chat(a,id),"out",FIRST).optBoolean("read"),600000);
        check(!findMessage(chat(b,id),"out",SECOND).optBoolean("read"),"leitura contaminou outra direção");
        markRead(a,id,bId,0);
        await("leitura A confirmada em B",()->findMessage(chat(b,id),"out",SECOND).optBoolean("read"),600000);
        exchangeEdit(a,b,id,FIRST,FIRST_EDIT);
        check(!findMessage(chat(a,id),"out",FIRST_EDIT).optBoolean("read"),"edição herdou leitura antiga");
        markRead(b,id,aId,1);
        await("leitura da revisão editada",()->findMessage(chat(a,id),"out",FIRST_EDIT).optBoolean("read"),600000);
        markRead(b,id,aId,1);
        check(count(chat(a,id),"out",FIRST_EDIT)==1,"duplicata após recibo repetido");
    }
    private static JSONObject voiceMessage(JSONObject conversation,String direction) throws Exception {
        JSONArray messages=conversation.getJSONArray("messages");
        for(int i=0;i<messages.length();i++) {
            JSONObject m=messages.getJSONObject(i);
            if(direction.equals(m.optString("direction")) && "attachment".equals(m.optString("type"))
                && "Áudio.wav".equals(m.optString("name"))) return m;
        }
        return null;
    }
    private void exchangeVoice(AndroidBackend sender,AndroidBackend receiver,String id,boolean distorted,int sampleBytes) throws Exception {
        byte[] samples=new byte[sampleBytes];
        // Deterministic pseudo-random PCM avoids an unrealistically compressible
        // repeating pattern while keeping this wholly synthetic and reproducible.
        new java.util.Random(20261204L).nextBytes(samples);
        byte[] audio=VoiceRecording.wav(samples,distorted); Arrays.fill(samples,(byte)0);
        try {
            long started=SystemClock.elapsedRealtime();
            sender.call("send_voice",rel(id).put("audio",audio));
            String mode=(distorted ? "grave" : "normal")+(sampleBytes>262144 ? " multipartes" : " curta");
            await("voz "+mode+" e ACK",()->{
                JSONObject sent=voiceMessage(chat(sender,id),"out"), received=voiceMessage(chat(receiver,id),"in");
                return sent!=null && received!=null && "delivered".equals(sent.optString("delivery"));
            },600000);
            progress("PASS: tempo voz "+mode+" ate ACK "+(SystemClock.elapsedRealtime()-started)+" ms; tamanho "+audio.length+" bytes");
            JSONObject received=voiceMessage(chat(receiver,id),"in");
            check(received!=null && "audio/wav".equals(received.optString("mime")) && received.optLong("size")==audio.length,"metadados de áudio divergentes");
            JSONObject preview=receiver.call("preview_voice",rel(id).put("message",received.getString("id")));
            Object data=preview.opt("audio"); check(data instanceof byte[],"prévia indisponível");
            byte[] actual=(byte[])data;
            try { check(Arrays.equals(audio,actual),"áudio divergente"); }
            finally { Arrays.fill(actual,(byte)0); }
            JSONObject sent=voiceMessage(chat(sender,id),"out");
            verifyStream(sender,id,sent.getString("id"),audio);
            verifyStream(receiver,id,received.getString("id"),audio);
            progress("PASS: blocos e MediaPlayer de voz "+mode+" nos dois perfis");
        } finally { Arrays.fill(audio,(byte)0); }
    }
    private static void verifyStream(AndroidBackend backend,String id,String message,byte[] expected) throws Exception {
        JSONObject info=backend.call("audio_info",rel(id).put("message",message));
        check(info.optBoolean("ok") && info.getLong("size")==expected.length,"audio_info divergente");
        AttachmentAudioSource source=new AttachmentAudioSource(backend,id,message,info.getLong("size"),info.getInt("chunk_size"));
        try {
            byte[] bytes=new byte[expected.length];int offset=0;
            try {
                while(offset<bytes.length) {
                    int n=source.readAt(offset,bytes,offset,Math.min(4093,bytes.length-offset));
                    check(n>0,"fragmento ausente");offset+=n;
                }
                check(Arrays.equals(expected,bytes),"áudio por blocos divergente");
            } finally {Arrays.fill(bytes,(byte)0);}
            MediaPlayer player=new MediaPlayer();
            try {
                player.setDataSource(source);player.setVolume(0f,0f);player.prepare();player.start();
                check(player.isPlaying(),"MediaPlayer não iniciou");
            } finally {player.release();}
        } finally {source.close();}
    }
    private static JSONObject rawContact(AndroidBackend b,String id) throws Exception {
        Field f=AndroidBackend.class.getDeclaredField("state"); f.setAccessible(true);
        synchronized(b) { return new JSONObject(((JSONObject)f.get(b)).getJSONObject("contacts").getJSONObject(id).toString()); }
    }
    private static boolean idle(AndroidBackend b,String id) throws Exception {
        Field f=AndroidBackend.class.getDeclaredField("delivery"); f.setAccessible(true);
        synchronized(b) {
            Object slot=((Map<?,?>)f.get(b)).get(id); if(slot==null)return true;
            Field running=slot.getClass().getDeclaredField("running"); running.setAccessible(true);
            return !running.getBoolean(slot);
        }
    }
    /** Drop the first real returned ACK after its peer has committed the message. */
    private static void injectLostAck(AndroidBackend b,String id,AtomicBoolean dropped) throws Exception {
        Field field=AndroidBackend.class.getDeclaredField("connections"); field.setAccessible(true);
        synchronized(b) {
            @SuppressWarnings("unchecked") Map<String,Object> connections=(Map<String,Object>)field.get(b);
            Object original=connections.get(id); if(original==null) throw new Exception("transporte ausente");
            Class<?> contract=null;
            for(Class<?> nested:AndroidBackend.class.getDeclaredClasses()) if("PeerTransport".equals(nested.getSimpleName())) contract=nested;
            if(contract==null)throw new Exception("contrato indisponível");
            final Object delegate=original;
            Object wrapped=Proxy.newProxyInstance(contract.getClassLoader(),new Class<?>[]{contract},(proxy,method,args)->{
                try {
                    method.setAccessible(true); Object result=method.invoke(delegate,args);
                    if("send".equals(method.getName()) && dropped.compareAndSet(false,true)) throw new IOException("perda sintetica de recibo");
                    return result;
                } catch(InvocationTargetException failure) { throw failure.getCause(); }
            });
            connections.put(id,wrapped);
        }
    }
    private static void saveRun(Context c,String id) throws Exception {
        byte[] data=new JSONObject().put("relation",id).toString().getBytes(StandardCharsets.UTF_8);
        File file=new File(c.getFilesDir(),"nostr-synthetic-run.json");
        try(FileOutputStream out=new FileOutputStream(file)) {out.write(data);out.getFD().sync();}
    }
    private static String loadRun(Context c) throws Exception {
        File file=new File(c.getFilesDir(),"nostr-synthetic-run.json");
        if(!file.isFile() || file.length()>1024)throw new IOException("ensaio sintético indisponível");
        byte[] data=new byte[(int)file.length()];
        try(FileInputStream in=new FileInputStream(file)) {
            int offset=0; while(offset<data.length) { int n=in.read(data,offset,data.length-offset); if(n<=0)throw new IOException(); offset+=n; }
        }
        String id=new JSONObject(new String(data,StandardCharsets.UTF_8)).getString("relation");
        if(!id.matches("[a-f0-9]{64}"))throw new IOException("contexto inválido");
        return id;
    }
    private void initial(Context context,String mode) throws Exception {
        AndroidBackend a=new AndroidBackend(new ProfileContext(context,"a"));
        AndroidBackend b=new AndroidBackend(new ProfileContext(context,"b"));
        check(!a.call("status",new JSONObject()).optBoolean("profile") && !b.call("status",new JSONObject()).optBoolean("profile"),"estado não está vazio");
        a.call("create_profile",new JSONObject()); b.call("create_profile",new JSONObject());
        progress("Criando convite sintético Nostr");
        String invite=a.call("create_invite_v3",new JSONObject().put("alias","Contato B").put("nickname","Pessoa A").put("relay",RELAY)).getString("invite");
        JSONObject statuses=a.call("status",new JSONObject()); JSONArray contacts=statuses.getJSONArray("contacts");
        check(contacts.length()==1,"contato A inesperado"); String id=contacts.getJSONObject(0).getString("id");
        check(id.equals(b.call("accept_invite_v3",new JSONObject().put("invite",invite).put("nickname","Pessoa B")).getString("relation")),"contexto divergente");
        await("join autenticado",()->!chat(a,id).optString("peer_fingerprint").isEmpty() && !"awaiting_join".equals(chat(b,id).optString("state")),600000);
        JSONObject ca=chat(a,id), cb=chat(b,id);
        check(ca.getString("local_fingerprint").equals(cb.getString("peer_fingerprint")) && ca.getString("peer_fingerprint").equals(cb.getString("local_fingerprint")),"fingerprints divergentes");
        a.call("confirm_fingerprints",rel(id));b.call("confirm_fingerprints",rel(id));
        await("confirmação bilateral",()->chat(a,id).optBoolean("peer_verified") && chat(b,id).optBoolean("peer_verified"),600000);
        a.call("send_message",message(id,FIRST));
        await("texto e ACK A para B",()->count(chat(b,id),"in",FIRST)==1 && delivered(chat(a,id),FIRST),600000);
        b.call("send_message",message(id,SECOND));
        await("texto e ACK B para A",()->count(chat(a,id),"in",SECOND)==1 && delivered(chat(b,id),SECOND),600000);
        if("read".equals(mode)) {
            exchangeReadReceipts(a,b,id);
            a.call("end",rel(id));b.call("end",rel(id));
            progress("PASS: relações sintéticas encerradas");
            return;
        }
        exchangeEdit(a,b,id,FIRST,FIRST_EDIT);
        exchangeEdit(b,a,id,SECOND,SECOND_EDIT);
        if("edit".equals(mode)) {
            a.call("end",rel(id)); b.call("end",rel(id));
            progress("PASS: relações sintéticas encerradas");
            return;
        }
        exchangeVoice(a,b,id,false,48000);
        exchangeVoice(b,a,id,true,"voice".equals(mode) ? 384000 : 48000);
        if("voice".equals(mode)) {
            a.call("end",rel(id)); b.call("end",rel(id));
            progress("PASS: relações sintéticas encerradas");
            return;
        }
        await("transporte pronto para falha injetada",()->rawContact(a,id).optBoolean("peer_notified") && rawContact(b,id).optBoolean("peer_notified") && idle(a,id),120000);
        AtomicBoolean dropped=new AtomicBoolean(); injectLostAck(a,id,dropped);
        a.call("send_message",message(id,LOST));
        await("perda injetada de ACK após persistência",()->dropped.get() && count(chat(b,id),"in",LOST)==1 && queued(chat(a,id),LOST),600000);
        saveRun(context,id);
        progress("PASS: ACK descartado artificialmente; reinício da sonda necessário");
    }
    private void resume(Context context) throws Exception {
        String id=loadRun(context);
        AndroidBackend a=new AndroidBackend(new ProfileContext(context,"a"));
        AndroidBackend b=new AndroidBackend(new ProfileContext(context,"b"));
        a.call("status",new JSONObject());b.call("status",new JSONObject());
        await("reenvio e ACK após reinício",()->count(chat(b,id),"in",LOST)==1 && delivered(chat(a,id),LOST),600000);
        check(count(chat(b,id),"in",LOST)==1,"duplicata após reinício");
        a.call("end",rel(id)); b.call("end",rel(id));
        progress("PASS: deduplicação persistida e relações sintéticas encerradas");
    }
    @Override public void onStart() {
        Bundle out=new Bundle();
        try {
            Context context=getTargetContext();
            check(PACKAGE.equals(context.getPackageName()) && PACKAGE.equals(getContext().getPackageName()),"pacote inesperado");
            if("initial".equals(phase) || "edit".equals(phase) || "voice".equals(phase) || "read".equals(phase)) initial(context,phase);
            else if("resume".equals(phase)) resume(context);
            else throw new Exception("fase desconhecida");
            out.putString("result","PASS: "+phase); finish(Activity.RESULT_OK,out);
        } catch(Throwable error) {
            out.putString("result","FAIL: "+phase+" "+error.getClass().getSimpleName());
            out.putString("stage",stage);
            StringBuilder where=new StringBuilder();
            for(StackTraceElement frame:error.getStackTrace()) if(frame.getClassName().startsWith("one.gentoober.privmsg.")) {
                if(where.length()>0)where.append('/');
                where.append(frame.getClassName().substring("one.gentoober.privmsg.".length()))
                     .append('.').append(frame.getMethodName()).append(':').append(frame.getLineNumber());
                if(where.length()>180)break;
            }
            out.putString("where",where.toString());
            finish(Activity.RESULT_CANCELED,out);
        }
    }
}
