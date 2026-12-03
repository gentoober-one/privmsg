package android.system;
import java.nio.file.*;
public class Os {
 public static void chmod(String p,int mode) {}
 public static void mkfifo(String p,int mode) throws ErrnoException { throw new ErrnoException(OsConstants.ENOENT); }
 public static java.io.FileDescriptor open(String p,int flags,int mode) throws ErrnoException { throw new ErrnoException(OsConstants.ENOENT); }
 public static int write(java.io.FileDescriptor fd,byte[] data,int offset,int count) throws ErrnoException { throw new ErrnoException(OsConstants.ENOENT); }
 public static void close(java.io.FileDescriptor fd) throws ErrnoException {}
 public static String strerror(int e) { return "errno " + e; }
 public static StructStat lstat(String p) throws ErrnoException {
  Path path=Paths.get(p); if (!Files.exists(path,LinkOption.NOFOLLOW_LINKS)) throw new ErrnoException(OsConstants.ENOENT);
  return new StructStat(Files.isDirectory(path,LinkOption.NOFOLLOW_LINKS)?1:0);
 }
}
