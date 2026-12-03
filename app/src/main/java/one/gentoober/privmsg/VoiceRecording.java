package one.gentoober.privmsg;

import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

/** Short microphone recording in memory; no unencrypted file is created. */
final class VoiceRecording {
    static final int RATE = 16000;
    static final int MAX_PCM_BYTES = RATE * 2 * 120;
    private final byte[] pcm = new byte[MAX_PCM_BYTES];
    private final AudioRecord source;
    private final Thread reader;
    private final Object bufferLock = new Object();
    private int length;
    private volatile boolean stopping, failed;

    VoiceRecording(Runnable finished) {
        int minimum = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        if (minimum <= 0) throw new IllegalStateException("microphone unavailable");
        source = new AudioRecord(MediaRecorder.AudioSource.MIC, RATE, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, Math.max(minimum, RATE));
        try {
            if (source.getState() != AudioRecord.STATE_INITIALIZED) throw new IllegalStateException("microphone unavailable");
            source.startRecording();
            if (source.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) throw new IllegalStateException("microphone unavailable");
            reader = new Thread(() -> readAudio(finished), "privmsg-voice");
            reader.start();
        } catch (RuntimeException | Error error) {
            try { source.stop(); } catch (RuntimeException ignored) { }
            try { source.release(); } catch (RuntimeException ignored) { }
            Arrays.fill(pcm, (byte) 0);
            throw error;
        }
    }
    private void readAudio(Runnable finished) {
        byte[] block = new byte[4096];
        try {
            while (!stopping) {
                int n = source.read(block, 0, block.length);
                if (n <= 0) { if (!stopping) failed = true; break; }
                synchronized (bufferLock) {
                    if (stopping) break;
                    int count = Math.min(n, pcm.length - length);
                    System.arraycopy(block, 0, pcm, length, count);
                    length += count;
                    if (length == pcm.length) break;
                }
            }
        } catch (RuntimeException error) {
            if (!stopping) failed = true;
        } finally {
            Arrays.fill(block, (byte) 0);
            if (!stopping) finished.run();
        }
    }
    synchronized byte[] finish(boolean distorted) {
        byte[] captured = null;
        try {
            stop();
            synchronized (bufferLock) {
                if (failed || length < 2) throw new IllegalStateException("recording failed");
                captured = Arrays.copyOf(pcm, length & ~1);
            }
            return wav(captured, distorted);
        } finally {
            if (captured != null) Arrays.fill(captured, (byte) 0);
            synchronized (bufferLock) { Arrays.fill(pcm, (byte) 0); length = 0; }
        }
    }
    synchronized void cancel() {
        try { stop(); }
        finally { synchronized (bufferLock) { Arrays.fill(pcm, (byte) 0); length = 0; } }
    }
    private void stop() {
        synchronized (bufferLock) {
            if (stopping) return;
            stopping = true;
        }
        try { source.stop(); } catch (RuntimeException ignored) { }
        if (Thread.currentThread() != reader) {
            try { reader.join(1000); } catch (InterruptedException error) { Thread.currentThread().interrupt(); }
        }
        // A stalled reader can no longer write into pcm once stopping is set.
        try { source.release(); } catch (RuntimeException ignored) { }
    }
    static byte[] wav(byte[] pcm, boolean distorted) {
        if (pcm == null || pcm.length < 2 || pcm.length > MAX_PCM_BYTES || (pcm.length & 1) != 0)
            throw new IllegalArgumentException("invalid PCM");
        int rate = distorted ? 12000 : RATE;
        ByteBuffer out = ByteBuffer.allocate(44 + pcm.length).order(ByteOrder.LITTLE_ENDIAN);
        out.put(new byte[]{'R','I','F','F'}).putInt(36 + pcm.length).put(new byte[]{'W','A','V','E'});
        out.put(new byte[]{'f','m','t',' '}).putInt(16).putShort((short) 1).putShort((short) 1);
        out.putInt(rate).putInt(rate * 2).putShort((short) 2).putShort((short) 16);
        out.put(new byte[]{'d','a','t','a'}).putInt(pcm.length).put(pcm);
        return out.array();
    }
}
