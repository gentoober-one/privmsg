package one.gentoober.privmsg;

import android.content.Context;
import java.io.File;
import java.nio.file.Files;
import org.json.JSONArray;
import org.json.JSONObject;

/** Tests transactional invariants of production AndroidBackend against failing shims. */
public final class EndFailureTest {
    static final String ID="a".repeat(64), OTHER="b".repeat(64);
    static JSONObject req() throws Exception { return new JSONObject().put("relation",ID); }
    static void check(boolean condition) { if(!condition) throw new AssertionError(); }
    static void seed(Context ctx) throws Exception {
        JSONObject contact = new JSONObject().put("alias","synthetic").put("local_fpr","A".repeat(40))
            .put("peer_fpr","B".repeat(40)).put("blocked",false).put("key_changed",false)
            .put("local_verified",true).put("peer_verified",true).put("messages",new JSONArray()).put("seen",new JSONObject());
        JSONObject state=new JSONObject().put("profile",true).put("contacts",new JSONObject().put(ID,contact));
        new SecureStore(ctx).save(state);
        File target = new File(ctx.getFilesDir(),"gpg-"+ID); Files.createDirectories(target.toPath());
        Files.writeString(new File(target,"synthetic").toPath(),"synthetic");
        File other = new File(ctx.getFilesDir(),"gpg-"+OTHER); Files.createDirectories(other.toPath());
        Files.writeString(new File(other,"synthetic").toPath(),"synthetic");
        TorBackend.IDENTITIES.put(ctx.getFilesDir().toString()+ID,"synthetic-onion");
        TorBackend.IDENTITIES.put(ctx.getFilesDir().toString()+OTHER,"other-onion");
    }
    static void verifyFailure(Context ctx, boolean failGpg) throws Exception {
        seed(ctx); AndroidBackend backend=new AndroidBackend(ctx);
        if(failGpg) GpgEngine.failDelete=true; else TorBackend.failDelete=true;
        boolean failed=false; try { backend.call("end",req()); } catch(Exception expected) { failed=true; }
        check(failed);
        JSONObject state=new SecureStore(ctx).load(); JSONObject saved=state.getJSONObject("contacts").getJSONObject(ID);
        check(saved.getBoolean("blocked"));
        check(TorBackend.IDENTITIES.containsKey(ctx.getFilesDir().toString()+ID));
        check(new File(ctx.getFilesDir(),"gpg-"+ID).exists()==failGpg);
        check(new File(ctx.getFilesDir(),"gpg-"+OTHER).exists());
        check(TorBackend.IDENTITIES.containsKey(ctx.getFilesDir().toString()+OTHER));
        // Restart a fresh backend in the same process, then finish deletion safely.
        backend=new AndroidBackend(ctx);
        check(backend.call("end",req()).getBoolean("ok"));
        state=new SecureStore(ctx).load(); check(!state.getJSONObject("contacts").has(ID));
        check(state.getJSONObject("ended").has(ID));
        check(!new File(ctx.getFilesDir(),"gpg-"+ID).exists());
        check(!TorBackend.IDENTITIES.containsKey(ctx.getFilesDir().toString()+ID));
        check(new File(ctx.getFilesDir(),"gpg-"+OTHER).exists());
        check(TorBackend.IDENTITIES.containsKey(ctx.getFilesDir().toString()+OTHER));
    }
    public static void main(String[] args) throws Exception {
        verifyFailure(new Context(new File(args[0],"fail-gpg")),true);
        verifyFailure(new Context(new File(args[0],"fail-tor")),false);
        System.out.println("OK: falha parcial mantém bloqueio; retry termina apenas a relação selecionada");
    }
}
