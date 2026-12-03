package one.gentoober.privmsg;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.graphics.Insets;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicReference;

/** Exercises system-bar and keyboard bounds using an isolated synthetic backend. */
public final class InsetsUiProbe extends Instrumentation {
    private interface Checked { void run() throws Exception; }
    private boolean landscape;

    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        landscape = args != null && "landscape".equals(args.getString("orientation"));
        start();
    }

    private void ui(Checked task) throws Exception {
        AtomicReference<Throwable> failure = new AtomicReference<>();
        runOnMainSync(() -> { try { task.run(); } catch (Throwable error) { failure.set(error); } });
        if (failure.get() != null) throw new Exception("UI operation failed", failure.get());
    }

    private static void check(boolean condition, String message) throws Exception {
        if (!condition) throw new Exception(message);
    }

    private Activity launch(Class<? extends Activity> type) {
        Activity result = startActivitySync(new Intent(getTargetContext(), type).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        waitForIdleSync();
        return result;
    }

    private static Object field(Object instance, String name) throws Exception {
        Field f = instance.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(instance);
    }

    private void openConversation(MainActivity activity) throws Exception {
        ui(() -> {
            ((android.os.Handler) field(activity, "main")).removeCallbacks((Runnable) field(activity, "poll"));
            Method method = MainActivity.class.getDeclaredMethod("openConversation", String.class);
            method.setAccessible(true);
            method.invoke(activity, "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa");
        });
        SystemClock.sleep(500);
        waitForIdleSync();
    }

    private static View content(Activity activity) {
        return ((ViewGroup) activity.findViewById(android.R.id.content)).getChildAt(0);
    }

    private static void withinVisibleFrame(Activity activity, View child, String name) throws Exception {
        Rect frame = new Rect();
        activity.getWindow().getDecorView().getWindowVisibleDisplayFrame(frame);
        int[] location = new int[2];
        child.getLocationOnScreen(location);
        check(child.isShown() && child.getWidth() > 0 && child.getHeight() > 0, name + " is not visible");
        check(location[0] >= frame.left && location[1] >= frame.top
                && location[0] + child.getWidth() <= frame.right
                && location[1] + child.getHeight() <= frame.bottom,
                name + " overlaps a system bar or the keyboard");
    }

    private static WindowInsets syntheticInsets(boolean keyboard, boolean landscape) {
        Insets status = landscape ? Insets.of(0, 18, 0, 0) : Insets.of(0, 31, 0, 0);
        Insets navigation = landscape ? Insets.of(0, 0, 62, 0) : Insets.of(4, 0, 8, 30);
        Insets cutout = landscape ? Insets.of(53, 0, 0, 0) : Insets.of(0, 47, 0, 0);
        return new WindowInsets.Builder()
                .setInsets(WindowInsets.Type.statusBars(), status)
                .setInsets(WindowInsets.Type.navigationBars(), navigation)
                .setInsets(WindowInsets.Type.displayCutout(), cutout)
                .setInsets(WindowInsets.Type.ime(), keyboard ? Insets.of(0, 0, 0, 300) : Insets.NONE)
                .setVisible(WindowInsets.Type.ime(), keyboard)
                .build();
    }

    private void verifySynthetic(View content, String name) throws Exception {
        if (Build.VERSION.SDK_INT < 35) return;
        ui(() -> {
            content.dispatchApplyWindowInsets(syntheticInsets(true, false));
            check(content.getPaddingLeft() == 4 && content.getPaddingTop() == 47
                    && content.getPaddingRight() == 8 && content.getPaddingBottom() == 300,
                    name + " does not fit the keyboard and system bars");
            content.dispatchApplyWindowInsets(syntheticInsets(true, false));
            check(content.getPaddingLeft() == 4 && content.getPaddingTop() == 47
                    && content.getPaddingRight() == 8 && content.getPaddingBottom() == 300,
                    name + " accumulates insets");
            content.dispatchApplyWindowInsets(syntheticInsets(false, false));
            check(content.getPaddingBottom() == 30, name + " retains keyboard padding after closing");
            content.dispatchApplyWindowInsets(syntheticInsets(false, true));
            check(content.getPaddingLeft() == 53 && content.getPaddingTop() == 18
                    && content.getPaddingRight() == 62 && content.getPaddingBottom() == 0,
                    name + " does not fit landscape cutout and navigation bar");
            content.requestApplyInsets();
        });
        waitForIdleSync();
    }

    private boolean showKeyboard(MainActivity activity) throws Exception {
        AtomicReference<EditText> editor = new AtomicReference<>();
        ui(() -> {
            EditText input = (EditText) field(activity, "composer");
            input.requestFocus();
            ((InputMethodManager) activity.getSystemService(Activity.INPUT_METHOD_SERVICE)).showSoftInput(input, InputMethodManager.SHOW_IMPLICIT);
            editor.set(input);
        });
        long deadline = SystemClock.uptimeMillis() + 8000;
        boolean visible = false;
        while (SystemClock.uptimeMillis() < deadline) {
            AtomicReference<Boolean> opened = new AtomicReference<>(false);
            ui(() -> {
                WindowInsets insets = activity.getWindow().getDecorView().getRootWindowInsets();
                if (insets != null && Build.VERSION.SDK_INT >= 30) opened.set(insets.isVisible(WindowInsets.Type.ime()));
                else if (insets != null) {
                    Rect frame = new Rect();
                    activity.getWindow().getDecorView().getWindowVisibleDisplayFrame(frame);
                    opened.set(activity.getWindow().getDecorView().getHeight() - frame.height() > 150);
                }
            });
            if (opened.get()) { visible = true; break; }
            SystemClock.sleep(100);
        }
        if (visible) ui(() -> withinVisibleFrame(activity, editor.get(), "Composer with keyboard"));
        ui(() -> ((InputMethodManager) activity.getSystemService(Activity.INPUT_METHOD_SERVICE))
                .hideSoftInputFromWindow(editor.get().getWindowToken(), 0));
        waitForIdleSync();
        return visible;
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        MainActivity main = null;
        SettingsActivity settings = null;
        try {
            main = (MainActivity) launch(MainActivity.class);
            if (landscape) {
                ActivityMonitor monitor = addMonitor(MainActivity.class.getName(), null, false);
                final MainActivity portrait = main;
                ui(() -> portrait.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE));
                Activity rotated = waitForMonitorWithTimeout(monitor, 10000);
                removeMonitor(monitor);
                if (rotated != null) main = (MainActivity) rotated;
                check(main.getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE,
                        "Landscape orientation was not applied");
            }
            final MainActivity chat = main;
            openConversation(chat);
            ui(() -> withinVisibleFrame(chat, (View) field(chat, "composer"), "Composer"));
            verifySynthetic(content(chat), "Conversation");
            boolean keyboard = showKeyboard(chat);
            settings = (SettingsActivity) launch(SettingsActivity.class);
            final SettingsActivity settingsScreen = settings;
            ui(() -> {
                View header = ((ViewGroup) content(settingsScreen)).getChildAt(0);
                withinVisibleFrame(settingsScreen, header, "Settings header");
            });
            verifySynthetic(content(settingsScreen), "Settings");
            result.putString("result", "PASS: " + (landscape ? "landscape" : "portrait")
                    + " system-bar bounds; synthetic API 35 insets when available");
            if (!keyboard) result.putString("keyboard", "SKIPPED: no software keyboard became visible");
            if (Build.VERSION.SDK_INT < 35) result.putString("api35", "SKIPPED: Android 15 or newer required");
            finish(0, result);
        } catch (Throwable failure) {
            result.putString("error", failure.toString());
            finish(1, result);
        } finally {
            if (settings != null) { final SettingsActivity current = settings; runOnMainSync(current::finish); }
            if (main != null) { final MainActivity current = main; runOnMainSync(current::finish); }
        }
    }
}
