package one.gentoober.privmsg;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/** Onion v3 syntax and, when available, SHA3-256 checksum validation. */
final class OnionAddress {
    private static final String ALPHABET = "abcdefghijklmnopqrstuvwxyz234567";
    private static final byte[] PREFIX = ".onion checksum".getBytes(StandardCharsets.US_ASCII);
    private OnionAddress() { }
    interface DigestSource { MessageDigest create() throws NoSuchAlgorithmException; }

    static boolean valid(String host) {
        return valid(host, () -> MessageDigest.getInstance("SHA3-256"));
    }

    static boolean valid(String host, DigestSource source) {
        if (host == null || !host.matches("[a-z2-7]{55}d\\.onion")) return false;
        final MessageDigest digest;
        try { digest = source.create(); }
        catch (NoSuchAlgorithmException unavailable) {
            // SHA3 is not guaranteed on all Android versions/providers. Tor
            // itself checks the v3 checksum before using the destination.
            return true;
        }
        // A broken provider is not treated like an absent one.
        try { return validWithDigest(host, digest); }
        catch (RuntimeException brokenProvider) { return false; }
    }

    static boolean validWithDigest(String host, MessageDigest digest) {
        if (host == null || digest == null || !host.matches("[a-z2-7]{55}d\\.onion")) return false;
        byte[] raw = new byte[35];
        int accumulator = 0, bits = 0, offset = 0;
        for (int i = 0; i < 56; i++) {
            int value = ALPHABET.indexOf(host.charAt(i));
            if (value < 0) return false;
            accumulator = (accumulator << 5) | value;
            bits += 5;
            if (bits >= 8) {
                bits -= 8;
                raw[offset++] = (byte) (accumulator >>> bits);
            }
        }
        if (offset != raw.length || raw[34] != 3) return false;
        digest.update(PREFIX);
        digest.update(raw, 0, 32);
        digest.update((byte) 3);
        byte[] checksum = digest.digest();
        return checksum.length >= 2 && checksum[0] == raw[32] && checksum[1] == raw[33];
    }
}
