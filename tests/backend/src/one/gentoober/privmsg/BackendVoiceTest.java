package one.gentoober.privmsg;

import android.content.Context;
import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.json.JSONArray;
import org.json.JSONObject;

/** Two synthetic profiles using GnuPG and the existing simulated onion transport. */
public final class BackendVoiceTest {
    private static byte[] wav(int sampleRate, int samples) {
        int dataSize = samples * 2;
        ByteBuffer wav = ByteBuffer.allocate(44 + dataSize).order(ByteOrder.LITTLE_ENDIAN);
        wav.put(new byte[] {'R', 'I', 'F', 'F'}).putInt(36 + dataSize);
        wav.put(new byte[] {'W', 'A', 'V', 'E', 'f', 'm', 't', ' '});
        wav.putInt(16).putShort((short) 1).putShort((short) 1).putInt(sampleRate);
        wav.putInt(sampleRate * 2).putShort((short) 2).putShort((short) 16);
        wav.put(new byte[] {'d', 'a', 't', 'a'}).putInt(dataSize);
        for (int i = 0; i < samples; i++) wav.putShort((short) ((i * 7919) ^ (i >>> 2)));
        return wav.array();
    }

    private static byte[] preview(AndroidBackend backend, String relation, String id) throws Exception {
        Object value = backend.call("preview_voice", BackendTest.request(relation).put("message", id)).get("audio");
        BackendTest.check(value instanceof byte[], "áudio devolvido em formato inesperado");
        return (byte[]) value;
    }

    private static void storedEncrypted(Context context, String relation, String id, byte[] clear) throws Exception {
        File directory = new File(context.getFilesDir(), "attachments");
        File[] files = directory.listFiles();
        BackendTest.check(files != null && files.length > 0, "fragmentos cifrados ausentes");
        for (int part = 0; part < 2; part++) {
            byte[] saved = Files.readAllBytes(new File(directory, relation + "-" + id + "-" + part).toPath());
            int start = part * AttachmentStore.CHUNK;
            byte[] plain = Arrays.copyOfRange(clear, start, Math.min(clear.length, start + AttachmentStore.CHUNK));
            BackendTest.check(!Arrays.equals(saved, plain), "fragmento armazenado sem cifra");
            BackendTest.check(saved.length > 44 && !(saved[0] == 'R' && saved[1] == 'I' && saved[2] == 'F' && saved[3] == 'F'),
                    "cabeçalho WAV armazenado em claro");
        }
    }

    private static void noPlainVoice(File root, byte[] pcm) throws Exception {
        // Synthetic, distinctive PCM sequence; do not rely only on encrypted chunk filenames.
        byte[] needle=Arrays.copyOfRange(pcm,44,44+512);
        try (Stream<java.nio.file.Path> paths=Files.walk(root.toPath())) {
            for (java.nio.file.Path path:(Iterable<java.nio.file.Path>)paths::iterator) {
                if (!Files.isRegularFile(path)) continue;
                byte[] bytes=Files.readAllBytes(path);
                boolean found=false;
                outer: for(int i=0;i+needle.length<=bytes.length;i++) {
                    for(int j=0;j<needle.length;j++) if(bytes[i+j]!=needle[j]) continue outer;
                    found=true; break;
                }
                BackendTest.check(!found,"PCM em claro no arquivo " + path);
            }
        }
    }

    public static void main(String[] args) throws Exception {
        File root = new File(args[0], "voice-test");
        Context senderContext = new Context(new File(root, "sender"));
        Context receiverContext = new Context(new File(root, "receiver"));
        AndroidBackend sender = new AndroidBackend(senderContext), receiver = new AndroidBackend(receiverContext);
        sender.call("create_profile", new JSONObject());
        receiver.call("create_profile", new JSONObject());
        String invite = sender.call("create_invite", new JSONObject().put("alias", "Receiver")).getString("invite");
        String relation = receiver.call("accept_invite", new JSONObject().put("alias", "Sender").put("invite", invite)).getString("relation");
        BackendTest.waitFor(() -> !BackendTest.conversation(sender, relation).optString("peer_fingerprint").isEmpty(), "join de voz");
        BackendTest.awaitComparison(receiver,relation);
        sender.call("confirm_fingerprints", BackendTest.request(relation));
        receiver.call("confirm_fingerprints", BackendTest.request(relation));
        BackendTest.waitFor(() -> BackendTest.conversation(sender, relation).optBoolean("peer_verified")
                && BackendTest.conversation(receiver, relation).optBoolean("peer_verified"), "confirmação de voz");

        byte[] normal = wav(16000, 150000), distorted = wav(12000, 1000);
        BackendTest.reject(() -> sender.call("send_voice", BackendTest.request(relation).put("audio", new byte[0])), "áudio vazio aceito");
        BackendTest.reject(() -> sender.call("send_voice", BackendTest.request(relation).put("audio", wav(8000, 100))), "amostragem inválida aceita");
        byte[] damaged = normal.clone(); damaged[0] = 0;
        BackendTest.reject(() -> sender.call("send_voice", BackendTest.request(relation).put("audio", damaged)), "cabeçalho inválido aceito");

        TorBackend.loseNextReply = true;
        sender.call("send_voice", BackendTest.request(relation).put("audio", normal));
        BackendTest.check(TorBackend.loss.await(20, TimeUnit.SECONDS), "recibo de áudio não interceptado");
        BackendTest.check(BackendTest.conversation(receiver, relation).getJSONArray("messages").length() == 0,
                "áudio incompleto ficou visível");
        String id = BackendTest.conversation(sender, relation).getJSONArray("messages").getJSONObject(0).getString("id");
        storedEncrypted(senderContext, relation, id, normal);
        noPlainVoice(senderContext.getFilesDir(), normal);
        BackendTest.check(Arrays.equals(normal, preview(sender, relation, id)), "prévia do emissor diferente");

        TorBackend.closeContext(receiverContext);
        AndroidBackend restarted = new AndroidBackend(receiverContext);
        BackendTest.waitFor(() -> {
            JSONArray messages = BackendTest.conversation(restarted, relation).getJSONArray("messages");
            return messages.length() == 1 && "delivered".equals(BackendTest.conversation(sender, relation)
                    .getJSONArray("messages").getJSONObject(0).optString("delivery"));
        }, "áudio não entregue após perda do recibo e reinício");
        BackendTest.check(Arrays.equals(normal, preview(restarted, relation, id)), "áudio recebido diferente");
        storedEncrypted(receiverContext, relation, id, normal);
        noPlainVoice(receiverContext.getFilesDir(), normal);
        BackendTest.check(BackendTest.conversation(restarted, relation).getJSONArray("messages").length() == 1,
                "áudio duplicado após reinício");

        sender.call("send_voice", BackendTest.request(relation).put("audio", distorted));
        BackendTest.waitFor(() -> BackendTest.conversation(restarted, relation).getJSONArray("messages").length() == 2,
                "áudio alterado não chegou");
        String alteredId = BackendTest.conversation(restarted, relation).getJSONArray("messages").getJSONObject(1).getString("id");
        BackendTest.check(Arrays.equals(distorted, preview(restarted, relation, alteredId)), "áudio alterado diferente");
        restarted.call("delete_attachment", BackendTest.request(relation).put("id", alteredId));
        BackendTest.reject(() -> preview(restarted, relation, alteredId), "áudio excluído ainda disponível");
        System.out.println("PASS: áudio WAV normal e alterado, fila, recusa, cifra, perda de recibo, reinício e exclusão");
    }
}
