package one.gentoober.privmsg;

import android.content.Context;
import androidx.work.Worker;
import androidx.work.WorkerParameters;
import org.json.JSONObject;

public final class MailboxWorker extends Worker {
    public MailboxWorker(Context context, WorkerParameters parameters) { super(context, parameters); }
    @Override public Result doWork() {
        String ticket = getInputData().getString(MailboxApplication.IMMEDIATE_WAKE);
        MailboxApplication.WAKE_GATE.started(ticket);
        try {
            if (BackendProvider.create(getApplicationContext()).call("mailbox_sync",new JSONObject()).optBoolean("ok"))
                return Result.success();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (Exception unavailable) { /* Pending items remain in the encrypted store. */ }
        // A one-time wake is only a trigger. Retrying it would keep its
        // successor behind WorkManager's potentially long retry backoff.
        // Periodic work keeps retrying and network/resume events can wake
        // another one-time attempt without deleting any queued item.
        return getInputData().getBoolean(MailboxApplication.PERIODIC_SYNC, false) ? Result.retry() : Result.success();
    }
}
