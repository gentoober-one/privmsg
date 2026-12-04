package one.gentoober.privmsg;

import java.io.IOException;
import java.util.Arrays;

/** In-memory waveform for the canonical PCM16 WAV format recorded by the app. */
final class VoiceWaveform {
    interface Reader {
        long size() throws IOException;
        int readAt(long position, byte[] target, int offset, int length) throws IOException;
    }

    static final class Result {
        final float[] peaks;
        final long durationMillis;
        Result(float[] peaks, long durationMillis) {
            this.peaks = peaks;
            this.durationMillis = durationMillis;
        }
    }

    private static final int BARS = 48, HEADER = 44, BLOCK = 32768, MAX_SIZE = 4 * 1024 * 1024;
    private VoiceWaveform() { }

    private static int u(byte value) { return value & 255; }
    private static long u32(byte[] data, int off) {
        return (long)u(data[off]) | ((long)u(data[off+1]) << 8) | ((long)u(data[off+2]) << 16) | ((long)u(data[off+3]) << 24);
    }
    private static int u16(byte[] data, int off) { return u(data[off]) | (u(data[off+1]) << 8); }
    private static boolean tag(byte[] data, int off, String value) {
        for (int i=0; i<value.length(); i++) if (data[off+i] != (byte)value.charAt(i)) return false;
        return true;
    }
    private static void readFully(Reader reader, long position, byte[] data, int count) throws IOException {
        int offset=0;
        while (offset<count) {
            int n=reader.readAt(position+offset,data,offset,count-offset);
            if (n<=0 || n>count-offset) throw new IOException("Áudio indisponível");
            offset+=n;
        }
    }

    /** Returns null for formats not supported by this bounded PCM parser.
     * All bytes come through the app's authenticated encrypted attachment reader.
     * The temporary sample buffer is cleared before returning or throwing. */
    static Result analyze(Reader reader) throws IOException {
        if (reader==null) return null;
        long size=reader.size();
        if (size<HEADER+2 || size>MAX_SIZE || (size & 1)!=0) return null;
        byte[] block=new byte[BLOCK];
        try {
            readFully(reader,0,block,HEADER);
            long rate=u32(block,24);
            if (!tag(block,0,"RIFF") || u32(block,4)!=size-8 || !tag(block,8,"WAVE") || !tag(block,12,"fmt ") ||
                    u32(block,16)!=16 || u16(block,20)!=1 || u16(block,22)!=1 || (rate!=12000 && rate!=16000) ||
                    u32(block,28)!=rate*2 || u16(block,32)!=2 || u16(block,34)!=16 ||
                    !tag(block,36,"data") || u32(block,40)!=size-HEADER) return null;
            long samples=(size-HEADER)/2, index=0, offset=HEADER;
            float[] peaks=new float[BARS];
            while (offset<size) {
                int bytes=(int)Math.min(BLOCK,size-offset);
                readFully(reader,offset,block,bytes);
                for (int i=0; i<bytes; i+=2) {
                    short value=(short)(u(block[i]) | (u(block[i+1]) << 8));
                    float magnitude=Math.abs((int)value)/32768f;
                    int bar=(int)(index++ * BARS / samples);
                    if (magnitude>peaks[bar]) peaks[bar]=magnitude;
                }
                Arrays.fill(block,0,bytes,(byte)0);
                offset+=bytes;
            }
            return new Result(peaks,samples*1000/rate);
        } finally { Arrays.fill(block,(byte)0); }
    }
}
