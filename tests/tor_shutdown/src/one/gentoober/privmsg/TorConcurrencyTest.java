package one.gentoober.privmsg;
import android.content.Context;
import java.io.File;
import java.nio.file.Files;

/** Check both per-relation and process-wide resource limits without network. */
public final class TorConcurrencyTest {
    public static void main(String[] args) throws Exception {
        File base=Files.createTempDirectory("tor-limit-test").toFile();
        Context context=new Context(base);
        TorBackend a=new TorBackend(context,new String(new char[64]).replace('\0','a'),data -> data);
        TorBackend b=new TorBackend(context,new String(new char[64]).replace('\0','b'),data -> data);
        TorBackend c=new TorBackend(context,new String(new char[64]).replace('\0','c'),data -> data);
        for (int i=0;i<8;i++) if (!a.tryAcquireSlot()) throw new AssertionError("per relation limit too small");
        if (a.tryAcquireSlot()) throw new AssertionError("per relation limit exceeded");
        for (int i=0;i<8;i++) if (!b.tryAcquireSlot()) throw new AssertionError("global limit too small");
        if (c.tryAcquireSlot()) throw new AssertionError("global limit exceeded");
        a.releaseSlot();
        if (!c.tryAcquireSlot() || a.tryAcquireSlot()) throw new AssertionError("global slot not transferred");
        c.releaseSlot();
        for (int i=0;i<7;i++) a.releaseSlot();
        for (int i=0;i<8;i++) b.releaseSlot();
        if (!c.tryAcquireSlot()) throw new AssertionError("slots leaked");
        c.releaseSlot();
        Files.delete(base.toPath());
        System.out.println("OK: oito conexões por relação e dezesseis no processo");
    }
}
