package one.gentoober.privmsg;

import android.content.Context;
import android.net.Uri;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.IOException;

/** Only user-selected document-provider URIs are accepted; no file paths or network fallback. */
final class AttachmentFiles {
    private static Uri parse(String value) throws IOException {
        Uri uri = Uri.parse(value == null ? "" : value);
        if (!"content".equals(uri.getScheme()) || uri.getAuthority() == null) throw new IOException("Documento inválido");
        return uri;
    }
    static InputStream read(Context c, String uri) throws Exception {
        InputStream in = c.getContentResolver().openInputStream(parse(uri));
        if (in == null) throw new IOException("Documento indisponível");
        return in;
    }
    static OutputStream write(Context c, String uri) throws Exception {
        OutputStream out = c.getContentResolver().openOutputStream(parse(uri), "wt");
        if (out == null) throw new IOException("Documento indisponível");
        return out;
    }
}
