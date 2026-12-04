package one.gentoober.privmsg;
import android.content.Context;
import java.io.*;
import java.nio.file.*;
final class AttachmentFiles {
    static int opens;
    static InputStream read(Context c, String path) throws Exception { return Files.newInputStream(Paths.get(path)); }
    static OutputStream write(Context c, String path) throws Exception {
        opens++;
        OutputStream target=Files.newOutputStream(Paths.get(path));
        if(opens!=1) return target;
        return new OutputStream() {
            final ByteArrayOutputStream pending=new ByteArrayOutputStream();
            public void write(int b) throws IOException { pending.write(b); }
            public void write(byte[] b,int off,int len) throws IOException { pending.write(b,off,len); }
            public void flush() { }
            public void close() throws IOException {
                byte[] bytes=pending.toByteArray(); target.write(bytes,0,Math.min(bytes.length,5));
                target.close(); throw new IOException("synthetic provider close failure");
            }
        };
    }
}
