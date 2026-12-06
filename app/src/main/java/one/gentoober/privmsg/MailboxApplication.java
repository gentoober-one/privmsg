package one.gentoober.privmsg;

import android.app.Activity;
import android.app.Application;
import android.net.ConnectivityManager;
import android.net.Network;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import androidx.work.*;
import java.util.concurrent.TimeUnit;

/** A live conversation checks regularly. WorkManager also catches up after process death. */
public final class MailboxApplication extends Application implements Application.ActivityLifecycleCallbacks, BackendProvider.MailboxWake {
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Constraints network = new Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build();
    private final Runnable poll = new Runnable() {
        public void run() { wakeMailbox(); main.postDelayed(this,30000); }
    };
    // The preference is only a scheduling hint. The encrypted store decides network access.
    // Repair a stale hint after process death between saving the endpoint and updating it.
    private final java.util.concurrent.atomic.AtomicBoolean checking = new java.util.concurrent.atomic.AtomicBoolean();
    private void reconcile() {
        if(!checking.compareAndSet(false,true)) return;
        new Thread(() -> {
            try {
                android.content.SharedPreferences hint=getSharedPreferences("mailbox_worker",0);
                boolean before=hint.getBoolean("enabled",false);
                boolean configured=!BackendProvider.create(this).call("mailbox_settings",new org.json.JSONObject()).getString("relay").isEmpty();
                if(before!=configured && before==hint.getBoolean("enabled",false)) hint.edit().putBoolean("enabled",configured).apply();
            } catch(Exception locked) { /* Retry after unlock/resume. */ }
            finally { checking.set(false); }
        },"privmsg-mailbox-settings").start();
    }
    private boolean enabled() { return getSharedPreferences("mailbox_worker",0).getBoolean("enabled",false); }
    @Override public void wakeMailbox() {
        if(enabled()) WorkManager.getInstance(this).enqueueUniqueWork("privmsg-mailbox-now",ExistingWorkPolicy.KEEP,
            new OneTimeWorkRequest.Builder(MailboxWorker.class).setConstraints(network).build());
    }
    private void configure() {
        WorkManager manager=WorkManager.getInstance(this);
        if(enabled()) {
            manager.enqueueUniquePeriodicWork("privmsg-mailbox",ExistingPeriodicWorkPolicy.KEEP,
                new PeriodicWorkRequest.Builder(MailboxWorker.class,15,TimeUnit.MINUTES).setConstraints(network).build());
            wakeMailbox();
        } else {
            manager.cancelUniqueWork("privmsg-mailbox");
            manager.cancelUniqueWork("privmsg-mailbox-now");
        }
    }
    @Override public void onCreate() {
        super.onCreate();
        getSharedPreferences("mailbox_worker",0).registerOnSharedPreferenceChangeListener(settingChanged);
        configure(); reconcile();
        ConnectivityManager connectivity=(ConnectivityManager)getSystemService(CONNECTIVITY_SERVICE);
        connectivity.registerDefaultNetworkCallback(new ConnectivityManager.NetworkCallback() {
            @Override public void onAvailable(Network n) { main.post(() -> wakeMailbox()); }
        });
        PushWakeProvider.NONE.register(this::wakeMailbox);
        registerActivityLifecycleCallbacks(this);
    }
    private final android.content.SharedPreferences.OnSharedPreferenceChangeListener settingChanged=(p,k)->configure();
    public void onActivityResumed(Activity a) { main.removeCallbacks(poll); reconcile(); poll.run(); }
    public void onActivityPaused(Activity a) { main.removeCallbacks(poll); }
    public void onActivityCreated(Activity a,Bundle b) {}
    public void onActivityStarted(Activity a) {}
    public void onActivityStopped(Activity a) {}
    public void onActivitySaveInstanceState(Activity a,Bundle b) {}
    public void onActivityDestroyed(Activity a) {}
}
