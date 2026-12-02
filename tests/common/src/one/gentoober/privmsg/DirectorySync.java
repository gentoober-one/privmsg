package one.gentoober.privmsg;
import java.io.File;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.StandardOpenOption;
final class DirectorySync {
    static volatile String failPath;
    static volatile java.util.concurrent.CountDownLatch failed = new java.util.concurrent.CountDownLatch(1);
    static void sync(File directory) throws IOException {
        if (directory.toString().equals(failPath)) { failPath=null; failed.countDown(); throw new IOException("falha sintética após rename"); }
        try (FileChannel fd = FileChannel.open(directory.toPath(), StandardOpenOption.READ)) { fd.force(true); }
    }
}
