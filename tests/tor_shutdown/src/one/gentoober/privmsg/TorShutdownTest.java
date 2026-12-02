package one.gentoober.privmsg;
import android.content.Context;
import org.torproject.jni.TorService;
import java.io.File;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** Host test: deleting an onion must wait for the pinned TorService worker to exit. */
public final class TorShutdownTest {
    public static void main(String[] args) throws Exception {
        File base=Files.createTempDirectory("tor-shutdown-test").toFile();
        Context context=new Context(base);
        String relation="aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
        File hidden=context.getDir("onion-"+relation,0), key=new File(hidden,"hs_ed25519_secret_key");
        Files.setPosixFilePermissions(hidden.toPath(),java.nio.file.attribute.PosixFilePermissions.fromString("rwxrwx--x"));
        TorBackend.secureHiddenDirectory(hidden);
        if (!Files.getPosixFilePermissions(hidden.toPath()).equals(java.nio.file.attribute.PosixFilePermissions.fromString("rwx------")))
            throw new AssertionError("onion directory was not restricted to 0700");
        File symlink=new File(base,"onion-link");
        Files.createSymbolicLink(symlink.toPath(),hidden.toPath());
        try { TorBackend.secureHiddenDirectory(symlink); throw new AssertionError("symlink accepted as onion directory"); }
        catch(java.io.IOException expected) { }
        Files.delete(symlink.toPath());
        Files.write(key.toPath(),new byte[]{1});
        CountDownLatch release=new CountDownLatch(1), started=new CountDownLatch(1);
        Thread tor=new Thread(() -> { started.countDown();try{release.await();}catch(InterruptedException e){Thread.currentThread().interrupt();} });
        tor.start();if(!started.await(2,TimeUnit.SECONDS)) throw new AssertionError("test thread not started");
        Method remember=TorBackend.class.getDeclaredMethod("rememberStoppingThread",TorService.class);remember.setAccessible(true);remember.invoke(null,new TorService(tor));
        AtomicReference<Throwable> failure=new AtomicReference<>();
        Thread delete=new Thread(() -> {try{TorBackend.deleteRelation(context,relation);}catch(Throwable e){failure.set(e);}}); delete.start();
        Thread.sleep(300);if(!key.isFile()) throw new AssertionError("deleted while Tor still running");
        release.countDown();delete.join(3000);
        if(delete.isAlive() || failure.get()!=null || hidden.exists()) throw new AssertionError("did not delete after stopping", failure.get());
        remember.invoke(null,new Object[]{null});
        try { TorBackend.deleteRelation(context,relation); throw new AssertionError("unknown Tor state accepted"); }
        catch(java.io.IOException expected) { }
        Files.delete(base.toPath());
        System.out.println("OK: diretório onion privado, parada do Tor e exclusão segura");
    }
}
