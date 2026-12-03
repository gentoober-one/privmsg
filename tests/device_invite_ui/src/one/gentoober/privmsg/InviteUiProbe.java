package one.gentoober.privmsg;

import android.app.Instrumentation;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

public final class InviteUiProbe extends Instrumentation {
    @Override public void onCreate(Bundle args) { super.onCreate(args); start(); }
    private AccessibilityNodeInfo root() { return getUiAutomation().getRootInActiveWindow(); }
    private AccessibilityNodeInfo find(AccessibilityNodeInfo node, String text, boolean hint) {
        if (node == null) return null;
        CharSequence value = hint ? node.getHintText() : node.getText();
        if (value != null && text.equalsIgnoreCase(value.toString())) return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo found = find(node.getChild(i), text, hint);
            if (found != null) return found;
        }
        return null;
    }
    private AccessibilityNodeInfo waitNode(String text, boolean hint) throws Exception {
        long until = SystemClock.uptimeMillis() + 12000;
        do { AccessibilityNodeInfo n = find(root(), text, hint); if (n != null) return n; SystemClock.sleep(250); } while (SystemClock.uptimeMillis() < until);
        throw new Exception("missing expected UI element: " + text);
    }
    private void click(String text) throws Exception {
        AccessibilityNodeInfo n = waitNode(text, false);
        if (!n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) throw new Exception("click failed");
    }
    private void set(String hint, String value) throws Exception {
        AccessibilityNodeInfo n = waitNode(hint, true);
        Bundle b = new Bundle(); b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value);
        if (!n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b)) throw new Exception("set text failed");
    }
    private void assertText(String value) throws Exception { waitNode(value, false); }
    private void summarize(AccessibilityNodeInfo node, StringBuilder out) {
        if (node == null) return;
        CharSequence value = node.getText();
        if (value != null && value.length() < 45) out.append("[").append(value).append("]");
        for (int i = 0; i < node.getChildCount(); i++) summarize(node.getChild(i), out);
    }
    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            Intent intent = new Intent(getTargetContext(), MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivitySync(intent);
            click("Aceitar convite");
            set("Apelido para este contato", "TesteSintetico");
            set("Cole o convite recebido", "privmsg1:incompleto");
            click("Aceitar");
            waitNode("Convite incompleto ou inválido", false);
            if (BackendProvider.acceptCalls != 0) throw new Exception("malformed invite reached backend");
            click("OK");
            assertText("TesteSintetico"); assertText("privmsg1:incompleto");
            String wrapper = "{\"public_key\":\"AQ==\",\"signed\":\"AQ==\"}";
            String invite = "privmsg1:" + Base64.getUrlEncoder().encodeToString(wrapper.getBytes(StandardCharsets.UTF_8));
            set("Cole o convite recebido", invite);
            click("Aceitar");
            waitNode("Não foi possível concluir", false);
            click("OK");
            assertText("TesteSintetico"); assertText(invite);
            click("Aceitar");
            waitNode("Aceitar convite", false);
            if (BackendProvider.acceptCalls != 2) throw new Exception("retry did not reach backend");
            if (!"accept_invite".equals(BackendProvider.lastAction)) throw new Exception("legacy invite used wrong action");
            click("Criar convite");
            click("Convite com acesso restrito (experimental)");
            click("Cancelar");
            click("Aceitar convite");
            set("Apelido para este contato", "ContatoV2");
            set("Cole o convite recebido", "privmsg2:" + Base64.getUrlEncoder().encodeToString(wrapper.getBytes(StandardCharsets.UTF_8)));
            click("Aceitar");
            long deadline=SystemClock.uptimeMillis()+12000;
            while(BackendProvider.acceptCalls<3 && SystemClock.uptimeMillis()<deadline) SystemClock.sleep(100);
            waitNode("Aceitar convite", false);
            if (BackendProvider.acceptCalls != 3 || !"accept_invite_v2".equals(BackendProvider.lastAction)) throw new Exception("v2 invite used wrong action");
            result.putString("result", "PASS: invite errors, retry, v1/v2 routing and restricted option");
            finish(0, result);
        } catch (Throwable ex) {
            StringBuilder summary = new StringBuilder(); summarize(root(), summary);
            result.putString("error", ex.getClass().getSimpleName() + ": " + ex.getMessage() + " visible=" + summary);
            finish(1, result);
        }
    }
}
