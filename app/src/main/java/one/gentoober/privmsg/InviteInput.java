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
    static boolean looksComplete(String invite) {
        if (invite == null || !(invite.startsWith("privmsg1:") || invite.startsWith("privmsg2:") || invite.startsWith("privmsg3:")) || invite.length() > 180000) return false;
        try {
            JSONObject wrapper = new JSONObject(new String(decode(invite.substring(9)), StandardCharsets.UTF_8));
            return decode(wrapper.getString("public_key")).length > 0 && decode(wrapper.getString("signed")).length > 0;
        } catch (Exception ignored) { return false; }
    }
    private InviteInput() { }
}
