package one.gentoober.privmsg;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.FileNotFoundException;

/** Test-only, unexported in-process document provider; no real files or user data. */
public final class FixtureProvider extends ContentProvider {
    static final int AUDIO_SIZE = 270001, VIDEO_SIZE = 530003;
    static final int AUDIO_SEED = 123456789, VIDEO_SEED = 987654321;
    private static volatile String videoResult = "pending";
    static String videoResult() { return videoResult; }
    private static int next(int x) { x ^= x << 13; x ^= x >>> 17; x ^= x << 5; return x; }
    @Override public boolean onCreate() { return true; }
    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        try {
            if ("/audio".equals(uri.getPath()) && "r".equals(mode)) {
                ParcelFileDescriptor[] pipe = ParcelFileDescriptor.createPipe();
                Thread source = new Thread(() -> {
                    try (OutputStream out = new ParcelFileDescriptor.AutoCloseOutputStream(pipe[1])) {
                        byte[] buffer = new byte[8192]; int state=AUDIO_SEED, written=0;
                        while (written<AUDIO_SIZE) {
                            int n=Math.min(buffer.length,AUDIO_SIZE-written);
                            for(int i=0;i<n;i++) { state=next(state); buffer[i]=(byte)state; }
                            out.write(buffer,0,n); written+=n;
                        }
                    } catch (Exception ignored) { }
                }, "synthetic-audio-source");
                source.setDaemon(true); source.start(); return pipe[0];
            }
            if ("/video".equals(uri.getPath()) && mode != null && mode.startsWith("w")) {
                videoResult = "pending";
                ParcelFileDescriptor[] pipe = ParcelFileDescriptor.createPipe();
                Thread sink = new Thread(() -> {
                    boolean ok=true; int state=VIDEO_SEED, count=0;
                    try (InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(pipe[0])) {
                        byte[] buffer=new byte[8192]; int n;
                        while ((n=in.read(buffer))!=-1) for(int i=0;i<n;i++) {
                            state=next(state); if(buffer[i]!=(byte)state) ok=false; count++;
                        }
                        videoResult=ok && count==VIDEO_SIZE ? "ok" : "fail";
                    } catch (Exception ignored) { videoResult="fail"; }
                }, "synthetic-video-sink");
                sink.setDaemon(true); sink.start(); return pipe[1];
            }
        } catch (Exception ignored) { }
        throw new FileNotFoundException("synthetic document unavailable");
    }
    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] args, String order) { return null; }
    @Override public String getType(Uri uri) { return "application/octet-stream"; }
    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String selection, String[] args) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) { throw new UnsupportedOperationException(); }
}
