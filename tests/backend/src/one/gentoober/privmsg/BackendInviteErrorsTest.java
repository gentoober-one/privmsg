package one.gentoober.privmsg;

import android.content.Context;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.json.JSONObject;

/** Real GnuPG identities with synthetic transport and isolated state. */
public final class BackendInviteErrorsTest {
    private interface Work { void run() throws Exception; }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static void expect(String expected, Work work) throws Exception {
        try {
            work.run();
        } catch (PrivmsgBackend.InviteException actual) {
            check(expected.equals(actual.code), "expected " + expected + ", got " + actual.code);
            return;
        }
        throw new AssertionError("expected invitation error " + expected);
    }

    private static void until(Work check) throws Exception {
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(60);
        AssertionError failure = null;
        while (System.nanoTime() < deadline) {
            try { check.run(); return; }
            catch (AssertionError pending) { failure = pending; }
            Thread.sleep(100);
        }
        throw failure;
    }

    private static JSONObject args(String invite) throws Exception {
        return new JSONObject().put("invite", invite).put("nickname", "Pompom");
    }

    private static JSONObject chat(AndroidBackend backend, String id) throws Exception {
        return backend.call("get_conversation", new JSONObject().put("relation", id));
    }

    private static String encode(JSONObject wrapper, int version) {
        return "privmsg" + version + ":" + Base64.getUrlEncoder().encodeToString(wrapper.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static String inviteWithExpiry(Context context, AndroidBackend creator, String invite, String id, int version, long expires) throws Exception {
        JSONObject wrapper = new JSONObject(new String(Base64.getUrlDecoder().decode(invite.substring(9)), StandardCharsets.UTF_8));
        JSONObject state = new SecureStore(context).load().getJSONObject("contacts").getJSONObject(id);
        OpenPgp pgp = new OpenPgp(new GpgEngine(context, id));
        pgp.setPassphrase(state.getString("gpg_passphrase").getBytes(StandardCharsets.US_ASCII));
        String fingerprint = chat(creator, id).getString("local_fingerprint");
        byte[] signed = Base64.getUrlDecoder().decode(wrapper.getString("signed"));
        JSONObject body = new JSONObject(new String(pgp.verifySigned(signed, fingerprint), StandardCharsets.UTF_8));
        body.put("expires", expires);
        wrapper.put("signed", Base64.getUrlEncoder().encodeToString(pgp.sign(body.toString().getBytes(StandardCharsets.UTF_8), fingerprint)));
        return encode(wrapper, version);
    }

    private static String inviteWithMalformedSignedBody(Context context, AndroidBackend creator, String invite, String id, int version) throws Exception {
        return inviteWithSignedBody(context, creator, invite, id, version, "{".getBytes(StandardCharsets.UTF_8));
    }

    private static String inviteWithSignedBody(Context context, AndroidBackend creator, String invite, String id, int version, byte[] body) throws Exception {
        JSONObject wrapper = new JSONObject(new String(Base64.getUrlDecoder().decode(invite.substring(9)), StandardCharsets.UTF_8));
        JSONObject state = new SecureStore(context).load().getJSONObject("contacts").getJSONObject(id);
        OpenPgp pgp = new OpenPgp(new GpgEngine(context, id));
        pgp.setPassphrase(state.getString("gpg_passphrase").getBytes(StandardCharsets.US_ASCII));
        String fingerprint = chat(creator, id).getString("local_fingerprint");
        wrapper.put("signed", Base64.getUrlEncoder().encodeToString(pgp.sign(body, fingerprint)));
        return encode(wrapper, version);
    }

    private static void runVersion(String root, int version) throws Exception {
        String suffix = "-" + version;
        Context creatorContext = new Context(new File(root, "error-creator" + suffix));
        Context firstContext = new Context(new File(root, "error-first" + suffix));
        Context secondContext = new Context(new File(root, "error-second" + suffix));
        AndroidBackend creator = new AndroidBackend(creatorContext);
        AndroidBackend first = new AndroidBackend(firstContext);
        AndroidBackend second = new AndroidBackend(secondContext);
        creator.call("create_profile", new JSONObject());
        first.call("create_profile", new JSONObject());
        second.call("create_profile", new JSONObject());
        String create = version == 1 ? "create_invite" : "create_invite_v2";
        String accept = version == 1 ? "accept_invite" : "accept_invite_v2";
        String invite = creator.call(create, new JSONObject().put("alias", "Teste")).getString("invite");
        String id = creator.call("status", new JSONObject()).getJSONArray("contacts").getJSONObject(0).getString("id");
        String expired = inviteWithExpiry(creatorContext, creator, invite, id, version, System.currentTimeMillis() / 1000 - 1);
        expect("expired", () -> second.call(accept, args(expired)));
        expect("invalid", () -> second.call(accept, args("privmsg" + version + ":broken")));
        String malformed = inviteWithMalformedSignedBody(creatorContext, creator, invite, id, version);
        expect("invalid", () -> second.call(accept, args(malformed)));
        check(second.call("status", new JSONObject()).getJSONArray("contacts").length() == 0, "invalid invitation created contact");

        String firstId = first.call(accept, args(invite)).getString("relation");
        until(() -> check(!chat(creator, id).optString("peer_fingerprint").isEmpty(), "first join pending"));
        until(() -> check(!"awaiting_join".equals(chat(first, firstId).getString("state")), "first acknowledgement pending"));
        expect("already_added", () -> first.call(accept, args(invite)));

        TorBackend.networkSuspended = true;
        String secondId = second.call(accept, args(invite)).getString("relation");
        String creatorFpr = chat(creator, id).getString("local_fingerprint");
        String secondFpr = chat(second, secondId).getString("local_fingerprint");
        OpenPgp secondPgp = new OpenPgp(new GpgEngine(secondContext, secondId));
        byte[] recipient = secondPgp.exportPublic(secondFpr);
        JSONObject creatorState = new SecureStore(creatorContext).load().getJSONObject("contacts").getJSONObject(id);
        OpenPgp owner = new OpenPgp(new GpgEngine(creatorContext, id));
        owner.setPassphrase(creatorState.getString("gpg_passphrase").getBytes(StandardCharsets.US_ASCII));
        owner.importPublic(recipient);
        Context attackerContext = new Context(new File(root, "error-attacker" + suffix));
        GpgEngine attackerEngine = new GpgEngine(attackerContext, "f".repeat(64));
        OpenPgp attacker = new OpenPgp(attackerEngine);
        String attackerFpr = attacker.generate();
        attacker.importPublic(recipient);
        AtomicInteger attack = new AtomicInteger(1);
        CountDownLatch forgedReply = new CountDownLatch(1);
        CountDownLatch badReference = new CountDownLatch(1);
        TorBackend.replyOverride = packet -> {
            if (!"join".equals(packet.optString("kind"))) return null;
            int phase = attack.get();
            if (phase == 0) return null;
            JSONObject body = new JSONObject().put("v", version).put("conversation", id).put("sender", creatorFpr)
                .put("recipient", secondFpr).put("type", "join_rejected").put("id", "a".repeat(64))
                .put("reference", "b".repeat(64));
            if (phase == 1) body.put("reference", new SecureStore(secondContext).load().getJSONObject("contacts").getJSONObject(id).getString("join_id"));
            byte[] ciphertext = phase == 1
                ? attackerEngine.run(java.util.Arrays.asList("--trust-model", "always", "--local-user", attackerFpr, "--recipient", secondFpr, "--sign", "--encrypt"), body.toString().getBytes(StandardCharsets.UTF_8), 131072).stdout
                : owner.seal(body, creatorFpr, secondFpr);
            if (phase == 1) forgedReply.countDown(); else badReference.countDown();
            return new JSONObject().put("payload", Base64.getUrlEncoder().encodeToString(ciphertext)).toString().getBytes(StandardCharsets.UTF_8);
        };
        TorBackend.networkSuspended = false;
        try {
            check(forgedReply.await(45, TimeUnit.SECONDS), "forged response was not delivered");
            Thread.sleep(1200);
            check("awaiting_join".equals(chat(second, secondId).getString("state")), "third-party signature caused a false rejection");
            attack.set(2);
            check(badReference.await(45, TimeUnit.SECONDS), "wrong-reference response was not delivered");
            Thread.sleep(1200);
            check("awaiting_join".equals(chat(second, secondId).getString("state")), "wrong reference caused a false rejection");
        } finally {
            attack.set(0);
            TorBackend.replyOverride = null;
            TorBackend.networkSuspended = false;
        }
        until(() -> check("invite_used".equals(chat(second, secondId).getString("state")), "remote reuse was not reported"));
        JSONObject refused = chat(second, secondId);
        check(!refused.optBoolean("local_verified") && !refused.optBoolean("peer_verified"), "refused contact was verified");
        try {
            second.call("send_message", new JSONObject().put("relation", secondId).put("text", "mensagem sintética"));
            throw new AssertionError("message sent to rejected invitation");
        } catch (Exception expected) { }
        TorBackend.closeContext(secondContext);
        AndroidBackend restarted = new AndroidBackend(secondContext);
        check("invite_used".equals(chat(restarted, secondId).getString("state")), "remote rejection lost on restart");
        check(!"invite_used".equals(chat(first, firstId).getString("state")), "first contact was rejected");
        first.call("end", new JSONObject().put("relation", firstId));
        expect("ended", () -> first.call(accept, args(invite)));
        TorBackend.closeContext(creatorContext);
        TorBackend.closeContext(firstContext);
        TorBackend.closeContext(secondContext);
    }

    private static void clockSkew(String root, int version) throws Exception {
        Context creatorContext = new Context(new File(root, "clock-creator-" + version));
        Context aheadContext = new Context(new File(root, "clock-ahead-" + version));
        Context behindContext = new Context(new File(root, "clock-behind-" + version));
        Context invalidContext = new Context(new File(root, "clock-invalid-" + version));
        AndroidBackend creator = new AndroidBackend(creatorContext);
        AndroidBackend ahead = new AndroidBackend(aheadContext);
        AndroidBackend behind = new AndroidBackend(behindContext);
        AndroidBackend invalid = new AndroidBackend(invalidContext);
        for (AndroidBackend backend : new AndroidBackend[]{creator, ahead, behind, invalid})
            backend.call("create_profile", new JSONObject());
        String create = version == 1 ? "create_invite" : "create_invite_v2";
        String accept = version == 1 ? "accept_invite" : "accept_invite_v2";
        String invite = creator.call(create, new JSONObject().put("alias", "Teste")).getString("invite");
        String id = creator.call("status", new JSONObject()).getJSONArray("contacts").getJSONObject(0).getString("id");
        long originalExpiry = new SecureStore(creatorContext).load().getJSONObject("contacts").getJSONObject(id).getLong("invite_expires");
        String later = inviteWithExpiry(creatorContext, creator, invite, id, version, originalExpiry + 1200);
        String earlier = inviteWithExpiry(creatorContext, creator, invite, id, version, originalExpiry - 1200);
        String tooLate = inviteWithExpiry(creatorContext, creator, invite, id, version, originalExpiry + 7200);
        TorBackend.networkSuspended = true;
        try {
            check(!ahead.call(accept, args(later)).getString("relation").isEmpty(), "20-minute-ahead invite rejected");
            check(!behind.call(accept, args(earlier)).getString("relation").isEmpty(), "20-minute-behind invite rejected");
            expect("invalid", () -> invalid.call(accept, args(tooLate)));
        } finally {
            TorBackend.networkSuspended = false;
            TorBackend.closeContext(creatorContext);
            TorBackend.closeContext(aheadContext);
            TorBackend.closeContext(behindContext);
            TorBackend.closeContext(invalidContext);
        }
    }

    private static void malformedBody(String root, int version) throws Exception {
        Context creatorContext = new Context(new File(root, "malformed-creator-" + version));
        Context receiverContext = new Context(new File(root, "malformed-receiver-" + version));
        AndroidBackend creator = new AndroidBackend(creatorContext);
        AndroidBackend receiver = new AndroidBackend(receiverContext);
        creator.call("create_profile", new JSONObject());
        receiver.call("create_profile", new JSONObject());
        String create = version == 1 ? "create_invite" : "create_invite_v2";
        String accept = version == 1 ? "accept_invite" : "accept_invite_v2";
        String invite = creator.call(create, new JSONObject().put("alias", "Teste")).getString("invite");
        String id = creator.call("status", new JSONObject()).getJSONArray("contacts").getJSONObject(0).getString("id");
        String malformed = inviteWithMalformedSignedBody(creatorContext, creator, invite, id, version);
        expect("invalid", () -> receiver.call(accept, args(malformed)));
        for (byte[] body : new byte[][] {"{\"a\":}".getBytes(StandardCharsets.UTF_8),
                "{\"a\":1,\"a\":2}".getBytes(StandardCharsets.UTF_8), new byte[] {(byte) 0xff}}) {
            String invalid = inviteWithSignedBody(creatorContext, creator, invite, id, version, body);
            expect("invalid", () -> receiver.call(accept, args(invalid)));
        }
        check(receiver.call("status", new JSONObject()).getJSONArray("contacts").length() == 0, "malformed body created contact");
        TorBackend.closeContext(creatorContext);
        TorBackend.closeContext(receiverContext);
    }

    public static void main(String[] args) throws Exception {
        if (args.length > 1 && "malformed-only".equals(args[1])) {
            malformedBody(args[0], 1);
            malformedBody(args[0], 2);
            System.out.println("PASS: corpo JSON malformado com assinatura válida gera invalid (v1/v2, GnuPG real, Tor simulado)");
            return;
        }
        if (args.length > 1 && "clock-only".equals(args[1])) {
            clockSkew(args[0], 1);
            clockSkew(args[0], 2);
            System.out.println("PASS: diferenças de relógio simuladas de ±20 min aceitas e +2 h recusada (v1/v2, GnuPG real, Tor simulado)");
            return;
        }
        runVersion(args[0], 1);
        runVersion(args[0], 2);
        clockSkew(args[0], 1);
        clockSkew(args[0], 2);
        System.out.println("PASS: erros de convite v1/v2 e recusa autenticada de segundo aceite com reinício (GnuPG real, Tor simulado)");
    }
}
