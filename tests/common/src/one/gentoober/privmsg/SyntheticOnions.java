package one.gentoober.privmsg;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/** Deterministic syntactically correct onion names for isolated host fixtures. */
final class SyntheticOnions {
    static String create(int number) {
        try { return generate(number); }
        catch (java.security.NoSuchAlgorithmException unavailable) { throw new AssertionError(unavailable); }
    }
    private static String generate(int number) throws java.security.NoSuchAlgorithmException {
        byte[] key = MessageDigest.getInstance("SHA-256").digest(("privmsg-test-" + number).getBytes(StandardCharsets.US_ASCII));
        MessageDigest sha3 = MessageDigest.getInstance("SHA3-256");
        sha3.update(".onion checksum".getBytes(StandardCharsets.US_ASCII)); sha3.update(key); sha3.update((byte) 3);
        byte[] checksum = sha3.digest(), encoded = new byte[35];
        System.arraycopy(key, 0, encoded, 0, 32); encoded[32] = checksum[0]; encoded[33] = checksum[1]; encoded[34] = 3;
        String alphabet = "abcdefghijklmnopqrstuvwxyz234567"; StringBuilder result = new StringBuilder();
        int bits = 0, value = 0;
        for (byte b : encoded) {
            value = (value << 8) | (b & 255); bits += 8;
            while (bits >= 5) { bits -= 5; result.append(alphabet.charAt((value >>> bits) & 31)); }
        }
        if (bits != 0) throw new AssertionError("unexpected base32 padding");
        return result.append(".onion").toString();
    }
}
