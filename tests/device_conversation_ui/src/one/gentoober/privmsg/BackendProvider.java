package one.gentoober.privmsg;
import android.content.Context;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONObject;
final class BackendProvider {
    static volatile String lastVoiceMessage;
    static volatile int voicePreviews, audioChunks;
    static final java.util.Set<Integer> receivedAudioChunks=java.util.Collections.synchronizedSet(new java.util.HashSet<>());
    static volatile CountDownLatch voiceStarted,voiceContinue,voiceCompleted;
    static volatile JSONObject lastEdit;
    static volatile CountDownLatch editCompleted;
    static volatile CountDownLatch messageStarted,messageContinue,messageCompleted;
    static volatile boolean messageFail;
    static final java.util.List<JSONObject> readRequests=java.util.Collections.synchronizedList(new java.util.ArrayList<>());
    static byte[] fixture(Context context,String message) throws Exception {
        if(message.equals(new String(new char[64]).replace('\0','a')) || message.equals(new String(new char[64]).replace('\0','b'))) {
            byte[] samples=new byte[288000];
            // A synthetic pattern whose loud and quiet intervals have different
            // amplitudes, without recording or reading the device microphone.
            for(int i=0;i<samples.length;i+=2) {
                int amplitude=((i/12000)%2==0)?16000:1800;
                short value=(short)(((i/2)%32<16)?amplitude:-amplitude);
                samples[i]=(byte)value; samples[i+1]=(byte)(value>>8);
            }
            // The received sample exercises the lower-rate distorted voice path.
            return VoiceRecording.wav(samples,message.equals(new String(new char[64]).replace('\0','b')));
        }
        String name=message.equals(new String(new char[64]).replace('\0','c')) ? "silence.m4a"
            : message.equals(new String(new char[64]).replace('\0','d')) ? "silence.ogg" : null;
        if(name==null)throw new Exception("fixture indisponível");
        try(InputStream in=context.getAssets().open(name);ByteArrayOutputStream out=new ByteArrayOutputStream()) {
            byte[] buffer=new byte[4096];int count;
            while((count=in.read(buffer))>=0) { if(count>0)out.write(buffer,0,count); }
            return out.toByteArray();
        }
    }
    static PrivmsgBackend create(Context context) {
        return (action, args) -> {
            if(action.equals("mark_read")) {
                readRequests.add(new JSONObject(args.toString()));
                return new JSONObject().put("ok",true);
            }
            if(action.equals("send_message")) {
                CountDownLatch started=messageStarted, proceed=messageContinue, done=messageCompleted;
                if(started!=null) started.countDown();
                if(proceed!=null && !proceed.await(20,TimeUnit.SECONDS)) throw new Exception("tempo esgotado");
                if(done!=null) done.countDown();
                if(messageFail) throw new Exception("falha sintética");
                return new JSONObject().put("ok",true);
            }
            if(action.equals("edit_message")) {
                lastEdit=new JSONObject(args.toString());
                if(editCompleted!=null) editCompleted.countDown();
                return new JSONObject().put("ok",true);
            }
            if(action.equals("send_voice")) {
                byte[] audio=(byte[])args.get("audio");
                voiceStarted.countDown();
                long limit=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);
                while(voiceContinue.getCount()!=0 && System.nanoTime()<limit) {
                    try {voiceContinue.await(100,TimeUnit.MILLISECONDS);} catch(InterruptedException ignored) { /* Model a backend that has not stopped yet. */ }
                }
                if(voiceContinue.getCount()!=0)throw new Exception("tempo esgotado");
                if(audio.length==0 || audio[0]==0)throw new Exception("áudio apagado antes do término");
                voiceCompleted.countDown();
                return new JSONObject().put("ok",true);
            }
            if (action.equals("status")) return new JSONObject().put("ok",true).put("profile",true).put("contacts",new JSONArray());
            if (action.equals("get_conversation")) return new JSONObject().put("ok",true).put("state","pending").put("messages",new JSONArray());
            if (action.equals("preview_voice")) {
                lastVoiceMessage=args.getString("message"); voicePreviews++;
                return new JSONObject().put("ok",true).put("audio",fixture(context,lastVoiceMessage));
            }
            if(action.equals("audio_info")) {
                lastVoiceMessage=args.getString("message");voicePreviews++;
                return new JSONObject().put("ok",true).put("size",fixture(context,lastVoiceMessage).length).put("chunk_size",262144);
            }
            if(action.equals("audio_chunk")) {
                String message=args.getString("message");byte[] all=fixture(context,message);
                int part=args.getInt("index"),offset=part*262144;
                if(part<0 || offset<0 || offset>=all.length)throw new Exception("bloco inválido");
                lastVoiceMessage=message;audioChunks++;
                if(message.equals(new String(new char[64]).replace('\0','b'))) receivedAudioChunks.add(part);
                return new JSONObject().put("ok",true).put("data",Arrays.copyOfRange(all,offset,Math.min(all.length,offset+262144)));
            }
            throw new Exception("unexpected action");
        };
    }
}
