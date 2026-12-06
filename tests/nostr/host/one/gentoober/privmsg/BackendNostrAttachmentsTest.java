package one.gentoober.privmsg;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Base64;
import java.util.concurrent.TimeUnit;

/** Synthetic relay and data; production coordinator and real isolated GnuPG. */
public final class BackendNostrAttachmentsTest {
    interface Condition { boolean ready() throws Exception; }
    interface Work { void run() throws Exception; }
    static void check(boolean value,String label) { if(!value)throw new AssertionError(label); }
    static void reject(Work work,String label) throws Exception { try{work.run();}catch(Exception expected){return;}throw new AssertionError(label); }
    static void until(Condition condition,String label) throws Exception {
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(120);
        while(System.nanoTime()-deadline<0){if(condition.ready())return;Thread.sleep(100);}
        throw new AssertionError(label);
    }
    static JSONObject req(String id)throws Exception{return new JSONObject().put("relation",id);}
    static JSONObject chat(AndroidBackend backend,String id)throws Exception{return backend.call("get_conversation",req(id));}
    static JSONObject contact(Context context,String id)throws Exception{return new SecureStore(context).load().getJSONObject("contacts").getJSONObject(id);}
    static JSONObject find(JSONObject conversation,String direction,String name)throws Exception {
        JSONArray messages=conversation.getJSONArray("messages");
        for(int i=0;i<messages.length();i++){JSONObject item=messages.getJSONObject(i);if(direction.equals(item.optString("direction")) && "attachment".equals(item.optString("type")) && name.equals(item.optString("name")))return item;}
        return null;
    }
    static int count(JSONObject conversation,String direction,String name)throws Exception {
        int found=0;JSONArray messages=conversation.getJSONArray("messages");
        for(int i=0;i<messages.length();i++){JSONObject item=messages.getJSONObject(i);if(direction.equals(item.optString("direction")) && "attachment".equals(item.optString("type")) && name.equals(item.optString("name")))found++;}
        return found;
    }
    static byte[] wav(int rate,int size) {
        ByteBuffer out=ByteBuffer.allocate(44+size).order(ByteOrder.LITTLE_ENDIAN);
        out.put(new byte[]{'R','I','F','F'}).putInt(36+size).put(new byte[]{'W','A','V','E','f','m','t',' '});
        out.putInt(16).putShort((short)1).putShort((short)1).putInt(rate).putInt(rate*2).putShort((short)2).putShort((short)16);
        out.put(new byte[]{'d','a','t','a'}).putInt(size);
        for(int i=0;i<size;i++)out.put((byte)(i*31+17));
        return out.array();
    }
    static void retire(AndroidBackend backend,String id)throws Exception {
        java.lang.reflect.Field f=AndroidBackend.class.getDeclaredField("delivery");f.setAccessible(true);
        java.lang.reflect.Method cancel=AndroidBackend.class.getDeclaredMethod("cancelPump",String.class);cancel.setAccessible(true);
        until(()->{synchronized(backend){Object slot=((java.util.Map<?,?>)f.get(backend)).get(id);if(slot==null)return true;java.lang.reflect.Field running=slot.getClass().getDeclaredField("running");running.setAccessible(true);if(running.getBoolean(slot))return false;cancel.invoke(backend,id);return true;}},"timer anterior ativo");
    }
    static String b64(byte[] bytes){return Base64.getUrlEncoder().encodeToString(bytes);}
    static byte[] bytes(JSONObject value){return value.toString().getBytes(StandardCharsets.UTF_8);}
    public static void main(String[] argv)throws Exception {
        File root=new File(argv[0],"nostr-attachments");root.mkdirs();
        Context ca=new Context(new File(root,"a")), cb=new Context(new File(root,"b"));
        AndroidBackend a=new AndroidBackend(ca),b=new AndroidBackend(cb);
        a.call("create_profile",new JSONObject());b.call("create_profile",new JSONObject());
        String invite=a.call("create_invite_v3",new JSONObject().put("alias","B").put("relay","wss://relay.nostr.net")).getString("invite");
        String id=b.call("accept_invite_v3",new JSONObject().put("invite",invite)).getString("relation");
        until(()->"ready_to_compare".equals(chat(a,id).optString("state")) &&
            "ready_to_compare".equals(chat(b,id).optString("state")),"identidades ou recibo de aceite indisponíveis");
        a.call("confirm_fingerprints",req(id));b.call("confirm_fingerprints",req(id));
        until(()->chat(a,id).optBoolean("peer_verified") && chat(b,id).optBoolean("peer_verified"),"verificação indisponível");
        until(()->contact(ca,id).optBoolean("peer_notified") && contact(cb,id).optBoolean("peer_notified"),"confirmação incompleta");
        JSONObject stateA=contact(ca,id),stateB=contact(cb,id);
        OpenPgp sender=new OpenPgp(new GpgEngine(ca,id));sender.setPassphrase(stateA.getString("gpg_passphrase").getBytes(StandardCharsets.US_ASCII));
        long now=System.currentTimeMillis()/1000;
        JSONObject hostile=new JSONObject().put("v",3).put("conversation",id).put("sender",stateA.getString("local_fpr")).put("recipient",stateB.getString("local_fpr"))
            .put("type","attachment_part").put("id","d".repeat(64)).put("attachment","e".repeat(64)).put("part",0).put("parts",1)
            .put("name","../../arquivo.bin").put("mime","application/octet-stream").put("size",1).put("created",now).put("expires",now+604800).put("data","AQ==");
        byte[] forged=sender.seal(hostile,stateA.getString("local_fpr"),stateB.getString("local_fpr"));
        byte[] forgedFrame=bytes(new JSONObject().put("kind","message").put("payload",b64(forged)));
        reject(()->NostrBackend.inject(stateB.getString("local_nostr"),stateA.getString("local_nostr"),forgedFrame),"nome adulterado aceito");
        check(chat(b,id).getJSONArray("messages").length()==0,"arquivo inválido persistido");
        byte[] sample=new byte[600000];for(int i=0;i<sample.length;i++)sample[i]=(byte)(i*13+31);
        File source=new File(root,"synthetic-input.bin"),destination=new File(root,"synthetic-output.bin");Files.write(source.toPath(),sample);
        String display=".._.._áudio.bin";
        NostrBackend.loss=new java.util.concurrent.CountDownLatch(1);
        NostrBackend.dropCondition=packet->{try{return contact(cb,id).optJSONObject("attachment_in")!=null && contact(cb,id).getJSONObject("attachment_in").length()>0;}catch(Exception failure){return false;}};
        NostrBackend.dropNext=true;
        a.call("send_attachment",req(id).put("name","../../áudio.bin").put("mime","application/octet-stream").put("uri",source.toString()));
        check(NostrBackend.loss.await(60,TimeUnit.SECONDS),"perda de ACK do fragmento não ocorreu");
        check(find(chat(b,id),"in",display)==null,"arquivo parcial exibido");
        JSONObject sendAfterLoss=find(chat(a,id),"out",display);
        check(sendAfterLoss!=null && "queued".equals(sendAfterLoss.optString("delivery")),"arquivo confirmado após perda");
        NostrBackend.dropCondition=null;
        NostrBackend.closeContext(cb);retire(b,id);
        AndroidBackend restored=new AndroidBackend(cb);restored.call("status",new JSONObject());
        until(()->{JSONObject sent=find(chat(a,id),"out",display),received=find(chat(restored,id),"in",display);return sent!=null && received!=null && "delivered".equals(sent.optString("delivery"));},"arquivo não entregue após reinício");
        JSONObject received=find(chat(restored,id),"in",display);
        check(count(chat(restored,id),"in",display)==1 && received.getLong("size")==sample.length,"duplicata ou tamanho divergente");
        restored.call("save_attachment",req(id).put("id",received.getString("id")).put("uri",destination.toString()));
        check(Arrays.equals(sample,Files.readAllBytes(destination.toPath())),"anexo divergente");
        byte[] normal=wav(16000,320000),grave=wav(12000,48000);
        NostrBackend.failSavePath=ca.getFilesDir().toString();
        NostrBackend.failSaveCondition=packet->{try{return find(chat(restored,id),"in","Áudio.wav")!=null;}catch(Exception failure){return false;}};
        a.call("send_voice",req(id).put("audio",normal));
        check(SecureStore.failure.await(60,TimeUnit.SECONDS),"falha de persistência de ACK não acionada");
        JSONObject pending=find(chat(a,id),"out","Áudio.wav");
        check(pending!=null && !"delivered".equals(pending.optString("delivery")),"voz confirmada antes de persistir");
        until(()->{JSONObject sent=find(chat(a,id),"out","Áudio.wav"),v=find(chat(restored,id),"in","Áudio.wav");return sent!=null && v!=null && "delivered".equals(sent.optString("delivery"));},"voz não recuperou após falha");
        JSONObject voice=find(chat(restored,id),"in","Áudio.wav");
        byte[] preview=(byte[])restored.call("preview_voice",req(id).put("message",voice.getString("id"))).get("audio");
        check(Arrays.equals(normal,preview),"prévia normal divergente");
        check(count(chat(restored,id),"in","Áudio.wav")==1,"voz normal duplicada");
        restored.call("send_voice",req(id).put("audio",grave));
        until(()->{JSONObject sent=find(chat(restored,id),"out","Áudio.wav"),v=find(chat(a,id),"in","Áudio.wav");return sent!=null && v!=null && "delivered".equals(sent.optString("delivery"));},"voz grave não entregue");
        JSONObject voiceBack=find(chat(a,id),"in","Áudio.wav");
        byte[] previewBack=(byte[])a.call("preview_voice",req(id).put("message",voiceBack.getString("id"))).get("audio");
        check(Arrays.equals(grave,previewBack),"prévia grave divergente");
        Arrays.fill(normal,(byte)0);Arrays.fill(grave,(byte)0);Arrays.fill(preview,(byte)0);Arrays.fill(previewBack,(byte)0);
        restored.call("end",req(id));a.call("end",req(id));
        System.out.println("PASS: Nostr simulado com GnuPG real, nome inválido, arquivo multipartes, ACK perdido, reinício, falha de persistência e WAVs nas duas direções");
    }
}
