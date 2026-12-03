package one.gentoober.privmsg;

import android.Manifest;
import android.app.Activity;
import android.app.NotificationManager;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.Intent;
import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PersistableBundle;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ImageView;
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
    private static final int SENT = Color.rgb(36, 77, 105);
    private static final int RECEIVED = Color.rgb(54, 46, 83);
    private static final int NOTIFICATION_PERMISSION = 41;
    private static final int PICK_ATTACHMENT = 42, SAVE_ATTACHMENT = 43;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private PrivmsgBackend backend;
    private LinearLayout root, messages;
    private ScrollView pageScroll;
    private LinearLayout replyPreview;
    private TextView replyDescription;
    private TextView stateLabel;
    private Button sendButton, verifyButton, attachButton;
    private EditText composer;
    private String conversation, pendingRelation, pendingAttachment, replyingTo;
    private JSONObject currentConversation;
    // Only the last rendered snapshot is retained. State and controls are
    // still refreshed on every poll, even when message views are unchanged.
    private byte[] renderedMessagesDigest;
    private String renderedAlias;
    private java.util.List<byte[]> renderedItemDigests;
    private boolean destroyed, inFlightPoll, enableAfterPermission, scrollToLatest;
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
                    if (!quiet) alert("Não foi possível concluir", action.equals("accept_invite")
                            ? "Não foi possível aceitar o convite. Verifique se ele foi copiado por inteiro, se ainda é válido e se o Tor está disponível."
                            : "Verifique a conexão e tente novamente. Os detalhes não foram registrados no aplicativo.");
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
        if (state != null) { pendingRelation = state.getString("pendingRelation"); pendingAttachment = state.getString("pendingAttachment"); }
        backend = BackendProvider.create(getApplicationContext());
        showLoading();
        loadHome();
    }
    @Override public void onSaveInstanceState(Bundle state) {
        state.putString("pendingRelation", pendingRelation);
        state.putString("pendingAttachment", pendingAttachment);
        super.onSaveInstanceState(state);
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
        pageScroll = scroll;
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
        e.setImeOptions(e.getImeOptions() | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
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
        frame("Conversas", "Mantenha o aplicativo ativo para enviar e receber mensagens.");
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (manager != null && !manager.areNotificationsEnabled()) button("Ativar notificações", this::requestNotifications);
        if (ConnectionService.isEnabled()) {
            button("Desativar conexão em segundo plano", () -> {
                ConnectionService.disable(this); loadHome();
            });
        } else button("Ativar conexão em segundo plano", this::requestBackgroundConnection);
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
        LinearLayout fields = new LinearLayout(this); fields.setPadding(dp(20), 0, dp(20), 0); fields.setOrientation(LinearLayout.VERTICAL);
        fields.addView(alias);
        android.widget.CheckBox restricted = new android.widget.CheckBox(this);
        restricted.setText("Convite com acesso restrito (experimental)");
        fields.addView(restricted);
        fields.addView(text("Requer uma versão compatível. Quem tiver o convite pode tentar acessar o contato; compartilhe-o por um canal privado.", 13, MUTED, false));
        new AlertDialog.Builder(this).setTitle("Criar convite").setMessage("O apelido fica apenas neste aparelho.").setView(fields)
            .setNegativeButton("Cancelar", null).setPositiveButton("Criar", (d, w) -> {
                String name = alias.getText().toString().trim();
                if (name.isEmpty()) { alert("Apelido necessário", "Escolha um apelido local para identificar o contato."); return; }
                call(restricted.isChecked() ? "create_invite_v2" : "create_invite", args("alias", name), result -> {
                    if (result == null) return;
                    String invite = result.optString("invite", "");
                    if (invite.isEmpty()) { alert("Convite indisponível", "Não foi possível criar o convite."); return; }
                    loadHome();
                    showInviteOptions(invite);
                }, false);
            }).show();
    }
    private void showInviteOptions(String invite) {
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("Convite privado")
            .setMessage("Quem tiver este convite pode tentar usá-lo. Compartilhe apenas por um canal privado. Ao copiar ou compartilhar, outros aplicativos e o histórico da área de transferência podem guardar uma cópia.")
            .setPositiveButton("Compartilhar", (d,w) -> {
                Intent share=new Intent(Intent.ACTION_SEND); share.setType("text/plain"); share.putExtra(Intent.EXTRA_TEXT,invite);
                startActivity(Intent.createChooser(share,"Compartilhar convite privado"));
            })
            .setNeutralButton("Mostrar QR", (d,w) -> showInviteQr(invite))
            .setNegativeButton("Copiar", (d,w) -> copyInvite(invite))
            .create();
        if(dialog.getWindow()!=null)dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        dialog.show();
    }
    private void copyInvite(String invite) {
        ClipboardManager clipboard=(ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
        if(clipboard==null) { alert("Não foi possível copiar","Compartilhe o convite por um canal privado."); return; }
        clipboard.setPrimaryClip(inviteClip(invite));
        alert("Convite copiado","A área de transferência ou outros aplicativos podem manter uma cópia. Apague-a quando terminar.");
    }
    static ClipData inviteClip(String invite) {
        ClipData clip=ClipData.newPlainText("Convite privado",invite);
        if(Build.VERSION.SDK_INT>=33) {
            PersistableBundle extras=new PersistableBundle();
            extras.putBoolean(ClipDescription.EXTRA_IS_SENSITIVE,true);
            clip.getDescription().setExtras(extras);
        }
        return clip;
    }
    private void showInviteQr(String invite) {
        worker.execute(() -> {
            android.graphics.Bitmap qr=null;
            try { qr=InviteQr.encode(invite); } catch(Exception invalid) { /* No invitation contents in errors. */ }
            final android.graphics.Bitmap value=qr;
            main.post(() -> {
                if(destroyed) { if(value!=null)value.recycle(); return; }
                if(value==null) {
                    AlertDialog unavailable=new AlertDialog.Builder(this).setTitle("QR indisponível")
                        .setMessage("Não foi possível exibir este convite em um único QR. Você ainda pode copiá-lo ou compartilhá-lo por um canal privado.")
                        .setPositiveButton("Copiar",(d,w)->copyInvite(invite))
                        .setNegativeButton("Compartilhar",(d,w)-> {
                            Intent share=new Intent(Intent.ACTION_SEND);share.setType("text/plain");share.putExtra(Intent.EXTRA_TEXT,invite);
                            startActivity(Intent.createChooser(share,"Compartilhar convite privado"));
                        }).create();
                    if(unavailable.getWindow()!=null)unavailable.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
                    unavailable.show();
                    return;
                }
                ImageView image=new ImageView(this); image.setImageBitmap(value); image.setAdjustViewBounds(true);
                image.setContentDescription("QR do convite privado"); image.setBackgroundColor(Color.WHITE);
                if(image.getDrawable() instanceof android.graphics.drawable.BitmapDrawable)
                    ((android.graphics.drawable.BitmapDrawable)image.getDrawable()).setFilterBitmap(false);
                AlertDialog dialog=new AlertDialog.Builder(this).setTitle("Convite privado")
                    .setMessage("Mostre somente ao contato. Um leitor de QR de outro aplicativo também pode guardar o convite.")
                    .setView(image).setNegativeButton("Voltar",(d,w)->showInviteOptions(invite)).setPositiveButton("Fechar",null).create();
                if(dialog.getWindow()!=null)dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
                dialog.show();
            });
        });
    }
    private void acceptInvite() {
        LinearLayout fields = new LinearLayout(this); fields.setPadding(dp(20), 0, dp(20), 0); fields.setOrientation(LinearLayout.VERTICAL);
        final EditText alias = input("Apelido para este contato");
        final EditText invitation = input("Cole o convite recebido"); fields.addView(alias); fields.addView(invitation);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Aceitar convite").setView(fields)
            .setNegativeButton("Cancelar", null).setPositiveButton("Aceitar", null).create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String name = alias.getText().toString().trim(), code = invitation.getText().toString().trim();
            if (name.isEmpty() || code.isEmpty()) { alert("Dados incompletos", "Informe um apelido e o convite recebido."); return; }
            if (!InviteInput.looksComplete(code)) { alert("Convite incompleto ou inválido", "Confira se você copiou o convite inteiro e tente novamente."); return; }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
            JSONObject request = args("alias", name); try { request.put("invite", code); } catch (Exception ignoredException) { }
            call(code.startsWith("privmsg2:") ? "accept_invite_v2" : "accept_invite", request, result -> {
                if (result == null) { dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true); return; }
                dialog.dismiss();
                String id = result.optString("relation", ""); if (id.isEmpty()) loadHome(); else openConversation(id);
            }, false);
        }));
        dialog.show();
    }
    private void openConversation(String id) {
        conversation = id;
        currentConversation = null;
        renderedMessagesDigest = null;
        renderedAlias = null;
        renderedItemDigests = null;
        replyingTo = null;
        scrollToLatest = true;
        frame("Conversa", "Aguardando conexão");
        stateLabel = text("Pendente de verificação", 15, MUTED, false); root.addView(stateLabel);
        verifyButton = button("Comparar fingerprints", this::verifyConversation);
        verifyButton.setEnabled(false);
        messages = new LinearLayout(this); messages.setOrientation(LinearLayout.VERTICAL); root.addView(messages);
        replyPreview = new LinearLayout(this); replyPreview.setOrientation(LinearLayout.VERTICAL);
        replyDescription = text("", 14, MUTED, false); replyPreview.addView(replyDescription);
        Button cancelReply = new Button(this); cancelReply.setText("Cancelar resposta"); cancelReply.setAllCaps(false);
        cancelReply.setOnClickListener(v -> clearReply()); replyPreview.addView(cancelReply);
        replyPreview.setVisibility(View.GONE); root.addView(replyPreview);
        composer = input("Escreva uma mensagem"); composer.setSingleLine(false);
        composer.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        root.addView(composer);
        sendButton = button("Enviar", () -> {
            String text = composer.getText().toString(); if (text.isEmpty()) return;
            JSONObject request = args("relation", conversation); try { request.put("text", text); } catch (Exception ignored) { }
            String replyAtSend = replyingTo;
            try { if (replyAtSend != null) request.put("reply_to", replyAtSend); } catch (Exception ignored) { return; }
            String idAtSend = conversation;
            call("send_message", request, result -> {
                if (result != null && idAtSend.equals(conversation)) {
                    composer.setText("");
                    if (java.util.Objects.equals(replyAtSend, replyingTo)) clearReply();
                    scrollToLatest = true; refreshConversation();
                }
            }, false);
        });
        sendButton.setEnabled(false);
        attachButton = button("Enviar arquivo, áudio ou vídeo", this::pickAttachment);
        attachButton.setEnabled(false);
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
    private String safeName(String name) {
        if (name == null) return "arquivo";
        name = name.replaceAll("[\\/\\\\\\p{Cntrl}]", "_").trim();
        if (name.length() > 120) name = name.substring(0, 120);
        return name.isEmpty() || name.equals(".") || name.equals("..") ? "arquivo" : name;
    }
    private String safeMime(String mime) {
        return mime != null && mime.matches("[a-zA-Z0-9!#$&^_.+-]+/[a-zA-Z0-9!#$&^_.+-]+") && mime.length() <= 100 ? mime : "application/octet-stream";
    }
    private String formatSize(long size) {
        if (size < 1024) return Math.max(0, size) + " B";
        if (size < 1024 * 1024) return (size / 1024) + " KiB";
        return String.format(java.util.Locale.ROOT, "%.1f MiB", size / 1048576.0);
    }
    private void pickAttachment() {
        if (conversation == null) return;
        new AlertDialog.Builder(this).setTitle("Enviar arquivo")
            .setMessage("Escolha um arquivo, áudio ou vídeo de até 50 MiB. Para enviar e receber arquivos, as duas pessoas precisam usar a versão atualizada do Privmsg. A transferência pelo Tor pode demorar e exige os dois aplicativos conectados.")
            .setNegativeButton("Cancelar", null).setPositiveButton("Escolher", (d, w) -> {
                pendingRelation = conversation; pendingAttachment = null;
                Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
                try { startActivityForResult(pick, PICK_ATTACHMENT); }
                catch (RuntimeException e) { alert("Seletor indisponível", "Não foi possível escolher um arquivo neste aparelho."); }
            }).show();
    }
    private void saveAttachment(String id, String name, String mime) {
        if (conversation == null) return;
        pendingRelation = conversation; pendingAttachment = id;
        Intent save = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(mime);
        save.putExtra(Intent.EXTRA_TITLE, name);
        try { startActivityForResult(save, SAVE_ATTACHMENT); }
        catch (RuntimeException e) { alert("Destino indisponível", "Não foi possível escolher onde salvar o arquivo."); }
    }
    private void deleteAttachment(String id, boolean pending) {
        final String relation = conversation;
        if (relation == null) return;
        new AlertDialog.Builder(this).setTitle(pending ? "Cancelar envio do arquivo?" : "Excluir arquivo deste aparelho?")
            .setMessage(pending ? "O arquivo será removido da fila e deste aplicativo. Se a transferência já estiver em andamento, o contato ainda poderá recebê-lo." : "A cópia guardada neste aparelho será removida para liberar espaço. Isso não apaga a cópia do contato nem arquivos que você salvou fora do Privmsg.")
            .setNegativeButton("Voltar", null).setPositiveButton(pending ? "Cancelar envio" : "Excluir", (d, w) -> {
                JSONObject input = args("relation", relation);
                try { input.put("id", id); } catch (Exception ignored) { return; }
                call("delete_attachment", input, value -> { if (value != null && relation.equals(conversation)) refreshConversation(); }, false);
            }).show();
    }
    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != PICK_ATTACHMENT && request != SAVE_ATTACHMENT) return;
        final String relation = pendingRelation, attachment = pendingAttachment;
        pendingRelation = null; pendingAttachment = null;
        if (result != RESULT_OK || data == null || data.getData() == null || relation == null) return;
        final Uri uri = data.getData();
        if (!"content".equals(uri.getScheme())) { alert("Arquivo inválido", "Escolha um arquivo pelo seletor do Android."); return; }
        if (request == SAVE_ATTACHMENT) {
            if (attachment == null) return;
            JSONObject input = args("relation", relation);
            try { input.put("id", attachment).put("uri", uri.toString()); } catch (Exception ignored) { return; }
            call("save_attachment", input, value -> { if (value != null) alert("Arquivo salvo", "O arquivo foi salvo no local escolhido."); }, false);
            return;
        }
        worker.execute(() -> {
            String name = "arquivo", mime = "application/octet-stream";
            try {
                String type = getContentResolver().getType(uri); if (type != null) mime = safeMime(type);
                try (Cursor cursor = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
                    if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0)) name = safeName(cursor.getString(0));
                }
            } catch (RuntimeException ignored) { }
            final String fileName = name, fileMime = mime;
            main.post(() -> {
                if (destroyed) return;
                JSONObject input = args("relation", relation);
                try { input.put("name", fileName).put("mime", fileMime).put("uri", uri.toString()); } catch (Exception ignored) { return; }
                call("send_attachment", input, value -> { if (value != null && relation.equals(conversation)) refreshConversation(); }, false);
            });
        });
    }
    private void requestBackgroundConnection() {
        new AlertDialog.Builder(this).setTitle("Conexão em segundo plano")
            .setMessage("O Privmsg manterá uma notificação persistente para tentar receber mensagens enquanto o aplicativo estiver em segundo plano. Isso consome bateria; o Tor e o sistema podem interromper a conexão.")
            .setNegativeButton("Cancelar", null).setPositiveButton("Ativar", (d, w) -> {
                if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                    enableAfterPermission = true;
                    requestPermissions(new String[] { Manifest.permission.POST_NOTIFICATIONS }, NOTIFICATION_PERMISSION);
                } else startBackgroundConnection();
            }).show();
    }
    private void startBackgroundConnection() {
        try { ConnectionService.enable(this); loadHome(); }
        catch (RuntimeException e) { alert("Conexão indisponível", "Não foi possível iniciar a conexão em segundo plano. Abra o aplicativo para tentar novamente."); }
    }
    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if (request != NOTIFICATION_PERMISSION) return;
        boolean enable = enableAfterPermission;
        enableAfterPermission = false;
        if (enable && results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) startBackgroundConnection();
        else if (enable) alert("Notificações desativadas", "Para ativar a conexão em segundo plano, permita as notificações nas configurações do aplicativo.");
        else if (conversation == null) loadHome();
    }
    private void requestNotifications() {
        new AlertDialog.Builder(this).setTitle("Notificações de mensagens")
            .setMessage("O aviso mostra apenas que chegou uma mensagem, sem nome nem conteúdo. O recebimento depende de o aplicativo estar ativo e conectado ao Tor.")
            .setNegativeButton("Agora não", null).setPositiveButton("Continuar", (d, w) -> {
                if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                    requestPermissions(new String[] { Manifest.permission.POST_NOTIFICATIONS }, NOTIFICATION_PERMISSION);
                } else {
                    Intent settings = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
                    settings.putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
                    startActivity(settings);
                }
            }).show();
    }
    private GradientDrawable bubble(boolean sent) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(sent ? SENT : RECEIVED);
        background.setCornerRadius(dp(14));
        return background;
    }
    private void clearReply() {
        replyingTo = null;
        if (replyPreview != null) replyPreview.setVisibility(View.GONE);
    }
    private String messageExcerpt(JSONObject item) {
        String excerpt = "attachment".equals(item.optString("type"))
                ? "Arquivo: " + safeName(item.optString("name", "arquivo")) : item.optString("text", "");
        excerpt = excerpt.replaceAll("[\\p{Cntrl}\\s]+", " ").trim();
        return excerpt.length() > 140 ? excerpt.substring(0, 140) + "…" : excerpt;
    }
    private JSONObject findMessage(JSONArray list, String id) {
        if (list == null || id == null || id.isEmpty()) return null;
        for (int i = 0; i < list.length(); i++) {
            JSONObject item = list.optJSONObject(i);
            if (item != null && id.equals(item.optString("id"))) return item;
        }
        return null;
    }
    private String replySummary(JSONArray list, String id, String alias) {
        JSONObject target = findMessage(list, id);
        if (target == null) return "Mensagem original indisponível";
        return ("out".equals(target.optString("direction")) ? "Você" : alias) + ": " + messageExcerpt(target);
    }
    private void selectReply(JSONObject item) {
        String id = item.optString("id", "");
        if (!id.matches("[a-f0-9]{64}") || conversation == null || currentConversation == null) return;
        replyingTo = id;
        replyDescription.setText("Respondendo a " + replySummary(currentConversation.optJSONArray("messages"), id, currentConversation.optString("alias", "Contato")));
        replyPreview.setVisibility(View.VISIBLE);
        composer.requestFocus();
        pageScroll.post(() -> { if (conversation != null) pageScroll.scrollTo(0, Math.max(0, composer.getBottom() + dp(64) - pageScroll.getHeight())); });
    }
    private void enableSwipeReply(View card, JSONObject item) {
        card.setOnTouchListener(new View.OnTouchListener() {
            private float startX, startY;
            private boolean swiping;
            @Override public boolean onTouch(View view, MotionEvent event) {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        startX = event.getX(); startY = event.getY(); swiping = false; return true;
                    case MotionEvent.ACTION_MOVE:
                        float dx = event.getX() - startX, dy = event.getY() - startY;
                        if (dx < -dp(20) && Math.abs(dx) > Math.abs(dy) * 1.4f) {
                            swiping = true; view.getParent().requestDisallowInterceptTouchEvent(true);
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (swiping && event.getX() - startX < -dp(60)) selectReply(item);
                        view.getParent().requestDisallowInterceptTouchEvent(false); return true;
                    case MotionEvent.ACTION_CANCEL:
                        view.getParent().requestDisallowInterceptTouchEvent(false); return true;
                    default: return true;
                }
            }
        });
    }
    private void updateConversation(JSONObject value) {
        currentConversation = value;
        boolean confirmed = value.optBoolean("local_verified", false) && value.optBoolean("peer_verified", false);
        String state = value.optString("state", "pending");
        if (state.equals("key_changed") || state.equals("blocked") || state.equals("pending") || state.equals("identity_unavailable") || state.equals("invite_expired")) confirmed = false;
        stateLabel.setText(state.equals("key_changed")
                ? "Chave alterada. Encerre a relação e crie um novo convite para comparar as novas fingerprints."
                : state.equals("identity_unavailable")
                ? "Identidade onion indisponível. Reinicie o aplicativo; se persistir, encerre a relação e crie outro convite."
                : displayState(state));
        sendButton.setEnabled(confirmed);
        attachButton.setEnabled(confirmed);
        verifyButton.setEnabled(!state.equals("blocked") && !state.equals("key_changed") && !state.equals("identity_unavailable") && !state.equals("invite_expired") && !value.optBoolean("local_verified", false));
        final ScrollView scroll = pageScroll;
        // Preserve a reader's position during polling. Entering a chat and
        // sending a message explicitly request a scroll after layout.
        final boolean shouldScroll = scrollToLatest;
        scrollToLatest = false;
        JSONArray list = value.optJSONArray("messages");
        String alias = value.optString("alias", "Contato");
        byte[] digest = null;
        try {
            String serialized = list == null ? "[]" : list.toString();
            if (serialized != null) digest = java.security.MessageDigest.getInstance("SHA-256")
                .digest(serialized.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (java.security.NoSuchAlgorithmException unavailable) {
            // Rebuild rather than risk keeping stale content on an unusual device.
        }
        boolean changed = digest == null || renderedMessagesDigest == null
                || !java.util.Objects.equals(alias, renderedAlias)
                || !java.security.MessageDigest.isEqual(digest, renderedMessagesDigest);
        if (changed) {
            // Appending preserves the existing rows and scroll position. Any
            // changed/removed row, alias, or newly resolved quote requires a
            // full rebuild, because those can alter earlier message views.
            java.util.List<byte[]> nextItems = itemDigests(list);
            int start = appendFrom(list, alias, nextItems);
            // If rendering fails midway, the next refresh must rebuild rather
            // than assume the partially changed view tree is complete.
            renderedMessagesDigest = null;
            renderedItemDigests = null;
            if (start == 0) messages.removeAllViews();
            if (list != null) for (int i = start; i < list.length(); i++) {
                JSONObject item = list.optJSONObject(i); if (item == null) continue;
                boolean sent = "out".equals(item.optString("direction"));
                LinearLayout row = new LinearLayout(this);
                row.setGravity(sent ? Gravity.END : Gravity.START);
                LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(-1, -2);
                rowParams.setMargins(0, dp(5), 0, dp(5));
                messages.addView(row, rowParams);
                LinearLayout card = new LinearLayout(this);
                card.setOrientation(LinearLayout.VERTICAL);
                card.setPadding(dp(12), dp(9), dp(12), dp(9));
                card.setBackground(bubble(sent));
                enableSwipeReply(card, item);
                LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(-2, -2);
                if (sent) cardParams.setMargins(dp(28), 0, 0, 0); else cardParams.setMargins(0, 0, dp(28), 0);
                row.addView(card, cardParams);
                card.addView(text(sent ? "Você" : value.optString("alias", "Contato"), 12, MUTED, true));
                String replyId = item.optString("reply_to", "");
                if (!replyId.isEmpty()) {
                    TextView quoted = text("↳ " + replySummary(list, replyId, value.optString("alias", "Contato")), 13, MUTED, false);
                    quoted.setPadding(0, dp(4), 0, dp(4)); card.addView(quoted);
                }
                boolean attachment = "attachment".equals(item.optString("type"));
                String content = attachment ? "Arquivo: " + safeName(item.optString("name", "arquivo")) + " (" + formatSize(item.optLong("size", 0)) + ")" : item.optString("text", "");
                TextView line = text(content, 16, FG, false);
                line.setPadding(0, dp(4), 0, 0); card.addView(line);
                if (item.optString("id", "").matches("[a-f0-9]{64}")) {
                    TextView reply = text("Responder", 13, MUTED, true);
                    reply.setPadding(0, dp(8), dp(8), dp(8));
                    reply.setOnClickListener(v -> selectReply(item)); card.addView(reply);
                }
                if (attachment && !item.optString("id").isEmpty()) {
                    final String attachmentId = item.optString("id");
                    final String attachmentName = safeName(item.optString("name", "arquivo"));
                    final String attachmentMime = safeMime(item.optString("mime", "application/octet-stream"));
                    Button save = new Button(this); save.setAllCaps(false); save.setText("Salvar arquivo");
                    save.setOnClickListener(v -> saveAttachment(attachmentId, attachmentName, attachmentMime));
                    card.addView(save);
                    String deliveryState = item.optString("delivery", "waiting");
                    boolean pending = sent && deliveryState.equals("queued");
                    Button remove = new Button(this); remove.setAllCaps(false); remove.setText(pending ? "Cancelar envio" : "Excluir arquivo");
                    remove.setOnClickListener(v -> deleteAttachment(attachmentId, pending));
                    card.addView(remove);
                }
                if (sent) {
                    TextView delivery = text(displayState(item.optString("delivery", "waiting")), 12, MUTED, false);
                    delivery.setPadding(0, dp(4), 0, 0); delivery.setGravity(Gravity.END); card.addView(delivery);
                }
            }
            // Save only after the view tree was built completely.
            renderedMessagesDigest = digest;
            renderedAlias = alias;
            renderedItemDigests = nextItems;
        }
        if (shouldScroll) {
            final String id = conversation;
            scroll.post(() -> {
                if (id != null && id.equals(conversation) && pageScroll == scroll)
                    scroll.scrollTo(0, Math.max(0, composer.getBottom() + dp(64) - scroll.getHeight()));
            });
        }
    }
    private java.util.List<byte[]> itemDigests(JSONArray list) {
        try {
            java.security.MessageDigest hash = java.security.MessageDigest.getInstance("SHA-256");
            java.util.List<byte[]> result = new java.util.ArrayList<>();
            if (list != null) for (int i=0; i<list.length(); i++) {
                JSONObject item = list.optJSONObject(i);
                if (item == null) { result.add(new byte[0]); continue; }
                String serialized = item.toString();
                if (serialized == null) return null;
                result.add(hash.digest(serialized.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
            }
            return result;
        } catch (java.security.NoSuchAlgorithmException unavailable) { return null; }
    }
    private int appendFrom(JSONArray list, String alias, java.util.List<byte[]> nextItems) {
        if (list == null || renderedMessagesDigest == null || renderedItemDigests == null || nextItems == null
                || !java.util.Objects.equals(alias, renderedAlias) || renderedItemDigests.size() >= nextItems.size()) return 0;
        int oldCount = renderedItemDigests.size();
        for (int i=0; i<oldCount; i++)
            if (!java.security.MessageDigest.isEqual(renderedItemDigests.get(i), nextItems.get(i))) return 0;
        java.util.Set<String> appendedIds = new java.util.HashSet<>();
        for (int i=oldCount; i<list.length(); i++) {
            JSONObject item = list.optJSONObject(i);
            if (item != null && !item.optString("id", "").isEmpty()) appendedIds.add(item.optString("id"));
        }
        // An appended target can turn an older "original unavailable" quote
        // into a real summary; redraw those existing rows when that happens.
        for (int i=0; i<oldCount; i++) {
            JSONObject item = list.optJSONObject(i);
            if (item != null && appendedIds.contains(item.optString("reply_to", ""))) return 0;
        }
        return oldCount;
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
            case "invite_expired": return "Convite expirado. Encerre a relação e peça outro convite.";
            case "key_changed": return "Chave alterada";
            case "identity_unavailable": return "Identidade onion indisponível";
            case "blocked": return "Bloqueado";
            case "awaiting_peer": return "Aguardando confirmação do contato";
            default: return "Pendente de verificação";
        }
    }
}
