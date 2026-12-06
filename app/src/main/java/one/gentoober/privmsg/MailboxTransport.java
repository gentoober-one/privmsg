package one.gentoober.privmsg;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;

/** One bounded catch-up session. Only ciphertext and Nostr credentials enter the pipe. */
final class MailboxTransport {
    interface Queue {
        JSONObject outgoing() throws Exception;
        void result(String id, String cipher, boolean stored, String error) throws Exception;
        // null rejects the wrap, "" acknowledges a persisted receipt, otherwise
        // retain the text wrap until the named durable level-one receipt is stored.
        String receive(String logicalId, byte[] ciphertext) throws Exception;
        boolean enabled();
    }

    static boolean validRelay(String relay) {
        if (relay == null || !relay.matches("ws://127[.]0[.]0[.]1:[1-9][0-9]{0,4}")) return false;
        return Integer.parseInt(relay.substring(relay.lastIndexOf(':')+1)) <= 65535;
    }

    private static final ScheduledThreadPoolExecutor TIMER = new ScheduledThreadPoolExecutor(1, task -> {
        Thread t = new Thread(task, "privmsg-mailbox-timeout"); t.setDaemon(true); return t;
    });
    static { TIMER.setRemoveOnCancelPolicy(true); }

    private final BufferedReader in;
    private final BufferedWriter out;
    private final Queue queue;
    private final String peer;
    private final java.util.Map<String,java.util.List<String>> afterReceipt = new java.util.HashMap<>();
    // Bound decryption before EOSE so even a full inbox can publish its receipts
    // within the session deadline. Unprocessed wraps are retained by the relay.
    static final int MAX_FRAMES_PER_SESSION = 48;
    private int acceptedFrames;
    private int deletes;
    private MailboxTransport(Process process, String peer, Queue queue) {
        this.peer = peer;
        this.queue = queue;
        in = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8));
        out = new BufferedWriter(new OutputStreamWriter(process.getOutputStream(), StandardCharsets.UTF_8));
    }
    /** Returns true when this session moved data, so the caller may run another bounded round. */
    static boolean sync(Process process, String relay, String secret, String local, String peer, Queue queue) throws Exception {
        ScheduledFuture<?> deadline = TIMER.schedule(process::destroyForcibly, 55, TimeUnit.SECONDS);
        try {
            if (!validRelay(relay)) throw new IOException("Relay inválido");
            MailboxTransport m = new MailboxTransport(process, peer, queue);
            m.write(new JSONObject().put("op","mailbox_init").put("private",secret).put("relay",relay));
            JSONObject ready=m.until("ready", null);
            if (!local.equals(ready.optString("public")) || !"mailbox".equals(ready.optString("mode"))) throw new IOException("Identidade indisponível");
            m.until("mbox_synced", null);
            JSONObject jobs=queue.outgoing();
            for (java.util.Iterator<String> it=jobs.keys(); it.hasNext();) {
                String id=it.next(), cipher=jobs.getString(id);
                m.write(new JSONObject().put("op","mbox_send").put("id",id).put("peer",peer)
                    .put("data",java.util.Base64.getEncoder().encodeToString(java.util.Base64.getUrlDecoder().decode(cipher))));
                JSONObject result=m.until("mbox_stored",id);
                boolean stored="mbox_stored".equals(result.optString("op"));
                queue.result(id,cipher,stored,result.optString("code"));
                java.util.List<String> wraps=m.afterReceipt.remove(id);
                if(stored && wraps!=null) m.deleteWraps(wraps);
            }
            while(m.deletes>0) m.until("mbox_deleted",null);
            return jobs.length()>0 || m.acceptedFrames>0;
        } finally {
            deadline.cancel(false);
            process.destroyForcibly();
            try { process.getInputStream().close(); } finally { process.getOutputStream().close(); }
        }
    }
    private void deleteWraps(java.util.List<String> wraps) throws Exception {
        for(int i=0;i<wraps.size();i+=100) {
            write(new JSONObject().put("op","mbox_delete").put("wraps",new JSONArray(wraps.subList(i,Math.min(i+100,wraps.size())))));
            deletes++;
        }
    }
    private void write(JSONObject command) throws Exception {
        if (!queue.enabled()) throw new IOException("Caixa postal desativada");
        out.write(command.toString()); out.newLine(); out.flush();
    }
    private JSONObject until(String expected, String id) throws Exception {
        for (;;) {
            String line=in.readLine();
            if(line==null || line.length()>75000 || !queue.enabled()) throw new IOException("Caixa postal indisponível");
            JSONObject event=new JSONObject(line);
            String op=event.optString("op");
            if ("mbox_frame".equals(op) && acceptedFrames<MAX_FRAMES_PER_SESSION && peer.equals(event.optString("author"))) {
                String wrap=event.optString("wrap"), logical=event.optString("id");
                if(!wrap.matches("[0-9a-f]{64}") || !logical.matches("[0-9a-f]{32}")) continue;
                byte[] cipher=java.util.Base64.getDecoder().decode(event.getString("data"));
                if(cipher.length>0 && cipher.length<=28672) {
                    String receipt=queue.receive(logical,cipher);
                    if(receipt!=null) acceptedFrames++;
                    if("".equals(receipt)) deleteWraps(java.util.Collections.singletonList(wrap));
                    else if(receipt!=null) afterReceipt.computeIfAbsent(receipt,k -> new java.util.ArrayList<>()).add(wrap);
                }
            }
            if ("mbox_deleted".equals(op)) {
                if(!event.optBoolean("ok")) throw new IOException("Exclusão pendente");
                deletes--;
            }
            if ("error".equals(op)) throw new IOException("Caixa postal indisponível");
            if ((expected.equals(op) || (id!=null && "mbox_error".equals(op))) && (id==null || id.equals(event.optString("id")))) return event;
        }
    }
}
