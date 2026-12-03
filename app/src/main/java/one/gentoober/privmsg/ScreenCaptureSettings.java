package one.gentoober.privmsg;

import android.content.Context;
import android.content.SharedPreferences;
import android.view.Window;
import android.view.WindowManager;

import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

final class ScreenCaptureSettings {
    private static final String FILE = "privacy_settings";
    private static final String KEY = "allow_screen_capture";
    // Accessed on the UI thread. A dismissed dialog must not be kept alive.
    private static final Set<Window> windows = Collections.newSetFromMap(new WeakHashMap<>());

    private ScreenCaptureSettings() { }

    private static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    static boolean isAllowed(Context context) {
        return preferences(context).getBoolean(KEY, false);
    }

    static void apply(Context context, Window window) {
        if (window == null) return;
        windows.add(window);
        applyFlag(window, isAllowed(context));
    }

    static void setAllowed(Context context, boolean allowed) {
        preferences(context).edit().putBoolean(KEY, allowed).apply();
        for (Window window : windows) applyFlag(window, allowed);
    }

    private static void applyFlag(Window window, boolean allowed) {
        int secure = WindowManager.LayoutParams.FLAG_SECURE;
        window.setFlags(allowed ? 0 : secure, secure);
    }
}
