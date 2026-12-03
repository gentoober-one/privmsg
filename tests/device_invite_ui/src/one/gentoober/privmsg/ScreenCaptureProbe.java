package one.gentoober.privmsg;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inspector.WindowInspector;
import android.widget.Switch;
import android.widget.TextView;
import java.lang.reflect.Method;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.function.Predicate;

public final class ScreenCaptureProbe extends Instrumentation {
    private static final String SWITCH_LABEL = "Permitir capturas de tela";
    private static final String QR_DESCRIPTION = "QR do convite privado";
    private String phase;

    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        phase = args == null ? "exercise" : args.getString("phase", "exercise");
        start();
    }

    private <T> T ui(Callable<T> task) throws Exception {
        FutureTask<T> result = new FutureTask<>(task);
        runOnMainSync(result);
        return result.get();
    }

    private <T extends Activity> T launch(Class<T> type) {
        Intent intent = new Intent(getTargetContext(), type).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        T activity = type.cast(startActivitySync(intent));
        waitForIdleSync();
        return activity;
    }

    private static void check(boolean condition, String detail) {
        if (!condition) throw new AssertionError(detail);
    }

    private static void checkSecure(WindowManager.LayoutParams layout, boolean expected, String window) {
        boolean secure = (layout.flags & WindowManager.LayoutParams.FLAG_SECURE) != 0;
        check(secure == expected, window + " FLAG_SECURE esperado: " + expected);
    }

    private static View find(View view, Predicate<View> matches) {
        if (matches.test(view)) return view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View match = find(group.getChildAt(i), matches);
                if (match != null) return match;
            }
        }
        return null;
    }

    private View showQr(MainActivity activity) throws Exception {
        Method show = MainActivity.class.getDeclaredMethod("showInviteQr", String.class);
        show.setAccessible(true);
        ui(() -> show.invoke(activity, BackendProvider.syntheticInvite("privmsg1:")));
        long deadline = SystemClock.uptimeMillis() + 10000;
        do {
            View qrWindow = ui(() -> {
                for (View view : WindowInspector.getGlobalWindowViews()) {
                    if (find(view, child -> QR_DESCRIPTION.equals(child.getContentDescription())) != null) return view;
                }
                return null;
            });
            if (qrWindow != null) return qrWindow;
            SystemClock.sleep(100);
        } while (SystemClock.uptimeMillis() < deadline);
        throw new AssertionError("Janela do QR sintético não encontrada");
    }

    private void checkInviteDialog(MainActivity activity, boolean allowed) throws Exception {
        Method create = MainActivity.class.getDeclaredMethod("createInvite");
        create.setAccessible(true);
        ui(() -> create.invoke(activity));
        long deadline = SystemClock.uptimeMillis() + 10000;
        do {
            boolean found = ui(() -> {
                for (View window : WindowInspector.getGlobalWindowViews()) {
                    View name = find(window, child -> child instanceof TextView
                            && "Nome do chat".contentEquals(((TextView)child).getText()));
                    if (name == null) continue;
                    checkSecure((WindowManager.LayoutParams) window.getLayoutParams(), !allowed, "Convite");
                    View cancel = find(window, child -> child instanceof TextView
                            && "Cancelar".contentEquals(((TextView)child).getText()));
                    check(cancel != null && cancel.performClick(), "Não foi possível fechar convite");
                    return true;
                }
                return false;
            });
            if (found) return;
            SystemClock.sleep(100);
        } while (SystemClock.uptimeMillis() < deadline);
        throw new AssertionError("Janela de convite não encontrada");
    }

    private void verify(MainActivity main, SettingsActivity settings, View qr, boolean allowed) throws Exception {
        ui(() -> {
            check(ScreenCaptureSettings.isAllowed(getTargetContext()) == allowed, "Preferência divergente");
            checkSecure(main.getWindow().getAttributes(), !allowed, "Principal");
            checkSecure((WindowManager.LayoutParams) qr.getLayoutParams(), !allowed, "QR");
            if (settings != null) {
                check(captureSwitch(settings).isChecked() == allowed, "Posição incorreta do controle");
                checkSecure(settings.getWindow().getAttributes(), !allowed, "Configurações");
            }
            return null;
        });
    }

    private static Switch captureSwitch(SettingsActivity activity) {
        View toggle = find(activity.getWindow().getDecorView(), view ->
                view instanceof Switch && SWITCH_LABEL.contentEquals(((Switch) view).getText()));
        check(toggle != null, "Controle de captura não encontrado");
        return (Switch) toggle;
    }

    private void toggle(SettingsActivity activity) throws Exception {
        ui(() -> {
            Switch toggle = captureSwitch(activity);
            boolean previous = toggle.isChecked();
            toggle.performClick();
            check(toggle.isChecked() != previous, "Não foi possível alternar o controle");
            return null;
        });
    }

    private void close(Activity activity) {
        runOnMainSync(activity::finish);
        waitForIdleSync();
    }

    private void exercise(boolean leaveEnabled) throws Exception {
        MainActivity main = launch(MainActivity.class);
        checkInviteDialog(main, false);
        View qr = showQr(main);
        SettingsActivity initial = launch(SettingsActivity.class);
        verify(main, initial, qr, false);
        toggle(initial);
        verify(main, initial, qr, true);
        close(initial);
        verify(main, null, qr, true);
        checkInviteDialog(main, true);

        SettingsActivity reopened = launch(SettingsActivity.class);
        verify(main, reopened, qr, true);
        toggle(reopened);
        verify(main, reopened, qr, false);
        if (leaveEnabled) {
            toggle(reopened);
            verify(main, reopened, qr, true);
        }
        close(reopened);
        close(main);
    }

    private void persisted() throws Exception {
        MainActivity main = launch(MainActivity.class);
        View qr = showQr(main);
        SettingsActivity settings = launch(SettingsActivity.class);
        verify(main, settings, qr, true);
        toggle(settings);
        verify(main, settings, qr, false);
        close(settings);
        close(main);
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            switch (phase) {
                case "exercise": exercise(false); break;
                case "leave_enabled": exercise(true); break;
                case "persisted": persisted(); break;
                default: throw new IllegalArgumentException("Fase desconhecida: " + phase);
            }
            result.putString("result", "PASS: preferência de captura e janelas de conversa, configurações e QR");
            finish(0, result);
        } catch (Throwable error) {
            runOnMainSync(() -> ScreenCaptureSettings.setAllowed(getTargetContext(), false));
            result.putString("error", error.toString());
            finish(1, result);
        }
    }
}
