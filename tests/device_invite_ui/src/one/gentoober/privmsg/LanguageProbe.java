package one.gentoober.privmsg;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.RadioButton;
import android.widget.Switch;
import android.widget.TextView;

import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.function.Predicate;

/** Exercises the language preference in a disposable app package. */
public final class LanguageProbe extends Instrumentation {
    private String phase;

    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        phase = args == null ? "leave_english" : args.getString("phase", "leave_english");
        start();
    }

    private <T> T ui(Callable<T> task) throws Exception {
        FutureTask<T> result = new FutureTask<>(task);
        runOnMainSync(result);
        return result.get();
    }

    private SettingsActivity launch() {
        Intent intent = new Intent(getTargetContext(), SettingsActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        SettingsActivity activity = (SettingsActivity) startActivitySync(intent);
        waitForIdleSync();
        return activity;
    }

    private MainActivity launchMain() {
        Intent intent = new Intent(getTargetContext(), MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        MainActivity activity = (MainActivity) startActivitySync(intent);
        waitForIdleSync();
        return activity;
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static View find(View root, Predicate<View> predicate) {
        if (predicate.test(root)) return root;
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = find(group.getChildAt(i), predicate);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static <T extends View> T named(SettingsActivity activity, Class<T> type, String label) {
        View view = find(activity.getWindow().getDecorView(), child -> type.isInstance(child)
                && child instanceof TextView && label.contentEquals(((TextView) child).getText()));
        check(view != null, "Missing control: " + label);
        return type.cast(view);
    }

    private void verify(SettingsActivity activity, boolean english) throws Exception {
        ui(() -> {
            check(AppLanguage.english(activity) == english, "Language preference mismatch");
            named(activity, TextView.class, english ? "Settings" : "Configurações");
            named(activity, TextView.class, english ? "Language" : "Idioma");
            check(named(activity, RadioButton.class, english ? "English (US)" : "Português (Brasil)").isChecked(), "Selected language mismatch");
            Switch capture = named(activity, Switch.class, english ? "Allow screenshots" : "Permitir capturas de tela");
            boolean allowed = ScreenCaptureSettings.isAllowed(activity);
            check(capture.isChecked() == allowed, "Screenshot preference changed");
            check(((activity.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE) != 0) == !allowed,
                    "Screenshot protection changed");
            return null;
        });
    }

    private void choose(SettingsActivity activity, String label) throws Exception {
        ui(() -> { named(activity, RadioButton.class, label).performClick(); return null; });
        waitForIdleSync();
    }

    private void close(Activity activity) {
        runOnMainSync(activity::finish);
        waitForIdleSync();
    }

    private void verifyHome(MainActivity activity, boolean english) throws Exception {
        String expected = english ? "No chats yet" : "Nenhuma conversa ainda";
        long deadline = SystemClock.uptimeMillis() + 12000;
        while (SystemClock.uptimeMillis() < deadline) {
            boolean found = ui(() -> find(activity.getWindow().getDecorView(), child -> child instanceof TextView
                    && expected.contentEquals(((TextView) child).getText())) != null);
            if (found) return;
            SystemClock.sleep(100);
        }
        throw new AssertionError("Home did not update language: " + expected);
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            MainActivity main = launchMain();
            verifyHome(main, "persisted".equals(phase));
            SettingsActivity settings = launch();
            if ("leave_english".equals(phase)) {
                verify(settings, false);
                choose(settings, "English (US)");
                verify(settings, true);
                close(settings);
                verifyHome(main, true);
                settings = launch();
                verify(settings, true);
            } else if ("persisted".equals(phase)) {
                verify(settings, true);
                choose(settings, "Português (Brasil)");
                verify(settings, false);
            } else throw new IllegalArgumentException("Unknown phase");
            close(settings);
            verifyHome(main, !"persisted".equals(phase));
            close(main);
            result.putString("result", "PASS: language switching, screenshot preference, and persistence");
            finish(0, result);
        } catch (Throwable failure) {
            result.putString("error", failure.toString());
            finish(1, result);
        }
    }
}
