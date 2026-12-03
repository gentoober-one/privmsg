package android.system;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
public class Os {
 public static volatile boolean killInsteadOfHup;
 public static StructStat lstat(String path)throws ErrnoException{try{StructStat s=new StructStat();s.st_mode=Files.isDirectory(Paths.get(path),LinkOption.NOFOLLOW_LINKS)?0040000|0700:0;return s;}catch(Exception e){throw new ErrnoException(e);}}
 public static void chmod(String path,int mode)throws ErrnoException{try{StringBuilder p=new StringBuilder();for(int bit=8;bit>=0;bit--)p.append((mode&(1<<bit))!=0?"rwx".charAt((8-bit)%3):'-');Files.setPosixFilePermissions(Paths.get(path),PosixFilePermissions.fromString(p.toString()));}catch(Exception e){throw new ErrnoException(e);}}
 public static void kill(int pid,int signal)throws ErrnoException{try{String flag=killInsteadOfHup?"-KILL":"-HUP";killInsteadOfHup=false;if(new ProcessBuilder("kill",flag,Integer.toString(pid)).start().waitFor()!=0)throw new Exception();}catch(Exception e){throw new ErrnoException(e);}}
}
