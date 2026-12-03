package one.gentoober.privmsg;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import org.json.JSONObject;

/** Host-side GnuPG test; does not test Android's process or JNI integration. */
public class OpenPgpTest {
    interface Work { void run() throws Exception; }
    static void check(boolean success) { if (!success) throw new AssertionError("verificação falhou"); }
    static void reject(Work work) throws Exception {
        boolean rejected = false;
        try { work.run(); } catch (java.io.IOException e) { rejected = true; }
        check(rejected);
    }
    public static void main(String[] args) throws Exception {
        Path root = Path.of(args[0]);
        GpgEngine ga = new GpgEngine(root.resolve("a").toString());
        GpgEngine gb = new GpgEngine(root.resolve("b").toString());
        GpgEngine gc = new GpgEngine(root.resolve("c").toString());
        OpenPgp a = new OpenPgp(ga), b = new OpenPgp(gb), c = new OpenPgp(gc);
        String af = a.generate(), bf = b.generate(), cf = c.generate();
        byte[] ak = a.exportPublic(af), bk = b.exportPublic(bf), ck = c.exportPublic(cf);
        GpgEngine inspectionEngine = new GpgEngine(root.resolve("inspection").toString());
        OpenPgp inspection = new OpenPgp(inspectionEngine);
        check(af.equals(inspection.inspectPublic(ak)));
        check(inspectionEngine.run(Arrays.asList("--list-keys", af), new byte[0], 65536).exitCode != 0);
        byte[] twoKeys = new byte[ak.length + ck.length];
        System.arraycopy(ak, 0, twoKeys, 0, ak.length);
        System.arraycopy(ck, 0, twoKeys, ak.length, ck.length);
        reject(() -> inspection.inspectPublic(twoKeys));
        byte[] secret = ga.run(Arrays.asList("--pinentry-mode", "loopback", "--passphrase", "", "--export-secret-keys", af), new byte[0], 65536).stdout;
        check(secret.length > 0);
        reject(() -> inspection.inspectPublic(secret));
        String candidateRelation = "d".repeat(64);
        JSONObject rejection = new JSONObject().put("v", 1).put("conversation", candidateRelation)
                .put("id", "e".repeat(64)).put("sender", af).put("recipient", cf)
                .put("type", "join_rejected").put("reference", "f".repeat(64));
        byte[] rejectionCipher = a.sealUnpinnedJoinReply(rejection, af, cf, ck, root.toFile());
        check(ga.run(Arrays.asList("--list-keys", cf), new byte[0], 65536).exitCode != 0);
        c.importPublic(ak);
        check("f".repeat(64).equals(c.open(rejectionCipher, af, cf, candidateRelation,
                Collections.singleton("join_rejected")).getString("reference")));
        reject(() -> a.sealUnpinnedJoinReply(rejection, af, cf, bk, root.toFile()));
        try (java.util.stream.Stream<Path> entries = Files.list(root)) {
            check(entries.noneMatch(path -> path.getFileName().toString().startsWith("join-keybox-")));
        }
        check(af.equals(b.importPublic(ak)));
        check(bf.equals(a.importPublic(bk)));
        check(bf.equals(c.importPublic(bk)));
        check(cf.equals(b.importPublic(ck)));
        reject(() -> b.importPublic(ck, af));
        byte[] signed = a.sign("teste".getBytes(StandardCharsets.UTF_8), af);
        check(Arrays.equals(b.verifySigned(signed, af), "teste".getBytes(StandardCharsets.UTF_8)));
        reject(() -> b.verifySigned(signed, cf));
        // Warm cache: a signature verification launches one GPG process, rather
        // than an additional list process; failed imports must invalidate it.
        check(Arrays.equals(b.verifySigned(signed, af), "teste".getBytes(StandardCharsets.UTF_8)));
        int count = gb.processCount;
        check(Arrays.equals(b.verifySigned(signed, af), "teste".getBytes(StandardCharsets.UTF_8)));
        check(gb.processCount - count == 1);
        reject(() -> b.importPublic(ck, af));
        count = gb.processCount;
        check(Arrays.equals(b.verifySigned(signed, af), "teste".getBytes(StandardCharsets.UTF_8)));
        check(gb.processCount - count == 2);
        String rel = "a".repeat(64);
        JSONObject msg = new JSONObject().put("v", 1).put("conversation", rel).put("id", "b".repeat(64))
                .put("sender", af).put("recipient", bf).put("type", "text").put("text", "segredo");
        byte[] cipher = a.seal(msg, af, bf);
        int sealCount = ga.processCount;
        a.seal(msg, af, bf);
        check(ga.processCount - sealCount == 1);
        check("segredo".equals(b.open(cipher, af, bf, rel, Collections.singleton("text")).getString("text")));
        reject(() -> b.open(cipher, af, bf, "c".repeat(64), Collections.singleton("text")));
        reject(() -> b.open(cipher, af, bf, rel, Collections.singleton("ack")));
        JSONObject third = new JSONObject(msg.toString()).put("sender", cf);
        byte[] thirdCipher = c.seal(third, cf, bf);
        reject(() -> b.open(thirdCipher, af, bf, rel, Collections.singleton("text")));
        byte[] unsigned = ga.run(Arrays.asList("--trust-model", "always", "--recipient", bf, "--encrypt"),
                msg.toString().getBytes(StandardCharsets.UTF_8), 131072).stdout;
        reject(() -> b.open(unsigned, af, bf, rel, Collections.singleton("text")));
        String dup = msg.toString().replaceFirst("\\{", "{\"v\":1,");
        byte[] ambiguous = ga.run(Arrays.asList("--trust-model", "always", "--local-user", af,
                "--recipient", bf, "--sign", "--encrypt"), dup.getBytes(StandardCharsets.UTF_8), 131072).stdout;
        reject(() -> b.open(ambiguous, af, bf, rel, Collections.singleton("text")));
        cipher[cipher.length / 2] ^= 1;
        reject(() -> b.open(cipher, af, bf, rel, Collections.singleton("text")));
        byte[] json = ("{\"conversation\":\"" + rel + "\"}").getBytes(StandardCharsets.UTF_8);
        GpgEngine scratch = new GpgEngine(root.resolve("scratch").toString());
        byte[] signedJson = a.sign(json, af);
        check(Arrays.equals(json, OpenPgp.peekSigned(scratch, signedJson)));
        // A synthetic peer clock is ahead by a few seconds: wait for the real
        // clock and ask GnuPG to validate again, never override its time checks.
        GpgEngine future = new GpgEngine(root.resolve("future").toString());
        long futureTime = System.currentTimeMillis() / 1000L + 6;
        future.fakeTime = Long.toString(futureTime);
        GpgEngine.Result made = future.run(Arrays.asList("--pinentry-mode", "loopback", "--passphrase", "",
                "--quick-generate-key", "Relogio Sintetico", "ed25519", "sign", "1y"), new byte[0], 65536);
        check(made.exitCode == 0);
        String futureFpr = null;
        for (String line : made.status.split("\n")) if (line.startsWith("[GNUPG:] KEY_CREATED ")) futureFpr = line.split(" +")[3];
        check(futureFpr != null);
        check(future.run(Arrays.asList("--pinentry-mode", "loopback", "--passphrase", "", "--quick-add-key", futureFpr, "cv25519", "encrypt", "1y"), new byte[0], 65536).exitCode == 0);
        byte[] futureKey = future.run(Arrays.asList("--export", futureFpr), new byte[0], 65536).stdout;
        byte[] futureSignature = future.run(Arrays.asList("--local-user", futureFpr, "--sign"), "synthetic".getBytes(StandardCharsets.UTF_8), 65536).stdout;
        check(futureKey.length > 0 && futureSignature.length > 0);
        long beforeWait = System.nanoTime();
        check(futureFpr.equals(inspection.importPublic(futureKey)));
        check(java.util.concurrent.TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - beforeWait) < 15);
        check(Arrays.equals(inspection.verifySigned(futureSignature, futureFpr), "synthetic".getBytes(StandardCharsets.UTF_8)));
        // A far-future key is rejected immediately rather than holding the UI.
        GpgEngine farFuture = new GpgEngine(root.resolve("far-future").toString());
        farFuture.fakeTime = Long.toString(System.currentTimeMillis() / 1000L + 120);
        GpgEngine.Result farMade = farFuture.run(Arrays.asList("--pinentry-mode", "loopback", "--passphrase", "", "--quick-generate-key", "Futuro Sintetico", "ed25519", "sign", "1y"), new byte[0], 65536);
        check(farMade.exitCode == 0);
        byte[] farKey = farFuture.run(Arrays.asList("--export"), new byte[0], 65536).stdout;
        check(farKey.length > 0);
        beforeWait = System.nanoTime();
        reject(() -> inspection.inspectPublic(farKey));
        check(java.util.concurrent.TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - beforeWait) < 5);
        System.out.println("OK: pequeno desvio de relógio aguardado e revalidado; futuro excessivo recusado");
        GpgEngine expired = new GpgEngine(root.resolve("expired").toString());
        GpgEngine.Result expiredCreate = expired.run(Arrays.asList("--faked-system-time", "1600000000",
                "--pinentry-mode", "loopback", "--passphrase", "", "--quick-generate-key",
                "Chave Sintetica", "ed25519", "sign", "1y"), new byte[0], 65536);
        check(expiredCreate.exitCode == 0);
        byte[] expiredKey = expired.run(Arrays.asList("--export"), new byte[0], 65536).stdout;
        check(expiredKey.length > 0);
        reject(() -> b.importPublic(expiredKey));
        reject(() -> inspection.inspectPublic(expiredKey));
        // Receiver can normally decrypt old ciphertext after its key expires, so
        // verify the app rejects a once-valid message once its own key is expired.
        GpgEngine shortEngine = new GpgEngine(root.resolve("short").toString());
        GpgEngine.Result shortCreate = shortEngine.run(Arrays.asList("--pinentry-mode", "loopback", "--passphrase", "",
                "--quick-generate-key", "Chave Curta", "ed25519", "sign", "1d"), new byte[0], 65536);
        check(shortCreate.exitCode == 0);
        String shortFpr = null;
        for (String line : shortCreate.status.split("\\n"))
            if (line.startsWith("[GNUPG:] KEY_CREATED ")) shortFpr = line.split(" +")[3];
        check(shortFpr != null && shortFpr.matches("[A-F0-9]{40}"));
        check(shortEngine.run(Arrays.asList("--pinentry-mode", "loopback", "--passphrase", "", "--quick-add-key",
                shortFpr, "cv25519", "encrypt", "1d"), new byte[0], 65536).exitCode == 0);
        java.util.concurrent.atomic.AtomicLong clock = new java.util.concurrent.atomic.AtomicLong(System.currentTimeMillis());
        OpenPgp shortPgp = new OpenPgp(shortEngine, clock::get);
        shortPgp.importPublic(ak);
        a.importPublic(shortPgp.exportPublic(shortFpr));
        final String receiver = shortFpr;
        JSONObject shortMsg = new JSONObject(msg.toString()).put("recipient", receiver);
        byte[] shortCipher = a.seal(shortMsg, af, receiver);
        check("segredo".equals(shortPgp.open(shortCipher, af, receiver, rel, Collections.singleton("text")).getString("text")));
        shortEngine.fakeTime = Long.toString(System.currentTimeMillis() / 1000L + 2 * 86400L);
        clock.set(Long.parseLong(shortEngine.fakeTime) * 1000L);
        shortEngine.decryptionAttempted = false;
        reject(() -> shortPgp.open(shortCipher, af, receiver, rel, Collections.singleton("text")));
        check(!shortEngine.decryptionAttempted);
        shortEngine.fakeTime = null;
        clock.set(System.currentTimeMillis());
        // Decryption itself does not reject a revoked recipient: the adapter
        // must recheck that primary even if it was just cached.
        check("segredo".equals(shortPgp.open(shortCipher, af, receiver, rel, Collections.singleton("text")).getString("text")));
        String localRev = Files.readString(root.resolve("short").resolve("openpgp-revocs.d").resolve(receiver + ".rev"));
        int localRevStart = localRev.indexOf(":-----BEGIN PGP PUBLIC KEY BLOCK-----");
        check(localRevStart >= 0);
        check(shortEngine.run(Arrays.asList("--import"), localRev.substring(localRevStart + 1).getBytes(StandardCharsets.US_ASCII), 65536).exitCode == 0);
        shortEngine.decryptionAttempted = false;
        reject(() -> shortPgp.open(shortCipher, af, receiver, rel, Collections.singleton("text")));
        check(!shortEngine.decryptionAttempted);
        // A still-valid primary key with an expired encryption subkey must not
        // accept new messages, even when that primary is cached.
        GpgEngine se = new GpgEngine(root.resolve("sub-expiry").toString());
        GpgEngine.Result seCreate = se.run(Arrays.asList("--pinentry-mode", "loopback", "--passphrase", "",
                "--quick-generate-key", "Subchave Curta", "ed25519", "sign", "1y"), new byte[0], 65536);
        check(seCreate.exitCode == 0);
        String sef = null;
        for (String line : seCreate.status.split("\\n"))
            if (line.startsWith("[GNUPG:] KEY_CREATED ")) sef = line.split(" +")[3];
        check(sef != null);
        check(se.run(Arrays.asList("--pinentry-mode", "loopback", "--passphrase", "", "--quick-add-key",
                sef, "cv25519", "encrypt", "1d"), new byte[0], 65536).exitCode == 0);
        byte[] sePublic = se.run(Arrays.asList("--export", sef), new byte[0], 65536).stdout;
        a.importPublic(sePublic);
        final String subReceiver = sef;
        JSONObject subMsg = new JSONObject(msg.toString()).put("recipient", subReceiver);
        a.seal(subMsg, af, subReceiver);
        ga.fakeTime = Long.toString(System.currentTimeMillis() / 1000L + 2 * 86400L);
        reject(() -> a.seal(subMsg, af, subReceiver));
        ga.fakeTime = null;
        // Importing a revocation outside the adapter simulates an updated
        // keyring while the public-key validity entry is cached.
        String seRev = Files.readString(root.resolve("sub-expiry").resolve("openpgp-revocs.d").resolve(sef + ".rev"));
        int revStart = seRev.indexOf(":-----BEGIN PGP PUBLIC KEY BLOCK-----");
        check(revStart >= 0);
        check(ga.run(Arrays.asList("--import"), seRev.substring(revStart + 1).getBytes(StandardCharsets.US_ASCII), 65536).exitCode == 0);
        reject(() -> a.seal(subMsg, af, subReceiver));
        // A good signing subkey must be linked by VALIDSIG to the pinned primary key.
        GpgEngine.Result addSubkey = ga.run(Arrays.asList("--pinentry-mode", "loopback", "--passphrase", "",
                "--quick-add-key", af, "ed25519", "sign", "1y"), new byte[0], 65536);
        check(addSubkey.exitCode == 0);
        String subkey = null;
        for (String line : addSubkey.status.split("\\n")) {
            if (line.startsWith("[GNUPG:] KEY_CREATED S ")) subkey = line.substring("[GNUPG:] KEY_CREATED S ".length()).trim();
        }
        check(subkey != null && subkey.matches("[A-F0-9]{40}"));
        b.importPublic(a.exportPublic(af), af);
        int afterImport = gb.processCount;
        byte[] subSigned = ga.run(Arrays.asList("--local-user", subkey + "!", "--sign"),
                "subchave".getBytes(StandardCharsets.UTF_8), 131072).stdout;
        check(Arrays.equals(b.verifySigned(subSigned, af), "subchave".getBytes(StandardCharsets.UTF_8)));
        check(gb.processCount - afterImport == 2);
        // Revocation is a public key update. It must suspend acceptance even for an older valid signature.
        String revocation = Files.readString(root.resolve("a").resolve("openpgp-revocs.d").resolve(af + ".rev"));
        int start = revocation.indexOf(":-----BEGIN PGP PUBLIC KEY BLOCK-----");
        check(start >= 0);
        byte[] revBytes = revocation.substring(start + 1).getBytes(StandardCharsets.US_ASCII);
        check(gb.run(Arrays.asList("--import"), revBytes, 65536).exitCode == 0);
        reject(() -> b.verifySigned(signed, af));
        System.out.println("OK: criação, importação, pinagem, assinatura e subchave, expiração inclusive do destinatário, revogação, cifra, contexto, terceiro, mensagem sem assinatura, JSON ambíguo e corrupção");
    }
}
