package one.gentoober.privmsg;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

public final class VoiceWaveformTest {
    private static void check(boolean condition, String message) { if(!condition) throw new AssertionError(message); }
    private static byte[] audio(int rate, int count, int amplitude) {
        byte[] wav=new byte[44+count*2]; ByteBuffer b=ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN);
        b.put(new byte[]{'R','I','F','F'}).putInt(wav.length-8).put(new byte[]{'W','A','V','E','f','m','t',' '}).putInt(16);
        b.putShort((short)1).putShort((short)1).putInt(rate).putInt(rate*2).putShort((short)2).putShort((short)16);
        b.put(new byte[]{'d','a','t','a'}).putInt(count*2);
        for(int i=0;i<count;i++) b.putShort((short)(i<count/2 ? 0 : amplitude));
        return wav;
    }
    private static final class ArrayReader implements VoiceWaveform.Reader {
        final byte[] bytes; int maxRead=1009; int failAfter=-1;
        ArrayReader(byte[] bytes) { this.bytes=bytes; }
        public long size() { return bytes.length; }
        public int readAt(long pos,byte[] out,int off,int count) throws IOException {
            if(failAfter>=0 && pos>=failAfter) throw new IOException("synthetic failure");
            if(pos>=bytes.length) return -1;
            int n=(int)Math.min(Math.min(count,maxRead),bytes.length-pos);
            System.arraycopy(bytes,(int)pos,out,off,n); return n;
        }
    }
    public static void main(String[] args) throws Exception {
        for(int rate:new int[]{12000,16000}) {
            byte[] wav=audio(rate,rate*3,Short.MIN_VALUE);
            VoiceWaveform.Result result=VoiceWaveform.analyze(new ArrayReader(wav));
            check(result!=null && result.durationMillis==3000 && result.peaks.length==48,"duration and bar count");
            for(int i=0;i<24;i++) check(result.peaks[i]==0f,"silence must be silent");
            for(int i=24;i<48;i++) check(result.peaks[i]==1f,"negative peak preserved");
            Arrays.fill(wav,(byte)0);
        }
        byte[] loud=audio(16000,16000,16384); VoiceWaveform.Result scaled=VoiceWaveform.analyze(new ArrayReader(loud));
        check(scaled!=null && Math.abs(scaled.peaks[47]-.5f)<.0001f,"actual amplitudes, not decoration");
        byte[] bad=loud.clone(); bad[0]=0; check(VoiceWaveform.analyze(new ArrayReader(bad))==null,"non-WAV fallback");
        bad=loud.clone(); bad[20]=3; check(VoiceWaveform.analyze(new ArrayReader(bad))==null,"non-PCM fallback");
        bad=loud.clone(); bad[40]^=1; check(VoiceWaveform.analyze(new ArrayReader(bad))==null,"invalid length fallback");
        ArrayReader failure=new ArrayReader(loud); failure.failAfter=44;
        try { VoiceWaveform.analyze(failure); throw new AssertionError("read error ignored"); } catch(IOException expected) { }
        check(VoiceWaveform.analyze(new ArrayReader(new byte[4*1024*1024+2]))==null,"oversized input rejected");
        System.out.println("PASS: amostras reais PCM, silêncio, duração, leituras parciais, limites e formatos não suportados");
    }
}
