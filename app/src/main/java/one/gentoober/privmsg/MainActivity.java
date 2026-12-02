package one.gentoober.privmsg;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Interface do aplicativo. Nenhuma decisão de confiança é tomada pela interface. */
public final class MainActivity extends Activity {
    private static final int BG = Color.rgb(14, 20, 32);
    private static final int FG = Color.rgb(239, 244, 252);
    private static final int MUTED = Color.rgb(188, 202, 222);
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private PrivmsgBackend backend;
    private LinearLayout root, messages;
    private TextView stateLabel;
    private Button sendButton, verifyButton;
    private EditText composer;
    private String conversation;
    private JSONObject currentConversation;
    private boolean destroyed, inFlightPoll;
    private ProgressDialog progress;

    private interface Result { void accept(JSONObject value); }
    private JSONObject args(String key, Object value) {
        JSONObject result = new JSONObject();
        try { result.put(key, value); } catch (Exception ignored) { }
        return result;
    }
    private void call(String action, JSONObject input, Result callback, boolean quiet) {
        if (!quiet) {
            String detail = action.equals("create_invite") || action.equals("accept_invite")
                    ? "Preparando a relação e conectando ao Tor. Pode levar alguns minutos."
                    : "Aguarde um instante…";
            progress = new ProgressDialog(this);
            progress.setMessage(detail);
            progress.setIndeterminate(true);
            progress.setCancelable(false);
            progress.show();
        }
        worker.execute(() -> {
            JSONObject result = null;
            try { result = backend.call(action, input); } catch (Exception ignored) { }
            final JSONObject value = result;
            main.post(() -> {
                if (!quiet && progress != null) { progress.dismiss(); progress = null; }
                if (destroyed) return;
                if (value == null || !value.optBoolean("ok", false)) {
                    if (!quiet) alert("Não foi possível concluir", "Verifique a conexão e tente novamente. Os detalhes não foram registrados no aplicativo.");
                    callback.accept(null);
                } else callback.accept(value);
            });
        });
    }
    private final Runnable poll = new Runnable() {
        @Override public void run() {
            if (destroyed) return;
            if (!inFlightPoll) {
                inFlightPoll = true;
                final String id = conversation;
                if (id == null) {
                    call("status", new JSONObject(), value -> {
                        inFlightPoll = false;
                        if (conversation == null && value != null) renderHome(value);
                    }, true);
                } else {
                    call("get_conversation", args("relation", id), value -> {
                        inFlightPoll = false;
                        if (id.equals(conversation) && value != null) updateConversation(value);
                    }, true);
                }
            }
            main.postDelayed(this, 5000);
        }
    };
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        backend = BackendProvider.create(getApplicationContext());
        showLoading();
        loadHome();
    }
    @Override public void onResume() { super.onResume(); main.removeCallbacks(poll); main.postDelayed(poll, 5000); }
    @Override public void onPause() { main.removeCallbacks(poll); super.onPause(); }
    @Override public void onDestroy() { destroyed = true; if (progress != null) { progress.dismiss(); progress = null; } main.removeCallbacksAndMessages(null); worker.shutdownNow(); super.onDestroy(); }
    @Override public void onBackPressed() {
        if (conversation != null) { conversation = null; loadHome(); } else super.onBackPressed();
    }
    private int dp(int n) { return (int) (n * getResources().getDisplayMetrics().density + .5f); }
    private TextView text(String value, int size, int color, boolean bold) {
        TextView result = new TextView(this); result.setText(value); result.setTextSize(size); result.setTextColor(color);
        if (bold) result.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return result;
    }
    private void frame(String heading, String detail) {
        ScrollView scroll = new ScrollView(this); scroll.setFillViewport(true); scroll.setBackgroundColor(BG);
        root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL); root.setPadding(dp(22), dp(24), dp(22), dp(24));
        scroll.addView(root); setContentView(scroll);
        TextView top = text("PRIVMSG", 12, Color.rgb(140, 194, 255), true); root.addView(top);
        TextView title = text(heading, 27, FG, true); title.setPadding(0, dp(10), 0, dp(5)); root.addView(title);
        if (detail != null) { TextView subtitle = text(detail, 15, MUTED, false); subtitle.setPadding(0, 0, 0, dp(20)); root.addView(subtitle); }
    }
    private Button button(String label, Runnable action) {
        Button result = new Button(this); result.setText(label); result.setAllCaps(false); result.setOnClickListener(v -> action.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2); lp.setMargins(0, dp(5), 0, dp(5)); root.addView(result, lp); return result;
    }
    private EditText input(String hint) {
        EditText e = new EditText(this); e.setHint(hint); e.setSingleLine(true); e.setTextColor(FG); e.setHintTextColor(MUTED);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        if (Build.VERSION.SDK_INT >= 26) e.setImportantForAutofill(EditText.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        return e;
    }
    private void alert(String title, String description) { new AlertDialog.Builder(this).setTitle(title).setMessage(description).setPositiveButton("OK", null).show(); }
    private void showLoading() { frame("Carregando", "Abrindo seu perfil privado…"); }
    private void loadHome() { call("status", new JSONObject(), value -> {
        if (conversation != null) return;
        if (value != null) renderHome(value);
        else { frame("Perfil indisponível", "Não foi possível abrir o estado privado."); button("Tentar novamente", this::loadHome); }
    }, false); }
    private void renderHome(JSONObject status) {
        if (!status.optBoolean("profile", false)) {
            frame("Seu perfil privado", "Não é necessário informar telefone, e-mail ou nome civil.");
            button("Criar perfil", () -> call("create_profile", new JSONObject(), value -> { if (value != null) loadHome(); }, false));
            return;
        }
        frame("Conversas", "Um contato por vez. Mantenha o aplicativo aberto para enviar e receber mensagens.");
        button("Criar convite", this::createInvite);
        button("Aceitar convite", this::acceptInvite);
        TextView label = text("Seus contatos", 17, FG, true); label.setPadding(0, dp(18), 0, dp(8)); root.addView(label);
        JSONArray contacts = status.optJSONArray("contacts");
        if (contacts == null || contacts.length() == 0) { root.addView(text("Nenhuma conversa ainda.", 15, MUTED, false)); return; }
        for (int i = 0; i < contacts.length(); i++) {
            JSONObject item = contacts.optJSONObject(i); if (item == null) continue;
            final String id = item.optString("id", "");
            if (id.isEmpty()) continue;
            String alias = item.optString("alias", "Contato");
            String state = displayState(item.optString("state", "pending"));
            button(alias + "  ·  " + state, () -> openConversation(id));
        }
    }
    private void createInvite() {
        final EditText alias = input("Apelido para este contato");
        new AlertDialog.Builder(this).setTitle("Criar convite").setMessage("O apelido fica apenas neste aparelho. Compartilhe o convite por um canal privado.").setView(alias)
            .setNegativeButton("Cancelar", null).setPositiveButton("Criar", (d, w) -> {
                String name = alias.getText().toString().trim();
                if (name.isEmpty()) { alert("Apelido necessário", "Escolha um apelido local para identificar o contato."); return; }
                call("create_invite", args("alias", name), result -> {
                    if (result == null) return;
                    String invite = result.optString("invite", "");
                    if (invite.isEmpty()) { alert("Convite indisponível", "Não foi possível criar o convite."); return; }
                    Intent share = new Intent(Intent.ACTION_SEND); share.setType("text/plain"); share.putExtra(Intent.EXTRA_TEXT, invite);
                    startActivity(Intent.createChooser(share, "Compartilhar convite privado"));
                    loadHome();
                }, false);
            }).show();
    }
    private void acceptInvite() {
        LinearLayout fields = new LinearLayout(this); fields.setPadding(dp(20), 0, dp(20), 0); fields.setOrientation(LinearLayout.VERTICAL);
        final EditText alias = input("Apelido para este contato");
        final EditText invitation = input("Cole o convite recebido"); fields.addView(alias); fields.addView(invitation);
        new AlertDialog.Builder(this).setTitle("Aceitar convite").setView(fields).setNegativeButton("Cancelar", null).setPositiveButton("Aceitar", (d, w) -> {
            String name = alias.getText().toString().trim(), code = invitation.getText().toString().trim();
            if (name.isEmpty() || code.isEmpty()) { alert("Dados incompletos", "Informe um apelido e o convite recebido."); return; }
            JSONObject request = args("alias", name); try { request.put("invite", code); } catch (Exception ignored) { }
            call("accept_invite", request, result -> {
                if (result == null) return;
                String id = result.optString("relation", ""); if (id.isEmpty()) loadHome(); else openConversation(id);
            }, false);
        }).show();
    }
    private void openConversation(String id) {
        conversation = id;
        currentConversation = null;
        frame("Conversa", "Aguardando conexão");
        stateLabel = text("Pendente de verificação", 15, MUTED, false); root.addView(stateLabel);
        verifyButton = button("Comparar fingerprints", this::verifyConversation);
        verifyButton.setEnabled(false);
        messages = new LinearLayout(this); messages.setOrientation(LinearLayout.VERTICAL); root.addView(messages);
        composer = input("Escreva uma mensagem"); composer.setSingleLine(false);
        composer.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        root.addView(composer);
        sendButton = button("Enviar", () -> {
            String text = composer.getText().toString(); if (text.isEmpty()) return;
            JSONObject request = args("relation", conversation); try { request.put("text", text); } catch (Exception ignored) { }
            String idAtSend = conversation;
            call("send_message", request, result -> {
                if (result != null && idAtSend.equals(conversation)) { composer.setText(""); refreshConversation(); }
            }, false);
        });
        sendButton.setEnabled(false);
        button("Atualizar", this::refreshConversation);
        button("Bloquear contato", () -> confirmRelationAction("Bloquear contato?", "Mensagens desta relação deixarão de ser aceitas.", "block"));
        button("Encerrar relação", () -> confirmRelationAction("Encerrar relação?", "A relação será removida deste aparelho. Para voltar a conversar, crie outro convite e compare as novas chaves.", "end"));
        button("Voltar", () -> { conversation = null; loadHome(); });
        refreshConversation();
    }
    private void confirmRelationAction(String title, String detail, String action) {
        final String id = conversation;
        new AlertDialog.Builder(this).setTitle(title).setMessage(detail).setNegativeButton("Cancelar", null).setPositiveButton("Confirmar", (d, w) -> {
            call(action, args("relation", id), result -> { if (result != null) { conversation = null; loadHome(); } }, false);
        }).show();
    }
    private void refreshConversation() {
        final String id = conversation; if (id == null) return;
        call("get_conversation", args("relation", id), value -> { if (value != null && id.equals(conversation)) updateConversation(value); }, false);
    }
    private void updateConversation(JSONObject value) {
        currentConversation = value;
        boolean confirmed = value.optBoolean("local_verified", false) && value.optBoolean("peer_verified", false);
        String state = value.optString("state", "pending");
        if (state.equals("key_changed") || state.equals("blocked") || state.equals("pending")) confirmed = false;
        stateLabel.setText(state.equals("key_changed")
                ? "Chave alterada. Encerre a relação e crie um novo convite para comparar as novas fingerprints."
                : displayState(state));
        sendButton.setEnabled(confirmed);
        verifyButton.setEnabled(!state.equals("blocked") && !state.equals("key_changed") && !value.optBoolean("local_verified", false));
        messages.removeAllViews();
        JSONArray list = value.optJSONArray("messages");
        if (list != null) for (int i = 0; i < list.length(); i++) {
            JSONObject item = list.optJSONObject(i); if (item == null) continue;
            boolean sent = "out".equals(item.optString("direction"));
            TextView line = text((sent ? "Você" : value.optString("alias", "Contato")) + ": " + item.optString("text", ""), 16, FG, false);
            line.setPadding(dp(8), dp(14), dp(8), dp(2)); messages.addView(line);
            if (sent) {
                TextView delivery = text(displayState(item.optString("delivery", "waiting")), 12, MUTED, false);
                delivery.setGravity(Gravity.END); messages.addView(delivery);
            }
        }
    }
    private void verifyConversation() {
        final JSONObject c = currentConversation; final String id = conversation;
        if (c == null || id == null) return;
        String local = c.optString("local_fingerprint", ""), peer = c.optString("peer_fingerprint", "");
        if (local.isEmpty() || peer.isEmpty()) { alert("Verificação indisponível", "Aguarde a identidade do contato chegar para comparar as fingerprints."); return; }
        new AlertDialog.Builder(this).setTitle("Compare as duas fingerprints")
            .setMessage("Por um canal independente ou pessoalmente, confirme que estes valores são iguais nos dois aparelhos.\n\nSua fingerprint:\n" + local + "\n\nFingerprint do contato:\n" + peer + "\n\nA conversa só será liberada após a confirmação dos dois lados.")
            .setNegativeButton("Ainda não conferi", null).setPositiveButton("Comparei as duas", (d, w) ->
                call("confirm_fingerprints", args("relation", id), result -> { if (result != null && id.equals(conversation)) refreshConversation(); }, false)).show();
    }
    private String displayState(String state) {
        switch (state) {
            case "connected": return "Conectado";
            case "verified": return "Aguardando conexão";
            case "waiting": case "queued": return "Aguardando conexão";
            case "delivered": return "Entregue";
            case "expired": return "Prazo de entrega expirado";
            case "key_changed": return "Chave alterada";
            case "blocked": return "Bloqueado";
            case "awaiting_peer": return "Aguardando confirmação do contato";
            default: return "Pendente de verificação";
        }
    }
}
