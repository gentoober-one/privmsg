package one.gentoober.privmsg;

import android.app.Activity;
import android.os.Bundle;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

public final class SettingsActivity extends Activity {
    private Switch screenCapture;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        ScreenCaptureSettings.apply(this, getWindow());

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        int padding = dp(24);
        content.setPadding(padding, padding, padding, padding);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(content);

        TextView heading = new TextView(this);
        heading.setText("Configurações");
        heading.setTextSize(26);
        heading.setAccessibilityHeading(true);
        content.addView(heading);

        screenCapture = new Switch(this);
        screenCapture.setText("Permitir capturas de tela");
        screenCapture.setMinHeight(dp(48));
        screenCapture.setChecked(ScreenCaptureSettings.isAllowed(this));
        screenCapture.setOnCheckedChangeListener((button, allowed) ->
                ScreenCaptureSettings.setAllowed(this, allowed));
        content.addView(screenCapture, new LinearLayout.LayoutParams(-1, -2));

        TextView detail = new TextView(this);
        detail.setText("Ao permitir, conversas e convites podem aparecer em prints, gravações e compartilhamentos de tela.");
        detail.setPadding(0, 0, 0, dp(16));
        content.addView(detail);

        Button back = new Button(this);
        back.setText("Voltar");
        back.setAllCaps(false);
        back.setOnClickListener(view -> finish());
        content.addView(back);
        setContentView(scroll);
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
