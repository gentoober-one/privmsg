package one.gentoober.privmsg;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.os.Bundle;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/** Exercises only the IME options of the real UI in an isolated synthetic package. */
public final class PrivacyUiProbe extends Instrumentation {
    private static final String TEST_PACKAGE = "one.gentoober.privmsg.notificationprobe";
    @Override public void onCreate(Bundle args) { super.onCreate(args); start(); }
    private void check(EditText input) {
        if (input == null) throw new IllegalStateException("input missing");
        EditorInfo info = new EditorInfo();
        input.onCreateInputConnection(info);
        if ((info.imeOptions & EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) == 0)
            throw new IllegalStateException("keyboard learning request missing");
    }
    @Override public void onStart() {
        Bundle result = new Bundle(); Activity activity = null;
        try {
            if (!TEST_PACKAGE.equals(getTargetContext().getPackageName()) || !TEST_PACKAGE.equals(getContext().getPackageName())) throw new SecurityException();
            activity = startActivitySync(new Intent(getTargetContext(), MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            Method input = MainActivity.class.getDeclaredMethod("input", String.class);
            Method open = MainActivity.class.getDeclaredMethod("openConversation", String.class);
            Field composer = MainActivity.class.getDeclaredField("composer");
            input.setAccessible(true); open.setAccessible(true); composer.setAccessible(true);
            Activity target = activity;
            Throwable[] error = new Throwable[1];
            runOnMainSync(() -> {
                try {
                    check((EditText) input.invoke(target, "Apelido para este contato"));
                    check((EditText) input.invoke(target, "Cole o convite recebido"));
                    open.invoke(target, "synthetic");
                    check((EditText) composer.get(target));
                } catch (Throwable e) { error[0] = e; }
            });
            if (error[0] != null) throw error[0];
            result.putString("result", "PASS: apelido, convite e compositor solicitam privacidade ao teclado");
            finish(Activity.RESULT_OK, result);
        } catch (Throwable failure) {
            result.putString("result", "FAIL");
            result.putString("detail", failure.toString());
            finish(Activity.RESULT_CANCELED, result);
        } finally { if (activity != null) activity.finish(); }
    }
}
