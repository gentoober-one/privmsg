package one.gentoober.privmsg;
import android.content.Context;
import java.io.File;
import java.nio.file.*;
import java.util.Collections;

/** Two separate JVMs model abrupt process death and subsequent app startup. */
public final class ArtiAuthCrashTest {
    public static void main(String[] args) throws Exception {
        File root=new File(args[0]), contextDir=new File(root,"crash-context");
        Context context=new Context(contextDir,root.toString());
        ArtiBackend.registerKnownRelations(context,Collections.emptyList());
        File auth=new File(context.getDir("privmsg-arti",Context.MODE_PRIVATE),"client-auth");
        Path key=new File(auth,"c".repeat(64)+".auth_private").toPath(), temp=new File(auth,"auth-stale.new").toPath();
        if(args[1].equals("crash")) {
            Files.writeString(key,"credencial sintética");Files.writeString(temp,"incompleto sintético");
            Runtime.getRuntime().halt(77);
        }
        if(Files.exists(key)||Files.exists(temp))throw new AssertionError("resíduo não removido após reinício");
        System.out.println("PASS: credenciais e gravação incompleta removidas na retomada após queda");
    }
}
