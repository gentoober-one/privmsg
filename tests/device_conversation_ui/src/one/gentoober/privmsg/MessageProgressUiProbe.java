package one.gentoober.privmsg;

import android.app.Dialog;
import android.app.Instrumentation;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.inspector.WindowInspector;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.json.JSONArray;
import org.json.JSONObject;

/** Synthetic fast and slow send callbacks: never touches the production app. */
public final class MessageProgressUiProbe extends Instrumentation {
    private MainActivity activity;
    private interface Checked { void run() throws Exception; }
    @Override public void onCreate(Bundle args) { super.onCreate(args); start(); }
    private void ui(Checked task) throws Exception {
        AtomicReference<Throwable> failure=new AtomicReference<>();
        runOnMainSync(() -> { try { task.run(); } catch(Throwable t) { failure.set(t); } });
        if(failure.get()!=null) throw new Exception("UI assertion",failure.get());
    }
    private Object field(String name) throws Exception { Field f=MainActivity.class.getDeclaredField(name);f.setAccessible(true);return f.get(activity); }
    private void invoke(String name,Class<?> type,Object value) throws Exception { Method m=MainActivity.class.getDeclaredMethod(name,type);m.setAccessible(true);m.invoke(activity,value); }
    private static void check(boolean value,String detail) throws Exception { if(!value)throw new Exception(detail); }
    private static boolean contains(View view,String text) {
        if(view instanceof TextView && text.equals(((TextView)view).getText().toString()))return true;
        if(view instanceof ViewGroup) { ViewGroup group=(ViewGroup)view;for(int i=0;i<group.getChildCount();i++)if(contains(group.getChildAt(i),text))return true; }
        return false;
    }
    private static boolean described(View view,String text) {
        if(text.contentEquals(view.getContentDescription()==null?"":view.getContentDescription()))return true;
        if(view instanceof ViewGroup) {ViewGroup group=(ViewGroup)view;for(int i=0;i<group.getChildCount();i++)if(described(group.getChildAt(i),text))return true;}
        return false;
    }
    private static String id(char ch) { return new String(new char[64]).replace('\0',ch); }
    private static JSONObject conversation() throws Exception {
        return new JSONObject().put("alias","Teste").put("state","verified").put("local_verified",true).put("peer_verified",true).put("messages",new JSONArray());
    }
    private void configureSend(boolean slow) {
        BackendProvider.messageFail=false;
        BackendProvider.messageStarted=new CountDownLatch(1);
        BackendProvider.messageContinue=new CountDownLatch(slow?1:0);
        BackendProvider.messageCompleted=new CountDownLatch(1);
    }
    private void beginSend(String text) throws Exception {
        ui(() -> {
            invoke("updateConversation",JSONObject.class,conversation());
            ((EditText)field("composer")).setText(text);
            Button send=(Button)field("sendButton");check(send.isEnabled() && send.performClick(),"send unavailable");
        });
        check(BackendProvider.messageStarted.await(10,TimeUnit.SECONDS),"backend did not start");
    }
    private boolean progressShowing() throws Exception {
        AtomicReference<Boolean> showing=new AtomicReference<>(false);
        ui(() -> { Object progress=field("progress");showing.set(progress instanceof Dialog && ((Dialog)progress).isShowing()); });
        return showing.get();
    }
    private void openTestActivity() throws Exception {
        Intent intent=new Intent(getTargetContext(),MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        activity=(MainActivity)startActivitySync(intent);
        SystemClock.sleep(1000);waitForIdleSync();
        ui(() -> { ((android.os.Handler)field("main")).removeCallbacks((Runnable)field("poll"));invoke("openConversation",String.class,id('c')); });
        SystemClock.sleep(1000);waitForIdleSync();
    }
    private static View find(View view,String text) {
        if(view instanceof TextView && text.equals(((TextView)view).getText().toString()))return view;
        if(view instanceof ViewGroup) { ViewGroup group=(ViewGroup)view;for(int i=0;i<group.getChildCount();i++) { View child=find(group.getChildAt(i),text);if(child!=null)return child; } }
        return null;
    }
    @Override public void onStart() {
        Bundle result=new Bundle();
        try {
            openTestActivity();
            CountDownLatch workerStarted = new CountDownLatch(1), releaseWorker = new CountDownLatch(1);
            try {
                ((java.util.concurrent.ExecutorService)field("worker")).execute(() -> {
                    workerStarted.countDown();
                    try { releaseWorker.await(10,TimeUnit.SECONDS); }
                    catch (InterruptedException stopped) { Thread.currentThread().interrupt(); }
                });
                check(workerStarted.await(10,TimeUnit.SECONDS),"background worker did not start");
                configureSend(false);beginSend("Rápido sintético");
                check(BackendProvider.messageCompleted.await(2,TimeUnit.SECONDS),"send waited for unrelated background work");
            } finally { releaseWorker.countDown(); }
            SystemClock.sleep(3500);waitForIdleSync();
            check(!progressShowing(),"fast send left a late progress dialog");
            configureSend(true);beginSend("Lento sintético");
            SystemClock.sleep(1000);waitForIdleSync();
            check(!progressShowing(),"slow progress appeared before three seconds");
            ui(() -> {
                check(!((Button)field("sendButton")).isEnabled(),"send enabled during in-flight message");
                ((EditText)field("composer")).setText("Rascunho novo");
            });
            SystemClock.sleep(2500);waitForIdleSync();
            check(progressShowing(),"slow progress did not appear after three seconds");
            BackendProvider.messageContinue.countDown();
            check(BackendProvider.messageCompleted.await(10,TimeUnit.SECONDS),"slow backend did not finish");
            SystemClock.sleep(500);waitForIdleSync();
            check(!progressShowing(),"slow progress remained after completion");
            ui(() -> check("Rascunho novo".contentEquals(((EditText)field("composer")).getText()),"new draft was erased"));
            configureSend(true);BackendProvider.messageFail=true;beginSend("Falha sintética");
            SystemClock.sleep(3500);waitForIdleSync();
            check(progressShowing(),"failure case did not show delayed progress");
            BackendProvider.messageContinue.countDown();
            check(BackendProvider.messageCompleted.await(10,TimeUnit.SECONDS),"failure backend did not finish");
            SystemClock.sleep(500);waitForIdleSync();
            check(!progressShowing(),"progress remained after failure");
            ui(() -> {
                boolean closed=false;
                for(View root:WindowInspector.getGlobalWindowViews()) if(find(root,"Não foi possível concluir")!=null) {
                    View okay=find(root,"OK");check(okay!=null && okay.performClick(),"failure alert not dismissible");closed=true;break;
                }
                check(closed,"failure alert missing");
            });
            JSONObject attachment=conversation();
            JSONObject file=new JSONObject().put("id",id('a')).put("direction","out").put("type","attachment").put("name","audio.wav").put("mime","audio/wav")
                .put("size",384044).put("delivery","queued").put("part_ids",new JSONArray().put(id('d')).put(id('e'))).put("next_part",0);
            attachment.getJSONArray("messages").put(file);
            ui(() -> { invoke("updateConversation",JSONObject.class,attachment);check(contains((View)field("messages"),"Na fila · 0 de 2 partes confirmadas"),"zero-part progress missing"); });
            file.put("next_part",1);
            ui(() -> { invoke("updateConversation",JSONObject.class,attachment);check(contains((View)field("messages"),"Na fila · 1 de 2 partes confirmadas"),"one-part progress missing"); });
            file.put("delivery","delivered");
            ui(() -> { invoke("updateConversation",JSONObject.class,attachment);View rows=(View)field("messages");check(contains(rows,"✓") && described(rows,"Entregue"),"delivered status missing"); });
            configureSend(true);beginSend("Destruição precoce sintética");
            SystemClock.sleep(500);ui(() -> activity.finish());waitForIdleSync();
            BackendProvider.messageContinue.countDown();
            SystemClock.sleep(3500);waitForIdleSync();
            check(!progressShowing(),"progress appeared after early destruction");
            openTestActivity();
            configureSend(true);beginSend("Destruição tardia sintética");
            SystemClock.sleep(3500);waitForIdleSync();
            check(progressShowing(),"progress did not open before late destruction");
            ui(() -> activity.finish());waitForIdleSync();BackendProvider.messageContinue.countDown();
            SystemClock.sleep(500);waitForIdleSync();
            check(!progressShowing(),"progress remained after late destruction");
            result.putString("result","PASS: independent send, fast/slow/failure delay, duplicate prevention, draft, attachment progress and activity destruction");finish(0,result);
        } catch(Throwable failure) {
            result.putString("error",failure.toString()+" cause="+failure.getCause());finish(1,result);
        } finally {
            if(BackendProvider.messageContinue!=null) BackendProvider.messageContinue.countDown();
        }
    }
}
