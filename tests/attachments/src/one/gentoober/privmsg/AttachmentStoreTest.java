package one.gentoober.privmsg;
import java.io.File;
import java.nio.file.Files;
import java.util.Arrays;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;

public final class AttachmentStoreTest {
    static void check(boolean value) { if (!value) throw new AssertionError(); }
    interface Work { void run() throws Exception; }
    static void reject(Work work) throws Exception { boolean failed = false; try { work.run(); } catch (Exception expected) { failed = true; } check(failed); }
    public static void main(String[] args) throws Exception {
        File root = new File(args[0]); KeyGenerator gen = KeyGenerator.getInstance("AES"); gen.init(256); SecretKey key = gen.generateKey();
        AttachmentStore s = new AttachmentStore(root, key); String r="a".repeat(64), m="b".repeat(64), other="c".repeat(64);
        byte[] plain = new byte[AttachmentStore.CHUNK]; new java.security.SecureRandom().nextBytes(plain);
        s.put(r,m,0,plain); check(Arrays.equals(plain,s.get(r,m,0)));
        File disk = new File(root,r+"-"+m+"-0"); byte[] encrypted = Files.readAllBytes(disk.toPath());
        check(!Arrays.equals(plain, encrypted));
        Files.copy(disk.toPath(),new File(root,r+"-"+other+"-0").toPath()); reject(() -> s.get(r,other,0));
        encrypted[encrypted.length-1] ^= 1; Files.write(disk.toPath(), encrypted); reject(() -> s.get(r,m,0));
        reject(() -> s.put("../x",m,0,plain)); reject(() -> s.put(r,m,200,plain)); reject(() -> s.put(r,m,1,new byte[AttachmentStore.CHUNK+1]));
        s.put(r,m,0,plain); s.delete(r,m,1); check(!disk.exists());
        System.out.println("OK: fragmentos cifrados, autenticação, vinculação ao contexto, limites e exclusão");
    }
}
