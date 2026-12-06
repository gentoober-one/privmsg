package one.gentoober.privmsg;

import android.content.Context;
import java.io.File;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.json.JSONObject;

/** One rejected file must not prevent later queued items from being sent. */
public final class BackendQueueFairnessTest {
    public static void main(String[] argv) throws Exception {
        File root=new File(argv[0],"queue-fairness"); root.mkdirs();
        Context ca=new Context(new File(root,"a")), cb=new Context(new File(root,"b"));
        AndroidBackend a=new AndroidBackend(ca), b=new AndroidBackend(cb);
        a.call("create_profile",new JSONObject()); b.call("create_profile",new JSONObject());
        String invite=a.call("create_invite",new JSONObject().put("alias","B")).getString("invite");
        String id=b.call("accept_invite",new JSONObject().put("alias","A").put("invite",invite)).getString("relation");
        BackendTest.waitFor(() -> !BackendTest.conversation(a,id).optString("peer_fingerprint").isEmpty(),"join");
        BackendTest.awaitComparison(b,id);
        a.call("confirm_fingerprints",BackendTest.request(id)); b.call("confirm_fingerprints",BackendTest.request(id));
        BackendTest.waitFor(() -> BackendTest.conversation(a,id).optBoolean("peer_verified") && BackendTest.conversation(b,id).optBoolean("peer_verified"),"confirmacao");
        byte[] big=new byte[600000], small=new byte[1000]; new java.security.SecureRandom().nextBytes(big); new java.security.SecureRandom().nextBytes(small);
        File largeFile=new File(root,"large.bin"), smallFile=new File(root,"small.bin"), exported=new File(root,"exported.bin");
        Files.write(largeFile.toPath(),big); Files.write(smallFile.toPath(),small);
        TorBackend.rejectLargePayloads=true; TorBackend.largeRejected=new CountDownLatch(1);
        a.call("send_attachment",BackendTest.request(id).put("name","large.bin").put("mime","application/octet-stream").put("uri",largeFile.toString()));
        BackendTest.check(TorBackend.largeRejected.await(20,TimeUnit.SECONDS),"rejeição de arquivo não simulada");
        a.call("send_message",BackendTest.request(id).put("text","texto após anexo pendente"));
        a.call("send_attachment",BackendTest.request(id).put("name","small.bin").put("mime","application/octet-stream").put("uri",smallFile.toString()));
        BackendTest.waitFor(() -> {
            org.json.JSONArray m=BackendTest.conversation(a,id).getJSONArray("messages");
            return m.length()==3 && "queued".equals(m.getJSONObject(0).optString("delivery"))
                && "delivered".equals(m.getJSONObject(1).optString("delivery"))
                && "delivered".equals(m.getJSONObject(2).optString("delivery"));
        },"anexo pendente bloqueou itens posteriores");
        BackendTest.check(BackendTest.conversation(b,id).getJSONArray("messages").length()==2,"itens posteriores não foram recebidos");
        TorBackend.rejectLargePayloads=false;
        BackendTest.waitFor(() -> "delivered".equals(BackendTest.conversation(a,id).getJSONArray("messages").getJSONObject(0).optString("delivery")),"retomada do anexo falhou");
        JSONObject original=BackendTest.conversation(a,id).getJSONArray("messages").getJSONObject(0);
        b.call("save_attachment",BackendTest.request(id).put("id",original.getString("id")).put("uri",exported.toString()));
        BackendTest.check(Arrays.equals(big,Files.readAllBytes(exported.toPath())),"arquivo retomado incorreto");

        // Cancel after the sender has read the chunk but before the peer receives it.
        // The in-flight chunk can still arrive, but no stale queue entry may reappear.
        Thread.sleep(500);
        TorBackend.stallEntered=new CountDownLatch(1); TorBackend.stallRelease=new CountDownLatch(1); TorBackend.stallNextSend=true;
        a.call("send_attachment",BackendTest.request(id).put("name","cancel.bin").put("mime","application/octet-stream").put("uri",smallFile.toString()));
        BackendTest.check(TorBackend.stallEntered.await(20,TimeUnit.SECONDS),"envio em trânsito não interceptado");
        org.json.JSONArray before=BackendTest.conversation(a,id).getJSONArray("messages");
        String canceled=before.getJSONObject(3).getString("id");
        a.call("delete_attachment",BackendTest.request(id).put("id",canceled));
        File[] stored=new File(ca.getFilesDir(),"attachments").listFiles();
        BackendTest.check(stored!=null && Arrays.stream(stored).noneMatch(f -> f.getName().contains(canceled)),"fragmentos cancelados ainda armazenados");
        TorBackend.stallRelease.countDown();
        BackendTest.waitFor(() -> BackendTest.conversation(b,id).getJSONArray("messages").length()==4,"fragmento em trânsito não chegou");
        a.call("send_message",BackendTest.request(id).put("text","texto depois do cancelamento"));
        BackendTest.waitFor(() -> {
            org.json.JSONArray m=BackendTest.conversation(a,id).getJSONArray("messages");
            return m.length()==4 && "delivered".equals(m.getJSONObject(3).optString("delivery"));
        },"fila não prosseguiu após cancelamento");
        org.json.JSONArray current=BackendTest.conversation(a,id).getJSONArray("messages");
        for(int i=0;i<current.length();i++) BackendTest.check(!canceled.equals(current.getJSONObject(i).optString("id")),"envio cancelado reapareceu");
        System.out.println("OK: arquivo rejeitado não bloqueia itens posteriores, é retomado e cancelamento em trânsito preserva a fila");
    }
}
