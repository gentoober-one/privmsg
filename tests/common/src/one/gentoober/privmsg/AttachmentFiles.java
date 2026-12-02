package one.gentoober.privmsg;
import android.content.Context;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Paths;
final class AttachmentFiles {
    static InputStream read(Context c, String path) throws Exception { return Files.newInputStream(Paths.get(path)); }
    static OutputStream write(Context c, String path) throws Exception { return Files.newOutputStream(Paths.get(path)); }
}
