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

/** Generic notification: no message, sender, or relationship information is shown.
 * The tap target is kept only in the private PendingIntent so the chat opens directly;
 * if several conversations are pending, it opens the list instead of guessing. */
final class MessageNotifications {
    static final String CHANNEL = "mensagens";
    static final String EXTRA_RELATION = "one.gentoober.privmsg.OPEN_RELATION";
    private static String pendingRelation;
    private static boolean mixed;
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
                publish(context, true, mixed ? null : pendingRelation);
                break;
            }
        }
    }

    static synchronized void received(Context context, String relation) {
        NotificationManager manager = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        boolean showing = false;
        if (manager != null) for (android.service.notification.StatusBarNotification item : manager.getActiveNotifications()) if (item.getId() == 1) showing = true;
        if (!showing) { pendingRelation = relation; mixed = false; }
        else if (relation == null || !relation.equals(pendingRelation)) mixed = true;
        publish(context, false, mixed ? null : pendingRelation);
    }
    /** Called when a conversation is opened, so the next alert targets the right chat. */
    static synchronized void opened(Context context, String relation) {
        if (relation != null && relation.equals(pendingRelation) && !mixed) {
            NotificationManager manager = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (manager != null) manager.cancel(1);
            pendingRelation = null;
        }
    }

    private static void publish(Context context, boolean languageRefresh, String relation) {
        try {
            if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return;
            NotificationManager manager = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (manager == null || !manager.areNotificationsEnabled()) return;
            ensureChannel(context);
            Intent intent = new Intent(context, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            if (relation != null && relation.matches("[a-f0-9]{64}")) intent.putExtra(EXTRA_RELATION, relation);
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
