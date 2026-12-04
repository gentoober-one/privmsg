package one.gentoober.privmsg;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

/** Checks outer invitation syntax only; authenticity belongs to the backend. */
public final class InviteInputTest {
    private static String wrap(String prefix, String json) {
        return prefix + Base64.getUrlEncoder().withoutPadding().encodeToString(json.getBytes(StandardCharsets.UTF_8));
    }
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
    public static void main(String[] args) {
        String valid = "{\"public_key\":\"AQ==\",\"signed\":\"AQ==\"}";
        for (String prefix : new String[] {"privmsg1:","privmsg2:","privmsg3:"}) {
            check(InviteInput.looksComplete(wrap(prefix,valid)), prefix + " valid wrapper rejected");
            check(!InviteInput.looksComplete(prefix + "incompleto"), prefix + " malformed input accepted");
            check(!InviteInput.looksComplete(wrap(prefix,"{\"public_key\":\"\",\"signed\":\"AQ==\"}")), prefix + " empty key accepted");
            check(!InviteInput.looksComplete(wrap(prefix,"{\"public_key\":\"AQ==\"}")), prefix + " missing signature accepted");
        }
        check(!InviteInput.looksComplete(wrap("privmsg4:",valid)), "unknown version accepted");
        check(!InviteInput.looksComplete(null), "null accepted");
        check(!InviteInput.looksComplete("privmsg3:" + new String(new char[180000]).replace('\0','A')), "oversized input accepted");
        System.out.println("PASS: convites v1/v2/v3, codificação externa e rejeição de dados inválidos");
    }
}
