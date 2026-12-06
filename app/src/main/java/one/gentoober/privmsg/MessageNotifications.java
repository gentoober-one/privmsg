package one.gentoober.privmsg;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;

/** Generic notification: no message, sender, or relationship information leaves the app. */
final class MessageNotifications {
    static final String CHANNEL = "mensagens";
    private MessageNotifications() { }

    static void ensureChannel(Context context) {
        NotificationManager manager = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager != null) {
            boolean english = AppLanguage.english(context);
            NotificationChannel channel = new NotificationChannel(CHANNEL, english ? "Messages" : "Mensagens", NotificationManager.IMPORTANCE_HIGH);
            channel.setLockscreenVisibility(Notification.VISIBILITY_SECRET);
            channel.setDescription(english ? "Alerts you when a message or file arrives." : "Avisa quando uma mensagem ou arquivo chega.");
            manager.createNotificationChannel(channel);
        }
    }

    static boolean channelBlocked(Context context) {
        NotificationManager manager = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager == null) return true;
        NotificationChannel channel = manager.getNotificationChannel(CHANNEL);
        return channel != null && channel.getImportance() == NotificationManager.IMPORTANCE_NONE;
    }

    static void refreshLanguage(Context context) {
        ensureChannel(context);
        NotificationManager manager = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager == null) return;
        for (android.service.notification.StatusBarNotification item : manager.getActiveNotifications()) {
            if (item.getId() == 1) {
                publish(context, true);
                break;
            }
        }
    }

    static void received(Context context) {
        publish(context, false);
    }

    private static void publish(Context context, boolean languageRefresh) {
        try {
            if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return;
            NotificationManager manager = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (manager == null || !manager.areNotificationsEnabled()) return;
            ensureChannel(context);
            Intent intent = new Intent(context, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            PendingIntent open = PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            Notification notification = new Notification.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_notify_chat)
                .setContentTitle("Privmsg")
                .setContentText(AppLanguage.english(context) ? "New message" : "Nova mensagem")
                .setVisibility(Notification.VISIBILITY_SECRET)
                .setContentIntent(open)
                .setAutoCancel(true)
                .setOnlyAlertOnce(languageRefresh)
                .build();
            manager.notify(1, notification);
        } catch (RuntimeException ignored) {
            // A notification failure must never affect persistence or acknowledgement.
        }
    }
}
