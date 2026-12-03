package one.gentoober.privmsg;

import android.app.Activity;
import android.app.Instrumentation;
import android.app.Notification;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.service.notification.StatusBarNotification;

/** Tests only a separate UID, never the production application or its data. */
public final class NotificationProbe extends Instrumentation {
    private static final String TEST_PACKAGE = "one.gentoober.privmsg.notificationprobe";

    private void checkNotifications(NotificationManager manager, boolean english) throws Exception {
        String expectedMessage = english ? "New message received" : "Nova mensagem recebida";
        String expectedConnection = english ? "Privmsg active" : "Privmsg ativo";
        String expectedDetail = english ? "Background connection enabled" : "Conexão em segundo plano ativada";
        boolean message = false, foreground = false;
        for (int i = 0; i < 100 && (!message || !foreground); i++) {
            Thread.sleep(100);
            message = false;
            foreground = false;
            for (StatusBarNotification item : manager.getActiveNotifications()) {
                Notification notification = item.getNotification();
                CharSequence title = notification.extras.getCharSequence(Notification.EXTRA_TITLE, "");
                CharSequence detail = notification.extras.getCharSequence(Notification.EXTRA_TEXT, "");
                if (item.getId() == 1) {
                    message = "Privmsg".contentEquals(title) && expectedMessage.contentEquals(detail)
                            && notification.visibility == Notification.VISIBILITY_PRIVATE;
                } else if ((notification.flags & Notification.FLAG_FOREGROUND_SERVICE) != 0) {
                    foreground = expectedConnection.contentEquals(title) && expectedDetail.contentEquals(detail);
                }
            }
        }
        if (!message || !foreground) throw new IllegalStateException("localized notification missing");

        String expectedChannel = english ? "Messages" : "Mensagens";
        android.app.NotificationChannel channel = manager.getNotificationChannel(MessageNotifications.CHANNEL);
        if (channel == null || !expectedChannel.contentEquals(channel.getName())
                || channel.getImportance() != NotificationManager.IMPORTANCE_HIGH)
            throw new IllegalStateException("localized message channel");
    }

    @Override public void onCreate(Bundle args) { super.onCreate(args); start(); }
    @Override public void onStart() {
        Bundle result = new Bundle(); Activity activity = null; Context context = getTargetContext();
        try {
            if (!TEST_PACKAGE.equals(context.getPackageName()) || !TEST_PACKAGE.equals(getContext().getPackageName())) throw new SecurityException();
            AppLanguage.setEnglish(context, false);
            Intent open = new Intent(context, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            activity = startActivitySync(open);
            NotificationManager manager = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (manager == null || !manager.areNotificationsEnabled()) throw new IllegalStateException("permission");
            MessageNotifications.ensureChannel(context);
            android.app.NotificationChannel channel = manager.getNotificationChannel(MessageNotifications.CHANNEL);
            if (channel == null || channel.getImportance() != NotificationManager.IMPORTANCE_HIGH || MessageNotifications.channelBlocked(context))
                throw new IllegalStateException("message channel");
            MessageNotifications.ensureChannel(context);
            if (manager.getNotificationChannel(MessageNotifications.CHANNEL).getImportance() != channel.getImportance())
                throw new IllegalStateException("message channel changed");
            manager.cancelAll();
            ConnectionService.enable(context);
            boolean running = false;
            for (int i=0; i<100 && !running; i++) { Thread.sleep(100); running = ConnectionService.isEnabled(); }
            if (!running) throw new IllegalStateException("foreground start");
            MessageNotifications.received(context);
            checkNotifications(manager, false);
            AppLanguage.setEnglish(context, true);
            ConnectionService.refreshLanguage(context);
            checkNotifications(manager, true);
            MessageNotifications.received(context);
            checkNotifications(manager, true);
            AppLanguage.setEnglish(context, false);
            ConnectionService.refreshLanguage(context);
            checkNotifications(manager, false);
            ConnectionService.disable(context);
            for (int i=0; i<100 && ConnectionService.isEnabled(); i++) Thread.sleep(100);
            if (ConnectionService.isEnabled()) throw new IllegalStateException("foreground stop");
            result.putString("result", "PASS: notificações genéricas e serviço em português e inglês");
            finish(Activity.RESULT_OK, result);
        } catch (Throwable failure) {
            result.putString("result", "FAIL"); result.putString("kind", failure.getClass().getSimpleName());
            finish(Activity.RESULT_CANCELED, result);
        } finally {
            AppLanguage.setEnglish(context, false);
            ConnectionService.disable(context);
            if (activity != null) activity.finish();
        }
    }
}
