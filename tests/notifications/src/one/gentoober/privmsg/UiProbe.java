package one.gentoober.privmsg;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ScrollView;
import android.widget.TextView;
import java.lang.reflect.Method;

/** Exercises the real UI in a synthetic package and profile. */
public final class UiProbe extends Instrumentation {
    private static final String TEST_PACKAGE = "one.gentoober.privmsg.notificationprobe";
    private String stage = "início";
    @Override public void onCreate(Bundle args) { super.onCreate(args); start(); }
    private View find(View root, String expected) {
        if (root instanceof TextView && ((TextView) root).getText().toString().contains(expected)) return root;
        if (root instanceof ViewGroup) for (int i=0; i<((ViewGroup)root).getChildCount(); i++) {
            View result = find(((ViewGroup)root).getChildAt(i), expected); if (result != null) return result;
        }
        return null;
    }
    private View findButton(View root, String expected) {
        if (root instanceof Button && ((Button) root).getText().toString().contains(expected)) return root;
        if (root instanceof ViewGroup) for (int i=0; i<((ViewGroup)root).getChildCount(); i++) {
            View result = findButton(((ViewGroup)root).getChildAt(i), expected); if (result != null) return result;
        }
        return null;
    }
    private View findClass(View root, Class<?> type) {
        if (type.isInstance(root)) return root;
        if (root instanceof ViewGroup) for (int i=0; i<((ViewGroup)root).getChildCount(); i++) {
            View result = findClass(((ViewGroup)root).getChildAt(i), type); if (result != null) return result;
        }
        return null;
    }
    private View waitFor(Activity activity, String text) throws Exception {
        final View[] found = new View[1];
        for (int i=0; i<100 && found[0] == null; i++) {
            runOnMainSync(() -> found[0] = find(activity.getWindow().getDecorView(), text));
            if (found[0] == null) Thread.sleep(100);
        }
        if (found[0] == null) throw new IllegalStateException("view missing: " + text);
        return found[0];
    }
    private View waitForButton(Activity activity, String text) throws Exception {
        final View[] found = new View[1];
        for (int i=0; i<100 && found[0] == null; i++) {
            runOnMainSync(() -> found[0] = findButton(activity.getWindow().getDecorView(), text));
            if (found[0] == null) Thread.sleep(100);
        }
        if (found[0] == null) throw new IllegalStateException("button missing: " + text);
        return found[0];
    }
    private void checkPrivateInput(EditText input) {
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
            final Method input = MainActivity.class.getDeclaredMethod("input", String.class);
            input.setAccessible(true);
            final Activity inputActivity = activity;
            runOnMainSync(() -> {
                try {
                    checkPrivateInput((EditText) input.invoke(inputActivity, "Apelido para este contato"));
                    checkPrivateInput((EditText) input.invoke(inputActivity, "Cole o convite recebido"));
                } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
            });
            View contact = waitForButton(activity, "Pessoa sintética");
            runOnMainSync(contact::performClick);
            stage = "entrada na conversa";
            View sent = waitFor(activity, "Enviada sintética");
            View received = waitFor(activity, "Recebida sintética");
            waitFor(activity, "Mensagem original indisponível");
            View attach = waitFor(activity, "Enviar arquivo, áudio ou vídeo");
            View save = waitFor(activity, "Salvar arquivo");
            View remove = waitFor(activity, "Excluir arquivo");
            final Activity target = activity;
            final boolean[] valid = new boolean[1];
            runOnMainSync(() -> {
                GradientDrawable sentBackground = (GradientDrawable)((View)sent.getParent()).getBackground();
                GradientDrawable receivedBackground = (GradientDrawable)((View)received.getParent()).getBackground();
                valid[0] = sentBackground.getColor().getDefaultColor() != receivedBackground.getColor().getDefaultColor()
                    && attach instanceof Button && attach.isEnabled() && save instanceof Button && remove instanceof Button;
            });
            if (!valid[0]) throw new IllegalStateException("visual or attachment controls");
            Thread.sleep(700);
            ScrollView scroll = (ScrollView) findClass(activity.getWindow().getDecorView(), ScrollView.class);
            final int[] pos = new int[1];
            runOnMainSync(() -> pos[0] = scroll.getScrollY());
            if (pos[0] <= 0) throw new IllegalStateException("chat did not scroll on entry");
            // Send a real touch sequence through the window and ScrollView hierarchy.
            final int[] rect = new int[4];
            runOnMainSync(() -> {
                View card = (View) received.getParent();
                card.getLocationOnScreen(rect);
                rect[2] = card.getWidth(); rect[3] = card.getHeight();
            });
            float density = target.getResources().getDisplayMetrics().density;
            float startX = rect[0] + rect[2] - 8*density, endX = rect[0] + 8*density;
            float gestureY = rect[1] + 15*density;
            if (startX - endX <= 65*density || gestureY < 0) throw new IllegalStateException("synthetic message is not visible for gesture");
            long t = SystemClock.uptimeMillis();
            MotionEvent down = MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, startX, gestureY, 0);
            MotionEvent move = MotionEvent.obtain(t, t+50, MotionEvent.ACTION_MOVE, (startX+endX)/2, gestureY, 0);
            MotionEvent up = MotionEvent.obtain(t, t+100, MotionEvent.ACTION_UP, endX, gestureY, 0);
            sendPointerSync(down); sendPointerSync(move); sendPointerSync(up);
            down.recycle(); move.recycle(); up.recycle();
            waitFor(activity, "Respondendo a Pessoa sintética: Recebida sintética");
            stage = "envio da resposta";
            EditText composer = (EditText) findClass(activity.getWindow().getDecorView(), EditText.class);
            runOnMainSync(() -> checkPrivateInput(composer));
            View send = waitFor(activity, "Enviar");
            runOnMainSync(() -> { composer.setText("Resposta sintética"); send.performClick(); });
            waitFor(activity, "Resposta sintética");
            if (!BackendProvider.RECEIVED_ID.equals(BackendProvider.lastReply)) throw new IllegalStateException("reply target");
            waitFor(activity, "↳ Pessoa sintética: Recebida sintética");
            Thread.sleep(700); // Let the send-triggered scroll finish before simulating reading.
            final int[] expectedScroll = new int[1];
            runOnMainSync(() -> { scroll.scrollTo(0, Math.max(1, scroll.getScrollY() / 2)); expectedScroll[0] = scroll.getScrollY(); });
            Thread.sleep(6100); // Poll must not pull a reader away from older messages.
            runOnMainSync(() -> pos[0] = scroll.getScrollY());
            if (pos[0] != expectedScroll[0]) throw new IllegalStateException("poll stole scroll position");
            // Reply action remains discoverable without a swipe.
            View replyAction = waitFor(activity, "Responder");
            runOnMainSync(replyAction::performClick);
            waitFor(activity, "Respondendo a");
            runOnMainSync(target::onBackPressed);
            View contactAgain = waitForButton(activity, "Pessoa sintética");
            runOnMainSync(contactAgain::performClick);
            stage = "retorno à conversa";
            waitFor(activity, "Recebida sintética");
            Thread.sleep(700);
            ScrollView reopened = (ScrollView) findClass(activity.getWindow().getDecorView(), ScrollView.class);
            runOnMainSync(() -> pos[0] = reopened.getScrollY());
            if (pos[0] <= 0) throw new IllegalStateException("chat did not scroll on return");
            result.putString("result", "PASS: cores, anexos, gesto, resposta, acessibilidade e rolagem");
            finish(Activity.RESULT_OK, result);
        } catch (Throwable failure) {
            result.putString("result", "FAIL"); result.putString("kind", failure.getClass().getSimpleName()); result.putString("detail", stage + ": " + failure.getMessage());
            finish(Activity.RESULT_CANCELED, result);
        } finally { if (activity != null) activity.finish(); }
    }
}
