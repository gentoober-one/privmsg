package one.gentoober.privmsg;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import org.json.JSONObject;

/** User-enabled foreground lifetime for Tor listeners and queued retries.
 * It is not a mailbox: both devices must be online. */
public final class ConnectionService extends Service {
    private static final String CHANNEL = "privmsg_connection_v1";
    private static final int NOTIFICATION_ID = 19701;
    private static volatile boolean enabled;
    private volatile boolean running;
    private Thread worker;

    public static void enable(Context context) {
        Intent intent = new Intent(context, ConnectionService.class);
        if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent);
        else context.startService(intent);
    }

    public static void disable(Context context) {
        context.stopService(new Intent(context, ConnectionService.class));
    }

    public static boolean isEnabled() { return enabled; }

    private static Notification connectionNotification(Context context) {
        NotificationManager manager = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        boolean english = AppLanguage.english(context);
        NotificationChannel channel = new NotificationChannel(CHANNEL, english ? "Background connection" : "Conexão em segundo plano", NotificationManager.IMPORTANCE_LOW);
        channel.setDescription(english ? "Keeps the private connection active while enabled." : "Mantém a conexão privada ativa enquanto você permite.");
        channel.setShowBadge(false);
        channel.setLockscreenVisibility(Notification.VISIBILITY_SECRET);
        manager.createNotificationChannel(channel);
        PendingIntent open = PendingIntent.getActivity(context, 0, new Intent(context, MainActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_notify_chat)
                .setContentTitle(english ? "Privmsg active" : "Privmsg ativo")
                .setContentText(english ? "Background connection enabled" : "Conexão em segundo plano ativada")
                .setContentIntent(open)
                .setOngoing(true)
                .setShowWhen(false)
                .setVisibility(Notification.VISIBILITY_SECRET)
                .setCategory(Notification.CATEGORY_SERVICE)
                .build();
    }

    static void refreshLanguage(Context context) {
        MessageNotifications.refreshLanguage(context);
        if (enabled) {
            NotificationManager manager = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (manager != null) manager.notify(NOTIFICATION_ID, connectionNotification(context));
        }
    }

    @Override public void onCreate() {
        super.onCreate();
        Notification notification = connectionNotification(this);
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
        enabled = true;
        running = true;
        worker = new Thread(() -> {
            PrivmsgBackend backend = BackendProvider.create(getApplicationContext());
            while (running && !Thread.currentThread().isInterrupted()) {
                try { backend.call("status", new JSONObject()); }
                catch (Exception ignored) { /* No content or contact metadata in logs. */ }
                try { Thread.sleep(15_000); }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            }
        }, "privmsg-background");
        worker.setDaemon(true);
        worker.start();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        return START_NOT_STICKY;
    }

    @Override public void onDestroy() {
        running = false;
        enabled = false;
        if (worker != null) worker.interrupt();
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
