package one.gentoober.privmsg;
import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.os.Build;
import android.os.Bundle;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.CountDownLatch;
import androidx.work.WorkManager;
public final class WakeProbe extends Instrumentation {
    private boolean legacy;
    public void onCreate(Bundle b) { super.onCreate(b); legacy=b.getBoolean("legacy",false) || "yes".equals(b.getString("legacy")); start(); }
    public void onStart() {
        Bundle output=new Bundle(); int result=Activity.RESULT_CANCELED;
        try {
            Context app=getTargetContext().getApplicationContext();
            if (!"one.gentoober.privmsg.waketest".equals(app.getPackageName()) || !Build.HARDWARE.equals("ranchu"))
                throw new IllegalStateException("guard");
            Thread.sleep(1000);
            BackendProvider.testMode=true;
            if (legacy) {
                androidx.work.OneTimeWorkRequest old=new androidx.work.OneTimeWorkRequest.Builder(MailboxWorker.class).build();
                WorkManager.getInstance(app).enqueueUniqueWork("privmsg-mailbox-now",androidx.work.ExistingWorkPolicy.KEEP,old).getResult().get(15,TimeUnit.SECONDS);
                if(!BackendProvider.first.await(30,TimeUnit.SECONDS)) throw new IllegalStateException("legacy sync");
            }
            app.getSharedPreferences("mailbox_worker",0).edit().putBoolean("enabled",true).commit();
            if(!BackendProvider.first.await(30,TimeUnit.SECONDS)) throw new IllegalStateException("first sync");
            if(!app.getSharedPreferences("mailbox_worker",0).getBoolean("enabled",false))
                throw new IllegalStateException("disabled after first");
            MailboxApplication owner=(MailboxApplication)app;
            CountDownLatch ready=new CountDownLatch(1); Thread[] threads=new Thread[24];
            for(int i=0;i<threads.length;i++) {
                threads[i]=new Thread(()->{try{ready.await(); owner.wakeMailbox();}catch(Exception e){throw new RuntimeException(e);}});
                threads[i].start();
            }
            ready.countDown();
            for(Thread t:threads)t.join();
            if(!app.getSharedPreferences("mailbox_worker",0).getBoolean("enabled",false))
                throw new IllegalStateException("disabled during wakes");
            WorkManager manager=WorkManager.getInstance(app);
            long checkEnd=System.currentTimeMillis()+30000;
            java.util.List<androidx.work.WorkInfo> chain=null;
            while(System.currentTimeMillis()<checkEnd) {
                chain=manager.getWorkInfosForUniqueWork("privmsg-mailbox-now").get(10,TimeUnit.SECONDS);
                if(chain.size()==2) break;
                Thread.sleep(200);
            }
            if(chain==null || chain.size()!=2) throw new IllegalStateException("successor count");
            BackendProvider.release.countDown();
            checkEnd=System.currentTimeMillis()+30000;
            boolean completed=false;
            while(System.currentTimeMillis()<checkEnd) {
                chain=manager.getWorkInfosForUniqueWork("privmsg-mailbox-now").get(10,TimeUnit.SECONDS);
                if(chain.size()==2 && chain.stream().allMatch(x -> x.getState()==androidx.work.WorkInfo.State.SUCCEEDED)) { completed=true; break; }
                Thread.sleep(200);
            }
            if(!completed) throw new IllegalStateException("failed wake or successor");
            androidx.work.PeriodicWorkRequest oldPeriodic =
                new androidx.work.PeriodicWorkRequest.Builder(MailboxWorker.class,15,TimeUnit.MINUTES)
                    .setInitialDelay(1,TimeUnit.HOURS).build();
            manager.enqueueUniquePeriodicWork("legacy-periodic-probe",androidx.work.ExistingPeriodicWorkPolicy.KEEP,oldPeriodic)
                .getResult().get(15,TimeUnit.SECONDS);
            androidx.work.PeriodicWorkRequest newPeriodic =
                new androidx.work.PeriodicWorkRequest.Builder(MailboxWorker.class,15,TimeUnit.MINUTES)
                    .setInitialDelay(1,TimeUnit.HOURS)
                    .setInputData(new androidx.work.Data.Builder().putBoolean(MailboxApplication.PERIODIC_SYNC,true).build()).build();
            manager.enqueueUniquePeriodicWork("legacy-periodic-probe",androidx.work.ExistingPeriodicWorkPolicy.UPDATE,newPeriodic)
                .getResult().get(15,TimeUnit.SECONDS);
            java.util.List<androidx.work.WorkInfo> updated =
                manager.getWorkInfosForUniqueWork("legacy-periodic-probe").get(10,TimeUnit.SECONDS);
            if(updated.size()!=1 || !oldPeriodic.getId().equals(updated.get(0).getId())
                    || updated.get(0).getGeneration()<1)
                throw new IllegalStateException("periodic update");
            BackendProvider.failAll=true;
            androidx.work.OneTimeWorkRequest regular=new androidx.work.OneTimeWorkRequest.Builder(MailboxWorker.class)
                .setInputData(new androidx.work.Data.Builder().putBoolean(MailboxApplication.PERIODIC_SYNC,true).build()).build();
            WorkManager.getInstance(app).enqueueUniqueWork("regular-probe",androidx.work.ExistingWorkPolicy.REPLACE,regular).getResult().get(15,TimeUnit.SECONDS);
            long end=System.currentTimeMillis()+30000; boolean retry=false;
            while(System.currentTimeMillis()<end) {
                androidx.work.WorkInfo info=WorkManager.getInstance(app).getWorkInfoById(regular.getId()).get(10,TimeUnit.SECONDS);
                if(info!=null && info.getRunAttemptCount()>0 && info.getState()==androidx.work.WorkInfo.State.ENQUEUED) { retry=true; break; }
                Thread.sleep(200);
            }
            if(!retry) throw new IllegalStateException("regular retry");
            output.putString("status","PASS: falha no worker ativo e 24 sinais produzem sucessor único; trabalho regular retenta");
            result=Activity.RESULT_OK;
        } catch (Throwable error) { output.putString("status","FAIL: "+error.getClass().getSimpleName()+" "+error.getMessage()); }
        finally {
            BackendProvider.release.countDown();
            Context app=getTargetContext().getApplicationContext();
            app.getSharedPreferences("mailbox_worker",0).edit().putBoolean("enabled",false).commit();
            WorkManager.getInstance(app).cancelAllWork();
        }
        finish(result,output);
    }
}
