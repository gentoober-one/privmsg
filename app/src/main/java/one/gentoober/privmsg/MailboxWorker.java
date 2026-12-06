package one.gentoober.privmsg;

import android.content.Context;
import androidx.work.Worker;
import androidx.work.WorkerParameters;
import org.json.JSONObject;

public final class MailboxWorker extends Worker {
    public MailboxWorker(Context context, WorkerParameters parameters) { super(context, parameters); }
    @Override public Result doWork() {
        try {
            return BackendProvider.create(getApplicationContext()).call("mailbox_sync",new JSONObject()).optBoolean("ok")
                ? Result.success() : Result.retry();
        } catch(Exception unavailable) { return Result.retry(); }
    }
}
