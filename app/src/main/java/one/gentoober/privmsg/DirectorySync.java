package one.gentoober.privmsg;

import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import java.io.File;
import java.io.FileDescriptor;
import java.io.IOException;

/** Make completed same-directory renames durable before acknowledging persistence. */
final class DirectorySync {
    static void sync(File dir) throws IOException {
        FileDescriptor fd = null;
        try {
            fd = Os.open(dir.getAbsolutePath(), OsConstants.O_RDONLY | OsConstants.O_CLOEXEC, 0);
            if (!OsConstants.S_ISDIR(Os.fstat(fd).st_mode)) throw new IOException("Diretório inválido");
            Os.fsync(fd);
        } catch (ErrnoException e) { throw new IOException("Falha ao persistir armazenamento", e); }
        finally { if (fd != null) try { Os.close(fd); } catch (ErrnoException e) { throw new IOException("Falha ao persistir armazenamento", e); } }
    }
}
