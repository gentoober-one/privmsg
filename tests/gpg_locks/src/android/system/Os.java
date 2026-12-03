package android.system;
import java.nio.file.*;
public class Os {
 public static void chmod(String p,int mode) {}
 public static String strerror(int e) { return "errno " + e; }
 public static StructStat lstat(String p) throws ErrnoException {
  Path path=Paths.get(p); if (!Files.exists(path,LinkOption.NOFOLLOW_LINKS)) throw new ErrnoException(OsConstants.ENOENT);
  return new StructStat(Files.isDirectory(path,LinkOption.NOFOLLOW_LINKS)?1:0);
 }
}
