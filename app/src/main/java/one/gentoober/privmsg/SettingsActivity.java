package one.gentoober.privmsg;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

public final class SettingsActivity extends Activity {
    private static final int BG = 0xFF0B0A10;
    private static final int BAR = 0xFF1B1328;
    private static final int CARD = 0xFF1E1929;
    private static final int FG = 0xFFF2EEFA;
    private static final int MUTED = 0xFF9C94B0;
    private static final int GREEN = 0xFF3DDC84;
    private Switch screenCapture;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        ScreenCaptureSettings.apply(this, getWindow());
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        render();
    }

    private final java.util.concurrent.ExecutorService settingsWorker=java.util.concurrent.Executors.newSingleThreadExecutor();
    @Override protected void onDestroy() { settingsWorker.shutdown(); super.onDestroy(); }

    private void render() {
        LinearLayout screen = new LinearLayout(this);
        screen.setOrientation(LinearLayout.VERTICAL);
        screen.setBackgroundColor(BG);

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setBackgroundColor(BAR);

        // Same back affordance as the conversation header in MainActivity.
        TextView back = label("←", 15, FG, true);
        back.setGravity(Gravity.CENTER);
        back.setContentDescription(AppLanguage.tr(this, "Voltar"));
        GradientDrawable backMask = new GradientDrawable();
        backMask.setShape(GradientDrawable.OVAL);
        backMask.setColor(Color.WHITE);
        back.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33B78CFF), null, backMask));
        back.setOnClickListener(view -> finish());
        header.addView(back, new LinearLayout.LayoutParams(dp(48), dp(48)));

        TextView heading = label(AppLanguage.tr(this, "Configurações"), 18, FG, true);
        heading.setAccessibilityHeading(true);
        header.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
        screen.addView(header, new LinearLayout.LayoutParams(-1, dp(60)));

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16), dp(20), dp(16), dp(24));
        scroll.addView(content);
        screen.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout languageCard = card();
        TextView languageLabel = label(AppLanguage.tr(this, "Idioma"), 17, FG, true);
        languageCard.addView(languageLabel);

        RadioGroup languages = new RadioGroup(this);
        languages.setPadding(0, dp(8), 0, 0);
        RadioButton portuguese = languageOption("Português (Brasil)");
        languages.addView(portuguese);
        RadioButton english = languageOption("English (US)");
        languages.addView(english);
        languages.check(AppLanguage.english(this) ? english.getId() : portuguese.getId());
        languages.setOnCheckedChangeListener((group, id) -> {
            AppLanguage.setEnglish(this, id == english.getId());
            try { ConnectionService.refreshLanguage(getApplicationContext()); }
            catch (RuntimeException unavailable) { /* Language selection must still work. */ }
            render();
        });
        languageCard.addView(languages);
        content.addView(languageCard, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout captureCard = card();
        LinearLayout.LayoutParams captureParams = new LinearLayout.LayoutParams(-1, -2);
        captureParams.setMargins(0, dp(14), 0, 0);
        screenCapture = new Switch(this);
        screenCapture.setText(AppLanguage.tr(this, "Permitir capturas de tela"));
        screenCapture.setTextColor(FG);
        screenCapture.setTextSize(16);
        screenCapture.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        screenCapture.setMinHeight(dp(48));
        screenCapture.setSwitchPadding(dp(12));
        screenCapture.setThumbTintList(controlTint(0xFFE2DDED));
        screenCapture.setTrackTintList(controlTint(0xFF70687E));
        screenCapture.setChecked(ScreenCaptureSettings.isAllowed(this));
        screenCapture.setOnCheckedChangeListener((button, allowed) ->
                ScreenCaptureSettings.setAllowed(this, allowed));
        captureCard.addView(screenCapture, new LinearLayout.LayoutParams(-1, -2));

        TextView detail = label(AppLanguage.tr(this, "Ao permitir, conversas e convites podem aparecer em prints, gravações e compartilhamentos de tela."), 14, MUTED, false);
        detail.setLineSpacing(0, 1.2f);
        detail.setPadding(0, dp(6), 0, 0);
        captureCard.addView(detail);
        content.addView(captureCard, captureParams);

        LinearLayout mailbox=card();
        mailbox.addView(label(AppLanguage.tr(this,"Caixa postal Nostr para texto"),17,FG,true));
        mailbox.addView(label(AppLanguage.tr(this,"Para novos convites Nostr. Configure o túnel local nos dois aparelhos. Deixe vazio para desligar."),14,MUTED,false));
        android.widget.EditText relay=new android.widget.EditText(this);
        relay.setSingleLine(); relay.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        relay.setTextColor(FG); relay.setHint("ws://127.0.0.1:7447"); relay.setEnabled(false);
        mailbox.addView(relay);
        android.widget.Button apply=new android.widget.Button(this);
        apply.setText(AppLanguage.tr(this,"Salvar")); apply.setEnabled(false); mailbox.addView(apply);
        content.addView(mailbox);
        PrivmsgBackend backend=BackendProvider.create(getApplicationContext());
        settingsWorker.execute(() -> {
            try {
                String initial=backend.call("mailbox_settings",new org.json.JSONObject()).getString("relay");
                runOnUiThread(() -> { relay.setText(initial); relay.setEnabled(true); apply.setEnabled(true); });
            } catch(Exception unavailable) { runOnUiThread(() -> relay.setError(AppLanguage.tr(this,"Perfil indisponível"))); }
        });
        apply.setOnClickListener(v -> {
            String endpoint=relay.getText().toString().trim(); apply.setEnabled(false);
            settingsWorker.execute(() -> {
                try {
                    backend.call("configure_mailbox",new org.json.JSONObject().put("relay",endpoint));
                    getSharedPreferences("mailbox_worker",0).edit().putBoolean("enabled",!endpoint.isEmpty()).apply();
                    runOnUiThread(() -> android.widget.Toast.makeText(this,AppLanguage.tr(this,"Configuração salva"),android.widget.Toast.LENGTH_SHORT).show());
                } catch(Exception unavailable) {
                    runOnUiThread(() -> relay.setError(AppLanguage.tr(this,"Use ws://127.0.0.1:PORTA ou deixe vazio")));
                } finally { runOnUiThread(() -> apply.setEnabled(true)); }
            });
        });
        setContentView(screen);
        MainActivity.applyContentInsets(screen);
    }

    private RadioButton languageOption(String value) {
        RadioButton option = new RadioButton(this);
        option.setText(value);
        option.setTextColor(FG);
        option.setTextSize(16);
        option.setButtonTintList(controlTint(MUTED));
        option.setMinHeight(dp(48));
        option.setId(View.generateViewId());
        return option;
    }

    private ColorStateList controlTint(int unchecked) {
        return new ColorStateList(new int[][] {new int[] {android.R.attr.state_checked}, new int[] {}},
                new int[] {GREEN, unchecked});
    }

    private LinearLayout card() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(18), dp(16), dp(18), dp(16));
        GradientDrawable background = shape(CARD, dp(20));
        background.setStroke(dp(1), 0x40B78CFF);
        card.setBackground(background);
        return card;
    }

    private static GradientDrawable shape(int color, float radius) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(color);
        background.setCornerRadius(radius);
        return background;
    }

    private TextView label(String value, int size, int color, boolean bold) {
        TextView result = new TextView(this);
        result.setText(value);
        result.setTextSize(size);
        result.setTextColor(color);
        result.setTypeface(Typeface.create(bold ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        return result;
    }

    @Override protected void onResume() {
        super.onResume();
        ScreenCaptureSettings.apply(this, getWindow());
        screenCapture.setChecked(ScreenCaptureSettings.isAllowed(this));
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
