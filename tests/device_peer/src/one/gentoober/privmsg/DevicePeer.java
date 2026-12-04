package one.gentoober.privmsg;

import android.content.Context;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/** Synthetic Linux peers for Android interoperability tests only. JSONL on private pipes. */
public final class DevicePeer {
    public static void main(String[] args) throws Exception {
        if (args.length != 1) throw new IllegalArgumentException("private test directory required");
        File root = new File(args[0]);
        Map<String, AndroidBackend> peers = new HashMap<>();
        try (BufferedReader in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = in.readLine()) != null) {
                JSONObject response;
                try {
                    if (line.length() > 262144) throw new IllegalArgumentException();
                    JSONObject req = new JSONObject(line);
                    String name = req.getString("peer"), action = req.getString("action");
                    if (action.equals("hold_network")) {
                        synchronized (TorBackend.gate) { TorBackend.holdNetwork = true; }
                        System.out.println(new JSONObject().put("ok", true).toString());
                        System.out.flush();
                        continue;
                    }
                    if (action.equals("release_and_drop")) {
                        String payload = req.getJSONObject("args").getString("cipher");
                        if (payload.isEmpty() || payload.length() > 200000) throw new IllegalArgumentException();
                        synchronized (TorBackend.gate) {
                            TorBackend.dropPayload = payload;
                            TorBackend.dropNext.set(true);
                            TorBackend.holdNetwork = false;
                            TorBackend.gate.notifyAll();
                        }
                        System.out.println(new JSONObject().put("ok", true).toString());
                        System.out.flush();
                        continue;
                    }
                    if (action.equals("release_and_drop_message")) {
                        synchronized (TorBackend.gate) {
                            TorBackend.dropPayload = "__next_message__";
                            TorBackend.dropNext.set(true);
                            TorBackend.holdNetwork = false;
                            TorBackend.gate.notifyAll();
                        }
                        System.out.println(new JSONObject().put("ok", true).toString());
                        System.out.flush();
                        continue;
                    }
                    if (action.equals("drop_status")) {
                        System.out.println(new JSONObject().put("ok", true).put("lost", TorBackend.lost.getCount() == 0).toString());
                        System.out.flush();
                        continue;
                    }
                    if (!name.matches("[a-z0-9]{1,16}")) throw new IllegalArgumentException();
                    if (action.equals("synthetic_auth_target")) {
                        AndroidBackend synthetic=peers.get(name);
                        String id=req.getJSONObject("args").getString("relation");
                        if(synthetic==null || !id.matches("[a-f0-9]{64}")) throw new IllegalArgumentException();
                        String onion;
                        synchronized(synthetic) {
                            java.lang.reflect.Field field=AndroidBackend.class.getDeclaredField("state"); field.setAccessible(true);
                            JSONObject contact=((JSONObject)field.get(synthetic)).getJSONObject("contacts").getJSONObject(id);
                            if(contact.optInt("protocol_v")!=2) throw new IllegalArgumentException();
                            onion=contact.getString("peer_onion");
                        }
                        if(!onion.matches("[a-z2-7]{55}d\\.onion")) throw new IllegalArgumentException();
                        System.out.println(new JSONObject().put("ok",true).put("onion",onion).toString()); System.out.flush();
                        continue;
                    }
                    if (!(action.equals("status") || action.equals("create_profile") || action.equals("create_invite") || action.equals("create_invite_v2") ||
                            action.equals("accept_invite") || action.equals("accept_invite_v2") || action.equals("get_conversation") || action.equals("confirm_fingerprints") ||
                            action.equals("send_message") || action.equals("edit_message") || action.equals("mark_read") || action.equals("send_attachment") || action.equals("save_attachment") || action.equals("delete_attachment") || action.equals("block") || action.equals("end"))) throw new IllegalArgumentException();
                    AndroidBackend peer = peers.get(name);
                    if (peer == null) {
                        peer = new AndroidBackend(new Context(new File(root, name)));
                        peers.put(name, peer);
                    }
                    JSONObject values = req.optJSONObject("args");
                    response = peer.call(action, values == null ? new JSONObject() : values);
                } catch (Exception e) {
                    // Do not leak exception details, invitations, fingerprints or message text to logs.
                    response = new JSONObject().put("ok", false).put("error", e.getClass().getSimpleName());
                    StringBuilder where = new StringBuilder();
                    for (StackTraceElement frame : e.getStackTrace()) if (frame.getClassName().startsWith("one.gentoober.privmsg.")) {
                        if (where.length() > 0) where.append("/");
                        where.append(frame.getClassName().substring("one.gentoober.privmsg.".length())).append(":").append(frame.getLineNumber());
                        if (where.length() > 160) break;
                    }
                    response.put("where", where.toString());
                }
                System.out.println(response.toString());
                System.out.flush();
            }
        } finally { TorBackend.closeAll(); }
    }
}
