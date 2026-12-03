package one.gentoober.inputprobe;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.Log;
import android.view.View;
import android.widget.EditText;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

// Test-only application: never enter an actual invitation into this activity.
public final class InputProbeActivity extends Activity {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private EditText field;
    private String testId;
    private final Runnable report = () -> {
        try {
            byte[] text = field.getText().toString().getBytes(StandardCharsets.UTF_8);
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(text);
            StringBuilder hex = new StringBuilder();
            for (byte b : digest) hex.append(String.format(java.util.Locale.ROOT, "%02x", b & 255));
            Log.i("PrivmsgInputProbe", "RESULT test=" + testId + " length=" + text.length + " sha256=" + hex);
        } catch (Exception ex) { Log.e("PrivmsgInputProbe", "REPORT_FAILED"); }
    };
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        testId = getIntent().getStringExtra("test_id");
        field = new EditText(this);
        field.setHint("Cole o convite recebido");
        field.setSingleLine(true);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        field.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                handler.removeCallbacks(report);
                handler.postDelayed(report, 800);
            }
            @Override public void afterTextChanged(Editable editable) { }
        });
        setContentView(field);
        field.requestFocus();
    }
    @Override protected void onDestroy() { handler.removeCallbacks(report); super.onDestroy(); }
}
