package one.gentoober.privmsg;

import android.app.Instrumentation;
import android.content.Intent;
import android.content.ClipData;
import android.content.ClipDescription;
import android.graphics.Bitmap;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.common.HybridBinarizer;

public final class InviteUiProbe extends Instrumentation {
    private static final String ACCEPT_ERROR = "Não foi possível aceitar o convite. Verifique se ele foi copiado por inteiro, se ainda é válido e se o Tor está disponível.";
    private static final String NICKNAME = "Como você aparecerá para o contato";
    private static final String CHAT_NAME = "Como o contato aparecerá para você";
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
        AccessibilityNodeInfo node = waitNode(text, false);
        while (node != null) {
            if (node.isClickable() && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return;
            node = node.getParent();
        }
        throw new Exception("click failed: " + text);
    }
    private void set(String hint, String value) throws Exception {
        AccessibilityNodeInfo n = waitNode(hint, true);
        Bundle b = new Bundle(); b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value);
        if (!n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b)) throw new Exception("set text failed");
    }
    private void assertText(String value) throws Exception { waitNode(value, false); }
    private AccessibilityNodeInfo findDescription(AccessibilityNodeInfo node, String description) {
        if(node==null) return null;
        if(description.contentEquals(node.getContentDescription()==null?"":node.getContentDescription())) return node;
        for(int i=0;i<node.getChildCount();i++) { AccessibilityNodeInfo result=findDescription(node.getChild(i),description); if(result!=null)return result; }
        return null;
    }
    private void waitDescription(String description) throws Exception {
        long until=SystemClock.uptimeMillis()+12000;
        while(SystemClock.uptimeMillis()<until) { if(findDescription(root(),description)!=null)return;SystemClock.sleep(200); }
        throw new Exception("missing QR view");
    }
    private void openInviteMenu(String option) throws Exception {
        String description = "Criar ou aceitar convite";
        waitDescription(description);
        AccessibilityNodeInfo button = findDescription(root(), description);
        if (button == null || !button.performAction(AccessibilityNodeInfo.ACTION_CLICK)) throw new Exception("invite menu click failed");
        click(option);
    }
    private void testQr(String invite) throws Exception {
        Bitmap bitmap=InviteQr.encode(invite);
        int width=bitmap.getWidth(),height=bitmap.getHeight();int[] pixels=new int[width*height];
        bitmap.getPixels(pixels,0,width,0,0,width,height);
        String recovered=new MultiFormatReader().decode(new BinaryBitmap(new HybridBinarizer(new RGBLuminanceSource(width,height,pixels)))).getText();
        bitmap.recycle();
        if(!invite.equals(recovered))throw new Exception("QR roundtrip mismatch");
    }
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
            openInviteMenu("Aceitar convite");
            set(NICKNAME, "TesteSintetico");
            set("Cole o convite recebido", "privmsg1:incompleto");
            click("Aceitar");
            waitNode("Convite incompleto ou inválido", false);
            if (BackendProvider.acceptCalls != 0) throw new Exception("malformed invite reached backend");
            click("OK");
            assertText("TesteSintetico"); assertText("privmsg1:incompleto");
            String wrapper = "{\"public_key\":\"AQ==\",\"signed\":\"AQ==\"}";
            String invite = "privmsg1:" + Base64.getUrlEncoder().encodeToString(wrapper.getBytes(StandardCharsets.UTF_8));
            set("Cole o convite recebido", invite);
            String[][] errors = {
                {"Convite já adicionado", "Este convite já foi aceito neste aparelho. Abra a conversa existente."},
                {"Convite já encerrado", "A conversa deste convite já foi encerrada neste aparelho. Peça um novo convite."},
                {"Convite expirado", "Este convite passou do prazo de validade. Peça um novo convite."},
                {"Convite inválido", "Confira se o convite foi copiado por inteiro ou peça um novo."},
                {"Limite de conversas", "Encerre uma conversa para adicionar outra."}
            };
            for (String[] error : errors) {
                click("Aceitar");
                waitNode(error[0], false);
                assertText(error[1]);
                click("OK");
                assertText("TesteSintetico"); assertText(invite);
            }
            click("Aceitar");
            waitDescription("Criar ou aceitar convite");
            if (BackendProvider.acceptCalls != 6) throw new Exception("retry did not reach backend");
            if (!"accept_invite".equals(BackendProvider.lastAction)) throw new Exception("legacy invite used wrong action");
            if (!"TesteSintetico".equals(BackendProvider.acceptRequest.optString("nickname")) || BackendProvider.acceptRequest.has("alias"))
                throw new Exception("accept modified the chat name or lost its own nickname");
            openInviteMenu("Criar convite");
            click("Convite com acesso restrito (experimental)");
            click("Cancelar");
            openInviteMenu("Aceitar convite");
            set(NICKNAME, "Nome que deve ficar no aparelho");
            click("Usar apelido aleatório");
            set("Cole o convite recebido", "privmsg2:" + Base64.getUrlEncoder().encodeToString(wrapper.getBytes(StandardCharsets.UTF_8)));
            click("Aceitar");
            waitNode("Não foi possível concluir", false);
            assertText(ACCEPT_ERROR);
            click("OK");
            click("Aceitar");
            waitDescription("Criar ou aceitar convite");
            if (BackendProvider.acceptCalls != 8 || !"accept_invite_v2".equals(BackendProvider.lastAction)) throw new Exception("v2 invite used wrong action");
            if (!BackendProvider.acceptRequest.optBoolean("anonymous") || BackendProvider.acceptRequest.has("nickname"))
                throw new Exception("anonymous accept sent the typed nickname");
            String v1=BackendProvider.syntheticInvite("privmsg1:"), v2=BackendProvider.syntheticInvite("privmsg2:");
            testQr(v1);testQr(v2);
            try { InviteQr.encode(v1+v1+v1);throw new Exception("oversized QR accepted"); }
            catch(com.google.zxing.WriterException expected) { }
            ClipData clip=MainActivity.inviteClip(v2);
            if(!v2.contentEquals(clip.getItemAt(0).getText()))throw new Exception("clipboard payload mismatch");
            if(Build.VERSION.SDK_INT>=33 && (clip.getDescription().getExtras()==null || !clip.getDescription().getExtras().getBoolean(ClipDescription.EXTRA_IS_SENSITIVE)))
                throw new Exception("sensitive clipboard flag missing");
            openInviteMenu("Criar convite");assertText("Nome do chat");assertText("Apelido");
            set(CHAT_NAME,"Pompom");set(NICKNAME,"ContatoParaQR");click("Criar");
            waitNode("Convite privado",false);
            if (!"Pompom".equals(BackendProvider.createRequest.optString("alias")) || !"ContatoParaQR".equals(BackendProvider.createRequest.optString("nickname")))
                throw new Exception("create mixed up the chat name and nickname");
            click("Mostrar QR");waitDescription("QR do convite privado");
            click("Voltar");waitNode("Convite privado",false);click("Mostrar QR");waitDescription("QR do convite privado");click("Fechar");
            BackendProvider.oversized=true;
            openInviteMenu("Criar convite");set(CHAT_NAME,"ConviteGrande");click("Usar apelido aleatório");click("Criar");
            waitNode("Convite privado",false);click("Mostrar QR");waitNode("QR indisponível",false);
            waitNode("Copiar",false);waitNode("Compartilhar",false);
            getUiAutomation().performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK);
            result.putString("result", "PASS: chat name and nickname, anonymous accept, invite retry, v1/v2 routing, QR and sensitive clipboard metadata");
            finish(0, result);
        } catch (Throwable ex) {
            StringBuilder summary = new StringBuilder(); summarize(root(), summary);
            result.putString("error", ex.getClass().getSimpleName() + ": " + ex.getMessage() + " visible=" + summary);
            finish(1, result);
        }
    }
}
