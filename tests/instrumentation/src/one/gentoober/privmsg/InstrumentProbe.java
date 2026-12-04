package one.gentoober.privmsg;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.net.LocalServerSocket;
import android.net.LocalSocket;
import android.os.Bundle;
import org.json.JSONObject;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/** Temporary test APK: owns its own app UID, files, Keystore key, GPG home and Tor.
 * All requests must contain an ephemeral secret; NEVER enable in the real app.
 * Only synthetic identities and messages may enter this bridge. */
public final class InstrumentProbe extends Instrumentation {
    private static final String EXPECTED_PACKAGE = "one.gentoober.probe";
    private static final int MAX_FRAME = 256 * 1024;
    private String token;
    // Synthetic deterministic PCM; no recording, contact, or real audio is used.
    private static byte[] syntheticVoice(boolean distorted) {
        byte[] samples = new byte[48000];
        for (int i=0;i<samples.length;i++) samples[i]=(byte)(i*31+17);
        try { return VoiceRecording.wav(samples,distorted); }
        finally { Arrays.fill(samples,(byte)0); }
    }
    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        token = args == null ? null : args.getString("run_id");
        if (token == null || !token.matches("[a-f0-9]{32}")) {
            Bundle failure = new Bundle(); failure.putString("result", "INVALID_RUN_ID");
            finish(Activity.RESULT_CANCELED, failure); return;
        }
        start();
    }
    // Test-only boolean, executed solely in the verified isolated package.
    // The private addresses themselves never leave the test process.
    private static JSONObject syntheticDistinctOnions(AndroidBackend backend, JSONObject args) throws Exception {
        String first=args.getString("first"), second=args.getString("second");
        if(!first.matches("[a-f0-9]{64}") || !second.matches("[a-f0-9]{64}") || first.equals(second))
            throw new IllegalArgumentException();
        synchronized(backend) {
            java.lang.reflect.Field field=AndroidBackend.class.getDeclaredField("connections");
            field.setAccessible(true);
            Object raw=field.get(backend);
            if(!(raw instanceof java.util.Map)) throw new IllegalStateException();
            java.util.Map<?,?> map=(java.util.Map<?,?>)raw;
            Object a=map.get(first), b=map.get(second);
            if(a==null || b==null) throw new IllegalStateException();
            Object ah=a.getClass().getMethod("getOnion").invoke(a);
            Object bh=b.getClass().getMethod("getOnion").invoke(b);
            if(!(ah instanceof String) || !(bh instanceof String) ||
                !((String)ah).matches("[a-z2-7]{55}d\\.onion") || !((String)bh).matches("[a-z2-7]{55}d\\.onion"))
                throw new IllegalStateException();
            return new JSONObject().put("ok",true).put("distinct",!ah.equals(bh));
        }
    }
    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            Context context = getTargetContext();
            if (!EXPECTED_PACKAGE.equals(context.getPackageName()) || !EXPECTED_PACKAGE.equals(getContext().getPackageName()))
                throw new SecurityException("test package mismatch");
            final AndroidBackend backend = new AndroidBackend(context);
            final Set<String> allowed = new HashSet<>(Arrays.asList("status", "create_profile", "create_invite", "accept_invite", "create_invite_v2", "accept_invite_v2", "get_conversation", "confirm_fingerprints", "send_message", "edit_message", "mark_read", "send_attachment", "save_attachment", "delete_attachment", "block", "end"));
            try (LocalServerSocket listener = new LocalServerSocket("privmsg-instrument-" + token)) {
                Bundle status = new Bundle(); status.putString("result", "READY"); sendStatus(1, status);
                boolean running = true;
                while (running) {
                    try (LocalSocket socket = listener.accept()) {
                        socket.setSoTimeout(300000);
                        DataInputStream in = new DataInputStream(socket.getInputStream());
                        DataOutputStream out = new DataOutputStream(socket.getOutputStream());
                        int length = in.readInt();
                        if (length < 1 || length > MAX_FRAME) continue;
                        byte[] bytes = new byte[length]; in.readFully(bytes);
                        JSONObject request = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
                        if (!MessageDigest.isEqual(token.getBytes(StandardCharsets.US_ASCII), request.optString("token", "").getBytes(StandardCharsets.US_ASCII))) continue;
                        String action = request.optString("action", "");
                        JSONObject response;
                        if ("quit".equals(action)) { response = new JSONObject().put("ok", true); running = false; }
                        else if ("fixture_status".equals(action)) response = new JSONObject().put("ok", true).put("video", FixtureProvider.videoResult());
                        else if ("synthetic_send_voice".equals(action) || "synthetic_check_voice".equals(action)) {
                            byte[] expected = null, received = null;
                            try {
                                JSONObject values=request.getJSONObject("args");
                                String relation=values.getString("relation");
                                if(!relation.matches("[a-f0-9]{64}")) throw new IllegalArgumentException();
                                expected=syntheticVoice(values.getBoolean("distorted"));
                                if("synthetic_send_voice".equals(action)) {
                                    response=backend.call("send_voice",new JSONObject().put("relation",relation).put("audio",expected));
                                } else {
                                    String message=values.getString("message");
                                    if(!message.matches("[a-f0-9]{64}")) throw new IllegalArgumentException();
                                    JSONObject resultVoice=backend.call("preview_voice",new JSONObject().put("relation",relation).put("message",message));
                                    Object raw=resultVoice.opt("audio");
                                    if(!(raw instanceof byte[])) throw new IllegalStateException();
                                    received=(byte[])raw;
                                    response=new JSONObject().put("ok",true).put("matches",Arrays.equals(expected,received));
                                }
                            } catch(Exception invalid) { response=new JSONObject().put("ok",false).put("error",invalid.getClass().getSimpleName()); }
                            finally {
                                if(expected!=null) Arrays.fill(expected,(byte)0);
                                if(received!=null) Arrays.fill(received,(byte)0);
                            }
                        }
                        else if ("synthetic_distinct_onions".equals(action)) {
                            try { response=syntheticDistinctOnions(backend,request.getJSONObject("args")); }
                            catch(Exception invalid) { response=new JSONObject().put("ok",false).put("error","IllegalStateException"); }
                        }
                        else if (!allowed.contains(action)) response = new JSONObject().put("ok", false).put("error", "ação recusada");
                        else {
                            try {
                                JSONObject values = request.optJSONObject("args") == null ? new JSONObject() : request.getJSONObject("args");
                                String base = "content://one.gentoober.probe.files/";
                                if ("send_attachment".equals(action) && !(base + "audio").equals(values.optString("uri")) ||
                                    "save_attachment".equals(action) && !(base + "video").equals(values.optString("uri"))) throw new SecurityException();
                                response = backend.call(action, values);
                            } catch (Exception e) {
                                response = new JSONObject().put("ok", false).put("error", e.getClass().getSimpleName());
                                StringBuilder where = new StringBuilder();
                                for (StackTraceElement frame : e.getStackTrace()) if (frame.getClassName().startsWith("one.gentoober.privmsg.")) {
                                    if (where.length() > 0) where.append("/");
                                    where.append(frame.getClassName().substring("one.gentoober.privmsg.".length())).append(":").append(frame.getLineNumber());
                                    if (where.length() > 160) break;
                                }
                                response.put("where", where.toString());
                                Throwable cause=e.getCause(); if(cause!=null) response.put("cause",cause.getClass().getSimpleName());
                            }
                        }
                        byte[] body = response.toString().getBytes(StandardCharsets.UTF_8);
                        if (body.length > MAX_FRAME) throw new EOFException();
                        out.writeInt(body.length); out.write(body); out.flush();
                    } catch (Exception ignored) { /* No secrets, input, or stack traces in logcat. */ }
                }
            }
            result.putString("result", "FINISHED");
            finish(Activity.RESULT_OK, result);
        } catch (Throwable failure) {
            result.putString("result", "FAILED");
            result.putString("kind", failure.getClass().getSimpleName());
            finish(Activity.RESULT_CANCELED, result);
        }
    }
}
