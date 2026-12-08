package one.gentoober.privmsg;

import android.Manifest;
import android.app.Activity;
import android.app.Dialog;
import android.app.NotificationManager;
import android.content.Intent;
import android.content.DialogInterface;
import android.content.res.ColorStateList;
import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.media.MediaDataSource;
import android.media.MediaPlayer;
import android.provider.OpenableColumns;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PersistableBundle;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.Window;
import android.view.WindowInsets;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.ScrollView;
import android.widget.ProgressBar;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.TextView;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Interface do aplicativo. Nenhuma decisão de confiança é tomada pela interface. */
public final class MainActivity extends Activity {
    private static final int BG = 0xFF0B0A10;
    private static final int SURFACE = 0xFF16131E, BAR = 0xFF1B1328, PURPLE = 0xFF7E4FD8, GREEN = 0xFF3DDC84;
    private static final int FG = 0xFFF2EEFA;
    private static final int MUTED = 0xFF9C94B0;
    private static final int SENT = 0xFF4A2A84;
    private static final int RECEIVED = 0xFF1F1B29;
    private static final int NOTIFICATION_PERMISSION = 41;
    private static final int PICK_ATTACHMENT = 42, SAVE_ATTACHMENT = 43, RECORD_VOICE = 44, SCAN_INVITE = 45;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final ExecutorService messageWorker = Executors.newSingleThreadExecutor();
    // Playback preparation must not wait behind unrelated UI requests.
    private final ExecutorService audioWorker = new java.util.concurrent.ThreadPoolExecutor(
        1, 1, 0L, java.util.concurrent.TimeUnit.MILLISECONDS,
        new java.util.concurrent.ArrayBlockingQueue<Runnable>(1), new java.util.concurrent.ThreadPoolExecutor.AbortPolicy());
    private PrivmsgBackend backend;
    private LinearLayout root, messages;
    private ScrollView pageScroll;
    private LinearLayout replyPreview;
    private TextView replyDescription;
    private TextView conversationTitle, conversationAvatar, stateLabel, verificationHint;
    private Button sendButton, verifyButton, attachButton;
    private EditText composer;
    private volatile String conversation;
    private String pendingRelation, pendingAttachment, replyingTo, voicePermissionRelation;
    private JSONObject currentConversation;
    private JSONObject pendingHomeStatus;
    // Only the last rendered snapshot is retained. State and controls are
    // still refreshed on every poll, even when message views are unchanged.
    private byte[] renderedMessagesDigest;
    private String renderedAlias;
    private java.util.List<byte[]> renderedItemDigests;
    private java.util.Set<String> displayedMessageIds;
    private volatile boolean destroyed;
    private boolean inFlightPoll, enableAfterPermission, scrollToLatest, homeMenuOpen, inviteUsedNoticeShown, messageSending;
    private boolean renderedEnglish;
    private Dialog progress;
    private final java.util.Set<Dialog> progressDialogs = new java.util.HashSet<>();
    private CardDialog voiceDialog;
    private VoiceRecording voiceRecording;
    private byte[] voiceData, playbackOwned;
    private MediaPlayer voicePlayer;
    private MediaDataSource voiceSource;
    private String playingMessage;
    private Button playingButton;
    private AudioWaveformView playingWaveform;
    private TextView playingClock;
    private boolean voicePrepared, voiceWantsPlayback;
    private long playbackGeneration;
    // One bounded worker reads only visible audio messages. Waveforms and PCM
    // never leave memory, and all cached amplitudes are cleared on pause.
    private final java.util.concurrent.ThreadPoolExecutor waveformWorker = new java.util.concurrent.ThreadPoolExecutor(
        1, 1, 0L, java.util.concurrent.TimeUnit.MILLISECONDS,
        new java.util.concurrent.ArrayBlockingQueue<Runnable>(1), new java.util.concurrent.ThreadPoolExecutor.AbortPolicy());
    private final java.util.LinkedHashMap<String,VoiceWaveform.Result> waveformCache = new java.util.LinkedHashMap<String,VoiceWaveform.Result>(32,0.75f,true) {
        @Override protected boolean removeEldestEntry(java.util.Map.Entry<String,VoiceWaveform.Result> oldest) {
            if (size() <= 32) return false;
            java.util.Arrays.fill(oldest.getValue().peaks, 0f); waveformAttempted.remove(oldest.getKey()); return true;
        }
    };
    private final java.util.Set<String> waveformAttempted = new java.util.HashSet<>();
    private volatile long waveformGeneration;
    private boolean waveformActive;
    private final Runnable waveformScan = this::loadVisibleWaveform;
    private final Runnable audioPlaybackTick = new Runnable() {
        @Override public void run() {
            if (voicePlayer == null || !voicePrepared || playingMessage == null) return;
            try {
                int duration = voicePlayer.getDuration(), position = voicePlayer.getCurrentPosition();
                if (playingWaveform != null) playingWaveform.setProgress(duration > 0 ? (float)position / duration : 0f);
                if (playingClock != null) playingClock.setText(formatAudioTime(position));
                if (voiceWantsPlayback) main.postDelayed(this, 250);
            } catch (RuntimeException ignored) { }
        }
    };
    private final Object voiceSendLock = new Object();
    private boolean voiceBackendActive;
    private EditText scannedInviteField;
    private ScanDraft scanDraft;
    private boolean voiceSending;
    private volatile boolean activityVisible;
    // The generation prevents an already queued UI job from marking messages
    // after the Activity loses focus, pauses, or switches conversation.
    private volatile long readVisibilityGeneration;
    private boolean readDispatchBusy;
    private final java.util.Map<String,Long> readReported = new java.util.HashMap<>();
    private final Runnable visibleReadScan = this::reportVisibleMessages;

    private interface Result { void accept(JSONObject value); }
    // Fixed backend texts that explain a mailbox limitation; nothing else is shown verbatim.
    private static final java.util.Set<String> MAILBOX_EXPLAINED = new java.util.HashSet<>(java.util.Arrays.asList(
        "Arquivo acima de 8 MiB não cabe na caixa postal", "Caixa postal desativada", "Fila cheia"));
    private static final class ScanDraft {
        final String nickname, invite; final boolean anonymous;
        ScanDraft(String nickname, boolean anonymous, String invite) { this.nickname=nickname; this.anonymous=anonymous; this.invite=invite; }
    }
    private String tr(String value) { return AppLanguage.tr(this, value); }
    private JSONObject args(String key, Object value) {
        JSONObject result = new JSONObject();
        try { result.put(key, value); } catch (Exception ignored) { }
        return result;
    }
    private void call(String action, JSONObject input, Result callback, boolean quiet) {
        boolean acceptingInvite = "accept_selected_invite".equals(action);
        boolean sendingVoice = "send_voice".equals(action);
        boolean delayedMessageProgress = !quiet && "send_message".equals(action);
        final java.util.concurrent.atomic.AtomicBoolean finished = new java.util.concurrent.atomic.AtomicBoolean(false);
        final Dialog[] ownedProgress = new Dialog[1];
        final Runnable[] delayedProgress = new Runnable[1];
        if (!quiet) {
            String detail;
            if ("create_invite".equals(action) || "create_invite_v2".equals(action) || "create_invite_v3".equals(action))
                detail = tr("Preparando convite privado…");
            else if (acceptingInvite)
                detail = tr("Preparando a relação e conectando. Pode levar alguns minutos.");
            else detail = tr("Aguarde um instante…");
            if (delayedMessageProgress) {
                delayedProgress[0] = () -> {
                    if (!destroyed && !finished.get()) {
                        ownedProgress[0] = progressCard(detail);
                        progress = ownedProgress[0];
                        progressDialogs.add(ownedProgress[0]);
                    }
                };
                main.postDelayed(delayedProgress[0], 3000);
            } else {
                ownedProgress[0] = progressCard(detail);
                progress = ownedProgress[0];
                progressDialogs.add(ownedProgress[0]);
            }
        }
        ExecutorService executor = "send_message".equals(action) ? messageWorker
                : "audio_info".equals(action) ? audioWorker : worker;
        Runnable operation = () -> {
            if (sendingVoice) synchronized (voiceSendLock) {
                if (destroyed) { wipeVoiceDataLocked(); return; }
                voiceBackendActive = true;
            }
            JSONObject result = null;
            String errorCode = null, explained = null;
            try { result = backend.call(action, input); }
            catch (PrivmsgBackend.InviteException error) { errorCode = error.code; }
            catch (Exception error) { explained = MAILBOX_EXPLAINED.contains(error.getMessage()) ? error.getMessage() : null; }
            finally {
                if (sendingVoice) synchronized (voiceSendLock) {
                    voiceBackendActive = false;
                    if (destroyed) wipeVoiceDataLocked();
                }
                finished.set(true);
            }
            final JSONObject value = result;
            final String failure = errorCode, explanation = explained;
            main.post(() -> {
                if (delayedProgress[0] != null) main.removeCallbacks(delayedProgress[0]);
                if (ownedProgress[0] != null) {
                    ownedProgress[0].dismiss();
                    progressDialogs.remove(ownedProgress[0]);
                    if (progress == ownedProgress[0]) progress = null;
                }
                if (destroyed) return;
                if (value == null || !value.optBoolean("ok", false)) {
                    if (!quiet) {
                        if (acceptingInvite && failure != null) showInviteError(failure);
                        else if (explanation != null) alert(tr("Não foi possível concluir"), tr(explanation));
                        else alert(tr("Não foi possível concluir"), acceptingInvite
                                ? tr("Não foi possível aceitar o convite. Verifique se ele foi copiado por inteiro, se ainda é válido e se a conexão está disponível.")
                                : tr("Verifique a conexão e tente novamente. Os detalhes não foram registrados no aplicativo."));
                    }
                    callback.accept(null);
                } else callback.accept(value);
            });
        };
        if (executor == audioWorker) {
            try { executor.execute(operation); }
            catch (java.util.concurrent.RejectedExecutionException busy) {
                finished.set(true);
                if (delayedProgress[0] != null) main.removeCallbacks(delayedProgress[0]);
                if (ownedProgress[0] != null) {
                    ownedProgress[0].dismiss();
                    progressDialogs.remove(ownedProgress[0]);
                    if (progress == ownedProgress[0]) progress = null;
                }
                if (!destroyed) {
                    if (!quiet) alert(tr("Não foi possível concluir"), tr("Tente novamente."));
                    callback.accept(null);
                }
            }
        } else executor.execute(operation);
    }
    private void showInviteError(String code) {
        switch (code) {
            case "already_added":
                alert(tr("Convite já adicionado"), tr("Este convite já foi aceito neste aparelho. Abra a conversa existente."));
                break;
            case "ended":
                alert(tr("Convite já encerrado"), tr("A conversa deste convite já foi encerrada neste aparelho. Peça um novo convite."));
                break;
            case "expired":
                alert(tr("Convite expirado"), tr("Este convite passou do prazo de validade. Peça um novo convite."));
                break;
            case "invalid":
                alert(tr("Convite inválido"), tr("Confira se o convite foi copiado por inteiro ou peça um novo."));
                break;
            case "contact_limit":
                alert(tr("Limite de conversas"), tr("Encerre uma conversa para adicionar outra."));
                break;
            default:
                alert(tr("Não foi possível concluir"), tr("Não foi possível aceitar o convite. Verifique a conexão e tente novamente."));
        }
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
        Object retained = getLastNonConfigurationInstance();
        if (retained instanceof ScanDraft) scanDraft = (ScanDraft) retained;
        renderedEnglish = AppLanguage.english(this);
        ScreenCaptureSettings.apply(this, getWindow());
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        if (state != null) { pendingRelation = state.getString("pendingRelation"); pendingAttachment = state.getString("pendingAttachment"); }
        backend = BackendProvider.create(getApplicationContext());
        notificationTarget = notificationRelation(getIntent());
        showLoading();
        loadHome();
    }
    // A tapped notification opens its chat once the private state is loaded.
    private String notificationTarget;
    private static String notificationRelation(Intent intent) {
        String relation = intent == null ? null : intent.getStringExtra(MessageNotifications.EXTRA_RELATION);
        return relation != null && relation.matches("[a-f0-9]{64}") ? relation : null;
    }
    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        String target = notificationRelation(intent);
        if (target == null) return;
        if (target.equals(conversation)) { refreshConversation(); return; }
        notificationTarget = target;
        conversation = null;
        loadHome();
    }
    @Override public void onSaveInstanceState(Bundle state) {
        state.putString("pendingRelation", pendingRelation);
        state.putString("pendingAttachment", pendingAttachment);
        super.onSaveInstanceState(state);
    }
    @Override public Object onRetainNonConfigurationInstance() { return scanDraft; }
    @Override public void onResume() {
        super.onResume();
        activityVisible = true;
        ScreenCaptureSettings.apply(this, getWindow());
        boolean english = AppLanguage.english(this);
        if (english != renderedEnglish) {
            renderedEnglish = english;
            if (conversation == null) {
                loadHome();
            } else {
                String id = conversation;
                String draft = composer == null ? "" : composer.getText().toString();
                int selection = composer == null ? -1 : composer.getSelectionStart();
                String reply = replyingTo;
                JSONObject snapshot = currentConversation;
                boolean noticeShown = inviteUsedNoticeShown;
                openConversation(id);
                inviteUsedNoticeShown = noticeShown;
                composer.setText(draft);
                if (selection >= 0) composer.setSelection(Math.min(selection, draft.length()));
                if (snapshot != null) {
                    updateConversation(snapshot);
                    JSONObject original = findMessage(snapshot.optJSONArray("messages"), reply);
                    if (original != null) selectReply(original);
                }
            }
        }
        main.removeCallbacks(poll);
        main.postDelayed(poll, 5000);
        scheduleVisibleReadReceipts();
        scheduleVisibleWaveforms();
    }
    @Override public void onPause() { activityVisible = false; readVisibilityGeneration++; main.removeCallbacks(visibleReadScan); main.removeCallbacks(poll); clearWaveforms(); closeVoice(); super.onPause(); }
    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        readVisibilityGeneration++;
        if (focused) scheduleVisibleReadReceipts(); else main.removeCallbacks(visibleReadScan);
    }
    @Override public void onDestroy() {
        synchronized (voiceSendLock) { destroyed = true; if (!voiceBackendActive) wipeVoiceDataLocked(); }
        clearWaveforms(); closeVoice(); for (Dialog dialog : progressDialogs) dialog.dismiss(); progressDialogs.clear(); progress = null;
        main.removeCallbacksAndMessages(null); waveformWorker.shutdownNow(); worker.shutdownNow(); messageWorker.shutdownNow(); audioWorker.shutdownNow(); super.onDestroy();
    }
    private void wipeVoiceDataLocked() {
        if (voiceData != null) { java.util.Arrays.fill(voiceData, (byte) 0); voiceData = null; }
    }
    @Override public void onBackPressed() {
        if (conversation != null) { clearWaveforms(); closeVoice(); readVisibilityGeneration++; conversation = null; loadHome(); } else super.onBackPressed();
    }
    private int dp(int n) { return (int) (n * getResources().getDisplayMetrics().density + .5f); }
    static void applyContentInsets(View content) {
        // Android 15 enforces edge-to-edge for apps targeting API 35. Earlier
        // releases already fit these windows inside the system bars.
        if (Build.VERSION.SDK_INT < 35) return;
        final int left = content.getPaddingLeft();
        final int top = content.getPaddingTop();
        final int right = content.getPaddingRight();
        final int bottom = content.getPaddingBottom();
        content.setOnApplyWindowInsetsListener((view, insets) -> {
            android.graphics.Insets safe = insets.getInsets(WindowInsets.Type.systemBars()
                    | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
            view.setPadding(left + safe.left, top + safe.top, right + safe.right, bottom + safe.bottom);
            return WindowInsets.CONSUMED;
        });
        content.requestApplyInsets();
    }
    private TextView text(String value, int size, int color, boolean bold) {
        TextView result = new TextView(this); result.setText(value); result.setTextSize(size); result.setTextColor(color);
        result.setTypeface(Typeface.create(bold ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        return result;
    }
    private TextView frame(String heading, String detail) {
        ScrollView scroll = new ScrollView(this); scroll.setFillViewport(true); scroll.setBackgroundColor(BG);
        pageScroll = scroll;
        root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL); root.setPadding(dp(22), dp(24), dp(22), dp(24));
        scroll.addView(root); setContentView(scroll); applyContentInsets(scroll);
        TextView top = text("PRIVMSG", 12, Color.rgb(140, 194, 255), true); root.addView(top);
        TextView title = text(heading, 27, FG, true); title.setPadding(0, dp(10), 0, dp(5)); root.addView(title);
        if (detail != null) { TextView subtitle = text(detail, 15, MUTED, false); subtitle.setPadding(0, 0, 0, dp(20)); root.addView(subtitle); }
        return title;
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
        GradientDrawable background = shape(0xFF2A2338, dp(14)); background.setStroke(dp(1), 0x40B78CFF);
        e.setBackground(background); e.setPadding(dp(16), dp(12), dp(16), dp(12)); e.setTextSize(15);
        GradientDrawable cursor = shape(GREEN, dp(1)); cursor.setSize(dp(2), dp(20)); e.setTextCursorDrawable(cursor);
        e.setHighlightColor(0x667E4FD8);
        return e;
    }
    private void showDialog(Dialog dialog) {
        ScreenCaptureSettings.apply(this, dialog.getWindow());
        dialog.show();
        if (dialog instanceof CardDialog || dialog instanceof MenuDialog) {
            Window window = dialog.getWindow();
            if (window != null) window.setLayout(Math.min(getResources().getDisplayMetrics().widthPixels - dp(40), dp(420)), -2);
        }
    }

    private GradientDrawable cardBackground(float radius) {
        GradientDrawable background = shape(0xFF1E1929, radius);
        background.setStroke(dp(1), 0x40B78CFF);
        return background;
    }
    private Button cardButton(String label, boolean primary, boolean danger) {
        Button button = new Button(this); button.setText(label); button.setAllCaps(false); button.setTextSize(15);
        button.setMinHeight(dp(48)); button.setMinimumWidth(0); button.setPadding(dp(16), dp(8), dp(16), dp(8));
        button.setTextColor(primary ? (danger ? Color.WHITE : BG) : MUTED);
        button.setBackground(ripple(primary ? shape(danger ? 0xFFFF6B7A : GREEN, dp(22)) : null, shape(Color.WHITE, dp(22))));
        return button;
    }
    private static ColorStateList checkedTint(int unchecked) {
        return new ColorStateList(new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}}, new int[]{GREEN, unchecked});
    }
    /** Checkbox/radio in the app palette instead of the platform default. */
    private <T extends android.widget.CompoundButton> T styledChoice(T choice, String label) {
        choice.setText(label); choice.setTextColor(FG); choice.setTextSize(15);
        choice.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        choice.setButtonTintList(checkedTint(MUTED)); choice.setMinHeight(dp(48));
        if (choice.getId() == View.NO_ID) choice.setId(View.generateViewId());
        return choice;
    }
    /** Small pill action used inside message bubbles and secondary bars. */
    private Button chip(String label, boolean danger) {
        Button chip = new Button(this); chip.setText(label); chip.setAllCaps(false); chip.setTextSize(13);
        chip.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        chip.setTextColor(danger ? 0xFFFF6B7A : FG);
        chip.setMinHeight(dp(36)); chip.setMinimumHeight(dp(36)); chip.setMinWidth(0); chip.setMinimumWidth(0);
        chip.setPadding(dp(14), dp(6), dp(14), dp(6)); chip.setStateListAnimator(null);
        GradientDrawable fill = shape(0x1AFFFFFF, dp(18)); fill.setStroke(dp(1), danger ? 0x55FF6B7A : 0x40B78CFF);
        chip.setBackground(ripple(fill, shape(Color.WHITE, dp(18))));
        return chip;
    }
    private final class CardDialog extends Dialog {
        private final java.util.Map<Integer, Button> buttons = new java.util.HashMap<>();
        CardDialog(CardBuilder spec) {
            super(MainActivity.this);
            requestWindowFeature(Window.FEATURE_NO_TITLE);
            LinearLayout box = new LinearLayout(MainActivity.this); box.setOrientation(LinearLayout.VERTICAL);
            box.setPadding(dp(24), dp(22), dp(24), dp(16)); box.setBackground(cardBackground(dp(26)));
            ScrollView scroll = new ScrollView(MainActivity.this) {
                @Override protected void onMeasure(int width, int height) {
                    int limit = (int) (getResources().getDisplayMetrics().heightPixels * .58f);
                    if (View.MeasureSpec.getMode(height) != View.MeasureSpec.UNSPECIFIED)
                        limit = Math.min(limit, View.MeasureSpec.getSize(height));
                    super.onMeasure(width, View.MeasureSpec.makeMeasureSpec(limit, View.MeasureSpec.AT_MOST));
                }
            };
            scroll.setFillViewport(false);
            LinearLayout contents = new LinearLayout(MainActivity.this); contents.setOrientation(LinearLayout.VERTICAL);
            scroll.addView(contents); box.addView(scroll, new LinearLayout.LayoutParams(-1, -2));
            if (spec.title != null) contents.addView(text(spec.title, 19, FG, true));
            if (spec.message != null) {
                TextView detail = text(spec.message, 15, MUTED, false); detail.setLineSpacing(0, 1.2f); detail.setPadding(0, dp(10), 0, 0); contents.addView(detail);
            }
            if (spec.extra != null) {
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2); params.setMargins(0, dp(14), 0, 0);
                contents.addView(spec.extra, params);
            }
            int count = (spec.negative == null ? 0 : 1) + (spec.neutral == null ? 0 : 1) + (spec.positive == null ? 0 : 1);
            LinearLayout actions = new LinearLayout(MainActivity.this);
            actions.setOrientation(count > 2 ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
            actions.setGravity(Gravity.END | Gravity.CENTER_VERTICAL); actions.setPadding(0, dp(18), 0, 0);
            addCardAction(actions, spec.negative, DialogInterface.BUTTON_NEGATIVE, spec.negativeAction, false, false);
            addCardAction(actions, spec.neutral, DialogInterface.BUTTON_NEUTRAL, spec.neutralAction, false, false);
            addCardAction(actions, spec.positive, DialogInterface.BUTTON_POSITIVE, spec.positiveAction, true, spec.danger);
            box.addView(actions); setContentView(box);
            if (getWindow() != null) {
                getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
                getWindow().addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
                getWindow().setDimAmount(.62f);
            }
        }
        private void addCardAction(LinearLayout actions, String label, int which, DialogInterface.OnClickListener listener, boolean primary, boolean danger) {
            if (label == null) return;
            Button button = cardButton(label, primary, danger); buttons.put(which, button);
            button.setOnClickListener(v -> { dismiss(); if (listener != null) listener.onClick(this, which); });
            actions.addView(button, new LinearLayout.LayoutParams(actions.getOrientation() == LinearLayout.VERTICAL ? -1 : -2, -2));
        }
        Button getButton(int which) { return buttons.get(which); }
    }
    private final class CardBuilder {
        String title, message, positive, negative, neutral;
        View extra;
        boolean danger;
        DialogInterface.OnClickListener positiveAction, negativeAction, neutralAction;
        CardBuilder setTitle(String value) { title = value; return this; }
        CardBuilder setMessage(String value) { message = value; return this; }
        CardBuilder setView(View value) { extra = value; return this; }
        CardBuilder setDanger() { danger = true; return this; }
        CardBuilder setPositiveButton(String label, DialogInterface.OnClickListener action) { positive = label; positiveAction = action; return this; }
        CardBuilder setNegativeButton(String label, DialogInterface.OnClickListener action) { negative = label; negativeAction = action; return this; }
        CardBuilder setNeutralButton(String label, DialogInterface.OnClickListener action) { neutral = label; neutralAction = action; return this; }
        CardDialog create() { return new CardDialog(this); }
    }
    private Dialog progressCard(String detail) {
        LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.HORIZONTAL); box.setGravity(Gravity.CENTER_VERTICAL);
        box.setPadding(dp(22), dp(20), dp(22), dp(20)); box.setBackground(cardBackground(dp(26)));
        ProgressBar spinner = new ProgressBar(this); spinner.setIndeterminate(true); spinner.setIndeterminateTintList(ColorStateList.valueOf(GREEN));
        box.addView(spinner, new LinearLayout.LayoutParams(dp(34), dp(34)));
        TextView message = text(detail, 15, FG, false); message.setPadding(dp(16), 0, 0, 0); box.addView(message, new LinearLayout.LayoutParams(0, -2, 1));
        Dialog dialog = new Dialog(this); dialog.requestWindowFeature(Window.FEATURE_NO_TITLE); dialog.setContentView(box); dialog.setCancelable(false);
        if (dialog.getWindow() != null) dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        ScreenCaptureSettings.apply(this, dialog.getWindow()); dialog.show();
        if (dialog.getWindow() != null) dialog.getWindow().setLayout(Math.min(getResources().getDisplayMetrics().widthPixels - dp(40), dp(420)), -2);
        return dialog;
    }
    private void alert(String title, String description) {
        showDialog(new CardBuilder().setTitle(title).setMessage(description).setPositiveButton("OK", null).create());
    }
    private void showLoading() { frame(tr("Carregando"), tr("Abrindo seu perfil privado…")); }
    private void loadHome() { call("status", new JSONObject(), value -> {
        if (conversation != null) return;
        String target = notificationTarget; notificationTarget = null;
        if (value != null && target != null && hasContact(value, target)) { openConversation(target); return; }
        if (value != null) renderHome(value);
        else { frame(tr("Perfil indisponível"), tr("Não foi possível abrir o estado privado.")); button(tr("Tentar novamente"), this::loadHome); }
    }, false); }
    private static GradientDrawable shape(int color, float radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color); drawable.setCornerRadius(radius);
        return drawable;
    }
    private static GradientDrawable oval(int color) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setShape(GradientDrawable.OVAL); drawable.setColor(color);
        return drawable;
    }
    private static Drawable ripple(Drawable content, Drawable mask) {
        return new RippleDrawable(ColorStateList.valueOf(0x33B78CFF), content, mask);
    }
    private TextView avatar(String name, int size) {
        String label = name == null ? "" : name.trim();
        String initial = label.isEmpty() ? "?" : label.substring(0, label.offsetByCodePoints(0, 1)).toUpperCase(java.util.Locale.ROOT);
        int[] colors = {PURPLE, 0xFF2A9D68, 0xFF5B3BA8, 0xFF1F8F7A, 0xFF9B59D0, 0xFF3C7D4F};
        int color = colors[Math.abs(label.hashCode() % colors.length)];
        TextView view = text(initial, size * 2 / 5, Color.WHITE, true);
        view.setGravity(Gravity.CENTER);
        GradientDrawable background = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{color, 0xFF3B2266});
        background.setShape(GradientDrawable.OVAL); view.setBackground(background);
        return view;
    }
    private TextView logo(int size) {
        TextView view = text("●", size / 3, GREEN, true); view.setGravity(Gravity.CENTER);
        GradientDrawable background = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{PURPLE, 0xFF3B2266});
        background.setShape(GradientDrawable.OVAL); background.setStroke(dp(2), GREEN);
        view.setBackground(background); return view;
    }
    private LinearLayout screen() {
        LinearLayout screen = new LinearLayout(this);
        screen.setOrientation(LinearLayout.VERTICAL); screen.setBackgroundColor(BG);
        root = screen;
        setContentView(screen); applyContentInsets(screen); return screen;
    }
    private TextView action(String label, Runnable run) {
        TextView view = text(label, 15, FG, true); view.setGravity(Gravity.CENTER);
        view.setPadding(dp(12), dp(10), dp(12), dp(10));
        view.setBackground(ripple(null, oval(Color.WHITE)));
        view.setOnClickListener(v -> run.run());
        return view;
    }
    private void menuClosed() {
        homeMenuOpen = false;
        JSONObject pending = pendingHomeStatus;
        pendingHomeStatus = null;
        if (pending != null && conversation == null && !destroyed) renderHome(pending);
    }
    private final class MenuDialog extends Dialog {
        MenuDialog(View anchor, String[] labels, Runnable[] actions, int dangerFrom) {
            super(MainActivity.this);
            requestWindowFeature(Window.FEATURE_NO_TITLE);
            LinearLayout list = new LinearLayout(MainActivity.this); list.setOrientation(LinearLayout.VERTICAL);
            list.setPadding(dp(6), dp(6), dp(6), dp(6)); list.setBackground(cardBackground(dp(18)));
            for (int i = 0; i < labels.length; i++) {
                final Runnable action = actions[i];
                TextView item = text(labels[i], 15, i >= dangerFrom ? 0xFFFF6B7A : FG, false);
                item.setPadding(dp(16), dp(13), dp(16), dp(13));
                item.setBackground(ripple(null, shape(Color.WHITE, dp(12))));
                item.setOnClickListener(v -> { dismiss(); action.run(); }); list.addView(item);
            }
            setContentView(list);
            Window window = getWindow();
            if (window != null) {
                window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
                window.setGravity(Gravity.TOP | Gravity.END);
                int[] location = new int[2]; anchor.getLocationOnScreen(location);
                WindowManager.LayoutParams params = window.getAttributes(); params.y = Math.max(0, location[1] - dp(4)); params.x = dp(12); window.setAttributes(params);
            }
        }
    }
    private void popup(View anchor, String[] labels, Runnable[] actions, int dangerFrom, boolean home) {
        MenuDialog dialog = new MenuDialog(anchor, labels, actions, dangerFrom);
        if (home) { homeMenuOpen = true; dialog.setOnDismissListener(ignored -> menuClosed()); }
        showDialog(dialog);
        if (dialog.getWindow() != null) dialog.getWindow().setLayout(dp(280), -2);
    }
    private int navInset() {
        WindowInsets insets = getWindow().getDecorView().getRootWindowInsets();
        if (insets == null) return 0;
        if (Build.VERSION.SDK_INT >= 30) return insets.getInsets(WindowInsets.Type.navigationBars()).bottom;
        return insets.getSystemWindowInsetBottom();
    }
    private LinearLayout sheetItem(String glyph, int color, String title, String detail, Runnable action) {
        LinearLayout row = new LinearLayout(this); row.setOrientation(LinearLayout.HORIZONTAL); row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(10), dp(10), dp(10), dp(10)); row.setBackground(ripple(null, shape(Color.WHITE, dp(16))));
        TextView icon = text(glyph, 20, Color.WHITE, true); icon.setGravity(Gravity.CENTER);
        GradientDrawable gradient = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{color, 0xFF3B2266}); gradient.setShape(GradientDrawable.OVAL); icon.setBackground(gradient);
        LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(dp(46), dp(46)); iconParams.setMargins(0, 0, dp(14), 0); row.addView(icon, iconParams);
        LinearLayout labels = new LinearLayout(this); labels.setOrientation(LinearLayout.VERTICAL); labels.addView(text(title, 16, FG, true));
        TextView description = text(detail, 13, MUTED, false); description.setPadding(0, dp(2), 0, 0); labels.addView(description);
        row.addView(labels, new LinearLayout.LayoutParams(0, -2, 1)); row.setOnClickListener(v -> action.run()); return row;
    }
    private void inviteSheet() {
        Dialog dialog = new Dialog(this); dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable(); bg.setColor(0xFF1E1929); float radius = dp(28);
        bg.setCornerRadii(new float[]{radius, radius, radius, radius, 0, 0, 0, 0}); bg.setStroke(dp(1), 0x40B78CFF); box.setBackground(bg);
        box.setPadding(dp(14), dp(10), dp(14), dp(18) + navInset());
        View handle = new View(this); handle.setBackground(shape(0xFF4A4258, dp(3)));
        LinearLayout.LayoutParams handleParams = new LinearLayout.LayoutParams(dp(40), dp(5)); handleParams.gravity = Gravity.CENTER_HORIZONTAL; handleParams.setMargins(0, 0, 0, dp(14)); box.addView(handle, handleParams);
        TextView title = text(tr("Nova conversa"), 18, FG, true); title.setPadding(dp(10), 0, 0, dp(8)); box.addView(title);
        box.addView(sheetItem("✉", PURPLE, tr("Criar convite"), tr("Gere um convite e envie por um canal privado"), () -> { dialog.dismiss(); createInvite(); }));
        box.addView(sheetItem("⚿", 0xFF2A9D68, tr("Aceitar convite"), tr("Cole o convite recebido do seu contato"), () -> { dialog.dismiss(); acceptInvite(); }));
        dialog.setContentView(box);
        Window window = dialog.getWindow();
        if (window != null) { window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT)); window.setGravity(Gravity.BOTTOM); window.setWindowAnimations(android.R.style.Animation_InputMethod); }
        homeMenuOpen = true; dialog.setOnDismissListener(ignored -> menuClosed());
        ScreenCaptureSettings.apply(this, window); dialog.show(); if (window != null) window.setLayout(-1, -2);
    }
    private void homeMenu(View anchor) {
        boolean active = ConnectionService.isEnabled();
        popup(anchor, new String[]{tr("Notificações de mensagens"), active ? tr("Desativar conexão em segundo plano") : tr("Ativar conexão em segundo plano"), tr("Configurações")},
            new Runnable[]{this::requestNotifications, () -> { if (active) { ConnectionService.disable(this); loadHome(); } else requestBackgroundConnection(); }, () -> startActivity(new Intent(this, SettingsActivity.class))}, 3, true);
    }
    private void renderHome(JSONObject status) {
        if (homeMenuOpen) { pendingHomeStatus = status; return; }
        if (!status.optBoolean("profile", false)) {
            LinearLayout screen = screen(); screen.setGravity(Gravity.CENTER_HORIZONTAL);
            LinearLayout body = new LinearLayout(this); body.setOrientation(LinearLayout.VERTICAL); body.setGravity(Gravity.CENTER);
            body.setPadding(dp(32), 0, dp(32), dp(24)); screen.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));
            body.addView(logo(120), new LinearLayout.LayoutParams(dp(120), dp(120)));
            TextView title = text("Privmsg", 30, FG, true); title.setPadding(0, dp(24), 0, dp(8)); body.addView(title);
            TextView info = text(tr("Mensagens cifradas com OpenPGP. Escolha uma conexão Tor ou Nostr ao criar uma conversa.\nSem telefone, e-mail ou nome civil."), 15, MUTED, false);
            info.setGravity(Gravity.CENTER); body.addView(info);
            TextView create = action(tr("Criar perfil"), () -> call("create_profile", new JSONObject(), value -> { if (value != null) loadHome(); }, false));
            create.setTextColor(BG); create.setBackground(ripple(shape(GREEN, dp(24)), shape(Color.WHITE, dp(24))));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2); lp.setMargins(dp(32), 0, dp(32), dp(32)); screen.addView(create, lp);
            return;
        }
        LinearLayout screen = screen();
        LinearLayout top = new LinearLayout(this); top.setGravity(Gravity.CENTER_VERTICAL); top.setPadding(dp(18), 0, dp(4), 0); top.setBackgroundColor(BAR);
        top.addView(logo(32), new LinearLayout.LayoutParams(dp(32), dp(32)));
        LinearLayout titles = new LinearLayout(this); titles.setOrientation(LinearLayout.VERTICAL); titles.setPadding(dp(12), 0, 0, 0);
        titles.addView(text("Privmsg", 18, FG, true)); titles.addView(text("Tor · Nostr · OpenPGP", 13, GREEN, false));
        top.addView(titles, new LinearLayout.LayoutParams(0, -2, 1));
        TextView more = action("⋮", () -> {}); more.setContentDescription(tr("Mais opções")); more.setOnClickListener(this::homeMenu); top.addView(more, new LinearLayout.LayoutParams(dp(48), dp(48)));
        screen.addView(top, new LinearLayout.LayoutParams(-1, dp(60)));
        FrameLayout body = new FrameLayout(this); screen.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));
        ScrollView scroll = new ScrollView(this); scroll.setFillViewport(true);
        LinearLayout list = new LinearLayout(this); list.setOrientation(LinearLayout.VERTICAL); scroll.addView(list); body.addView(scroll);
        JSONArray contacts = status.optJSONArray("contacts");
        int shown = 0;
        if (contacts != null) for (int i = 0; i < contacts.length(); i++) {
            JSONObject item = contacts.optJSONObject(i); if (item == null) continue;
            String id = item.optString("id", ""); if (id.isEmpty()) continue;
            String alias = item.optString("alias", tr("Contato"));
            LinearLayout row = new LinearLayout(this); row.setGravity(Gravity.CENTER_VERTICAL); row.setPadding(dp(14), dp(10), dp(14), dp(10));
            row.setBackground(ripple(null, shape(Color.WHITE, 0))); row.setOnClickListener(v -> openConversation(id));
            row.addView(avatar(alias, 54), new LinearLayout.LayoutParams(dp(54), dp(54)));
            LinearLayout column = new LinearLayout(this); column.setOrientation(LinearLayout.VERTICAL); column.setPadding(dp(14), 0, 0, 0);
            column.addView(text(alias, 16, FG, true)); column.addView(text(transportLabel(item.optString("transport", "")) + " · " + displayState(item.optString("state", "pending")), 14, MUTED, false));
            row.addView(column, new LinearLayout.LayoutParams(0, -2, 1)); list.addView(row); shown++;
        }
        if (shown == 0) {
            LinearLayout empty = new LinearLayout(this); empty.setOrientation(LinearLayout.VERTICAL); empty.setGravity(Gravity.CENTER); empty.setPadding(dp(40), dp(80), dp(40), dp(40));
            empty.addView(logo(72), new LinearLayout.LayoutParams(dp(72), dp(72)));
            TextView title = text(tr("Nenhuma conversa ainda"), 18, FG, true); title.setPadding(0, dp(18), 0, dp(6)); empty.addView(title);
            TextView info = text(tr("Toque no botão verde para criar ou aceitar um convite."), 14, MUTED, false); info.setGravity(Gravity.CENTER); empty.addView(info); list.addView(empty);
        }
        TextView fab = text("+", 28, BG, true); fab.setGravity(Gravity.CENTER); fab.setElevation(dp(6));
        fab.setContentDescription(tr("Criar ou aceitar convite")); fab.setBackground(ripple(oval(GREEN), oval(Color.WHITE)));
        fab.setOnClickListener(v -> inviteSheet());
        FrameLayout.LayoutParams fp = new FrameLayout.LayoutParams(dp(58), dp(58), Gravity.BOTTOM | Gravity.END);
        fp.setMargins(0, 0, dp(20), dp(20)); body.addView(fab, fp);
    }
    private EditText inviteField(LinearLayout fields, String title, String hint) {
        EditText field = input(hint);
        field.setId(View.generateViewId());
        TextView label = text(title, 14, FG, true);
        label.setPadding(0, fields.getChildCount() == 0 ? 0 : dp(12), 0, dp(6));
        label.setLabelFor(field.getId());
        fields.addView(label);
        fields.addView(field);
        return field;
    }
    private CheckBox anonymousNickname(LinearLayout fields, EditText nickname) {
        CheckBox anonymous = styledChoice(new CheckBox(this), tr("Usar apelido aleatório"));
        anonymous.setOnCheckedChangeListener((button, checked) -> nickname.setEnabled(!checked));
        fields.addView(anonymous);
        return anonymous;
    }
    private View scrollInviteFields(LinearLayout fields) {
        fields.setPadding(0, dp(4), 0, 0);
        fields.setOrientation(LinearLayout.VERTICAL);
        return fields;
    }
    private boolean addNickname(JSONObject request, EditText nickname, CheckBox anonymous) {
        try {
            if (anonymous.isChecked()) request.put("anonymous", true);
            else request.put("nickname", RelationNickname.validate(nickname.getText().toString()));
            return true;
        } catch (IllegalArgumentException invalid) {
            nickname.setError(tr("Informe um apelido de até 32 caracteres em uma linha ou escolha um apelido aleatório."));
            nickname.requestFocus();
        } catch (org.json.JSONException invalid) { return false; }
        return false;
    }
    private void createInvite() {
        LinearLayout fields = new LinearLayout(this);
        final EditText alias = inviteField(fields, tr("Nome do chat"), tr("Como o contato aparecerá para você"));
        final EditText nickname = inviteField(fields, tr("Apelido"), tr("Como você aparecerá para o contato"));
        CheckBox anonymous = anonymousNickname(fields, nickname);
        TextView connectionLabel = text(tr("Conexão"), 14, FG, true); connectionLabel.setPadding(0, dp(12), 0, 0);
        fields.addView(connectionLabel);
        RadioGroup transports = new RadioGroup(this);
        RadioButton tor = styledChoice(new RadioButton(this), tr("Tor (padrão)"));
        RadioButton nostr = styledChoice(new RadioButton(this), "Nostr");
        transports.addView(tor); transports.addView(nostr); transports.check(tor.getId()); fields.addView(transports);
        TextView nostrWarning = text(tr("O Nostr usa o relay relay.nostr.net. Ele vê seu IP, horários e volume de tráfego e pode relacionar suas conversas pelo IP. O app tenta solicitar a exclusão e define expiração. O pedido pode falhar e o relay pode guardar cópias."), 13, MUTED, false);
        nostrWarning.setLineSpacing(0, 1.15f); nostrWarning.setPadding(0, dp(2), 0, dp(4));
        nostrWarning.setVisibility(View.GONE); fields.addView(nostrWarning);
        CheckBox restricted = styledChoice(new CheckBox(this), tr("Convite com acesso restrito (experimental)"));
        fields.addView(restricted);
        transports.setOnCheckedChangeListener((group, selected) -> {
            boolean usingNostr = selected == nostr.getId();
            nostrWarning.setVisibility(usingNostr ? View.VISIBLE : View.GONE);
            restricted.setEnabled(!usingNostr);
        });
        TextView restrictedInfo = text(tr("Requer uma versão compatível. Quem tiver o convite pode tentar acessar o contato; compartilhe-o por um canal privado."), 13, MUTED, false);
        restrictedInfo.setLineSpacing(0, 1.15f); fields.addView(restrictedInfo);
        CardDialog dialog = new CardBuilder().setTitle(tr("Criar convite")).setView(scrollInviteFields(fields))
            .setNegativeButton(tr("Cancelar"), null).setPositiveButton(tr("Criar"), null).create();
        dialog.setOnShowListener(ignored -> dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(view -> {
            String name = alias.getText().toString().trim();
            if (name.isEmpty() || name.length() > 80) {
                alias.setError(tr("Informe um nome para o chat de até 80 caracteres."));
                alias.requestFocus();
                return;
            }
            JSONObject request = args("alias", name);
            if (!addNickname(request, nickname, anonymous)) return;
            boolean usingNostr = transports.getCheckedRadioButtonId() == nostr.getId();
            if (usingNostr) try { request.put("relay", "wss://relay.nostr.net"); } catch (org.json.JSONException impossible) { return; }
            Button submit = dialog.getButton(DialogInterface.BUTTON_POSITIVE);
            submit.setEnabled(false);
            call(usingNostr ? "create_invite_v3" : restricted.isChecked() ? "create_invite_v2" : "create_invite", request, result -> {
                if (result == null) { submit.setEnabled(true); return; }
                String invite = result.optString("invite", "");
                if (invite.isEmpty()) { submit.setEnabled(true); alert(tr("Convite indisponível"), tr("Não foi possível criar o convite.")); return; }
                dialog.dismiss();
                loadHome();
                showInviteOptions(invite);
            }, false);
        }));
        showDialog(dialog);
    }
    private Button inviteButton;
    private void reopenInvite() {
        final String relation = conversation;
        if (relation == null) return;
        call("show_invite", args("relation", relation), result -> {
            if (result == null || !relation.equals(conversation)) return;
            String invite = result.optString("invite", "");
            if (!invite.isEmpty()) showInviteOptions(invite);
        }, false);
    }
    private void showInviteOptions(String invite) {
        CardDialog dialog=new CardBuilder().setTitle(tr("Convite privado"))
            .setMessage(tr("Quem tiver este convite pode tentar usá-lo. Compartilhe apenas por um canal privado. Ao copiar ou compartilhar, outros aplicativos e o histórico da área de transferência podem guardar uma cópia."))
            .setPositiveButton(tr("Compartilhar"), (d,w) -> {
                Intent share=new Intent(Intent.ACTION_SEND); share.setType("text/plain"); share.putExtra(Intent.EXTRA_TEXT,invite);
                startActivity(Intent.createChooser(share,tr("Compartilhar convite privado")));
            })
            .setNeutralButton(tr("Mostrar QR"), (d,w) -> showInviteQr(invite))
            .setNegativeButton(tr("Copiar"), (d,w) -> copyInvite(invite))
            .create();
        showDialog(dialog);
    }
    private void copyInvite(String invite) {
        ClipboardManager clipboard=(ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
        if(clipboard==null) { alert(tr("Não foi possível copiar"),tr("Compartilhe o convite por um canal privado.")); return; }
        clipboard.setPrimaryClip(inviteClip(invite, tr("Convite privado")));
        alert(tr("Convite copiado"),tr("A área de transferência ou outros aplicativos podem manter uma cópia. Apague-a quando terminar."));
    }
    static ClipData inviteClip(String invite) {
        return inviteClip(invite, "Convite privado");
    }
    private static ClipData inviteClip(String invite, String label) {
        ClipData clip=ClipData.newPlainText(label,invite);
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
                    CardDialog unavailable=new CardBuilder().setTitle(tr("QR indisponível"))
                        .setMessage(tr("Não foi possível exibir este convite em um único QR. Você ainda pode copiá-lo ou compartilhá-lo por um canal privado."))
                        .setPositiveButton(tr("Copiar"),(d,w)->copyInvite(invite))
                        .setNegativeButton(tr("Compartilhar"),(d,w)-> {
                            Intent share=new Intent(Intent.ACTION_SEND);share.setType("text/plain");share.putExtra(Intent.EXTRA_TEXT,invite);
                            startActivity(Intent.createChooser(share,tr("Compartilhar convite privado")));
                        }).create();
                    showDialog(unavailable);
                    return;
                }
                ImageView image=new ImageView(this); image.setImageBitmap(value); image.setAdjustViewBounds(true);
                image.setContentDescription(tr("QR do convite privado")); image.setBackgroundColor(Color.WHITE);
                if(image.getDrawable() instanceof android.graphics.drawable.BitmapDrawable)
                    ((android.graphics.drawable.BitmapDrawable)image.getDrawable()).setFilterBitmap(false);
                CardDialog dialog=new CardBuilder().setTitle(tr("Convite privado"))
                    .setMessage(tr("Mostre somente ao contato. Um leitor de QR de outro aplicativo também pode guardar o convite."))
                    .setView(image).setNegativeButton(tr("Voltar"),(d,w)->showInviteOptions(invite)).setPositiveButton(tr("Fechar"),null).create();
                showDialog(dialog);
            });
        });
    }
    private void acceptInvite() { acceptInvite(null, null); }
    private void acceptInvite(String scanned, ScanDraft draft) {
        LinearLayout fields = new LinearLayout(this);
        final EditText invitation = inviteField(fields, tr("Convite"), tr("Cole o convite recebido"));
        if (scanned != null) invitation.setText(scanned);
        else if (draft != null) invitation.setText(draft.invite);
        invitation.addTextChangedListener(new android.text.TextWatcher() {
            private boolean updating;
            private int inserted;
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) { if (!updating) inserted = count; }
            @Override public void afterTextChanged(android.text.Editable text) {
                if (updating || inserted <= 1) return;
                String original = text.toString();
                String cleaned = InviteInput.normalizeInsertion(original, inserted);
                if (!original.equals(cleaned)) {
                    updating = true;
                    try { text.replace(0, text.length(), cleaned); }
                    finally { updating = false; }
                }
                inserted = 0;
            }
        });
        Button scan = cardButton(tr("Escanear QR"), false, false);
        LinearLayout.LayoutParams scanParams = new LinearLayout.LayoutParams(-1, -2); scanParams.setMargins(0, dp(8), 0, 0);
        scan.setTextColor(GREEN);
        GradientDrawable scanOutline = shape(Color.TRANSPARENT, dp(22)); scanOutline.setStroke(dp(1), 0x803DDC84);
        scan.setBackground(ripple(scanOutline, shape(Color.WHITE, dp(22))));
        fields.addView(scan, scanParams);
        final EditText nickname = inviteField(fields, tr("Apelido"), tr("Como você aparecerá para o contato"));
        CheckBox anonymous = anonymousNickname(fields, nickname);
        if (draft != null) { nickname.setText(draft.nickname); anonymous.setChecked(draft.anonymous); }
        scan.setOnClickListener(view -> {
            scannedInviteField = invitation;
            scanDraft = new ScanDraft(nickname.getText().toString(), anonymous.isChecked(), invitation.getText().toString());
            try { startActivityForResult(new Intent(this, InviteScanActivity.class), SCAN_INVITE); }
            catch (RuntimeException unavailable) { scannedInviteField = null; scanDraft = null; alert(tr("Câmera indisponível"), tr("Não foi possível iniciar a leitura do QR neste aparelho.")); }
        });
        CardDialog dialog = new CardBuilder().setTitle(tr("Aceitar convite"))
            .setMessage(tr("O nome do chat vem do apelido informado no convite.")).setView(scrollInviteFields(fields))
            .setNegativeButton(tr("Cancelar"), null).setPositiveButton(tr("Aceitar"), null).create();
        dialog.setOnShowListener(ignored -> dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(view -> {
            String code = InviteInput.normalize(invitation.getText().toString());
            if (code != null && !code.equals(invitation.getText().toString())) invitation.setText(code);
            if (!InviteInput.looksComplete(code)) { alert(tr("Convite incompleto ou inválido"), tr("Confira se você copiou o convite inteiro e tente novamente.")); return; }
            JSONObject request = args("invite", code);
            if (!addNickname(request, nickname, anonymous)) return;
            acceptValidatedInvite(dialog,request);
        }));
        showDialog(dialog);
    }
    private void acceptValidatedInvite(CardDialog dialog, JSONObject request) {
        dialog.getButton(DialogInterface.BUTTON_POSITIVE).setEnabled(false);
        call("accept_selected_invite", request, result -> {
            dialog.getButton(DialogInterface.BUTTON_POSITIVE).setEnabled(true);
            if(result==null) return;
            if(result.has("consent")) {
                String mode=result.optString("consent");
                boolean mailbox="nostr_mailbox".equals(mode);
                if(!mailbox && !"nostr".equals(mode)) return;
                String warning=mailbox ? "O convite e os arquivos usam relay.nostr.net. Os textos e recibos ficam temporariamente no relay de caixa postal que você configurou. Ambos podem observar horários e volume de tráfego."
                    : "Esta conversa usará relay.nostr.net. O relay vê seu IP, horários e volume de tráfego e pode relacionar suas conversas pelo IP. O app tenta solicitar a exclusão e define expiração. O pedido pode falhar e o relay pode guardar cópias.";
                showDialog(new CardBuilder().setTitle(tr("Conexão Nostr")).setMessage(tr(warning))
                    .setNegativeButton(tr("Cancelar"),null).setPositiveButton(tr("Continuar"),(confirmation,which) -> {
                        try { request.put("consent",mode); } catch(org.json.JSONException invalid) { return; }
                        acceptValidatedInvite(dialog,request);
                    }).create());
                return;
            }
            dialog.dismiss();
            String id = result.optString("relation", ""); if (id.isEmpty()) loadHome(); else openConversation(id);
        }, false);
    }
    private static boolean hasContact(JSONObject status, String id) {
        JSONArray list = status.optJSONArray("contacts");
        if (list != null) for (int i = 0; i < list.length(); i++) {
            JSONObject c = list.optJSONObject(i);
            if (c != null && id.equals(c.optString("id", c.optString("relation", "")))) return true;
        }
        return false;
    }
    private void openConversation(String id) {
        MessageNotifications.opened(getApplicationContext(), id);
        clearWaveforms();
        readVisibilityGeneration++;
        readReported.clear();
        conversation = id;
        inviteUsedNoticeShown = false;
        currentConversation = null;
        renderedMessagesDigest = null; renderedAlias = null; renderedItemDigests = null;
        displayedMessageIds = null;
        replyingTo = null; scrollToLatest = true;
        LinearLayout screen = screen();
        LinearLayout top = new LinearLayout(this); top.setGravity(Gravity.CENTER_VERTICAL); top.setBackgroundColor(BAR);
        top.addView(action("←", () -> { clearWaveforms(); closeVoice(); readVisibilityGeneration++; conversation = null; loadHome(); }), new LinearLayout.LayoutParams(dp(48), dp(48)));
        conversationAvatar = avatar("?", 40);
        LinearLayout.LayoutParams avatarParams = new LinearLayout.LayoutParams(dp(40), dp(40));
        avatarParams.setMargins(0, 0, dp(12), 0); top.addView(conversationAvatar, avatarParams);
        LinearLayout headings = new LinearLayout(this); headings.setOrientation(LinearLayout.VERTICAL);
        conversationTitle = text(tr("Conversa"), 18, FG, true); stateLabel = text(tr("Pendente de verificação"), 13, MUTED, false);
        headings.addView(conversationTitle); headings.addView(stateLabel);
        top.addView(headings, new LinearLayout.LayoutParams(0, -2, 1));
        TextView more = action("⋮", () -> {}); more.setContentDescription(tr("Opções da conversa"));
        more.setOnClickListener(v -> popup(more, new String[]{tr("Atualizar"), tr("Bloquear contato"), tr("Encerrar relação")},
            new Runnable[]{this::refreshConversation, () -> confirmRelationAction(tr("Bloquear contato?"), tr("Mensagens desta relação deixarão de ser aceitas."), "block"),
                () -> confirmRelationAction(tr("Encerrar relação?"), tr("A relação será removida deste aparelho. Para voltar a conversar, crie outro convite e compare as novas chaves."), "end")}, 1, false));
        top.addView(more, new LinearLayout.LayoutParams(dp(48), dp(48))); screen.addView(top, new LinearLayout.LayoutParams(-1, dp(60)));
        LinearLayout verification = new LinearLayout(this); verification.setGravity(Gravity.CENTER_VERTICAL);
        verification.setPadding(dp(14), dp(8), dp(10), dp(8)); verification.setBackground(cardBackground(dp(18)));
        LinearLayout verificationDetails = new LinearLayout(this); verificationDetails.setOrientation(LinearLayout.VERTICAL);
        verificationDetails.addView(text(tr("Verificação do contato"), 14, FG, true));
        verificationHint = text(tr("Aguardando identidade do contato."), 12, MUTED, false);
        verificationDetails.addView(verificationHint);
        verification.addView(verificationDetails, new LinearLayout.LayoutParams(0, -2, 1));
        verifyButton = cardButton(tr("Verificar"), true, false); verifyButton.setContentDescription(tr("Comparar fingerprints"));
        verifyButton.setOnClickListener(v -> verifyConversation()); verifyButton.setEnabled(false);
        verification.addView(verifyButton);
        // The invitation stays available until it is accepted or expires.
        inviteButton = cardButton(tr("Ver convite"), false, false); inviteButton.setVisibility(View.GONE);
        inviteButton.setOnClickListener(v -> reopenInvite());
        LinearLayout.LayoutParams inviteParams = new LinearLayout.LayoutParams(-2, -2); inviteParams.setMargins(dp(6), 0, 0, 0);
        verification.addView(inviteButton, inviteParams);
        LinearLayout.LayoutParams verifyParams = new LinearLayout.LayoutParams(-1, -2); verifyParams.setMargins(dp(12), dp(8), dp(12), dp(8)); screen.addView(verification, verifyParams);
        pageScroll = new ScrollView(this); pageScroll.setFillViewport(true);
        pageScroll.setOnScrollChangeListener((view, x, y, oldX, oldY) -> { scheduleVisibleReadReceipts(); scheduleVisibleWaveforms(); });
        pageScroll.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xFF120E1A, BG, 0xFF0A1410}));
        messages = new LinearLayout(this); messages.setOrientation(LinearLayout.VERTICAL); messages.setPadding(dp(8), dp(8), dp(8), dp(8)); pageScroll.addView(messages);
        screen.addView(pageScroll, new LinearLayout.LayoutParams(-1, 0, 1));
        // Files still arriving through the mailbox: real progress, outside the history.
        mailboxIncoming = text("", 12, MUTED, false); mailboxIncoming.setBackgroundColor(BAR);
        mailboxIncoming.setPadding(dp(14), dp(6), dp(14), dp(6)); mailboxIncoming.setVisibility(View.GONE);
        screen.addView(mailboxIncoming, new LinearLayout.LayoutParams(-1, -2));
        replyPreview = new LinearLayout(this); replyPreview.setOrientation(LinearLayout.HORIZONTAL); replyPreview.setGravity(Gravity.CENTER_VERTICAL);
        replyPreview.setBackgroundColor(BAR); replyPreview.setPadding(dp(12), dp(8), dp(4), 0);
        View replyAccent = new View(this); replyAccent.setBackground(shape(GREEN, dp(2)));
        LinearLayout.LayoutParams accentParams = new LinearLayout.LayoutParams(dp(3), -1); accentParams.setMargins(0, 0, dp(10), 0);
        replyPreview.addView(replyAccent, accentParams);
        replyDescription = text("", 14, MUTED, false); replyDescription.setMaxLines(2); replyDescription.setEllipsize(android.text.TextUtils.TruncateAt.END);
        replyPreview.addView(replyDescription, new LinearLayout.LayoutParams(0, -2, 1));
        TextView cancelReply = action("✕", this::clearReply); cancelReply.setTextColor(MUTED); cancelReply.setContentDescription(tr("Cancelar resposta"));
        replyPreview.addView(cancelReply, new LinearLayout.LayoutParams(dp(48), dp(48)));
        replyPreview.setVisibility(View.GONE); screen.addView(replyPreview);
        LinearLayout bar = new LinearLayout(this); bar.setOrientation(LinearLayout.HORIZONTAL); bar.setGravity(Gravity.BOTTOM);
        bar.setBackgroundColor(BAR); bar.setPadding(dp(8), dp(6), dp(8), dp(6));
        attachButton = new Button(this); attachButton.setText("+"); attachButton.setContentDescription(tr("Enviar arquivo, áudio ou vídeo"));
        attachButton.setTextSize(22); attachButton.setMinWidth(0); attachButton.setMinimumWidth(0); attachButton.setMinHeight(0); attachButton.setMinimumHeight(0);
        attachButton.setPadding(0, 0, 0, dp(2)); attachButton.setStateListAnimator(null);
        attachButton.setTextColor(FG); attachButton.setBackground(ripple(oval(SURFACE), oval(Color.WHITE)));
        attachButton.setOnClickListener(v -> pickAttachment()); attachButton.setEnabled(false);
        LinearLayout.LayoutParams attachParams = new LinearLayout.LayoutParams(dp(40), dp(40)); attachParams.setMargins(0, 0, dp(6), 0);
        bar.addView(attachButton, attachParams);
        composer = input(tr("Escreva uma mensagem")); composer.setSingleLine(false); composer.setMaxLines(5);
        composer.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        composer.setPadding(dp(16), dp(11), dp(16), dp(11)); composer.setTextSize(16); composer.setMinHeight(dp(40));
        bar.addView(composer, new LinearLayout.LayoutParams(0, -2, 1));
        sendButton = new Button(this); sendButton.setAllCaps(false); sendButton.setText("➤"); sendButton.setContentDescription(tr("Enviar")); sendButton.setEnabled(false);
        sendButton.setTextSize(18); sendButton.setMinWidth(0); sendButton.setMinimumWidth(0); sendButton.setMinHeight(0); sendButton.setMinimumHeight(0);
        sendButton.setPadding(dp(2), 0, 0, 0); sendButton.setStateListAnimator(null);
        sendButton.setTextColor(BG); sendButton.setBackground(ripple(oval(GREEN), oval(Color.WHITE)));
        sendButton.setOnClickListener(v -> {
            if (messageSending) return;
            String text = composer.getText().toString(); if (text.isEmpty()) return;
            JSONObject request = args("relation", conversation); try { request.put("text", text); } catch (Exception ignored) { return; }
            String replyAtSend = replyingTo;
            try { if (replyAtSend != null) request.put("reply_to", replyAtSend); } catch (Exception ignored) { return; }
            String idAtSend = conversation;
            messageSending = true; sendButton.setEnabled(false);
            call("send_message", request, result -> {
                messageSending = false;
                if (conversation != null && currentConversation != null) updateConversation(currentConversation);
                if (result != null && idAtSend.equals(conversation)) {
                    // The delayed indicator leaves the composer usable; do not
                    // erase a new draft written while this message was queued.
                    if (text.equals(composer.getText().toString())) composer.setText("");
                    if (java.util.Objects.equals(replyAtSend, replyingTo)) clearReply();
                    scrollToLatest = true; refreshConversation();
                }
            }, false);
        });
        LinearLayout.LayoutParams sendParams = new LinearLayout.LayoutParams(dp(40), dp(40)); sendParams.setMargins(dp(6), 0, 0, 0); bar.addView(sendButton, sendParams); screen.addView(bar);
        refreshConversation();
    }
    private void confirmRelationAction(String title, String detail, String action) {
        final String id = conversation;
        showDialog(new CardBuilder().setTitle(title).setMessage(detail).setDanger().setNegativeButton(tr("Cancelar"), null).setPositiveButton(tr("Confirmar"), (d, w) -> {
            closeVoice();
            call(action, args("relation", id), result -> { if (result != null) { conversation = null; loadHome(); } }, false);
        }).create());
    }
    private void refreshConversation() {
        final String id = conversation; if (id == null) return;
        call("get_conversation", args("relation", id), value -> { if (value != null && id.equals(conversation)) updateConversation(value); }, false);
    }
    private String safeName(String name) {
        if (name == null) return tr("arquivo");
        name = name.replaceAll("[\\/\\\\\\p{Cntrl}]", "_").trim();
        if (name.length() > 120) name = name.substring(0, 120);
        return name.isEmpty() || name.equals(".") || name.equals("..") ? tr("arquivo") : name;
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
        showDialog(new CardBuilder().setTitle(tr("Enviar arquivo"))
            .setMessage(tr("Escolha um arquivo, áudio ou vídeo de até 50 MiB. Para enviar e receber arquivos, as duas pessoas precisam usar a versão atualizada do Privmsg. A transferência pode demorar e exige os dois aplicativos conectados."))
            .setNegativeButton(tr("Cancelar"), null).setNeutralButton(tr("Gravar áudio"), (d, w) -> requestVoice()).setPositiveButton(tr("Escolher"), (d, w) -> {
                pendingRelation = conversation; pendingAttachment = null;
                Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
                try { startActivityForResult(pick, PICK_ATTACHMENT); }
                catch (RuntimeException e) { alert(tr("Seletor indisponível"), tr("Não foi possível escolher um arquivo neste aparelho.")); }
            }).create());
    }
    private void requestVoice() {
        if (conversation == null || voiceSending || voiceDialog != null) return;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            voicePermissionRelation = conversation;
            try { requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, RECORD_VOICE); }
            catch (RuntimeException error) {
                voicePermissionRelation = null;
                alert(tr("Microfone desativado"), tr("Permita o acesso ao microfone nas configurações do Android para gravar áudios."));
            }
        } else showVoiceRecorder();
    }
    private void showVoiceRecorder() {
        if (conversation == null) return;
        final String relation = conversation;
        LinearLayout body = new LinearLayout(this); body.setOrientation(LinearLayout.VERTICAL);
        TextView status = text(tr("Toque em Iniciar para gravar até 2 minutos."), 15, MUTED, false);
        body.addView(status);
        status.setLineSpacing(0, 1.2f);
        CheckBox distorted = styledChoice(new CheckBox(this), tr("Voz distorcida"));
        LinearLayout.LayoutParams distortedParams = new LinearLayout.LayoutParams(-1, -2); distortedParams.setMargins(0, dp(10), 0, 0);
        body.addView(distorted, distortedParams);
        TextView explanation = text(tr("A voz fica mais grave e lenta. A distorção não garante anonimato."), 13, MUTED, false);
        explanation.setLineSpacing(0, 1.15f);
        body.addView(explanation);
        CardDialog dialog = new CardBuilder().setTitle(tr("Gravar áudio")).setView(body)
            .setNegativeButton(tr("Cancelar"), null).setNeutralButton(tr("Ouvir"), null)
            .setPositiveButton(tr("Iniciar"), null).create();
        voiceDialog = dialog;
        dialog.setOnDismissListener(ignored -> {
            if (voiceDialog != dialog) return;
            voiceDialog = null;
            discardVoice();
        });
        showDialog(dialog);
        Button action = dialog.getButton(DialogInterface.BUTTON_POSITIVE);
        Button preview = dialog.getButton(DialogInterface.BUTTON_NEUTRAL);
        preview.setEnabled(false);
        preview.setOnClickListener(v -> { if (voiceData != null) playVoice(voiceData, false); });
        action.setOnClickListener(v -> {
            if (voiceRecording == null && voiceData == null) {
                try {
                    voiceRecording = new VoiceRecording(() -> main.post(() -> {
                        if (voiceDialog == dialog && voiceRecording != null) finishVoice(dialog, status, distorted, action, preview);
                    }));
                    distorted.setEnabled(false); status.setText(tr("Gravando…")); action.setText(tr("Parar"));
                } catch (RuntimeException error) {
                    alert(tr("Não foi possível gravar"), tr("Verifique a permissão do microfone e tente novamente."));
                }
            } else if (voiceRecording != null) finishVoice(dialog, status, distorted, action, preview);
            else if (voiceData != null && relation.equals(conversation)) {
                stopVoicePlayer(); voiceSending = true; dialog.setCancelable(false);
                action.setEnabled(false); preview.setEnabled(false); dialog.getButton(DialogInterface.BUTTON_NEGATIVE).setEnabled(false);
                JSONObject input = args("relation", relation);
                try { input.put("audio", voiceData); } catch (Exception impossible) { voiceSending = false; dialog.dismiss(); return; }
                call("send_voice", input, value -> {
                    voiceSending = false;
                    if (value != null) {
                        dialog.dismiss();
                        if (voiceData != null) { java.util.Arrays.fill(voiceData, (byte) 0); voiceData = null; }
                        if (relation.equals(conversation)) { scrollToLatest = true; refreshConversation(); }
                    } else if (dialog.isShowing()) {
                        dialog.setCancelable(true); action.setEnabled(true); preview.setEnabled(true);
                        dialog.getButton(DialogInterface.BUTTON_NEGATIVE).setEnabled(true);
                    } else if (voiceData != null) { java.util.Arrays.fill(voiceData, (byte) 0); voiceData = null; }
                }, false);
            }
        });
    }
    private void finishVoice(CardDialog dialog, TextView status, CheckBox distorted, Button action, Button preview) {
        VoiceRecording recording = voiceRecording; voiceRecording = null;
        try {
            voiceData = recording.finish(distorted.isChecked());
            status.setText(tr("Áudio pronto para envio.")); action.setText(tr("Enviar")); preview.setEnabled(true);
        } catch (RuntimeException error) {
            recording.cancel(); dialog.dismiss();
            alert(tr("Não foi possível gravar"), tr("Verifique a permissão do microfone e tente novamente."));
        }
    }
    private void closeVoice() {
        CardDialog dialog = voiceDialog; voiceDialog = null;
        discardVoice();
        if (dialog != null) dialog.dismiss();
    }
    private void discardVoice() {
        stopVoicePlayer();
        VoiceRecording recording = voiceRecording; voiceRecording = null;
        if (recording != null) recording.cancel();
        if (!voiceSending && voiceData != null) { java.util.Arrays.fill(voiceData, (byte) 0); voiceData = null; }
    }
    private static String formatAudioTime(long milliseconds) {
        long seconds = Math.max(0, milliseconds / 1000);
        return String.format(java.util.Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60);
    }
    private final class AudioWaveformView extends View {
        final String message;
        final TextView clock;
        private float[] peaks;
        private float progress;
        private final android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        AudioWaveformView(String message, TextView clock) {
            super(MainActivity.this); this.message = message; this.clock = clock;
            setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            paint.setStrokeCap(android.graphics.Paint.Cap.ROUND);
        }
        void setPeaks(VoiceWaveform.Result result) {
            peaks = result == null ? null : result.peaks;
            if (result != null && !message.equals(playingMessage)) clock.setText(formatAudioTime(result.durationMillis));
            invalidate();
        }
        void setProgress(float value) { progress = Math.max(0f, Math.min(1f, value)); invalidate(); }
        @Override protected void onDraw(android.graphics.Canvas canvas) {
            super.onDraw(canvas);
            float middle = getHeight() / 2f;
            if (peaks == null || peaks.length == 0) {
                paint.setColor(0x668E859E); paint.setStrokeWidth(dp(2));
                canvas.drawLine(dp(2), middle, Math.max(dp(2), getWidth() - dp(2)), middle, paint); return;
            }
            float step = (float)getWidth() / peaks.length;
            paint.setStrokeWidth(Math.max(1f, Math.min(dp(2), step * .55f)));
            for (int i=0; i<peaks.length; i++) {
                float x = (i + .5f) * step;
                float half = Math.max(dp(1), Math.min(1f, peaks[i]) * (getHeight() / 2f - dp(2)));
                paint.setColor((i + .5f) / peaks.length <= progress ? GREEN : 0xFFC0B6CE);
                canvas.drawLine(x, middle - half, x, middle + half, paint);
            }
        }
    }
    private AudioWaveformView findWaveform(View view) {
        if (view instanceof AudioWaveformView) return (AudioWaveformView)view;
        if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup)view;
            for (int i=0; i<group.getChildCount(); i++) {
                AudioWaveformView found = findWaveform(group.getChildAt(i)); if (found != null) return found;
            }
        }
        return null;
    }
    private void clearWaveforms() {
        waveformGeneration++; waveformActive = false; main.removeCallbacks(waveformScan);
        for (VoiceWaveform.Result result : waveformCache.values()) java.util.Arrays.fill(result.peaks, 0f);
        waveformCache.clear(); waveformAttempted.clear();
        if (messages != null) for (int i=0; i<messages.getChildCount(); i++) {
            AudioWaveformView wave = findWaveform(messages.getChildAt(i)); if (wave != null) wave.setPeaks(null);
        }
    }
    private void scheduleVisibleWaveforms() {
        main.removeCallbacks(waveformScan);
        if (!destroyed && activityVisible && conversation != null) main.postDelayed(waveformScan, 250);
    }
    private void loadVisibleWaveform() {
        if (destroyed || !activityVisible || conversation == null || messages == null || waveformActive) return;
        final String relation = conversation;
        AudioWaveformView chosen = null;
        for (int i=0; i<messages.getChildCount(); i++) {
            AudioWaveformView wave = findWaveform(messages.getChildAt(i)); if (wave == null) continue;
            android.graphics.Rect bounds = new android.graphics.Rect();
            if (!wave.isShown() || !wave.getGlobalVisibleRect(bounds) || bounds.width() <= 0 || bounds.height() <= 0) continue;
            VoiceWaveform.Result cached = waveformCache.get(wave.message);
            if (cached != null) { wave.setPeaks(cached); continue; }
            if (!waveformAttempted.contains(wave.message)) { chosen = wave; break; }
        }
        if (chosen == null) return;
        final AudioWaveformView wave = chosen;
        final String message = wave.message; final long generation = waveformGeneration;
        waveformAttempted.add(message); waveformActive = true;
        try {
            waveformWorker.execute(() -> {
                VoiceWaveform.Result result = null;
                AttachmentAudioSource source = null;
                try {
                    if (destroyed || !activityVisible || generation != waveformGeneration || !relation.equals(conversation)) throw new java.io.IOException();
                    JSONObject args = new JSONObject().put("relation", relation).put("message", message);
                    JSONObject info = backend.call("audio_info", args);
                    if (info == null || !info.optBoolean("ok")) throw new java.io.IOException();
                    source = new AttachmentAudioSource(backend, relation, message, info.getLong("size"), info.getInt("chunk_size"));
                    final AttachmentAudioSource input = source;
                    result = VoiceWaveform.analyze(new VoiceWaveform.Reader() {
                        @Override public long size() throws java.io.IOException { return input.getSize(); }
                        @Override public int readAt(long offset, byte[] bytes, int start, int count) throws java.io.IOException {
                            if (destroyed || !activityVisible || generation != waveformGeneration || !relation.equals(conversation)) throw new java.io.IOException();
                            return input.readAt(offset, bytes, start, count);
                        }
                    });
                } catch (Exception ignored) { }
                finally { if (source != null) try { source.close(); } catch (Exception ignored) { } }
                final VoiceWaveform.Result calculated = result;
                main.post(() -> {
                    if (generation != waveformGeneration || destroyed || !activityVisible || !relation.equals(conversation)) {
                        if (calculated != null) java.util.Arrays.fill(calculated.peaks, 0f); return;
                    }
                    waveformActive = false;
                    if (calculated != null) {
                        waveformCache.put(message, calculated);
                        if (wave.isAttachedToWindow()) wave.setPeaks(calculated);
                    }
                    scheduleVisibleWaveforms();
                });
            });
        } catch (java.util.concurrent.RejectedExecutionException busy) {
            waveformActive = false; waveformAttempted.remove(message);
        }
    }
    private void setAudioButton(Button button, boolean playing) {
        if (button == null) return;
        button.setText(playing ? "❚❚" : "▶");
        button.setContentDescription(tr(playing ? "Pausar áudio" : "Reproduzir áudio"));
    }
    private void playVoiceMessage(String message, Button button, AudioWaveformView wave, TextView clock) {
        final String relation = conversation;
        if (relation == null) return;
        if (message.equals(playingMessage)) {
            voiceWantsPlayback = !voiceWantsPlayback;
            if (voicePrepared && voicePlayer != null) try {
                if (voiceWantsPlayback) voicePlayer.start(); else voicePlayer.pause();
            } catch (RuntimeException error) {
                stopVoicePlayer(); alert(tr("Não foi possível concluir"), tr("Não foi possível reproduzir o áudio.")); return;
            }
            setAudioButton(button, voiceWantsPlayback);
            main.removeCallbacks(audioPlaybackTick);
            if (voicePrepared) main.post(audioPlaybackTick);
            return;
        }
        stopVoicePlayer();
        final long generation = playbackGeneration;
        playingMessage = message; playingButton = button; playingWaveform = wave; playingClock = clock;
        voiceWantsPlayback = true; setAudioButton(button, true);
        JSONObject input = args("relation", relation);
        try { input.put("message", message); } catch (Exception impossible) { stopVoicePlayer(); return; }
        call("audio_info", input, value -> {
            if (generation != playbackGeneration) return;
            if (!activityVisible || !relation.equals(conversation)) { stopVoicePlayer(); return; }
            if (value == null) { stopVoicePlayer(); alert(tr("Áudio indisponível"), tr("Não foi possível abrir o áudio neste aparelho.")); return; }
            try {
                MediaDataSource source = new AttachmentAudioSource(backend, relation, message, value.getLong("size"), value.getInt("chunk_size"));
                startVoicePlayer(source);
            } catch (Exception error) { stopVoicePlayer(); alert(tr("Áudio indisponível"), tr("Não foi possível abrir o áudio neste aparelho.")); }
        }, true);
    }
    private void playVoice(byte[] data, boolean owned) {
        stopVoicePlayer();
        voiceWantsPlayback = true;
        if (owned) playbackOwned = data;
        startVoicePlayer(new MediaDataSource() {
            @Override public int readAt(long position, byte[] buffer, int offset, int size) throws java.io.IOException {
                if (buffer == null || position < 0 || offset < 0 || size < 0 || size > buffer.length || offset > buffer.length - size)
                    throw new java.io.IOException("Áudio indisponível");
                if (size == 0) return 0;
                if (position >= data.length) return -1;
                int count = Math.min(size, data.length - (int) position);
                System.arraycopy(data, (int) position, buffer, offset, count); return count;
            }
            @Override public long getSize() { return data.length; }
            @Override public void close() { }
        });
    }
    private void startVoicePlayer(MediaDataSource source) {
        voiceSource = source;
        try {
            MediaPlayer player = new MediaPlayer(); voicePlayer = player;
            player.setDataSource(source);
            player.setOnPreparedListener(p -> {
                if (voicePlayer != p) return;
                voicePrepared = true;
                try {
                    if (playingClock != null) playingClock.setText(formatAudioTime(p.getDuration()));
                    if (voiceWantsPlayback) { p.start(); if (playingMessage != null) main.post(audioPlaybackTick); }
                }
                catch (RuntimeException error) { stopVoicePlayer(); alert(tr("Não foi possível concluir"), tr("Não foi possível reproduzir o áudio.")); }
            });
            player.setOnCompletionListener(p -> { if (voicePlayer == p) stopVoicePlayer(); });
            player.setOnErrorListener((p, what, extra) -> {
                if (voicePlayer == p) { stopVoicePlayer(); alert(tr("Não foi possível concluir"), tr("Não foi possível reproduzir o áudio.")); }
                return true;
            });
            player.prepareAsync();
        } catch (Exception error) {
            stopVoicePlayer(); alert(tr("Não foi possível concluir"), tr("Não foi possível reproduzir o áudio."));
        }
    }
    private void stopVoicePlayer() {
        playbackGeneration++;
        main.removeCallbacks(audioPlaybackTick); voicePrepared = false; voiceWantsPlayback = false;
        MediaDataSource source = voiceSource; voiceSource = null;
        if (source != null) try { source.close(); } catch (Exception ignored) { }
        MediaPlayer player = voicePlayer; voicePlayer = null;
        if (player != null) try { player.release(); } catch (RuntimeException ignored) { }
        Button button = playingButton; playingButton = null; playingMessage = null;
        setAudioButton(button, false);
        if (playingWaveform != null) {
            playingWaveform.setProgress(0f);
            VoiceWaveform.Result value = waveformCache.get(playingWaveform.message);
            if (value != null && playingClock != null) playingClock.setText(formatAudioTime(value.durationMillis));
        }
        playingWaveform = null; playingClock = null;
        if (playbackOwned != null) { java.util.Arrays.fill(playbackOwned, (byte) 0); playbackOwned = null; }
    }
    private void saveAttachment(String id, String name, String mime) {
        if (conversation == null) return;
        pendingRelation = conversation; pendingAttachment = id;
        Intent save = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(mime);
        save.putExtra(Intent.EXTRA_TITLE, name);
        try { startActivityForResult(save, SAVE_ATTACHMENT); }
        catch (RuntimeException e) { alert(tr("Destino indisponível"), tr("Não foi possível escolher onde salvar o arquivo.")); }
    }
    private void deleteAttachment(String id, boolean pending) {
        final String relation = conversation;
        if (relation == null) return;
        showDialog(new CardBuilder().setTitle(pending ? tr("Cancelar envio do arquivo?") : tr("Excluir arquivo deste aparelho?")).setDanger()
            .setMessage(pending ? tr("O arquivo será removido da fila e deste aplicativo. Se a transferência já estiver em andamento, o contato ainda poderá recebê-lo.") : tr("A cópia guardada neste aparelho será removida para liberar espaço. Isso não apaga a cópia do contato nem arquivos que você salvou fora do Privmsg."))
            .setNegativeButton(tr("Voltar"), null).setPositiveButton(pending ? tr("Cancelar envio") : tr("Excluir"), (d, w) -> {
                if (id.equals(playingMessage)) stopVoicePlayer();
                JSONObject input = args("relation", relation);
                try { input.put("id", id); } catch (Exception ignored) { return; }
                call("delete_attachment", input, value -> { if (value != null && relation.equals(conversation)) refreshConversation(); }, false);
            }).create());
    }
    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == SCAN_INVITE) {
            EditText field = scannedInviteField; scannedInviteField = null;
            ScanDraft draft = scanDraft; scanDraft = null;
            if (result != RESULT_OK || data == null) {
                if (draft != null && (field == null || !field.isAttachedToWindow())) acceptInvite(null, draft);
                return;
            }
            String invite = InviteInput.normalize(data.getStringExtra(InviteScanActivity.EXTRA_INVITE));
            if (!InviteInput.looksComplete(invite)) {
                if (draft != null && (field == null || !field.isAttachedToWindow())) acceptInvite(null, draft);
                alert(tr("Convite inválido"), tr("O QR não contém um convite completo do Privmsg.")); return;
            }
            if (field != null && field.isAttachedToWindow()) field.setText(invite);
            else acceptInvite(invite, draft);
            return;
        }
        if (request != PICK_ATTACHMENT && request != SAVE_ATTACHMENT) return;
        final String relation = pendingRelation, attachment = pendingAttachment;
        pendingRelation = null; pendingAttachment = null;
        if (result != RESULT_OK || data == null || data.getData() == null || relation == null) return;
        final Uri uri = data.getData();
        if (!"content".equals(uri.getScheme())) { alert(tr("Arquivo inválido"), tr("Escolha um arquivo pelo seletor do Android.")); return; }
        if (request == SAVE_ATTACHMENT) {
            if (attachment == null) return;
            JSONObject input = args("relation", relation);
            try { input.put("id", attachment).put("uri", uri.toString()); } catch (Exception ignored) { return; }
            call("save_attachment", input, value -> { if (value != null) alert(tr("Arquivo salvo"), tr("O arquivo foi salvo no local escolhido.")); }, false);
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
        showDialog(new CardBuilder().setTitle(tr("Conexão em segundo plano"))
            .setMessage(tr("O Privmsg manterá uma notificação persistente para tentar receber mensagens enquanto o aplicativo estiver em segundo plano. Isso consome bateria; o Tor e o sistema podem interromper a conexão."))
            .setNegativeButton(tr("Cancelar"), null).setPositiveButton(tr("Ativar"), (d, w) -> {
                if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                    enableAfterPermission = true;
                    requestPermissions(new String[] { Manifest.permission.POST_NOTIFICATIONS }, NOTIFICATION_PERMISSION);
                } else startBackgroundConnection();
            }).create());
    }
    private void startBackgroundConnection() {
        try { ConnectionService.enable(this); loadHome(); }
        catch (RuntimeException e) { alert(tr("Conexão indisponível"), tr("Não foi possível iniciar a conexão em segundo plano. Abra o aplicativo para tentar novamente.")); }
    }
    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if (request == RECORD_VOICE) {
            String requestedRelation = voicePermissionRelation; voicePermissionRelation = null;
            if (requestedRelation == null || !requestedRelation.equals(conversation)) return;
            boolean granted = permissions.length > 0 && results.length > 0
                    && Manifest.permission.RECORD_AUDIO.equals(permissions[0])
                    && results[0] == PackageManager.PERMISSION_GRANTED
                    && checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
            if (granted && attachButton != null && attachButton.isEnabled()) showVoiceRecorder();
            else if (!granted) alert(tr("Microfone desativado"), tr("Permita o acesso ao microfone nas configurações do Android para gravar áudios."));
            return;
        }
        if (request != NOTIFICATION_PERMISSION) return;
        boolean enable = enableAfterPermission;
        enableAfterPermission = false;
        if (enable && results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) startBackgroundConnection();
        else if (enable) alert(tr("Notificações desativadas"), tr("Para ativar a conexão em segundo plano, permita as notificações nas configurações do aplicativo."));
        else if (results.length == 0 || results[0] != PackageManager.PERMISSION_GRANTED) {
            showDialog(new CardBuilder().setTitle(tr("Notificações desativadas"))
                .setMessage(tr("Para receber avisos de mensagens, permita as notificações do PRIVMSG nas configurações do Android."))
                .setNegativeButton(tr("Agora não"), null).setPositiveButton(tr("Abrir configurações"), (dialog, which) -> openNotificationSettings()).create());
        } else if (conversation == null) loadHome();
    }
    private void openNotificationSettings() {
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        boolean appEnabled = manager != null && manager.areNotificationsEnabled();
        MessageNotifications.ensureChannel(this);
        Intent settings = new Intent(appEnabled ? Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS : Settings.ACTION_APP_NOTIFICATION_SETTINGS);
        settings.putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
        if (appEnabled) settings.putExtra(Settings.EXTRA_CHANNEL_ID, MessageNotifications.CHANNEL);
        startActivity(settings);
    }
    private void requestNotifications() {
        showDialog(new CardBuilder().setTitle(tr("Notificações de mensagens"))
            .setMessage(tr("O aviso mostra apenas que chegou uma mensagem, sem nome nem conteúdo. Nas configurações do Android, ative o canal Mensagens e os avisos em pop-up. Para receber com o aplicativo em segundo plano, ative também a conexão em segundo plano no menu do PRIVMSG."))
            .setNegativeButton(tr("Agora não"), null).setPositiveButton(tr("Continuar"), (d, w) -> {
                if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                    requestPermissions(new String[] { Manifest.permission.POST_NOTIFICATIONS }, NOTIFICATION_PERMISSION);
                } else {
                    openNotificationSettings();
                }
            }).create());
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
        boolean attachment = "attachment".equals(item.optString("type"));
        boolean audio = attachment && safeMime(item.optString("mime", "application/octet-stream")).toLowerCase(java.util.Locale.ROOT).startsWith("audio/");
        String excerpt = audio ? tr("Áudio") : attachment
                ? tr("Arquivo: ") + safeName(item.optString("name", tr("arquivo"))) : item.optString("text", "");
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
        if (target == null) return tr("Mensagem original indisponível");
        return ("out".equals(target.optString("direction")) ? tr("Você") : alias) + ": " + messageExcerpt(target);
    }
    private void selectReply(JSONObject item) {
        String id = item.optString("id", "");
        if (!id.matches("[a-f0-9]{64}") || conversation == null || currentConversation == null) return;
        replyingTo = id;
        replyDescription.setText(tr("Respondendo a ") + replySummary(currentConversation.optJSONArray("messages"), id, currentConversation.optString("alias", tr("Contato"))));
        replyPreview.setVisibility(View.VISIBLE);
        composer.requestFocus();
        pageScroll.post(() -> { if (conversation != null) pageScroll.fullScroll(View.FOCUS_DOWN); });
    }
    private void copyMessage(JSONObject item) {
        ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (clipboard == null) { alert(tr("Não foi possível copiar"), tr("Tente novamente.")); return; }
        clipboard.setPrimaryClip(inviteClip(item.optString("text", ""), tr("Mensagem privada")));
        android.widget.Toast.makeText(this, tr("Mensagem copiada"), android.widget.Toast.LENGTH_SHORT).show();
    }
    private void editMessage(JSONObject item) {
        final String relation = conversation, id = item.optString("id", "");
        if (relation == null || !id.matches("[a-f0-9]{64}") || !"out".equals(item.optString("direction"))
                || "attachment".equals(item.optString("type"))) return;
        EditText field = input(tr("Mensagem"));
        field.setSingleLine(false); field.setMaxLines(8);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        field.setText(item.optString("text", "")); field.setSelection(field.length());
        CardDialog dialog = new CardBuilder().setTitle(tr("Editar mensagem")).setView(field)
                .setNegativeButton(tr("Cancelar"), null).setPositiveButton(tr("Salvar"), null).create();
        dialog.setOnShowListener(ignored -> dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(view -> {
            String value = field.getText().toString();
            if (value.isEmpty()) { field.setError(tr("Digite uma mensagem")); return; }
            if (!relation.equals(conversation)) { dialog.dismiss(); return; }
            JSONObject request = args("relation", relation);
            try { request.put("id", id).put("text", value); } catch (Exception failure) { return; }
            dialog.getButton(DialogInterface.BUTTON_POSITIVE).setEnabled(false);
            call("edit_message", request, result -> {
                if (result == null) { dialog.getButton(DialogInterface.BUTTON_POSITIVE).setEnabled(true); return; }
                dialog.dismiss();
                if (relation.equals(conversation)) refreshConversation();
            }, false);
        }));
        showDialog(dialog);
    }
    private void messageMenu(View card, JSONObject item) {
        String id = item.optString("id", "");
        if (!id.matches("[a-f0-9]{64}") || conversation == null) return;
        boolean textMessage = !"attachment".equals(item.optString("type"));
        if ("out".equals(item.optString("direction")) && item.has("mailbox_id") &&
                ("queued".equals(item.optString("delivery")) || "awaiting_recipient".equals(item.optString("delivery")))) {
            final String relation=conversation;
            JSONObject retry=args("relation",relation);
            try { retry.put("id",id); } catch(org.json.JSONException invalid) { return; }
            Runnable resend = () -> call("retry_mailbox",retry,result -> refreshConversation(),false);
            if (textMessage) popup(card,new String[]{tr("Copiar"),tr("Responder"),tr("Reenviar")},new Runnable[]{() -> copyMessage(item),() -> selectReply(item),resend},Integer.MAX_VALUE,false);
            else {
                String name = safeName(item.optString("name", tr("arquivo"))), mime = safeMime(item.optString("mime", "application/octet-stream"));
                boolean pending = "queued".equals(item.optString("delivery"));
                popup(card,new String[]{tr("Responder"),tr("Reenviar"),tr("Salvar arquivo"),pending ? tr("Cancelar envio") : tr("Excluir arquivo")},
                    new Runnable[]{() -> selectReply(item),resend,() -> saveAttachment(id,name,mime),() -> deleteAttachment(id,pending)},3,false);
            }
            return;
        }
        if (!textMessage) {
            String mime = safeMime(item.optString("mime", "application/octet-stream"));
            if (mime.toLowerCase(java.util.Locale.ROOT).startsWith("audio/")) {
                String name = safeName(item.optString("name", tr("arquivo")));
                boolean pending = "out".equals(item.optString("direction")) && "queued".equals(item.optString("delivery", "waiting"));
                popup(card, new String[]{tr("Responder"), tr("Salvar arquivo"), pending ? tr("Cancelar envio") : tr("Excluir arquivo")},
                    new Runnable[]{() -> selectReply(item), () -> saveAttachment(id,name,mime), () -> deleteAttachment(id,pending)}, 2, false);
            } else popup(card, new String[]{tr("Responder")}, new Runnable[]{() -> selectReply(item)}, Integer.MAX_VALUE, false);
        } else if ("out".equals(item.optString("direction")) && !item.has("mailbox_id")) {
            popup(card, new String[]{tr("Copiar"), tr("Responder"), tr("Editar")},
                    new Runnable[]{() -> copyMessage(item), () -> selectReply(item), () -> editMessage(item)}, Integer.MAX_VALUE, false);
        } else {
            popup(card, new String[]{tr("Copiar"), tr("Responder")},
                    new Runnable[]{() -> copyMessage(item), () -> selectReply(item)}, Integer.MAX_VALUE, false);
        }
    }
    private void enableSwipeReply(View card, JSONObject item) {
        final boolean[] longPressed = {false};
        card.setOnLongClickListener(view -> { longPressed[0] = true; messageMenu(view, item); return true; });
        card.setOnTouchListener(new View.OnTouchListener() {
            private float startX, startY;
            private boolean swiping;
            @Override public boolean onTouch(View view, MotionEvent event) {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        startX = event.getX(); startY = event.getY(); swiping = false; longPressed[0] = false; return false;
                    case MotionEvent.ACTION_MOVE:
                        float dx = event.getX() - startX, dy = event.getY() - startY;
                        if (!longPressed[0] && dx < -dp(20) && Math.abs(dx) > Math.abs(dy) * 1.4f) {
                            swiping = true; view.cancelLongPress(); view.getParent().requestDisallowInterceptTouchEvent(true);
                        }
                        return swiping;
                    case MotionEvent.ACTION_UP:
                        if (swiping && event.getX() - startX < -dp(60)) selectReply(item);
                        if (swiping) view.setPressed(false);
                        view.getParent().requestDisallowInterceptTouchEvent(false); return swiping;
                    case MotionEvent.ACTION_CANCEL:
                        view.getParent().requestDisallowInterceptTouchEvent(false); return false;
                    default: return false;
                }
            }
        });
    }
    // Debounce scrolling so a passing sliver of a message does not count as
    // being displayed. A receipt means the app displayed it, not proof that a
    // person actually read it.
    private void scheduleVisibleReadReceipts() {
        main.removeCallbacks(visibleReadScan);
        if (!destroyed && activityVisible && conversation != null)
            main.postDelayed(visibleReadScan, 350);
    }
    private void reportVisibleMessages() {
        final String relation = conversation;
        if (destroyed || !activityVisible || relation == null || readDispatchBusy ||
                pageScroll == null || messages == null || !hasWindowFocus()) return;
        android.os.PowerManager power = (android.os.PowerManager)getSystemService(POWER_SERVICE);
        android.app.KeyguardManager keyguard = (android.app.KeyguardManager)getSystemService(KEYGUARD_SERVICE);
        if (power == null || !power.isInteractive() || keyguard == null || keyguard.isKeyguardLocked()) return;
        org.json.JSONArray items = new org.json.JSONArray();
        final java.util.Map<String,Long> reported = new java.util.HashMap<>();
        for (int i = 0; i < messages.getChildCount() && items.length() < 100; i++) {
            View row = messages.getChildAt(i);
            if (!(row instanceof android.view.ViewGroup)) continue;
            android.view.ViewGroup group = (android.view.ViewGroup)row;
            if (group.getChildCount() == 0) continue;
            View card = group.getChildAt(0);
            Object tag = card.getTag();
            if (!(tag instanceof JSONObject)) continue;
            JSONObject item = (JSONObject)tag;
            if (!"in".equals(item.optString("direction"))) continue;
            String id = item.optString("id", "");
            if (!id.matches("[a-f0-9]{64}")) continue;
            long revision = item.optLong("edit_revision", 0);
            if (revision < 0 || item.optLong("read_marked_revision", -1) >= revision ||
                    (readReported.containsKey(id) && readReported.get(id) >= revision)) continue;
            android.graphics.Rect visible = new android.graphics.Rect();
            int neededHeight = Math.min(dp(64), Math.max(1, (card.getHeight() + 1) / 2));
            if (!card.isShown() || !card.getGlobalVisibleRect(visible) || visible.width() <= 0 || visible.height() < neededHeight) continue;
            try { items.put(new JSONObject().put("id", id).put("revision", revision)); reported.put(id, revision); }
            catch (org.json.JSONException ignored) { }
        }
        if (items.length() == 0) return;
        final JSONObject request = args("relation", relation);
        try { request.put("items", items); } catch (org.json.JSONException ignored) { return; }
        final long generation = readVisibilityGeneration;
        readDispatchBusy = true;
        try {
            worker.execute(() -> {
                boolean saved = false;
                if (!destroyed && activityVisible && generation == readVisibilityGeneration && relation.equals(conversation)) {
                    try { JSONObject result = backend.call("mark_read", request); saved = result != null && result.optBoolean("ok", false); }
                    catch (Exception ignored) { }
                }
                final boolean completed = saved;
                main.post(() -> {
                    readDispatchBusy = false;
                    if (completed && relation.equals(conversation)) readReported.putAll(reported);
                    if (!destroyed && (generation != readVisibilityGeneration || (completed && items.length() == 100)))
                        scheduleVisibleReadReceipts();
                });
            });
        } catch (java.util.concurrent.RejectedExecutionException ignored) { readDispatchBusy = false; }
    }
    private void updateConversation(JSONObject value) {
        currentConversation = value;
        String state = value.optString("state", "pending");
        boolean confirmed = "verified".equals(state) && value.optBoolean("local_verified", false) && value.optBoolean("peer_verified", false);
        if (state.equals("invite_used") && !inviteUsedNoticeShown) {
            inviteUsedNoticeShown = true;
            alert(tr("Convite já utilizado"), tr("Este convite já foi utilizado. Encerre esta conversa e peça um novo convite."));
        }
        String stateText = state.equals("key_changed")
                ? tr("Chave alterada. Encerre a relação e crie um novo convite para comparar as novas fingerprints.")
                : state.equals("identity_unavailable")
                ? tr("Identidade onion indisponível. Reinicie o aplicativo; se persistir, encerre a relação e crie outro convite.")
                : displayState(state);
        String alias = value.optString("alias", tr("Contato"));
        String peerName = value.optString("peer_nickname", "");
        conversationTitle.setText(alias);
        TextView currentAvatar = avatar(alias, 40);
        conversationAvatar.setText(currentAvatar.getText()); conversationAvatar.setBackground(currentAvatar.getBackground());
        stateText = transportLabel(value.optString("transport", "")) + " · " + stateText;
        stateLabel.setText(peerName.isEmpty() || peerName.equals(alias) ? stateText : stateText + tr("\nApelido do contato: ") + peerName);
        sendButton.setEnabled(confirmed && !messageSending);
        attachButton.setEnabled(confirmed);
        boolean canCompare = "ready_to_compare".equals(state) && !value.optBoolean("local_verified", false)
                && comparisonFingerprintsAvailable(value);
        verifyButton.setEnabled(canCompare);
        verificationHint.setText(verificationExplanation(state));
        final ScrollView scroll = pageScroll;
        JSONArray list = value.optJSONArray("messages");
        showIncomingFiles(value.optJSONArray("mailbox_incoming"));
        if (inviteButton != null) inviteButton.setVisibility(value.optBoolean("invite_available", false) ? View.VISIBLE : View.GONE);
        boolean shouldScroll = scrollToLatest;
        scrollToLatest = false;
        java.util.Set<String> nextMessageIds = new java.util.HashSet<>();
        if (list != null) for (int i = 0; i < list.length(); i++) {
            JSONObject item = list.optJSONObject(i);
            if (item == null) continue;
            String id = item.optString("id", "");
            if (id.isEmpty()) continue;
            // A queued receipt can expire before it reaches the sender. The
            // backend then removes its persisted marker, so allow another
            // attempt while this same conversation remains open.
            Long reported = readReported.get(id);
            if ("in".equals(item.optString("direction")) && reported != null &&
                    item.optLong("read_marked_revision", -1) < reported) readReported.remove(id);
            nextMessageIds.add(id);
            if (displayedMessageIds != null && !displayedMessageIds.contains(id)) shouldScroll = true;
        }
        displayedMessageIds = nextMessageIds;
        // Serialize each item once; the list digest is derived from the item
        // digests instead of serializing the whole list a second time.
        JSONObject deliveryPhases = value.optJSONObject("delivery_phases");
        java.util.List<byte[]> nextItems = itemDigests(list, deliveryPhases);
        byte[] digest = null;
        if (nextItems != null) try {
            java.security.MessageDigest whole = java.security.MessageDigest.getInstance("SHA-256");
            for (byte[] itemDigest : nextItems) { whole.update((byte) itemDigest.length); whole.update(itemDigest); }
            digest = whole.digest();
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
                rowParams.setMargins(0, dp(2), 0, dp(2));
                messages.addView(row, rowParams);
                LinearLayout card = new LinearLayout(this);
                card.setOrientation(LinearLayout.VERTICAL);
                card.setTag(item);
                card.setPadding(dp(10), dp(6), dp(10), dp(6));
                card.setBackground(bubble(sent));
                enableSwipeReply(card, item);
                LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(-2, -2);
                int sideMargin = Math.max(dp(28), (int)(getResources().getDisplayMetrics().widthPixels * .16f));
                if (sent) cardParams.setMargins(sideMargin, 0, 0, 0); else cardParams.setMargins(0, 0, sideMargin, 0);
                row.addView(card, cardParams);
                if (!sent) card.addView(text(value.optString("alias", tr("Contato")), 12, MUTED, true));
                String replyId = item.optString("reply_to", "");
                if (!replyId.isEmpty()) {
                    TextView quoted = text("↳ " + replySummary(list, replyId, value.optString("alias", tr("Contato"))), 13, MUTED, false);
                    quoted.setPadding(0, dp(2), 0, dp(2)); card.addView(quoted);
                }
                boolean attachment = "attachment".equals(item.optString("type"));
                boolean audioAttachment = attachment && safeMime(item.optString("mime", "application/octet-stream")).toLowerCase(java.util.Locale.ROOT).startsWith("audio/");
                if (!audioAttachment) {
                    String content = attachment ? tr("Arquivo: ") + safeName(item.optString("name", tr("arquivo"))) + " (" + formatSize(item.optLong("size", 0)) + ")" : item.optString("text", "");
                    TextView line = text(content, 16, FG, false);
                    line.setPadding(0, dp(1), 0, 0); card.addView(line);
                }
                if (audioAttachment && !item.optString("id").isEmpty()) {
                    final String attachmentId = item.optString("id");
                    final String attachmentMime = safeMime(item.optString("mime", "application/octet-stream"));
                    LinearLayout audio = new LinearLayout(this); audio.setOrientation(LinearLayout.HORIZONTAL); audio.setGravity(Gravity.CENTER_VERTICAL);
                    int width = Math.min(dp(236), (int)(getResources().getDisplayMetrics().widthPixels * .66f));
                    card.addView(audio, new LinearLayout.LayoutParams(width, -2));
                    Button play = new Button(this); play.setAllCaps(false); play.setTextSize(16);
                    play.setMinWidth(0); play.setMinimumWidth(0); play.setMinHeight(0); play.setMinimumHeight(0);
                    play.setPadding(0, 0, 0, 0); play.setStateListAnimator(null); play.setTextColor(BG);
                    play.setBackground(ripple(oval(GREEN), oval(Color.WHITE)));
                    play.setEnabled(AudioFormats.supports(attachmentMime));
                    boolean active = attachmentId.equals(playingMessage);
                    setAudioButton(play, active && voiceWantsPlayback);
                    LinearLayout.LayoutParams playParams = new LinearLayout.LayoutParams(dp(44), dp(44)); playParams.setMargins(0, 0, dp(10), 0);
                    audio.addView(play, playParams);
                    LinearLayout timeline = new LinearLayout(this); timeline.setOrientation(LinearLayout.VERTICAL);
                    TextView clock = text("--:--", 11, MUTED, false);
                    AudioWaveformView wave = new AudioWaveformView(attachmentId, clock);
                    timeline.addView(wave, new LinearLayout.LayoutParams(-1, dp(26)));
                    timeline.addView(clock, new LinearLayout.LayoutParams(-1, -2));
                    audio.addView(timeline, new LinearLayout.LayoutParams(0, -2, 1));
                    VoiceWaveform.Result cached = waveformCache.get(attachmentId); if (cached != null) wave.setPeaks(cached);
                    if (active) { playingButton = play; playingWaveform = wave; playingClock = clock; if (voicePrepared) main.post(audioPlaybackTick); }
                    play.setOnClickListener(v -> playVoiceMessage(attachmentId, play, wave, clock));
                    play.setOnLongClickListener(v -> { messageMenu(card, item); return true; });
                } else if (attachment && !item.optString("id").isEmpty()) {
                    final String attachmentId = item.optString("id");
                    final String attachmentName = safeName(item.optString("name", tr("arquivo")));
                    final String attachmentMime = safeMime(item.optString("mime", "application/octet-stream"));
                    LinearLayout chips = new LinearLayout(this); chips.setOrientation(LinearLayout.VERTICAL);
                    chips.setPadding(0, dp(6), 0, 0);
                    Button save = chip(tr("Salvar arquivo"), false);
                    save.setOnClickListener(v -> saveAttachment(attachmentId, attachmentName, attachmentMime));
                    addChip(chips, save);
                    String deliveryState = item.optString("delivery", "waiting");
                    boolean pending = sent && deliveryState.equals("queued");
                    Button remove = chip(pending ? tr("Cancelar envio") : tr("Excluir arquivo"), true);
                    remove.setOnClickListener(v -> deleteAttachment(attachmentId, pending));
                    addChip(chips, remove);
                    card.addView(chips);
                }
                if (sent || item.optBoolean("edited", false)) {
                    String detail = item.optBoolean("edited", false) ? tr("Editada") : "";
                    String accessibleDetail = detail;
                    boolean pendingEdit = false;
                    if (sent && item.optBoolean("edited", false)) {
                        String editDelivery = item.optString("edit_delivery", "");
                        if ("queued".equals(editDelivery)) { detail += " · " + tr("Edição pendente"); pendingEdit = true; }
                        else if ("expired".equals(editDelivery)) { detail += " · " + tr("Edição expirada"); pendingEdit = true; }
                    }
                    if (sent && !pendingEdit) {
                        String deliveryState = item.optString("delivery", "waiting");
                        String phase = deliveryPhases == null ? "" : deliveryPhases.optString(item.optString("id", ""), "");
                        String status = "queued".equals(deliveryState) ? queuedDeliveryState(phase) : displayState(deliveryState);
                        if ("expired".equals(item.optString("mailbox_issue"))) status=tr("Prazo de entrega expirado") + " · " + tr("toque e segure para reenviar");
                        if ("rejected".equals(item.optString("mailbox_issue"))) status=tr("Relay recusou a mensagem");
                        String accessibleStatus = status;
                        if ("delivered".equals(deliveryState) || "displayed".equals(deliveryState)) {
                            boolean read = item.optBoolean("read", false);
                            status = read ? "✓✓" : "✓";
                            accessibleStatus = tr(read ? "Visualizada" : "Entregue");
                        }
                        if (attachment && item.has("mailbox_id") && "queued".equals(deliveryState) && item.optString("mailbox_issue").isEmpty()) {
                            status = String.format(java.util.Locale.getDefault(), tr("Enviando ao relay: %1$d de %2$d partes"),
                                item.optInt("mailbox_stored", 0), item.optInt("mailbox_parts", 0));
                            accessibleStatus = status;
                        } else if (attachment && "queued".equals(deliveryState)) {
                            JSONArray parts = item.optJSONArray("part_ids");
                            int confirmedParts = item.optInt("next_part", -1);
                            status = queuedDeliveryState(phase);
                            if (parts != null && parts.length() > 0 && confirmedParts >= 0 && confirmedParts <= parts.length())
                                status += " · " + String.format(java.util.Locale.getDefault(), tr("%1$d de %2$d partes confirmadas"), confirmedParts, parts.length());
                            accessibleStatus = status;
                        }
                        if ("live_only".equals(item.optString("mailbox_limitation")) && !"delivered".equals(deliveryState) && !"displayed".equals(deliveryState))
                            status += " · " + tr("O contato ainda não recebe arquivos pela caixa postal: entrega só com os dois aparelhos online");
                        detail += (detail.isEmpty() ? "" : " · ") + status;
                        accessibleDetail += (accessibleDetail.isEmpty() ? "" : " · ") + accessibleStatus;
                    }
                    TextView delivery = text(detail, 11, MUTED, false);
                    if (!pendingEdit && sent) delivery.setContentDescription(accessibleDetail);
                    delivery.setPadding(0, dp(1), 0, 0); delivery.setGravity(Gravity.END); card.addView(delivery);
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
                    scroll.fullScroll(View.FOCUS_DOWN);
            });
        }
        scheduleVisibleReadReceipts();
        scheduleVisibleWaveforms();
    }
    private TextView mailboxIncoming;
    private void showIncomingFiles(JSONArray incoming) {
        if (mailboxIncoming == null) return;
        StringBuilder lines = new StringBuilder();
        if (incoming != null) for (int i = 0; i < incoming.length(); i++) {
            JSONObject f = incoming.optJSONObject(i); if (f == null) continue;
            String name = safeName(f.optString("name", tr("arquivo")));
            String issue = f.optString("issue", "");
            if (lines.length() > 0) lines.append('\n');
            if ("corrupt".equals(issue)) lines.append(String.format(java.util.Locale.getDefault(), tr("%1$s chegou danificado e foi descartado. Peça ao contato para reenviar."), name));
            else if ("expired".equals(issue)) lines.append(String.format(java.util.Locale.getDefault(), tr("%1$s venceu antes de chegar por completo. Peça ao contato para reenviar."), name));
            else lines.append(String.format(java.util.Locale.getDefault(), tr("Recebendo %1$s: %2$d de %3$d partes"), name, f.optInt("have"), f.optInt("parts")));
        }
        mailboxIncoming.setText(lines.toString());
        mailboxIncoming.setVisibility(lines.length() == 0 ? View.GONE : View.VISIBLE);
    }
    private void addChip(LinearLayout chips, Button chip) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2); params.setMargins(0, dp(3), 0, dp(3));
        chips.addView(chip, params);
    }
    private java.util.List<byte[]> itemDigests(JSONArray list, JSONObject deliveryPhases) {
        try {
            java.security.MessageDigest hash = java.security.MessageDigest.getInstance("SHA-256");
            java.util.List<byte[]> result = new java.util.ArrayList<>();
            if (list != null) for (int i=0; i<list.length(); i++) {
                JSONObject item = list.optJSONObject(i);
                if (item == null) { result.add(new byte[0]); continue; }
                String serialized = item.toString();
                if (serialized == null) return null;
                hash.update(serialized.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                hash.update((byte) 0);
                if (deliveryPhases != null) hash.update(deliveryPhases.optString(item.optString("id", ""), "").getBytes(java.nio.charset.StandardCharsets.UTF_8));
                result.add(hash.digest());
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
    private View fingerprintBlock(String label, String value) {
        LinearLayout block = new LinearLayout(this); block.setOrientation(LinearLayout.VERTICAL); block.setPadding(dp(14), dp(12), dp(14), dp(12));
        block.setBackground(cardBackground(dp(14))); block.addView(text(label, 12, MUTED, false));
        TextView fingerprint = text(value, 14, FG, false); fingerprint.setTypeface(Typeface.MONOSPACE); fingerprint.setTextIsSelectable(true); fingerprint.setPadding(0, dp(6), 0, 0); block.addView(fingerprint);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2); params.setMargins(0, dp(8), 0, 0); block.setLayoutParams(params);
        return block;
    }
    private void verifyConversation() {
        final JSONObject c = currentConversation; final String id = conversation;
        if (c == null || id == null) return;
        String local = c.optString("local_fingerprint", ""), peer = c.optString("peer_fingerprint", "");
        if (!"ready_to_compare".equals(c.optString("state")) || c.optBoolean("local_verified") || !comparisonFingerprintsAvailable(c)) {
            alert(tr("Verificação indisponível"), verificationExplanation(c.optString("state", "awaiting_identity"))); return;
        }
        LinearLayout fingerprints = new LinearLayout(this); fingerprints.setOrientation(LinearLayout.VERTICAL);
        fingerprints.addView(fingerprintBlock(tr("Sua fingerprint:"), local)); fingerprints.addView(fingerprintBlock(tr("Fingerprint do contato:"), peer));
        showDialog(new CardBuilder().setTitle(tr("Compare as duas fingerprints"))
            .setMessage(tr("Por um canal independente ou pessoalmente, confirme que estes valores são iguais nos dois aparelhos. A conversa só será liberada após a confirmação dos dois lados.")).setView(fingerprints)
            .setNegativeButton(tr("Ainda não conferi"), null).setPositiveButton(tr("Comparei as duas"), (d, w) ->
                call("confirm_fingerprints", args("relation", id), result -> { if (result != null && id.equals(conversation)) refreshConversation(); }, false)).create());
    }
    private static boolean comparisonFingerprintsAvailable(JSONObject c) {
        return c != null && c.optString("local_fingerprint", "").matches("(?:[A-F0-9]{40}|[A-F0-9]{64})")
                && c.optString("peer_fingerprint", "").matches("(?:[A-F0-9]{40}|[A-F0-9]{64})");
    }
    private String verificationExplanation(String state) {
        switch (state) {
            case "awaiting_acceptance": return tr("Aguardando o contato aceitar o convite.");
            case "awaiting_join": return tr("Aguardando a confirmação do convite.");
            case "awaiting_identity": case "pending": return tr("Aguardando as identidades para comparar as fingerprints.");
            case "ready_to_compare": return tr("Compare as fingerprints por um canal independente.");
            case "awaiting_peer": return tr("Você confirmou. Aguarde a confirmação do contato.");
            case "verified": return tr("Ambos confirmaram as fingerprints.");
            default: return displayState(state);
        }
    }
    private String displayState(String state) {
        switch (state) {
            case "connected": return tr("Conectado");
            case "verified": return tr("Contato verificado");
            case "waiting": case "queued": return tr("Na fila");
            case "awaiting_recipient": return tr("Aguardando destinatário");
            case "delivered": return tr("Entregue");
            case "expired": return tr("Prazo de entrega expirado");
            case "invite_expired": return tr("Convite expirado. Encerre a relação e peça outro convite.");
            case "invite_used": return tr("Este convite já foi utilizado. Encerre esta conversa e peça um novo convite.");
            case "key_changed": return tr("Chave alterada");
            case "identity_unavailable": return tr("Identidade onion indisponível");
            case "blocked": return tr("Bloqueado");
            case "awaiting_acceptance": return tr("Aguardando aceite do convite");
            case "awaiting_identity": return tr("Aguardando identidade do contato");
            case "ready_to_compare": return tr("Pronto para comparar fingerprints");
            case "awaiting_join": return tr("Aguardando confirmação do convite");
            case "awaiting_peer": return tr("Aguardando confirmação do contato");
            default: return tr("Pendente de verificação");
        }
    }
    /** Transport chosen when the relation was created; never switched silently. */
    private String transportLabel(String transport) {
        switch (transport) {
            case "tor": return "Tor";
            case "tor_restricted": return tr("Tor (acesso restrito)");
            case "nostr_mailbox_paused": return tr("Nostr · Caixa postal pausada");
            case "nostr_mailbox": return tr("Nostr · Caixa postal de texto");
            case "nostr": return "Nostr";
            default: return tr("Transporte desconhecido");
        }
    }
    private String queuedDeliveryState(String phase) {
        switch (phase) {
            case "sending": return tr("Enviando");
            case "awaiting_ack": return tr("Aguardando confirmação de entrega");
            default: return tr("Na fila");
        }
    }
}
