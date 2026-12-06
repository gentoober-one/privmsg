package one.gentoober.privmsg;

import android.util.JsonReader;
import android.util.JsonToken;
import org.json.JSONObject;
import java.io.IOException;
import java.io.File;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.charset.CodingErrorAction;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.HashMap;
import java.util.Map;
import java.util.function.LongSupplier;
import java.util.Set;

/** Envelope OpenPGP; nunca retorna plaintext antes de validar assinatura e contexto. */
public final class OpenPgp {
    // A process restart must remove public keyboxes left by an interrupted
    // join, without deleting a keybox currently in use by another relation.
    private static final java.util.concurrent.locks.ReentrantReadWriteLock JOIN_TEMP_LOCK =
        new java.util.concurrent.locks.ReentrantReadWriteLock();
    private static void deleteJoinDirectory(java.nio.file.Path dir) throws IOException {
        try (java.util.stream.Stream<java.nio.file.Path> paths=java.nio.file.Files.walk(dir)) {
            for (java.nio.file.Path path : paths.sorted(java.util.Comparator.reverseOrder()).toArray(java.nio.file.Path[]::new))
                java.nio.file.Files.deleteIfExists(path);
        }
    }
    static void cleanupJoinKeyboxes(File privateDirectory) throws IOException {
        if(privateDirectory==null) throw new IOException("Armazenamento indisponível");
        JOIN_TEMP_LOCK.writeLock().lock();
        try (java.nio.file.DirectoryStream<java.nio.file.Path> entries=java.nio.file.Files.newDirectoryStream(privateDirectory.toPath(),"join-keybox-*")) {
            for(java.nio.file.Path entry:entries) {
                if(!entry.getFileName().toString().matches("join-keybox-[0-9]+")) continue;
                // walk() does not follow symbolic links. A link itself is removed,
                // never anything it points to.
                deleteJoinDirectory(entry);
            }
        } finally { JOIN_TEMP_LOCK.writeLock().unlock(); }
    }
    private static final int MAX_KEY = 65536, MAX_MESSAGE = 400 * 1024, MAX_CIPHER = 512 * 1024;
    private static final long MAX_CLOCK_SKEW_SECONDS = 30;
    private static final long KEY_CACHE_MILLIS = 5000;
    private final GpgEngine engine;
    private volatile byte[] passphrase;
    private final LongSupplier wallClock;
    private final Map<String, CachedKey> validKeys = new HashMap<>();
    private static final class CachedKey {
        final long checkedAt, expiresAt, monotonicDeadline;
        CachedKey(long checkedAt, long expiresAt, long monotonicDeadline) {
            this.checkedAt = checkedAt; this.expiresAt = expiresAt; this.monotonicDeadline = monotonicDeadline;
        }
    }
    public OpenPgp(GpgEngine engine) { this(engine, System::currentTimeMillis); }
    OpenPgp(GpgEngine engine, LongSupplier wallClock) {
        if (engine == null || wallClock == null) throw new IllegalArgumentException();
        this.engine = engine; this.wallClock = wallClock;
    }
    private static IOException failure() { return new IOException("Operação OpenPGP recusada"); }
    // A failed authentication is distinguished from process/keyring I/O errors
    // so a local outage does not trip the per-relation abuse limiter.
    static final class AuthenticationFailure extends IOException {
        AuthenticationFailure() { super("Operação OpenPGP recusada"); }
    }
    private static boolean rejectedInput(GpgEngine.Result r) {
        if (r.status == null || r.status.contains("[GNUPG:] NO_SECKEY ")) return false;
        for (String line : r.status.split("\\n")) {
            if (!line.startsWith("[GNUPG:] ")) continue;
            String code=line.substring(9).split(" +",2)[0];
            if (Arrays.asList("BADSIG","ERRSIG","NODATA","BADMDC","NO_PUBKEY","DECRYPTION_FAILED").contains(code)) return true;
        }
        return false;
    }
    private static String fingerprint(String fpr) throws IOException {
        if (fpr == null || !fpr.matches("(?:[A-F0-9]{40}|[A-F0-9]{64})")) throw failure();
        return fpr;
    }
    private GpgEngine.Result run(byte[] data, int max, String... args) throws IOException {
        GpgEngine.Result r = engine.run(Arrays.asList(args), data, max);
        if (r.exitCode != 0) throw failure();
        return r;
    }
    private GpgEngine.Result runSensitive(byte[] data, int max, String... args) throws IOException {
        byte[] secret=passphrase;
        GpgEngine.Result r=secret==null ? engine.run(Arrays.asList(args),data,max)
                : engine.runWithPassphrase(Arrays.asList(args),data,max,secret);
        if(r.exitCode!=0) throw failure();
        return r;
    }
    void setPassphrase(byte[] value) throws IOException {
        if(value==null || value.length!=43) throw failure();
        passphrase=Arrays.copyOf(value,value.length);
    }
    void protectSecretKeys(String fingerprint,byte[] value) throws IOException {
        engine.protectSecretKeys(fingerprint(fingerprint),value);
        setPassphrase(value);
    }
    private static final byte[] EMPTY = new byte[0];

    public synchronized String generate() throws IOException {
        validKeys.clear();
        try { return generateKey(); } finally { validKeys.clear(); }
    }
    private String generateKey() throws IOException {
        // Unique pseudonymous UID prevents collisions when the peer key is already imported.
        // It contains no personal information and is unrelated across relationships.
        byte[] random = new byte[16]; new java.security.SecureRandom().nextBytes(random);
        StringBuilder uid = new StringBuilder("Privado ");
        for (byte b : random) uid.append(String.format(java.util.Locale.ROOT, "%02x", b & 255));
        GpgEngine.Result r = passphrase==null
            ? run(EMPTY, 65536, "--pinentry-mode", "loopback", "--passphrase", "", "--quick-generate-key", uid.toString(), "ed25519", "sign", "1y")
            : runSensitive(EMPTY, 65536, "--quick-generate-key", uid.toString(), "ed25519", "sign", "1y");
        String fpr = null;
        for (String line : r.status.split("\\n")) {
            if (line.startsWith("[GNUPG:] KEY_CREATED ")) {
                String[] fields = line.split(" +");
                if (fpr != null || fields.length != 4) throw failure();
                fpr = fingerprint(fields[3]);
            }
        }
        if (fpr == null) throw failure();
        if(passphrase==null) run(EMPTY, 65536, "--pinentry-mode", "loopback", "--passphrase", "", "--quick-add-key", fpr, "cv25519", "encrypt", "1y");
        else runSensitive(EMPTY,65536,"--quick-add-key",fpr,"cv25519","encrypt","1y");
        usable(fpr);
        return fpr;
    }
    private static final class KeyInfo {
        String fpr, validity, created, expires;
    }
    private static List<KeyInfo> parseKeys(byte[] output, boolean rejectSecrets) throws IOException {
        List<KeyInfo> keys = new ArrayList<>(); KeyInfo pending = null;
        String content = new String(output, StandardCharsets.UTF_8);
        for (String line : content.split("\\r?\\n")) {
            String[] fields = line.split(":", -1);
            if (fields.length == 0) continue;
            if (rejectSecrets && (fields[0].equals("sec") || fields[0].equals("ssb"))) throw failure();
            if (fields[0].equals("pub")) {
                if (fields.length < 7) throw failure();
                pending = new KeyInfo(); pending.validity = fields[1]; pending.created = fields[5]; pending.expires = fields[6]; keys.add(pending);
            } else if (fields[0].equals("fpr") && pending != null && pending.fpr == null) {
                if (fields.length < 10) throw failure(); pending.fpr = fingerprint(fields[9]);
            }
        }
        for (KeyInfo k : keys) if (k.fpr == null) throw failure();
        return keys;
    }
    private static void checkKey(KeyInfo k) throws IOException {
        if (k == null || k.fpr == null || Arrays.asList("r", "e", "d", "i").contains(k.validity)) throw failure();
        if (k.expires != null && !k.expires.isEmpty()) {
            try { if (Long.parseLong(k.expires) <= System.currentTimeMillis() / 1000L) throw failure(); }
            catch (NumberFormatException e) { throw failure(); }
        }
    }
    private synchronized void usable(String fpr) throws IOException {
        fingerprint(fpr);
        long now = wallClock.getAsLong(), monotonic = System.nanoTime();
        CachedKey cached = validKeys.get(fpr);
        if (cached != null && now >= cached.checkedAt && now < cached.expiresAt && monotonic < cached.monotonicDeadline) return;
        validKeys.remove(fpr);
        GpgEngine.Result r = run(EMPTY, 65536, "--with-colons", "--fixed-list-mode", "--fingerprint", "--list-keys", fpr);
        List<KeyInfo> keys = parseKeys(r.stdout, false);
        if (keys.size() != 1 || !fpr.equals(keys.get(0).fpr)) throw failure();
        checkKey(keys.get(0));
        // Every subkey expiry also ends the cache entry. GnuPG still chooses an
        // appropriate usable subkey and verifies the actual signing subkey.
        long end = now + KEY_CACHE_MILLIS;
        for (String line : new String(r.stdout, StandardCharsets.UTF_8).split("\\r?\\n")) {
            String[] fields = line.split(":", -1);
            if ((fields[0].equals("pub") || fields[0].equals("sub")) && fields.length >= 7 && !fields[6].isEmpty()) {
                try {
                    long seconds = Long.parseLong(fields[6]);
                    if (seconds < 0 || seconds > Long.MAX_VALUE / 1000L) throw failure();
                    end = Math.min(end, seconds * 1000L);
                } catch (NumberFormatException e) { throw failure(); }
            }
        }
        if (end > now) validKeys.put(fpr, new CachedKey(now, end, monotonic + java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(KEY_CACHE_MILLIS)));
    }
    private synchronized void usableFresh(String fpr) throws IOException {
        validKeys.remove(fpr);
        usable(fpr);
    }
    public byte[] exportPublic(String fpr) throws IOException {
        usableFresh(fpr);
        byte[] data = run(EMPTY, MAX_KEY, "--export", fpr).stdout;
        if (data.length == 0) throw failure();
        return data;
    }
    /** Valida uma única chave pública sem alterar o chaveiro. */
    public String inspectPublic(byte[] key) throws IOException {
        if (key == null || key.length == 0 || key.length > MAX_KEY) throw failure();
        // GnuPG marks a freshly created key invalid when the sender's clock is
        // slightly ahead. Wait only for a strictly bounded future creation time,
        // then run GnuPG's inspection again; never accept validity "i" itself.
        final long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(MAX_CLOCK_SKEW_SECONDS);
        while (true) {
            GpgEngine.Result inspect = run(key, MAX_KEY, "--with-colons", "--fixed-list-mode", "--import-options", "show-only", "--dry-run", "--import");
            List<KeyInfo> keys = parseKeys(inspect.stdout, true);
            if (keys.size() != 1) throw failure();
            KeyInfo info = keys.get(0);
            if ("i".equals(info.validity) && info.created != null && info.created.matches("[0-9]{1,12}")) {
                long created;
                try { created = Long.parseLong(info.created); } catch (NumberFormatException bad) { throw failure(); }
                long difference = created - System.currentTimeMillis() / 1000L;
                long remaining = deadline - System.nanoTime();
                if (difference > 0 && difference <= MAX_CLOCK_SKEW_SECONDS && remaining > 0) {
                    long desired = java.util.concurrent.TimeUnit.SECONDS.toNanos(difference) + java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(1500);
                    try { java.util.concurrent.TimeUnit.NANOSECONDS.sleep(Math.min(desired, remaining)); }
                    catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); throw new IOException("Operação OpenPGP interrompida", interrupted); }
                    continue;
                }
            }
            checkKey(info);
            return info.fpr;
        }
    }
    /** expected may be null only for a new, unverified relation; compare and pin after independent verification. */
    public synchronized String importPublic(byte[] key, String expected) throws IOException {
        validKeys.clear();
        try {
            if (expected != null) fingerprint(expected);
            String fpr = inspectPublic(key);
            if (expected != null && !expected.equals(fpr)) throw failure();
            run(key, 65536, "--import");
            usable(fpr);
            return fpr;
        } finally { validKeys.clear(); }
    }
    public String importPublic(byte[] key) throws IOException { return importPublic(key, null); }
    public byte[] sign(byte[] data, String sender) throws IOException {
        usable(sender); if (data == null || data.length > MAX_KEY) throw failure();
        return runSensitive(data, MAX_CIPHER, "--local-user", sender, "--sign").stdout;
    }
    /** Unauthenticated inspection only. Never authorize anything from these bytes;
     * callers must import the key and call verifySigned before use. */
    public static byte[] peekSigned(GpgEngine scratch, byte[] signed) throws IOException {
        if (scratch == null || signed == null || signed.length == 0 || signed.length > MAX_CIPHER) throw failure();
        GpgEngine.Result r = scratch.run(Arrays.asList("--decrypt"), signed, MAX_KEY);
        if (r.stdout.length == 0 || r.stdout.length > MAX_KEY) throw failure();
        try { validateJson(decodeUtf8(r.stdout)); }
        catch (IOException malformed) { throw new AuthenticationFailure(); }
        return r.stdout;
    }
    public byte[] verifySigned(byte[] signed, String sender) throws IOException {
        usable(sender); if (signed == null || signed.length == 0 || signed.length > MAX_CIPHER) throw failure();
        GpgEngine.Result r = engine.run(Arrays.asList("--decrypt"), signed, MAX_KEY);
        if (r.exitCode != 0) {
            if (rejectedInput(r)) throw new AuthenticationFailure();
            throw failure();
        }
        validateSignature(r, sender, false);
        return r.stdout;
    }
    private void validateSignature(GpgEngine.Result r, String sender, boolean encrypted) throws IOException {
        Set<String> bad = new HashSet<>(Arrays.asList("BADSIG", "ERRSIG", "EXPSIG", "EXPKEYSIG", "REVKEYSIG", "KEYEXPIRED", "SIGEXPIRED", "KEYREVOKED", "NO_PUBKEY", "DECRYPTION_FAILED", "BADMDC", "NODATA"));
        int signatures = 0; boolean decrypted = false;
        for (String line : r.status.split("\\n")) {
            if (!line.startsWith("[GNUPG:] ")) continue;
            String[] fields = line.substring(9).split(" +");
            if (fields.length == 0 || bad.contains(fields[0])) throw new AuthenticationFailure();
            if (fields[0].equals("DECRYPTION_OKAY")) decrypted = true;
            if (fields[0].equals("VALIDSIG")) {
                signatures++;
                if (fields.length < 11 || !sender.equals(fields[10])) throw new AuthenticationFailure();
            }
        }
        if (signatures != 1 || (encrypted && !decrypted)) throw new AuthenticationFailure();
    }
    /** Types that legitimately carry binary data and may exceed the 16 KiB text bound. */
    private static boolean largeType(String type) { return "attachment_part".equals(type) || "mailbox_file_part".equals(type); }
    public byte[] seal(JSONObject payload, String sender, String recipient) throws IOException {
        int version=payload == null ? 0 : payload.optInt("v",0);
        validate(payload, sender, recipient, payload == null ? null : payload.optString("conversation", null), payload == null ? null : new HashSet<>(Arrays.asList(payload.optString("type", ""))),version);
        byte[] data = payload.toString().getBytes(StandardCharsets.UTF_8);
        if (data.length > MAX_MESSAGE || (!largeType(payload.optString("type")) && data.length > 16384)) throw failure();
        usable(sender); usable(recipient);
        return runSensitive(data, MAX_CIPHER, "--trust-model", "always", "--local-user", sender, "--recipient", recipient, "--sign", "--encrypt").stdout;
    }
    public JSONObject open(byte[] ciphertext, String expectedSender, String expectedRecipient, String conversation, Set<String> allowedTypes) throws IOException {
        return open(ciphertext,expectedSender,expectedRecipient,conversation,allowedTypes,1);
    }
    public JSONObject open(byte[] ciphertext, String expectedSender, String expectedRecipient, String conversation, Set<String> allowedTypes, int expectedVersion) throws IOException {
        // Decrypting old ciphertext does not make GnuPG reject a revoked or
        // expired recipient primary key, so always check that key afresh.
        usable(expectedSender); usableFresh(expectedRecipient);
        if (ciphertext == null || ciphertext.length == 0 || ciphertext.length > MAX_CIPHER) throw failure();
        byte[] secret=passphrase;
        GpgEngine.Result r = secret==null ? engine.run(Arrays.asList("--decrypt"), ciphertext, MAX_MESSAGE)
                : engine.runWithPassphrase(Arrays.asList("--decrypt"), ciphertext, MAX_MESSAGE,secret);
        return validateOpened(r,expectedSender,expectedRecipient,conversation,allowedTypes,expectedVersion);
    }

    /** Verify an invitation join without importing an untrusted peer into the
     * relationship keyring. Only public keys enter the temporary keybox; the
     * recipient's secret key remains in the existing GnuPG home and agent. */
    JSONObject openUnpinnedJoin(byte[] ciphertext, byte[] peerKey, String peer, String local,
                                String conversation, File privateDirectory) throws IOException {
        return openUnpinnedJoin(ciphertext,peerKey,peer,local,conversation,privateDirectory,1);
    }
    JSONObject openUnpinnedJoin(byte[] ciphertext, byte[] peerKey, String peer, String local,
                                String conversation, File privateDirectory, int expectedVersion) throws IOException {
        if (privateDirectory == null || ciphertext == null || ciphertext.length == 0 || ciphertext.length > MAX_CIPHER)
            throw failure();
        if (!fingerprint(peer).equals(inspectPublic(peerKey))) throw failure();
        usableFresh(local);
        byte[] ownPublic=exportPublic(local);
        JOIN_TEMP_LOCK.readLock().lock();
        java.nio.file.Path dir=null;
        try {
            dir=java.nio.file.Files.createTempDirectory(privateDirectory.toPath(), "join-keybox-");
            String ring=dir.resolve("public.kbx").toAbsolutePath().toString();
            List<String> options=Arrays.asList("--no-default-keyring", "--keyring", ring,
                "--trustdb-name",dir.resolve("trustdb.gpg").toAbsolutePath().toString());
            List<String> command=new ArrayList<>(options); command.add("--import");
            if (engine.run(command, ownPublic, 65536).exitCode != 0 || engine.run(command, peerKey, 65536).exitCode != 0)
                throw failure();
            command=new ArrayList<>(options); command.add("--decrypt");
            byte[] secret=passphrase;
            GpgEngine.Result result=secret==null ? engine.run(command,ciphertext,MAX_MESSAGE)
                    : engine.runWithPassphrase(command,ciphertext,MAX_MESSAGE,secret);
            return validateOpened(result,peer,local,conversation,java.util.Collections.singleton("join"),expectedVersion);
        } finally {
            try { if(dir!=null) deleteJoinDirectory(dir); }
            finally { JOIN_TEMP_LOCK.readLock().unlock(); }
        }
    }
    /** Sign and encrypt a join rejection without importing the candidate's key
     * into the relationship keyring. The temporary keybox contains public keys
     * only; GnuPG accesses the existing secret key through its normal agent. */
    byte[] sealUnpinnedJoinReply(JSONObject payload, String local, String peer, byte[] peerKey,
                                  File privateDirectory) throws IOException {
        if (privateDirectory == null || payload == null) throw failure();
        int version = payload.optInt("v", 0);
        validate(payload, local, peer, payload.optString("conversation", null),
                java.util.Collections.singleton("join_rejected"), version);
        byte[] data = payload.toString().getBytes(StandardCharsets.UTF_8);
        if (data.length > 16384 || !fingerprint(peer).equals(inspectPublic(peerKey))) throw failure();
        usableFresh(local);
        byte[] ownPublic = exportPublic(local);
        JOIN_TEMP_LOCK.readLock().lock();
        java.nio.file.Path dir = null;
        try {
            dir = java.nio.file.Files.createTempDirectory(privateDirectory.toPath(), "join-keybox-");
            List<String> options = Arrays.asList("--no-default-keyring", "--keyring",
                    dir.resolve("public.kbx").toAbsolutePath().toString(), "--trustdb-name",
                    dir.resolve("trustdb.gpg").toAbsolutePath().toString());
            List<String> command = new ArrayList<>(options);
            command.add("--import");
            if (engine.run(command, ownPublic, 65536).exitCode != 0 || engine.run(command, peerKey, 65536).exitCode != 0)
                throw failure();
            command = new ArrayList<>(options);
            command.addAll(Arrays.asList("--trust-model", "always", "--local-user", local,
                    "--recipient", peer, "--sign", "--encrypt"));
            byte[] secret = passphrase;
            GpgEngine.Result result = secret == null ? engine.run(command, data, MAX_CIPHER)
                    : engine.runWithPassphrase(command, data, MAX_CIPHER, secret);
            if (result.exitCode != 0 || result.stdout.length == 0) throw failure();
            return result.stdout;
        } finally {
            try { if (dir != null) deleteJoinDirectory(dir); }
            finally { JOIN_TEMP_LOCK.readLock().unlock(); }
        }
    }
    private JSONObject validateOpened(GpgEngine.Result r, String expectedSender, String expectedRecipient,
                                      String conversation, Set<String> allowedTypes, int expectedVersion) throws IOException {
        if (r.exitCode != 0) {
            if (rejectedInput(r)) throw new AuthenticationFailure();
            throw failure();
        }
        try {
            validateSignature(r, expectedSender, true);
            String raw = decodeUtf8(r.stdout);
            validateJson(raw);
            JSONObject payload = new JSONObject(raw);
            if (!largeType(payload.optString("type")) && r.stdout.length > 16384) throw failure();
            validate(payload, expectedSender, expectedRecipient, conversation, allowedTypes,expectedVersion);
            return payload;
        } catch (Exception invalid) { throw new AuthenticationFailure(); }
    }
    private static void validate(JSONObject value, String sender, String recipient, String conversation, Set<String> types, int expectedVersion) throws IOException {
        fingerprint(sender); fingerprint(recipient);
        if ((expectedVersion!=1 && expectedVersion!=2 && expectedVersion!=3) || value == null || !(value.opt("v") instanceof Integer) || value.optInt("v", 0) != expectedVersion ||
            conversation == null || !conversation.matches("[0-9a-f]{64}") || !conversation.equals(value.optString("conversation")) ||
            !sender.equals(value.optString("sender")) || !recipient.equals(value.optString("recipient")) ||
            types == null || !types.contains(value.optString("type")) || !value.optString("id").matches("[0-9a-f]{64}")) throw failure();
    }
    private static String decodeUtf8(byte[] input) throws IOException {
        try { return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(input)).toString(); }
        catch (java.nio.charset.CharacterCodingException e) { throw failure(); }
    }
    private static void validateJson(String raw) throws IOException {
        try (JsonReader r = new JsonReader(new StringReader(raw))) {
            r.setLenient(false); checkJsonValue(r, 0); if (r.peek() != JsonToken.END_DOCUMENT) throw failure();
        } catch (IllegalStateException e) { throw failure(); }
    }
    private static void checkJsonValue(JsonReader reader, int depth) throws IOException {
        if (depth > 16) throw failure();
        JsonToken token = reader.peek();
        if (token == JsonToken.BEGIN_OBJECT) {
            reader.beginObject(); Set<String> names = new HashSet<>();
            while (reader.hasNext()) { if (!names.add(reader.nextName())) throw failure(); checkJsonValue(reader, depth + 1); }
            reader.endObject();
        } else if (token == JsonToken.BEGIN_ARRAY) {
            reader.beginArray(); while (reader.hasNext()) checkJsonValue(reader, depth + 1); reader.endArray();
        } else if (token == JsonToken.STRING || token == JsonToken.NUMBER) reader.nextString();
        else if (token == JsonToken.BOOLEAN) reader.nextBoolean();
        else if (token == JsonToken.NULL) reader.nextNull();
        else throw failure();
    }
}
