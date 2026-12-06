package one.gentoober.privmsg;

import android.content.Context;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONObject;

/** Local encrypted chunks, synthetic audio bytes and GnuPG; no media decoder. */
public final class BackendAudioStreamTest {
    interface Condition { boolean ready() throws Exception; }
    interface Work { void run() throws Exception; }
    static void check(boolean value,String message) { if(!value) throw new AssertionError(message); }
    static void reject(Work work,String message) throws Exception { try { work.run(); } catch(Exception expected) { return; } throw new AssertionError(message); }
    static void until(Condition condition,String message) throws Exception {
        long limit=System.nanoTime()+TimeUnit.SECONDS.toNanos(120);
        while(System.nanoTime()-limit<0) { if(condition.ready()) return; Thread.sleep(100); }
        throw new AssertionError(message);
    }
    static JSONObject req(String id) throws Exception { return new JSONObject().put("relation",id); }
    static JSONObject chat(AndroidBackend b,String id) throws Exception { return b.call("get_conversation",req(id)); }
    static JSONObject contact(Context context,String id) throws Exception { return new SecureStore(context).load().getJSONObject("contacts").getJSONObject(id); }
    static JSONObject find(AndroidBackend backend,String relation,String name,String direction) throws Exception {
        JSONArray list=chat(backend,relation).getJSONArray("messages");
        for(int i=0;i<list.length();i++) { JSONObject item=list.getJSONObject(i); if(name.equals(item.optString("name")) && direction.equals(item.optString("direction"))) return item; }
        return null;
    }
    static byte[] read(AndroidBackend backend,String relation,String message,int expectedSize) throws Exception {
        JSONObject info=backend.call("audio_info",req(relation).put("message",message));
        check(info.getLong("size")==expectedSize && info.getInt("chunk_size")==AttachmentStore.CHUNK,"metadados de áudio inválidos");
        ByteArrayOutputStream result=new ByteArrayOutputStream();
        int count=(expectedSize+AttachmentStore.CHUNK-1)/AttachmentStore.CHUNK;
        for(int i=0;i<count;i++) {
            Object value=backend.call("audio_chunk",req(relation).put("message",message).put("index",i)).get("data");
            check(value instanceof byte[],"fragmento não está em memória");
            byte[] chunk=(byte[])value;
            check(chunk.length==Math.min(AttachmentStore.CHUNK,expectedSize-i*AttachmentStore.CHUNK),"comprimento incorreto do fragmento");
            result.write(chunk); Arrays.fill(chunk,(byte)0);
        }
        return result.toByteArray();
    }
    static void noPlain(File root,byte[] source) throws Exception {
        byte[] needle=Arrays.copyOfRange(source,100,612);
        try(java.util.stream.Stream<java.nio.file.Path> paths=Files.walk(root.toPath())) {
            for(java.nio.file.Path path:(Iterable<java.nio.file.Path>)paths::iterator) {
                if(!Files.isRegularFile(path)) continue;
                byte[] data=Files.readAllBytes(path);
                outer: for(int i=0;i+needle.length<=data.length;i++) {
                    for(int j=0;j<needle.length;j++) if(data[i+j]!=needle[j]) continue outer;
                    throw new AssertionError("amostra clara no armazenamento privado");
                }
            }
        } finally { Arrays.fill(needle,(byte)0); }
    }
    static byte[] sample(int size,int seed) { byte[] value=new byte[size];new java.util.Random(seed).nextBytes(value);return value; }
    static byte[] wav44100() {
        int size=17640;
        java.nio.ByteBuffer out=java.nio.ByteBuffer.allocate(44+size).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        out.put(new byte[]{'R','I','F','F'}).putInt(36+size).put(new byte[]{'W','A','V','E','f','m','t',' '});
        out.putInt(16).putShort((short)1).putShort((short)2).putInt(44100).putInt(176400).putShort((short)4).putShort((short)16);
        out.put(new byte[]{'d','a','t','a'}).putInt(size).put(sample(size,33));return out.array();
    }
    public static void main(String[] argv) throws Exception {
        String mode=argv.length>1 ? argv[1] : "tor";
        File root=new File(argv[0],"audio-stream-"+mode);
        Context ca=new Context(new File(root,"a")),cb=new Context(new File(root,"b"));
        AndroidBackend a=new AndroidBackend(ca), b=new AndroidBackend(cb);
        a.call("create_profile",new JSONObject()); b.call("create_profile",new JSONObject());
        String action="nostr".equals(mode)?"create_invite_v3":"create_invite";
        JSONObject inviteArgs=new JSONObject().put("alias","B");if("nostr".equals(mode))inviteArgs.put("relay","wss://relay.nostr.net");
        String invite=a.call(action,inviteArgs).getString("invite");
        String relation=b.call("nostr".equals(mode)?"accept_invite_v3":"accept_invite",new JSONObject().put("invite",invite)).getString("relation");
        until(() -> !chat(a,relation).optString("peer_fingerprint").isEmpty(),"join ausente");
        BackendTest.awaitComparison(b,relation);
        a.call("confirm_fingerprints",req(relation)); b.call("confirm_fingerprints",req(relation));
        until(() -> chat(a,relation).optBoolean("peer_verified") && chat(b,relation).optBoolean("peer_verified"),"verificação ausente");
        until(() -> contact(ca,relation).optBoolean("peer_notified") && contact(cb,relation).optBoolean("peer_notified"),"confirmação pendente");
        byte[] sound=sample(600123,19), other=sample(8000,27);
        System.arraycopy(new byte[]{'I','D','3',4,0,0,0,0,0,0},0,sound,0,10);
        File source=new File(root,"sample.mp3"), ordinary=new File(root,"sample.bin");
        Files.write(source.toPath(),sound);Files.write(ordinary.toPath(),other);
        if("nostr".equals(mode)) {
            NostrBackend.loss=new java.util.concurrent.CountDownLatch(1);
            NostrBackend.dropCondition=packet -> { try { JSONObject partial=contact(cb,relation).optJSONObject("attachment_in");return partial!=null && partial.length()>0; } catch(Exception error) { return false; } };
            NostrBackend.dropNext=true;
        } else TorBackend.loseNextReply=true;
        a.call("send_attachment",req(relation).put("name","sample.mp3").put("mime","Audio/MPEG").put("uri",source.toString()));
        check(("nostr".equals(mode)?NostrBackend.loss:TorBackend.loss).await(60,TimeUnit.SECONDS),"recibo de fragmento não foi descartado");
        until(() -> {JSONObject item=find(a,relation,"sample.mp3","out");return item!=null;},"envio ausente");
        String message=find(a,relation,"sample.mp3","out").getString("id");
        reject(() -> a.call("audio_chunk",req(relation).put("message",message).put("index",1)),"fragmento lido sem validação inicial");
        check(Arrays.equals(sound,read(a,relation,message,sound.length)),"áudio enviado divergente");
        reject(() -> b.call("audio_info",req(relation).put("message",message)),"áudio parcialmente recebido ficou disponível");
        NostrBackend.dropCondition=null;
        until(() -> {JSONObject sent=find(a,relation,"sample.mp3","out"),recv=find(b,relation,"sample.mp3","in");return sent!=null && recv!=null && "delivered".equals(sent.optString("delivery"));},"áudio não entregue");
        check(Arrays.equals(sound,read(b,relation,message,sound.length)),"áudio recebido divergente");
        reject(() -> a.call("audio_chunk",req(relation).put("message",message).put("index",-1)),"índice negativo aceito");
        reject(() -> a.call("audio_chunk",req(relation).put("message",message).put("index",3)),"índice fora do arquivo aceito");
        reject(() -> a.call("audio_chunk",req(relation).put("message",message).put("index","0")),"índice textual aceito");
        reject(() -> a.call("audio_chunk",req(relation).put("message",message).put("index",0.5)),"índice fracionário aceito");
        reject(() -> a.call("audio_info",req(relation).put("message","x")),"identificador inválido aceito");
        reject(() -> a.call("audio_info",req("f".repeat(64)).put("message",message)),"outra relação teve acesso");
        java.lang.reflect.Field field=AndroidBackend.class.getDeclaredField("state");field.setAccessible(true);
        synchronized(a) {
            JSONObject state=(JSONObject)field.get(a), contact=state.getJSONObject("contacts").getJSONObject(relation);
            JSONArray entries=contact.getJSONArray("messages");JSONObject record=null;
            for(int i=0;i<entries.length();i++) if(message.equals(entries.getJSONObject(i).optString("id"))) record=entries.getJSONObject(i);
            check(record!=null,"registro ausente"); long original=record.getLong("size");
            try {
                record.put("size",0); reject(() -> a.call("audio_info",req(relation).put("message",message)),"áudio vazio aceito");
                record.put("size",50L*1024*1024+1); reject(() -> a.call("audio_info",req(relation).put("message",message)),"áudio acima de 50 MiB aceito");
                record.put("size",1.5); reject(() -> a.call("audio_info",req(relation).put("message",message)),"tamanho fracionário aceito");
            } finally { record.put("size",original); }
        }
        a.call("send_attachment",req(relation).put("name","sample.bin").put("mime","application/octet-stream").put("uri",ordinary.toString()));
        String nonAudio=find(a,relation,"sample.bin","out").getString("id");
        reject(() -> a.call("audio_info",req(relation).put("message",nonAudio)),"arquivo não áudio aceito");
        reject(() -> a.call("audio_chunk",req(relation).put("message",nonAudio).put("index",0)),"fragmento não áudio aceito");
        File playlist=new File(root,"playlist.mp3");Files.write(playlist.toPath(),"#EXTM3U\nhttps://example.invalid/audio\n".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        a.call("send_attachment",req(relation).put("name","playlist.mp3").put("mime","audio/mpeg").put("uri",playlist.toString()));
        String disguised=find(a,relation,"playlist.mp3","out").getString("id");
        reject(() -> a.call("audio_info",req(relation).put("message",disguised)),"playlist disfarçada de MP3 aceita");
        reject(() -> a.call("audio_chunk",req(relation).put("message",disguised).put("index",0)),"playlist disfarçada contornou validação");
        until(() -> {JSONObject sent=find(a,relation,"sample.bin","out");return sent!=null && "delivered".equals(sent.optString("delivery"));},"arquivo de controle não entregue");
        byte[] wav=wav44100(); File waveFile=new File(root,"standard.wav");Files.write(waveFile.toPath(),wav);
        b.call("send_attachment",req(relation).put("name","standard.wav").put("mime","audio/wav").put("uri",waveFile.toString()));
        until(() -> {JSONObject sent=find(b,relation,"standard.wav","out"),recv=find(a,relation,"standard.wav","in");return sent!=null && recv!=null && "delivered".equals(sent.optString("delivery"));},"WAV comum não entregue");
        String standardId=find(b,relation,"standard.wav","out").getString("id");
        check(Arrays.equals(wav,read(b,relation,standardId,wav.length)) && Arrays.equals(wav,read(a,relation,standardId,wav.length)),"WAV 44,1 kHz divergente");
        if("nostr".equals(mode))NostrBackend.closeContext(cb);else TorBackend.closeContext(cb);
        BackendNostrTest.cancelRetiredTimer(b,relation);
        AndroidBackend restarted=new AndroidBackend(cb); restarted.call("status",new JSONObject());
        check(Arrays.equals(sound,read(restarted,relation,message,sound.length)),"áudio divergente após reinício");
        File last=new File(new File(cb.getFilesDir(),"attachments"),AttachmentStore.chunkName(relation,message,2));
        File backup=new File(root,"encrypted-last-fragment");
        Files.move(last.toPath(),backup.toPath());
        try { reject(() -> restarted.call("audio_chunk",req(relation).put("message",message).put("index",2)),"fragmento ausente aceito"); }
        finally { Files.move(backup.toPath(),last.toPath()); }
        byte[] encrypted=Files.readAllBytes(last.toPath()),corrupt=encrypted.clone();corrupt[corrupt.length-1]^=1;Files.write(last.toPath(),corrupt);
        try { reject(() -> restarted.call("audio_chunk",req(relation).put("message",message).put("index",2)),"fragmento adulterado aceito"); }
        finally { Files.write(last.toPath(),encrypted);Arrays.fill(corrupt,(byte)0); }
        File first=new File(new File(cb.getFilesDir(),"attachments"),AttachmentStore.chunkName(relation,message,0));
        byte[] encryptedFirst=Files.readAllBytes(first.toPath()),corruptFirst=encryptedFirst.clone();corruptFirst[corruptFirst.length-1]^=1;Files.write(first.toPath(),corruptFirst);
        try {
            reject(() -> restarted.call("audio_info",req(relation).put("message",message)),"primeiro fragmento adulterado aceito");
            reject(() -> restarted.call("audio_chunk",req(relation).put("message",message).put("index",2)),"fragmento inicial adulterado contornado");
        } finally { Files.write(first.toPath(),encryptedFirst);Arrays.fill(corruptFirst,(byte)0); }
        check(Arrays.equals(sound,read(restarted,relation,message,sound.length)),"áudio não recuperou após restauração");
        noPlain(ca.getFilesDir(),sound);noPlain(cb.getFilesDir(),sound);
        restarted.call("delete_attachment",req(relation).put("id",message));
        reject(() -> restarted.call("audio_info",req(relation).put("message",message)),"áudio excluído disponível");
        reject(() -> restarted.call("audio_chunk",req(relation).put("message",message).put("index",0)),"fragmento excluído disponível");
        Arrays.fill(sound,(byte)0);Arrays.fill(other,(byte)0);Arrays.fill(wav,(byte)0);
        System.out.println("PASS: áudio genérico por fragmentos, enviados/recebidos, limites, corrupção, exclusão e reinício ("+mode+" simulado; GnuPG real)");
    }
}
