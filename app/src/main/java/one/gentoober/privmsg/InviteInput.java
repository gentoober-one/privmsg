package one.gentoober.privmsg;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import org.json.JSONObject;

/** Checks only the outer encoding to give useful feedback before attempting Tor.
 * The backend still performs all signature, identity and expiry checks. */
final class InviteInput {
    private static byte[] decode(String text) {
        if (text.isEmpty() || !text.matches("[A-Za-z0-9_-]+={0,2}")) throw new IllegalArgumentException();
        return Base64.getUrlDecoder().decode(text);
    }
    private static final java.util.regex.Pattern EMBEDDED =
            java.util.regex.Pattern.compile("privmsg[123]:[A-Za-z0-9_-]+={0,2}");

    /** Recovers an invitation as pasted from other apps: removes line breaks,
     * spaces and invisible formatting characters (zero-width space, BOM,
     * word joiner, bidi marks) that messengers and e-mail insert into long
     * text, and drops surrounding text such as quotes or a trailing period.
     * Returns the input unchanged when no invitation is found. */
    static String normalize(String raw) {
        if (raw == null) return null;
        if (raw.length() > 400000) return raw;
        StringBuilder visible = new StringBuilder(raw.length()), compact = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); ) {
            int cp = raw.codePointAt(i); i += Character.charCount(cp);
            if (Character.getType(cp) == Character.FORMAT) continue;
            visible.appendCodePoint(cp);
            if (!Character.isWhitespace(cp) && !Character.isSpaceChar(cp)) compact.appendCodePoint(cp);
        }
        // Prefer the token as written: joining lines could glue a following
        // word onto an unpadded invitation. Fall back to the joined text for
        // invitations that were wrapped across lines.
        java.util.regex.Matcher match = EMBEDDED.matcher(visible);
        if (match.find() && looksComplete(match.group())) return match.group();
        match = EMBEDDED.matcher(compact);
        while (match.find()) {
            String recovered = trimJoinedSuffix(match.group());
            if (looksComplete(recovered)) return recovered;
        }
        match = EMBEDDED.matcher(compact);
        return match.find() ? match.group() : raw.trim();
    }
    /** Clean a pasted complete invitation without changing partially typed text. */
    static String normalizeInsertion(String raw, int inserted) {
        if (raw == null || inserted <= 1) return raw;
        String normalized = normalize(raw);
        return looksComplete(normalized) ? normalized : raw;
    }
    // After joining wrapped lines, ordinary text after an unpadded invitation
    // may look like more base64. Locate the end of the encoded JSON object in
    // a single pass, respecting braces inside strings, before checking it.
    private static String trimJoinedSuffix(String candidate) {
        try {
            String encoded = candidate.substring(9);
            String decodable = encoded;
            if (decodable.indexOf('=') < 0 && decodable.length() % 4 == 1)
                decodable = decodable.substring(0, decodable.length() - 1);
            byte[] data = decode(decodable);
            int depth = 0; boolean quoted = false, escape = false, started = false;
            for (int i = 0; i < data.length; i++) {
                int ch = data[i] & 255;
                if (quoted) {
                    if (escape) escape = false;
                    else if (ch == '\\') escape = true;
                    else if (ch == '"') quoted = false;
                } else if (ch == '"') quoted = true;
                else if (ch == '{' || ch == '[') { depth++; started = true; }
                else if (ch == '}' || ch == ']') {
                    if (--depth == 0 && started) {
                        int end = ((i + 1) * 8 + 5) / 6;
                        while (end < encoded.length() && encoded.charAt(end) == '=') end++;
                        return candidate.substring(0, 9 + end);
                    }
                }
            }
        } catch (RuntimeException ignored) { }
        return candidate;
    }
    static boolean looksComplete(String invite) {
        if (invite == null || !(invite.startsWith("privmsg1:") || invite.startsWith("privmsg2:") || invite.startsWith("privmsg3:")) || invite.length() > 180000) return false;
        try {
            JSONObject wrapper = new JSONObject(new String(decode(invite.substring(9)), StandardCharsets.UTF_8));
            return decode(wrapper.getString("public_key")).length > 0 && decode(wrapper.getString("signed")).length > 0;
        } catch (Exception ignored) { return false; }
    }
    private InviteInput() { }
}
