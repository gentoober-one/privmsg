package one.gentoober.privmsg;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.TextView;

/** Exercises the real UI in a synthetic package and profile. */
public final class UiProbe extends Instrumentation {
    private static final String TEST_PACKAGE = "one.gentoober.privmsg.notificationprobe";
    @Override public void onCreate(Bundle args) { super.onCreate(args); start(); }
    private View find(View root, String expected) {
        if (root instanceof TextView && ((TextView) root).getText().toString().contains(expected)) return root;
        if (root instanceof ViewGroup) for (int i=0; i<((ViewGroup)root).getChildCount(); i++) {
            View result = find(((ViewGroup)root).getChildAt(i), expected); if (result != null) return result;
        }
        return null;
    }
    private View waitFor(Activity activity, String text) throws Exception {
        final View[] found = new View[1];
        for (int i=0; i<100 && found[0] == null; i++) {
            runOnMainSync(() -> found[0] = find(activity.getWindow().getDecorView(), text));
            if (found[0] == null) Thread.sleep(100);
        }
        if (found[0] == null) throw new IllegalStateException("view missing");
        return found[0];
    }
    @Override public void onStart() {
        Bundle result = new Bundle(); Activity activity = null;
        try {
            if (!TEST_PACKAGE.equals(getTargetContext().getPackageName()) || !TEST_PACKAGE.equals(getContext().getPackageName())) throw new SecurityException();
            activity = startActivitySync(new Intent(getTargetContext(), MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            View contact = waitFor(activity, "Pessoa sintética");
            runOnMainSync(contact::performClick);
            View sent = waitFor(activity, "Enviada sintética");
            View received = waitFor(activity, "Recebida sintética");
            View attach = waitFor(activity, "Enviar arquivo, áudio ou vídeo");
            View save = waitFor(activity, "Salvar arquivo");
            View remove = waitFor(activity, "Excluir arquivo");
            final boolean[] valid = new boolean[1];
            runOnMainSync(() -> {
                GradientDrawable sentBackground = (GradientDrawable)((View)sent.getParent()).getBackground();
                GradientDrawable receivedBackground = (GradientDrawable)((View)received.getParent()).getBackground();
                valid[0] = sentBackground.getColor().getDefaultColor() != receivedBackground.getColor().getDefaultColor()
                    && attach instanceof Button && attach.isEnabled() && save instanceof Button && remove instanceof Button;
            });
            if (!valid[0]) throw new IllegalStateException("visual or attachment controls");
            result.putString("result", "PASS: balões distintos e controles de anexos presentes");
            finish(Activity.RESULT_OK, result);
        } catch (Throwable failure) {
            result.putString("result", "FAIL"); result.putString("kind", failure.getClass().getSimpleName());
            finish(Activity.RESULT_CANCELED, result);
        } finally { if (activity != null) activity.finish(); }
    }
}
