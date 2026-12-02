package android.system;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Paths;
import java.nio.file.attribute.PosixFilePermissions;
public class Os {
    public static StructStat lstat(String path) throws ErrnoException {
        try { return new StructStat((Integer)Files.getAttribute(Paths.get(path),"unix:mode",LinkOption.NOFOLLOW_LINKS)); }
        catch(Exception e) { throw new ErrnoException(e); }
    }
    public static void chmod(String path,int mode) throws ErrnoException {
        try {
            if(mode!=0700) throw new IllegalArgumentException();
            Files.setPosixFilePermissions(Paths.get(path),PosixFilePermissions.fromString("rwx------"));
        } catch(Exception e) { throw new ErrnoException(e); }
    }
}
