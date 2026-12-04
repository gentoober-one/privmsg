package one.gentoober.privmsg;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import org.json.JSONObject;

/** Exercise the waveform over the same bounded source used by the player. */
public final class VoiceWaveformSourceTest {
    private static final int CHUNK=256*1024;
    private static final String REL="a".repeat(64), MSG="b".repeat(64);
    private static void check(boolean value,String message) {if(!value)throw new AssertionError(message);}
    public static void main(String[] args) throws Exception {
        int samples=16000*10; byte[] wav=new byte[44+samples*2]; ByteBuffer b=ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN);
        b.put(new byte[]{'R','I','F','F'}).putInt(wav.length-8).put(new byte[]{'W','A','V','E','f','m','t',' '}).putInt(16);
        b.putShort((short)1).putShort((short)1).putInt(16000).putInt(32000).putShort((short)2).putShort((short)16);
        b.put(new byte[]{'d','a','t','a'}).putInt(samples*2);
        for(int i=0;i<samples;i++) b.putShort((short)(i<samples/2?0:12345));
        final int[] reads={0}; final byte[][] last={null};
        PrivmsgBackend backend=(action,input)->{
            check("audio_chunk".equals(action) && REL.equals(input.getString("relation")) && MSG.equals(input.getString("message")),"wrong action or context");
            int index=input.getInt("index"), start=index*CHUNK, end=Math.min(wav.length,start+CHUNK); reads[0]++;
            last[0]=Arrays.copyOfRange(wav,start,end); return new JSONObject().put("ok",true).put("data",last[0]);
        };
        try(AttachmentAudioSource source=new AttachmentAudioSource(backend,REL,MSG,wav.length,CHUNK)) {
            VoiceWaveform.Result result=VoiceWaveform.analyze(new VoiceWaveform.Reader() {
                public long size() throws java.io.IOException {return source.getSize();}
                public int readAt(long position,byte[] target,int offset,int length) throws java.io.IOException {return source.readAt(position,target,offset,length);}
            });
            check(result!=null && result.durationMillis==10000,"duration");
            check(result.peaks[0]==0f && result.peaks[47]>.37f && result.peaks[47]<.38f,"waveform from actual samples");
            check(reads[0]==2,"source should read each chunk once");
        }
        for(byte value:last[0])check(value==0,"source must wipe the last cached plaintext chunk");
        Arrays.fill(wav,(byte)0);
        System.out.println("PASS: waveform por fonte de áudio em blocos e limpeza do cache");
    }
}
