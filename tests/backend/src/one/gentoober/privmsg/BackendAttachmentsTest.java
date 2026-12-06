package one.gentoober.privmsg;
import android.content.Context;
import java.io.File;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;
import org.json.JSONObject;

public final class BackendAttachmentsTest {
    public static void main(String[] argv) throws Exception {
        File root=new File(argv[0],"attachment-test"); root.mkdirs();
        Context ca=new Context(new File(root,"a")), cb=new Context(new File(root,"b"));
        AndroidBackend a=new AndroidBackend(ca), b=new AndroidBackend(cb);
        a.call("create_profile",new JSONObject()); b.call("create_profile",new JSONObject());
        String invite=a.call("create_invite",new JSONObject().put("alias","B")).getString("invite");
        String id=b.call("accept_invite",new JSONObject().put("alias","A").put("invite",invite)).getString("relation");
        BackendTest.waitFor(() -> !BackendTest.conversation(a,id).optString("peer_fingerprint").isEmpty(),"join");
        BackendTest.awaitComparison(b,id);
        a.call("confirm_fingerprints",BackendTest.request(id)); b.call("confirm_fingerprints",BackendTest.request(id));
        BackendTest.waitFor(() -> BackendTest.conversation(a,id).optBoolean("peer_verified") && BackendTest.conversation(b,id).optBoolean("peer_verified"),"confirmação");
        Thread.sleep(500);
        byte[] sample=new byte[600000]; new java.security.SecureRandom().nextBytes(sample);
        File source=new File(root,"input.bin"), target=new File(root,"output.bin"); Files.write(source.toPath(),sample);
        MessageNotifications.reset(); TorBackend.loseNextReply=true;
        a.call("send_attachment",BackendTest.request(id).put("name","áudio.bin").put("mime","application/octet-stream").put("uri",source.toString()));
        BackendTest.check(TorBackend.loss.await(20,TimeUnit.SECONDS),"recibo de fragmento não interceptado");
        BackendTest.check(BackendTest.conversation(b,id).getJSONArray("messages").length()==0,"arquivo parcial exibido");
        BackendTest.check(MessageNotifications.count==0,"notificação prematura");
        TorBackend.closeContext(cb); AndroidBackend restarted=new AndroidBackend(cb);
        BackendTest.waitFor(() -> { BackendTest.conversation(restarted,id); JSONObject out=BackendTest.conversation(a,id).getJSONArray("messages").getJSONObject(0); return "delivered".equals(out.optString("delivery")); },"arquivo não entregue após reinício");
        JSONObject received=BackendTest.conversation(restarted,id).getJSONArray("messages").getJSONObject(0);
        BackendTest.check("attachment".equals(received.getString("type")) && received.getLong("size")==sample.length,"metadados incorretos");
        BackendTest.check(MessageNotifications.count==1,"notificações duplicadas");
        restarted.call("save_attachment",BackendTest.request(id).put("id",received.getString("id")).put("uri",target.toString()));
        BackendTest.check(Arrays.equals(sample,Files.readAllBytes(target.toPath())),"arquivo recebido diferente");
        a.call("save_attachment",BackendTest.request(id).put("id",received.getString("id")).put("uri",target.toString()));
        BackendTest.check(Arrays.equals(sample,Files.readAllBytes(target.toPath())),"arquivo enviado diferente");
        // Persistence failure must not generate an acknowledgement or notification.
        MessageNotifications.reset(); SecureStore.failPath=cb.getFilesDir().toString();
        a.call("send_attachment",BackendTest.request(id).put("name","segundo.bin").put("mime","application/octet-stream").put("uri",source.toString()));
        BackendTest.check(SecureStore.failure.await(20,TimeUnit.SECONDS),"falha de persistência não acionada");
        BackendTest.check(MessageNotifications.count==0,"notificação após falha de persistência");
        BackendTest.check(!"delivered".equals(BackendTest.conversation(a,id).getJSONArray("messages").getJSONObject(1).optString("delivery")),"confirmação após falha de persistência");
        TorBackend.networkSuspended=false;
        BackendTest.waitFor(() -> { BackendTest.conversation(restarted,id); return "delivered".equals(BackendTest.conversation(a,id).getJSONArray("messages").getJSONObject(1).optString("delivery")); },"reenvio após falha de persistência");
        BackendTest.check(MessageNotifications.count==1,"notificação após reenvio incorreta");
        // A state rename can succeed even if the subsequent directory fsync fails.
        Thread.sleep(500);
        DirectorySync.failed=new java.util.concurrent.CountDownLatch(1); DirectorySync.failPath=ca.getFilesDir().toString();
        BackendTest.reject(() -> a.call("send_attachment",BackendTest.request(id).put("name","pós-commit.bin").put("mime","application/octet-stream").put("uri",source.toString())),"falha pós-commit não propagada");
        BackendTest.check(DirectorySync.failed.await(5,TimeUnit.SECONDS),"falha pós-commit não injetada");
        BackendTest.waitFor(() -> { BackendTest.conversation(restarted,id); return "delivered".equals(BackendTest.conversation(a,id).getJSONArray("messages").getJSONObject(2).optString("delivery")); },"fragmentos referenciados apagados após falha pós-commit");
        Thread.sleep(500);
        DirectorySync.failed=new java.util.concurrent.CountDownLatch(1); DirectorySync.failPath=cb.getFilesDir().toString();
        a.call("send_attachment",BackendTest.request(id).put("name","destino-pós-commit.bin").put("mime","application/octet-stream").put("uri",source.toString()));
        BackendTest.check(DirectorySync.failed.await(20,TimeUnit.SECONDS),"falha de persistência após rename no destinatário não injetada");
        BackendTest.waitFor(() -> { BackendTest.conversation(restarted,id); return "delivered".equals(BackendTest.conversation(a,id).getJSONArray("messages").getJSONObject(3).optString("delivery")); },"retentativa após falha pós-commit no destinatário");
        File directory=new File(cb.getFilesDir(),"attachments"); File[] chunks=directory.listFiles();
        BackendTest.check(chunks!=null && chunks.length==12,"fragmentos esperados ausentes");
        File firstChunk=new File(directory,id+"-"+received.getString("id")+"-0");
        byte[] blob=Files.readAllBytes(firstChunk.toPath()); BackendTest.check(blob.length>32 && !Arrays.equals(sample,blob),"fragmento não cifrado");
        blob[blob.length-1]^=1; Files.write(firstChunk.toPath(),blob);
        BackendTest.reject(() -> restarted.call("save_attachment",BackendTest.request(id).put("id",received.getString("id")).put("uri",target.toString())),"corrupção não detectada");
        restarted.call("delete_attachment",BackendTest.request(id).put("id",received.getString("id")));
        BackendTest.check(directory.listFiles().length==9,"fragmentos de arquivo excluído permaneceram");
        BackendTest.check(BackendTest.conversation(restarted,id).getJSONArray("messages").length()==3,"histórico de arquivo excluído permaneceu");
        restarted.call("end",BackendTest.request(id));
        BackendTest.check(directory.listFiles().length==0,"fragmentos não removidos ao encerrar");
        System.out.println("OK: anexo multipartes, perda de recibo, reinício, deduplicação, notificação, exportação, corrupção e exclusão (Tor simulado, GnuPG real)");
    }
}
