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
    static final String IMMEDIATE_WAKE = "immediate_wake";
    static final String PERIODIC_SYNC = "periodic_sync";
    static final MailboxWakeGate WAKE_GATE = new MailboxWakeGate();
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
        if (!enabled()) return;
        String ticket = WAKE_GATE.request();
        if (ticket == null) return;
        try {
            Data input = new Data.Builder().putString(IMMEDIATE_WAKE, ticket).build();
            Operation operation = WorkManager.getInstance(this).enqueueUniqueWork("privmsg-mailbox-now", ExistingWorkPolicy.APPEND_OR_REPLACE,
                new OneTimeWorkRequest.Builder(MailboxWorker.class).setInputData(input).setConstraints(network).build());
            operation.getResult().addListener(() -> {
                try { operation.getResult().get(); }
                catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); WAKE_GATE.started(ticket); }
                catch (Exception failure) { WAKE_GATE.started(ticket); }
            }, Runnable::run);
        } catch (RuntimeException unavailable) {
            WAKE_GATE.started(ticket);
            throw unavailable;
        }
    }
    private void configure() {
        WorkManager manager=WorkManager.getInstance(this);
        if(enabled()) {
            Data periodic = new Data.Builder().putBoolean(PERIODIC_SYNC, true).build();
            manager.enqueueUniquePeriodicWork("privmsg-mailbox",ExistingPeriodicWorkPolicy.UPDATE,
                new PeriodicWorkRequest.Builder(MailboxWorker.class,15,TimeUnit.MINUTES).setInputData(periodic).setConstraints(network).build());
            wakeMailbox();
        } else {
            manager.cancelUniqueWork("privmsg-mailbox");
            manager.cancelUniqueWork("privmsg-mailbox-now");
            WAKE_GATE.reset();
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
