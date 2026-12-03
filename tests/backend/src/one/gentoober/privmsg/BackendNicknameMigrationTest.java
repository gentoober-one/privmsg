package one.gentoober.privmsg;

import android.content.Context;
import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.json.JSONObject;

import static one.gentoober.privmsg.BackendV2Test.*;

/** Synthetic Android/Tor with real GnuPG, including durable retry after a lost ACK. */
public final class BackendNicknameMigrationTest {
    private static JSONObject state(AndroidBackend backend) throws Exception {
        Field field = AndroidBackend.class.getDeclaredField("state");
        field.setAccessible(true);
        return (JSONObject) field.get(backend);
    }

    private static JSONObject current(AndroidBackend backend, String id) throws Exception {
        return state(backend).getJSONObject("contacts").getJSONObject(id);
    }

    private static void save(AndroidBackend backend) throws Exception {
        Field field = AndroidBackend.class.getDeclaredField("store");
        field.setAccessible(true);
        ((SecureStore) field.get(backend)).save(state(backend));
    }

    private static void schedule(AndroidBackend backend, String id) throws Exception {
        Method method = AndroidBackend.class.getDeclaredMethod("schedulePump", String.class);
        method.setAccessible(true);
        method.invoke(backend, id);
    }

    private static void prepare(AndroidBackend backend, String id) throws Exception {
        Method method = AndroidBackend.class.getDeclaredMethod("prepareNicknameMigration", String.class);
        method.setAccessible(true);
        method.invoke(backend, id);
    }

    private static void retire(AndroidBackend backend) throws Exception {
        Field delivery = AndroidBackend.class.getDeclaredField("delivery");
        delivery.setAccessible(true);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(90);
        while (System.nanoTime() < deadline) {
            synchronized (backend) {
                Map<?, ?> slots = (Map<?, ?>) delivery.get(backend);
                boolean busy = false;
                for (Object slot : slots.values()) {
                    Field timer = slot.getClass().getDeclaredField("timer");
                    timer.setAccessible(true);
                    ScheduledFuture<?> future = (ScheduledFuture<?>) timer.get(slot);
                    if (future != null) future.cancel(false);
                    Field running = slot.getClass().getDeclaredField("running");
                    running.setAccessible(true);
                    busy |= running.getBoolean(slot);
                }
                if (!busy) {
                    slots.clear();
                    return;
                }
            }
            Thread.sleep(50);
        }
        throw new AssertionError("backend worker did not stop");
    }

    private static byte[] bytes(JSONObject packet) {
        return packet.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static OpenPgp keyring(Context context, String id) throws Exception {
        OpenPgp keyring = new OpenPgp(new GpgEngine(context, id));
        keyring.setPassphrase(contact(context, id).getString("gpg_passphrase").getBytes(StandardCharsets.US_ASCII));
        return keyring;
    }

    private static void run(String root, int version) throws Exception {
        String suffix = Integer.toString(version);
        Context creatorContext = new Context(new File(root, "nickname-migration-creator-" + suffix));
        Context acceptorContext = new Context(new File(root, "nickname-migration-acceptor-" + suffix));
        AndroidBackend creator = new AndroidBackend(creatorContext);
        AndroidBackend acceptor = new AndroidBackend(acceptorContext);
        creator.call("create_profile", new JSONObject());
        acceptor.call("create_profile", new JSONObject());
        String oldName = "Anônimo 12ab34cd";
        String invite = creator.call(version == 1 ? "create_invite" : "create_invite_v2",
                new JSONObject().put("alias", "Nome local escolhido").put("nickname", oldName)).getString("invite");
        String id = acceptor.call(version == 1 ? "accept_invite" : "accept_invite_v2",
                new JSONObject().put("invite", invite).put("nickname", "Anônimo preferido")).getString("relation");
        until(() -> !chat(creator, id).optString("peer_fingerprint").isEmpty()
                && !"awaiting_join".equals(chat(acceptor, id).getString("state")), "join did not complete");

        // Confirmation and existing pending invites retain their signed nickname.
        synchronized (creator) {
            prepare(creator, id);
            check(oldName.equals(current(creator, id).getString("local_nickname")), "unverified nickname migrated");
            check(!current(creator, id).has("pending_nickname_update"), "unverified update was queued");
        }

        // Construct the durable, verified state written by an older installed app.
        TorBackend.networkSuspended = true;
        synchronized (creator) {
            current(creator, id).put("local_verified", true).put("peer_verified", true).put("peer_notified", true);
            current(creator, id).put("pending_join", "synthetic-pending-join");
            prepare(creator, id);
            check(oldName.equals(current(creator, id).getString("local_nickname")), "pending join nickname migrated");
            check(!current(creator, id).has("pending_nickname_update"), "pending join queued nickname update");
            current(creator, id).remove("pending_join");
            save(creator);
        }
        synchronized (acceptor) {
            current(acceptor, id).put("local_verified", true).put("peer_verified", true).put("peer_notified", true);
            save(acceptor);
        }
        synchronized (creator) {
            prepare(creator, id);
        }
        JSONObject pending = contact(creatorContext, id).getJSONObject("pending_nickname_update");
        String messageId = pending.getString("id"), newName = pending.getString("nickname");
        check(newName.matches("[A-Z][a-z]+[A-Z][a-z]+"), "new nickname is not in word-pair format");
        check(oldName.equals(pending.getString("old")), "old nickname missing from update");
        check(newName.equals(contact(creatorContext, id).getString("local_nickname")), "new nickname not persisted");
        check("Anônimo preferido".equals(contact(acceptorContext, id).getString("local_nickname")), "manual name was changed");

        // An older peer closes the connection for the unknown envelope type.
        AtomicInteger unsupported = new AtomicInteger();
        TorBackend.replyOverride = packet -> {
            if ("message".equals(packet.optString("kind"))) {
                unsupported.incrementAndGet();
                TorBackend.networkSuspended = true;
                throw new java.io.IOException("peer does not support nickname updates");
            }
            return null;
        };
        TorBackend.networkSuspended = false;
        schedule(creator, id);
        until(() -> unsupported.get() > 0, "old peer did not receive update");
        check(contact(creatorContext, id).has("pending_nickname_update"), "old peer response discarded update");
        TorBackend.replyOverride = null;
        synchronized (creator) {
            current(creator, id).getJSONObject("pending_nickname_update").put("retry_after", 0);
            save(creator);
        }

        // Lose exactly the update acknowledgement after the recipient persists it.
        AtomicReference<JSONObject> firstPacket = new AtomicReference<>();
        TorBackend.loseReplies = packet -> {
            try {
                JSONObject persisted = contact(acceptorContext, id);
                if ("message".equals(packet.optString("kind")) && newName.equals(persisted.optString("peer_nickname"))) {
                    firstPacket.compareAndSet(null, new JSONObject(packet.toString()));
                    TorBackend.networkSuspended = true;
                    return true;
                }
            } catch (Exception ignored) { }
            return false;
        };
        try {
            TorBackend.networkSuspended = false;
            schedule(creator, id);
            until(() -> firstPacket.get() != null, "nickname update was not sent or ACK was not dropped");
            check(newName.equals(chat(acceptor, id).getString("peer_nickname")), "recipient did not persist nickname");
            check(newName.equals(chat(acceptor, id).getString("alias")), "acceptor chat did not follow creator nickname");
            check("Nome local escolhido".equals(chat(creator, id).getString("alias")), "creator's local chat name changed");
            check(contact(creatorContext, id).has("pending_nickname_update"), "lost ACK removed queued update");

            String sender = chat(creator, id).getString("local_fingerprint");
            String recipient = chat(acceptor, id).getString("local_fingerprint");
            JSONObject announcement = keyring(acceptorContext, id).open(
                    Base64.getUrlDecoder().decode(firstPacket.get().getString("payload")), sender, recipient,
                    id, Set.of("nickname_update"), version);
            OpenPgp signer = keyring(creatorContext, id);
            JSONObject changed = new JSONObject(firstPacket.get().toString());
            announcement.put("nickname", "DifferentName");
            changed.put("payload", Base64.getUrlEncoder().encodeToString(signer.seal(announcement, sender, recipient)));
            reject(() -> TorBackend.inject(acceptorContext, bytes(changed)), "same update id changed nickname");
            announcement.put("nickname", newName).put("conversation", "a".repeat(64));
            changed.put("payload", Base64.getUrlEncoder().encodeToString(signer.seal(announcement, sender, recipient)));
            reject(() -> TorBackend.inject(acceptorContext, bytes(changed)), "update from another conversation accepted");
            Context thirdContext = new Context(new File(root, "nickname-migration-third-" + suffix));
            OpenPgp third = new OpenPgp(new GpgEngine(thirdContext, id));
            String thirdFingerprint = third.generate();
            third.importPublic(keyring(acceptorContext, id).exportPublic(recipient));
            announcement.put("conversation", id).put("sender", thirdFingerprint);
            changed.put("payload", Base64.getUrlEncoder().encodeToString(third.seal(announcement, thirdFingerprint, recipient)));
            reject(() -> TorBackend.inject(acceptorContext, bytes(changed)), "third-party update accepted");
            check(newName.equals(chat(acceptor, id).getString("peer_nickname")), "rejected update changed nickname");

            retire(creator);
            retire(acceptor);
            TorBackend.closeContext(creatorContext);
            TorBackend.closeContext(acceptorContext);
            AndroidBackend restartedCreator = new AndroidBackend(creatorContext);
            AndroidBackend restartedAcceptor = new AndroidBackend(acceptorContext);
            restartedCreator.call("status", new JSONObject());
            restartedAcceptor.call("status", new JSONObject());
            JSONObject restored = contact(creatorContext, id).getJSONObject("pending_nickname_update");
            check(messageId.equals(restored.getString("id")) && newName.equals(restored.getString("nickname")),
                    "pending nickname update changed after restart");
            until(() -> TorBackend.NETWORK.containsKey(BackendMultiContactTest.onion(acceptorContext, id)),
                    "recipient listener not restored");
            TorBackend.inject(acceptorContext, bytes(firstPacket.get()));
            check(newName.equals(chat(restartedAcceptor, id).getString("peer_nickname")), "duplicate changed nickname");

            TorBackend.loseReplies = null;
            TorBackend.networkSuspended = false;
            restartedCreator.call("send_message", args(id).put("text", "Texto durante atualização"));
            until(() -> BackendMultiContactTest.delivered(chat(restartedCreator, id), "Texto durante atualização")
                    && BackendMultiContactTest.contains(chat(restartedAcceptor, id), "Texto durante atualização", "in"),
                    "pending nickname update blocked ordinary messages");
            check(contact(creatorContext, id).has("pending_nickname_update"), "cooldown unexpectedly discarded update");
            synchronized (restartedCreator) {
                current(restartedCreator, id).getJSONObject("pending_nickname_update").put("retry_after", 0);
                save(restartedCreator);
            }
            schedule(restartedCreator, id);
            until(() -> !contact(creatorContext, id).has("pending_nickname_update"), "nickname retry did not complete");
            check(newName.equals(chat(restartedAcceptor, id).getString("alias")), "nickname not retained after retry");
            check("Anônimo preferido".equals(chat(restartedAcceptor, id).getString("local_nickname")),
                    "manual nickname was modified");
            retire(restartedCreator);
            retire(restartedAcceptor);
            TorBackend.closeContext(creatorContext);
            TorBackend.closeContext(acceptorContext);
        } finally {
            TorBackend.networkSuspended = false;
            TorBackend.loseReplies = null;
            TorBackend.replyOverride = null;
        }
    }

    public static void main(String[] args) throws Exception {
        run(args[0], 1);
        run(args[0], 2);
        System.out.println("PASS: migração de apelidos v1/v2, preservação local, perda de ACK, repetição e reinício (GnuPG real; Tor simulado)");
    }
}
