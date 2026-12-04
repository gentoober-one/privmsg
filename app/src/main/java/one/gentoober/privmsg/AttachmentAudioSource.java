package one.gentoober.privmsg;

import android.media.MediaDataSource;
import org.json.JSONObject;
import java.io.IOException;
import java.util.Arrays;

/** Reads authenticated, encrypted attachment chunks on demand without a clear file. */
final class AttachmentAudioSource extends MediaDataSource {
    private static final long MAX_SIZE = 50L * 1024 * 1024;
    private static final int CHUNK_SIZE = 256 * 1024, MAX_PARTS = 200;
    private final PrivmsgBackend backend;
    private final String relation, message;
    private final long length;
    private final int chunkSize;
    private final Object stateLock = new Object(), readLock = new Object();
    private boolean closed;
    private int cachedIndex = -1;
    private byte[] cached;

    AttachmentAudioSource(PrivmsgBackend backend, String relation, String message, long size, int chunkSize) throws IOException {
        if (backend == null || relation == null || !relation.matches("[a-f0-9]{64}")
                || message == null || !message.matches("[a-f0-9]{64}") || size <= 0 || size > MAX_SIZE
                || chunkSize != CHUNK_SIZE || ((size + chunkSize - 1) / chunkSize) > MAX_PARTS)
            throw new IOException("Áudio indisponível");
        this.backend = backend; this.relation = relation; this.message = message;
        this.length = size; this.chunkSize = chunkSize;
    }

    @Override public long getSize() throws IOException {
        synchronized (stateLock) {
            if (closed) throw new IOException("Áudio indisponível");
            return length;
        }
    }

    @Override public int readAt(long position, byte[] buffer, int offset, int size) throws IOException {
        if (buffer == null || position < 0 || offset < 0 || size < 0 || size > buffer.length || offset > buffer.length - size)
            throw new IOException("Leitura inválida");
        synchronized (readLock) {
            synchronized (stateLock) {
                if (closed) throw new IOException("Áudio indisponível");
                if (size == 0) return 0;
                if (position >= length) return -1;
            }
            int remaining = (int) Math.min((long) size, length - position), copied = 0;
            try { while (remaining > 0) {
                int index = (int) (position / chunkSize);
                synchronized (stateLock) {
                    if (closed) throw new IOException("Áudio indisponível");
                }
                load(index);
                synchronized (stateLock) {
                    if (closed || cached == null || cachedIndex != index) throw new IOException("Áudio indisponível");
                    int within = (int) (position % chunkSize);
                    int count = Math.min(remaining, cached.length - within);
                    if (count <= 0) throw new IOException("Fragmento inválido");
                    System.arraycopy(cached, within, buffer, offset + copied, count);
                    copied += count; remaining -= count; position += count;
                }
            } } catch (IOException failure) {
                Arrays.fill(buffer, offset, offset + copied, (byte) 0);
                throw failure;
            }
            return copied;
        }
    }

    // readLock is held, but stateLock is deliberately released during I/O so
    // close() never waits on the backend or on the device's storage.
    private void load(int index) throws IOException {
        synchronized (stateLock) {
            if (closed) throw new IOException("Áudio indisponível");
            if (cached != null && cachedIndex == index) return;
            clearLocked();
        }
        byte[] data = null;
        try {
            JSONObject args = new JSONObject().put("relation", relation).put("message", message).put("index", index);
            JSONObject result = backend.call("audio_chunk", args);
            Object value = result == null ? null : result.opt("data");
            if (value instanceof byte[]) data = (byte[]) value;
            int expected = (int) Math.min((long) chunkSize, length - (long) index * chunkSize);
            if (result == null || !result.optBoolean("ok") || data == null || expected <= 0 || data.length != expected)
                throw new IOException("Fragmento indisponível");
            synchronized (stateLock) {
                if (closed) throw new IOException("Áudio indisponível");
                cached = data; cachedIndex = index; data = null;
            }
        } catch (Exception failure) {
            if (failure instanceof InterruptedException) Thread.currentThread().interrupt();
            throw new IOException("Fragmento indisponível");
        } finally {
            if (data != null) Arrays.fill(data, (byte) 0);
        }
    }

    private void clearLocked() {
        if (cached != null) Arrays.fill(cached, (byte) 0);
        cached = null; cachedIndex = -1;
    }

    @Override public void close() {
        synchronized (stateLock) {
            closed = true;
            clearLocked();
        }
    }
}
