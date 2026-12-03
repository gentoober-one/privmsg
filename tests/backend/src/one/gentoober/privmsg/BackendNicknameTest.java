package one.gentoober.privmsg;

import android.content.Context;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.json.JSONObject;

import static one.gentoober.privmsg.BackendV2Test.*;

/** Checks identity labels with real OpenPGP over the synthetic transport. */
public final class BackendNicknameTest {
    private static String action(String name, int version) {
        return version == 2 ? name + "_v2" : name;
    }

    private static void labels(JSONObject chat, String alias, String local, String peer) throws Exception {
        check(alias.equals(chat.getString("alias")), "local chat name changed");
        check(local == null ? !chat.has("local_nickname") : local.equals(chat.getString("local_nickname")),
            "unexpected local nickname");
        check(peer == null ? !chat.has("peer_nickname") : peer.equals(chat.getString("peer_nickname")),
            "unexpected peer nickname");
    }

    private static byte[] bytes(JSONObject object) {
        return object.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static OpenPgp keyring(Context context, String id) throws Exception {
        OpenPgp keyring = new OpenPgp(new GpgEngine(context, id));
        keyring.setPassphrase(contact(context, id).getString("gpg_passphrase").getBytes(StandardCharsets.US_ASCII));
        return keyring;
    }

    private static void nicknamesAndReplay(String root, int version) throws Exception {
        Context creatorContext = new Context(new File(root, "nick-creator-" + version));
        Context acceptorContext = new Context(new File(root, "nick-acceptor-" + version));
        AndroidBackend creator = new AndroidBackend(creatorContext), acceptor = new AndroidBackend(acceptorContext);
        creator.call("create_profile", new JSONObject());
        acceptor.call("create_profile", new JSONObject());
        String create = action("create_invite", version), accept = action("accept_invite", version);
        reject(() -> creator.call(create, new JSONObject().put("nickname", "Pompom")), "nickname replaced required local chat name");
        reject(() -> creator.call(create, new JSONObject().put("alias", "Turma").put("nickname", 123)), "non-string nickname accepted");
        reject(() -> creator.call(create, new JSONObject().put("alias", "Turma").put("anonymous", "true")), "non-boolean anonymous option accepted");
        reject(() -> creator.call(create, new JSONObject().put("alias", "Turma").put("nickname", "Pompom").put("anonymous", true)),
            "explicit nickname accepted alongside anonymous option");
        reject(() -> creator.call(create, new JSONObject().put("alias", "Turma").put("nickname", "Pompom\nCadu")), "multiline nickname accepted");
        reject(() -> creator.call(create, new JSONObject().put("alias", "Turma").put("nickname", "😺".repeat(33))), "oversized nickname accepted");
        check(creator.call("status", new JSONObject()).getJSONArray("contacts").length() == 0, "invalid nickname created a relation");

        String invite = creator.call(create, new JSONObject().put("alias", "Turma").put("nickname", "Pompom")).getString("invite");
        reject(() -> acceptor.call(accept, new JSONObject().put("invite", invite).put("nickname", false)), "invalid acceptor nickname accepted");
        AtomicReference<JSONObject> join = new AtomicReference<>();
        String peerNickname = "Chicó 😺";
        String id;
        TorBackend.loseReplies = packet -> {
            if ("join".equals(packet.optString("kind"))) join.compareAndSet(null, packet);
            return false;
        };
        try {
            id = acceptor.call(accept, new JSONObject().put("invite", invite).put("alias", "Tentativa de sobrescrever")
                .put("nickname", peerNickname)).getString("relation");
            until(() -> join.get() != null && !"awaiting_join".equals(chat(acceptor, id).getString("state")), "join did not complete");
        } finally {
            TorBackend.loseReplies = null;
        }
        labels(chat(creator, id), "Turma", "Pompom", peerNickname);
        labels(chat(acceptor, id), "Pompom", peerNickname, "Pompom");
        reject(() -> acceptor.call(accept, new JSONObject().put("invite", invite).put("nickname", "Outro")), "used invite changed the local nickname");
        labels(chat(acceptor, id), "Pompom", peerNickname, "Pompom");

        JSONObject original = join.get();
        byte[] ack = TorBackend.inject(creatorContext, bytes(original));
        check(new JSONObject(new String(ack, StandardCharsets.UTF_8)).has("payload"), "exact join retry did not receive an acknowledgement");

        String sender = chat(acceptor, id).getString("local_fingerprint");
        String recipient = chat(creator, id).getString("local_fingerprint");
        JSONObject verified = keyring(creatorContext, id).open(Base64.getUrlDecoder().decode(original.getString("payload")),
            sender, recipient, id, Set.of("join"), version);
        check(peerNickname.equals(verified.getString("nickname")), "nickname was not included in the signed join");
        OpenPgp signer = keyring(acceptorContext, id);
        JSONObject changed = new JSONObject(original.toString());
        verified.put("nickname", "Outro");
        changed.put("payload", Base64.getUrlEncoder().encodeToString(signer.seal(verified, sender, recipient)));
        reject(() -> TorBackend.inject(creatorContext, bytes(changed)), "resigned join changed the pinned nickname");
        verified.remove("nickname");
        changed.put("payload", Base64.getUrlEncoder().encodeToString(signer.seal(verified, sender, recipient)));
        reject(() -> TorBackend.inject(creatorContext, bytes(changed)), "resigned join removed the pinned nickname");
        labels(chat(creator, id), "Turma", "Pompom", peerNickname);
    }

    private static void anonymousAndLegacy(String root) throws Exception {
        Context creatorContext = new Context(new File(root, "nick-anonymous-creator"));
        Context acceptorContext = new Context(new File(root, "nick-anonymous-acceptor"));
        AndroidBackend creator = new AndroidBackend(creatorContext), acceptor = new AndroidBackend(acceptorContext);
        creator.call("create_profile", new JSONObject());
        acceptor.call("create_profile", new JSONObject());

        String invite = creator.call("create_invite_v2", new JSONObject().put("alias", "Turma").put("anonymous", true)).getString("invite");
        String id = acceptor.call("accept_invite_v2", new JSONObject().put("invite", invite).put("anonymous", true)).getString("relation");
        until(() -> !"awaiting_join".equals(chat(acceptor, id).getString("state")), "anonymous join did not complete");
        String creatorName = chat(creator, id).getString("local_nickname"), acceptorName = chat(acceptor, id).getString("local_nickname");
        check(creatorName.matches("[A-Z][a-z]+[A-Z][a-z]+") && acceptorName.matches("[A-Z][a-z]+[A-Z][a-z]+"),
            "anonymous nickname format invalid");
        labels(chat(creator, id), "Turma", creatorName, acceptorName);
        labels(chat(acceptor, id), creatorName, acceptorName, creatorName);

        Context legacyContext = new Context(new File(root, "nick-legacy-creator"));
        PrivmsgBackend legacy = new LegacyBackend(legacyContext);
        legacy.call("create_profile", new JSONObject());
        String oldInvite = legacy.call("create_invite", new JSONObject().put("alias", "Legado")).getString("invite");
        AtomicBoolean dropped = new AtomicBoolean();
        String oldId;
        AndroidBackend upgraded;
        TorBackend.loseReplies = packet -> {
            if (!"join".equals(packet.optString("kind"))) return false;
            dropped.set(true);
            return true;
        };
        try {
            oldId = acceptor.call("accept_invite", new JSONObject().put("invite", oldInvite).put("alias", "Nome local antigo")
                .put("nickname", "Chicó")).getString("relation");
            until(dropped::get, "old backend rejected new nickname field");
            check("awaiting_join".equals(chat(acceptor, oldId).getString("state")), "acceptor did not retain its join after receipt loss");
            TorBackend.closeContext(legacyContext);
            upgraded = new AndroidBackend(legacyContext);
            upgraded.call("status", new JSONObject());
        } finally {
            TorBackend.loseReplies = null;
        }
        until(() -> !"awaiting_join".equals(chat(acceptor, oldId).getString("state")), "creator update rejected the retry of a legacy join");
        labels(chat(acceptor, oldId), "Nome local antigo", "Chicó", null);
        labels(chat(upgraded, oldId), "Legado", null, null);

        String fallbackInvite = creator.call("create_invite", new JSONObject().put("alias", "Sem apelido")).getString("invite");
        String fallbackId = acceptor.call("accept_invite", new JSONObject().put("invite", fallbackInvite)).getString("relation");
        until(() -> !chat(creator, fallbackId).optString("peer_fingerprint").isEmpty(), "legacy join did not complete");
        labels(chat(creator, fallbackId), "Sem apelido", null, null);
        labels(chat(acceptor, fallbackId), "Contato privado", null, null);
    }

    private static void anonymousNameVariety(String root) throws Exception {
        AndroidBackend backend = new AndroidBackend(new Context(new File(root, "nick-variety")));
        java.lang.reflect.Method requested = AndroidBackend.class.getDeclaredMethod("requestedNickname", JSONObject.class);
        requested.setAccessible(true);
        Set<String> names = new HashSet<>();
        for (int i = 0; i < 256; i++) {
            String name = (String) requested.invoke(backend, new JSONObject().put("anonymous", true));
            check(name.matches("[A-Z][a-z]+[A-Z][a-z]+"), "anonymous name has invalid format");
            check(name.equals(RelationNickname.validate(name)), "anonymous name is not a valid nickname");
            names.add(name);
        }
        // Accidental collisions are possible. This generous bound detects a
        // small or constant name pool without requiring every draw to differ.
        check(names.size() >= 230, "anonymous names have too little variety");
    }

    private static void anonymousNameCollision(String root) throws Exception {
        Context context = new Context(new File(root, "nick-collision"));
        java.lang.reflect.Field adjectivesField = AndroidBackend.class.getDeclaredField("ANONYMOUS_ADJECTIVES");
        java.lang.reflect.Field nounsField = AndroidBackend.class.getDeclaredField("ANONYMOUS_NOUNS");
        adjectivesField.setAccessible(true);
        nounsField.setAccessible(true);
        String[] adjectives = (String[]) adjectivesField.get(null), nouns = (String[]) nounsField.get(null);
        String existing = adjectives[0] + nouns[0], expected = adjectives[0] + nouns[1];
        check(!adjectives[0].equals(nouns[0]) && !adjectives[0].equals(nouns[1]), "collision fixture words overlap");
        JSONObject contacts = new JSONObject().put("existing", new JSONObject().put("local_nickname", existing)
                .put("messages", new org.json.JSONArray()));
        new SecureStore(context).save(new JSONObject().put("contacts", contacts));
        AndroidBackend backend = new AndroidBackend(context);
        java.lang.reflect.Field randomField = AndroidBackend.class.getDeclaredField("random");
        randomField.setAccessible(true);
        randomField.set(backend, new java.security.SecureRandom() {
            private int position;
            @Override public int nextInt(int bound) {
                int[] sequence = {0, 0, 0, 1};
                return sequence[position++ % sequence.length];
            }
        });
        java.lang.reflect.Method requested = AndroidBackend.class.getDeclaredMethod("requestedNickname", JSONObject.class);
        requested.setAccessible(true);
        String chosen = (String) requested.invoke(backend, new JSONObject().put("anonymous", true));
        check(expected.equals(chosen), "existing local anonymous name was reused");
        check(existing.equals(contact(context, "existing").getString("local_nickname")), "existing nickname changed");
    }

    private static void preserveOldAnonymousName(String root) throws Exception {
        Context senderContext = new Context(new File(root, "nick-old-anonymous-sender"));
        Context recipientContext = new Context(new File(root, "nick-old-anonymous-recipient"));
        AndroidBackend sender = new AndroidBackend(senderContext), recipient = new AndroidBackend(recipientContext);
        sender.call("create_profile", new JSONObject());
        recipient.call("create_profile", new JSONObject());
        String oldName = "Anônimo 12ab34cd";
        String invite = sender.call("create_invite", new JSONObject().put("alias", "Contato").put("nickname", oldName)).getString("invite");
        String id = recipient.call("accept_invite", new JSONObject().put("invite", invite).put("nickname", "Teste")).getString("relation");
        until(() -> !"awaiting_join".equals(chat(recipient, id).getString("state")), "old name join did not complete");
        labels(chat(recipient, id), oldName, "Teste", oldName);
        TorBackend.closeContext(recipientContext);
        AndroidBackend restarted = new AndroidBackend(recipientContext);
        labels(chat(restarted, id), oldName, "Teste", oldName);
    }

    public static void main(String[] args) throws Exception {
        for (int version = 1; version <= 2; version++) nicknamesAndReplay(args[0], version);
        anonymousAndLegacy(args[0]);
        anonymousNameVariety(args[0]);
        anonymousNameCollision(args[0]);
        preserveOldAnonymousName(args[0]);
        System.out.println("PASS: apelidos em convites e aceites v1/v2, repetição, anonimato e interoperabilidade v0.5 (GnuPG real)");
    }
}
