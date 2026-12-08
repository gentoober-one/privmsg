package one.gentoober.privmsg;

import android.app.Instrumentation;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.media.MediaPlayer;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.inspector.WindowInspector;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.io.FileOutputStream;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONObject;

/** Test-only activity/backend. WAV samples are silent and remain in memory. */
public final class VoiceUiProbe extends Instrumentation {
    private static final String PACKAGE="one.gentoober.conversationuitest";
    private MainActivity activity;
    @Override public void onCreate(Bundle args) { super.onCreate(args);start(); }
    private static void check(boolean value,String why) throws Exception { if(!value)throw new Exception(why); }
    private interface Checked { void run() throws Exception; }
    private void ui(Checked task) throws Exception {
        AtomicReference<Throwable> failure=new AtomicReference<>();
        runOnMainSync(()->{try{task.run();}catch(Throwable problem){failure.set(problem);}});
        if(failure.get()!=null)throw new Exception("UI test failed",failure.get());
    }
    private Object field(String name)throws Exception { Field f=MainActivity.class.getDeclaredField(name);f.setAccessible(true);return f.get(activity); }
    private void invoke(String name,Class<?> type,Object value)throws Exception { Method m=MainActivity.class.getDeclaredMethod(name,type);m.setAccessible(true);m.invoke(activity,value); }
    private static String id(char ch) { return new String(new char[64]).replace('\0',ch); }
    private static Button button(View view,String text) {
        if(view instanceof Button && (text.contentEquals(((Button)view).getText()) || text.contentEquals(view.getContentDescription()==null?"":view.getContentDescription())))return (Button)view;
        if(view instanceof ViewGroup) { ViewGroup group=(ViewGroup)view;for(int i=0;i<group.getChildCount();i++){Button found=button(group.getChildAt(i),text);if(found!=null)return found;} }
        return null;
    }
    private static View text(View view,String value) {
        if(view instanceof TextView && ((TextView)view).getText().toString().contains(value))return view;
        if(view instanceof ViewGroup) {ViewGroup group=(ViewGroup)view;for(int i=0;i<group.getChildCount();i++){View found=text(group.getChildAt(i),value);if(found!=null)return found;}}
        return null;
    }
    private static View waveform(View view) {
        if(view.getClass().getSimpleName().equals("AudioWaveformView"))return view;
        if(view instanceof ViewGroup) {ViewGroup group=(ViewGroup)view;for(int i=0;i<group.getChildCount();i++){View found=waveform(group.getChildAt(i));if(found!=null)return found;}}
        return null;
    }
    private void waitPlaying(String expectedMessage)throws Exception {
        long deadline=SystemClock.elapsedRealtime()+15000;
        while(SystemClock.elapsedRealtime()<deadline) {
            AtomicBoolean playing=new AtomicBoolean();
            ui(()->{MediaPlayer player=(MediaPlayer)field("voicePlayer"); if(player!=null && expectedMessage.equals(field("playingMessage")))try{playing.set(player.isPlaying());}catch(IllegalStateException ignored){} });
            if(playing.get()) return;
            SystemClock.sleep(100);
        }
        throw new Exception("voice playback did not start for expected message");
    }
    private View card(LinearLayout box,int index) {return ((ViewGroup)box.getChildAt(index)).getChildAt(0);}
    private void longPress(View card) throws Exception {
        android.graphics.Rect visible=new android.graphics.Rect();
        ui(()->{
            ScrollView scroll=(ScrollView)field("pageScroll");
            android.graphics.Rect position=new android.graphics.Rect();
            card.getDrawingRect(position);
            scroll.offsetDescendantRectToMyCoords(card,position);
            scroll.smoothScrollTo(0,Math.max(0,position.top-scroll.getHeight()/3));
        });
        SystemClock.sleep(500);waitForIdleSync();
        ui(()->check(card.isShown() && card.getGlobalVisibleRect(visible) && visible.width()>0 && visible.height()>0,"audio card not visible for long press"));
        float x=visible.left+visible.width()*.75f,y=visible.centerY();
        long down=SystemClock.uptimeMillis();MotionEvent start=MotionEvent.obtain(down,down,MotionEvent.ACTION_DOWN,x,y,0);
        try{sendPointerSync(start);}finally{start.recycle();}
        SystemClock.sleep(ViewConfiguration.getLongPressTimeout()+300);
        MotionEvent end=MotionEvent.obtain(down,SystemClock.uptimeMillis(),MotionEvent.ACTION_UP,x,y,0);
        try{sendPointerSync(end);}finally{end.recycle();} waitForIdleSync();
    }
    private View windowWith(String label) {
        for(View root:WindowInspector.getGlobalWindowViews())if(text(root,label)!=null)return root;
        return null;
    }
    private View audioMenu() {
        for(View root:WindowInspector.getGlobalWindowViews())
            if(text(root,"Salvar arquivo")!=null && text(root,"Responder")!=null && text(root,"Excluir arquivo")!=null)return root;
        return null;
    }
    @Override public void onStart() {
        Bundle result=new Bundle();
        try {
            check(PACKAGE.equals(getTargetContext().getPackageName()) && PACKAGE.equals(getContext().getPackageName()),"test package mismatch");
            BackendProvider.voicePreviews=0;BackendProvider.audioChunks=0;BackendProvider.lastVoiceMessage=null;BackendProvider.receivedAudioChunks.clear();
            activity=(MainActivity)startActivitySync(new Intent(getTargetContext(),MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            SystemClock.sleep(1000);waitForIdleSync();
            final String relation=id('e'), outgoing=id('a'), incoming=id('b'), m4a=id('c'), ogg=id('d');
            ui(()->{((android.os.Handler)field("main")).removeCallbacks((Runnable)field("poll"));invoke("openConversation",String.class,relation);});
            SystemClock.sleep(1000);waitForIdleSync();
            JSONArray messages=new JSONArray();
            messages.put(new JSONObject().put("id",outgoing).put("direction","out").put("type","attachment").put("name","Áudio.wav").put("mime","audio/wav").put("size",288044).put("delivery","delivered"));
            messages.put(new JSONObject().put("id",incoming).put("direction","in").put("type","attachment").put("name","Áudio.wav").put("mime","audio/wav").put("size",288044));
            messages.put(new JSONObject().put("id",m4a).put("direction","in").put("type","attachment").put("name","sintetico.m4a").put("mime","audio/mp4").put("size",BackendProvider.fixture(getTargetContext(),m4a).length));
            messages.put(new JSONObject().put("id",ogg).put("direction","in").put("type","attachment").put("name","sintetico.ogg").put("mime","audio/ogg").put("size",BackendProvider.fixture(getTargetContext(),ogg).length));
            messages.put(new JSONObject().put("id",id('1')).put("direction","in").put("text","Texto sintético preservado"));
            messages.put(new JSONObject().put("id",id('2')).put("direction","in").put("type","attachment").put("name","documento.pdf").put("mime","application/pdf").put("size",12));
            JSONObject view=new JSONObject().put("alias","Sintético").put("state","verified").put("local_verified",true).put("peer_verified",true).put("messages",messages);
            AtomicReference<LinearLayout> messageBox=new AtomicReference<>();
            ui(()->{
                invoke("updateConversation",JSONObject.class,view);
                LinearLayout box=(LinearLayout)field("messages");messageBox.set(box);
                check(box.getChildCount()==6,"unexpected message count");
                for(int i=0;i<4;i++) {
                    View row=box.getChildAt(i);
                    check(button(row,"Reproduzir áudio")!=null,"play control absent for audio "+i);
                    check(waveform(row)!=null,"waveform absent for audio "+i);
                    check(text(row,"Áudio.wav")==null && text(row,"sintetico.m4a")==null && text(row,"sintetico.ogg")==null,"audio filename visible");
                    check(button(row,"Salvar arquivo")==null && button(row,"Excluir arquivo")==null,"multiple attachment buttons still visible");
                }
                check(text(box.getChildAt(4),"Texto sintético preservado")!=null,"text layout changed");
                check(text(box.getChildAt(5),"documento.pdf")!=null && button(box.getChildAt(5),"Salvar arquivo")!=null,"generic file layout changed");
            });
            // Verify that actions remain available without visibly occupying a
            // row in each audio bubble. No real file or clipboard is accessed.
            AtomicReference<View> audioCard=new AtomicReference<>();
            ui(()->audioCard.set(card(messageBox.get(),1)));
            longPress(audioCard.get());
            ui(()->{
                View menu=audioMenu();
                if(menu==null) {
                    android.graphics.Rect visible=new android.graphics.Rect();
                    boolean shown=audioCard.get().getGlobalVisibleRect(visible);
                    int[] location=new int[2]; audioCard.get().getLocationOnScreen(location);
                    throw new Exception("audio long-press actions absent; visible="+shown+" bounds="+visible+" position="+location[0]+","+location[1]+" size="+audioCard.get().getWidth()+"x"+audioCard.get().getHeight());
                }
            });
            sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK);waitForIdleSync();
            long waveDeadline=SystemClock.uptimeMillis()+15000;
            boolean waveformLoaded=false;
            while(SystemClock.uptimeMillis()<waveDeadline) {
                AtomicReference<float[]> samples=new AtomicReference<>();
                ui(()->{View wave=waveform(audioCard.get());Field peaks=wave.getClass().getDeclaredField("peaks");peaks.setAccessible(true);samples.set((float[])peaks.get(wave));});
                if(samples.get()!=null) {
                    float low=Float.MAX_VALUE,high=0f;for(float peak:samples.get()){low=Math.min(low,peak);high=Math.max(high,peak);}
                    check(samples.get().length==48 && high>low && high>0f,"waveform did not reflect synthetic signal");
                    waveformLoaded=true;break;
                }
                SystemClock.sleep(100);
            }
            check(waveformLoaded,"real PCM waveform was not computed for received audio");
            // Render only this synthetic Activity's own view hierarchy to its
            // private app storage; this never captures the device screen or
            // another app, and the package is removed after the test.
            ui(()->{
                View root=activity.getWindow().getDecorView();
                Bitmap image=Bitmap.createBitmap(root.getWidth(),root.getHeight(),Bitmap.Config.ARGB_8888);
                try {root.draw(new Canvas(image));try(FileOutputStream out=getTargetContext().openFileOutput("synthetic-audio.png",0)){image.compress(Bitmap.CompressFormat.PNG,100,out);}}
                finally {image.recycle();}
            });
            String[] ids={outgoing,incoming,m4a,ogg};
            for(int i=0;i<ids.length;i++) {
                final int index=i;final String expected=ids[i];
                CountDownLatch workerEntered=new CountDownLatch(1), releaseWorker=new CountDownLatch(1);
                if(index==1) {
                    ui(()->((java.util.concurrent.ExecutorService)field("worker")).execute(()->{
                        workerEntered.countDown();
                        try { releaseWorker.await(20,TimeUnit.SECONDS); }
                        catch(InterruptedException e) { Thread.currentThread().interrupt(); }
                    }));
                    check(workerEntered.await(5,TimeUnit.SECONDS),"unrelated worker did not start");
                }
                try {
                    ui(()->{Button play=button(messageBox.get().getChildAt(index),"Reproduzir áudio");check(play!=null && play.performClick(),"play click failed");});
                    waitPlaying(expected);
                } finally { releaseWorker.countDown(); }
                if(index==1) {
                    // Exercise a complete received distorted WAV, including
                    // reads after the first encrypted-storage chunk.
                    ui(()->{MediaPlayer player=(MediaPlayer)field("voicePlayer");check(player.getDuration()>=11900,"distorted WAV duration");});
                    long started=SystemClock.uptimeMillis(), deadline=started+20000;
                    AtomicBoolean progressed=new AtomicBoolean();
                    while(SystemClock.uptimeMillis()<deadline) {
                        AtomicBoolean stopped=new AtomicBoolean();
                        ui(()->{
                            MediaPlayer player=(MediaPlayer)field("voicePlayer");
                            stopped.set(player==null);
                            if(player!=null && player.isPlaying() && player.getCurrentPosition()>=9000) progressed.set(true);
                        });
                        if(stopped.get())break;
                        SystemClock.sleep(100);
                    }
                    check(progressed.get() && SystemClock.uptimeMillis()-started>=10000,"received distorted audio ended before completing");
                    ui(()->{check(field("voicePlayer")==null,"received distorted audio did not finish");check(button(messageBox.get().getChildAt(index),"Reproduzir áudio")!=null,"received audio control not restored");});
                    check(BackendProvider.receivedAudioChunks.contains(0) && BackendProvider.receivedAudioChunks.contains(1),"received audio did not load multiple chunks");
                }
                if(index==0) {
                    SystemClock.sleep(800);
                    AtomicReference<MediaPlayer> original=new AtomicReference<>();AtomicReference<Integer> before=new AtomicReference<>();
                    ui(()->{MediaPlayer player=(MediaPlayer)field("voicePlayer");original.set(player);before.set(player.getCurrentPosition());Button pause=button(messageBox.get().getChildAt(index),"Pausar áudio");check(pause!=null && pause.performClick(),"pause control unavailable");check(!player.isPlaying(),"player did not pause");});
                    SystemClock.sleep(400);
                    ui(()->{MediaPlayer player=(MediaPlayer)field("voicePlayer");check(player==original.get(),"pause discarded player");check(Math.abs(player.getCurrentPosition()-before.get())<200,"paused audio position moved");Button play=button(messageBox.get().getChildAt(index),"Reproduzir áudio");check(play!=null && play.performClick(),"resume control unavailable");});
                    waitPlaying(expected);SystemClock.sleep(350);
                    ui(()->{MediaPlayer player=(MediaPlayer)field("voicePlayer");check(player==original.get() && player.getCurrentPosition()>=before.get(),"resume lost playback position");});
                    // Polling can rebuild rows after a delivery/read update.
                    // The replacement control must remain attached to the
                    // running player and retain the pause action.
                    messages.getJSONObject(0).put("read",true);
                    ui(()->{
                        invoke("updateConversation",JSONObject.class,view);
                        check(field("voicePlayer")==original.get() && original.get().isPlaying(),"re-render interrupted audio");
                        Button next=button(messageBox.get().getChildAt(0),"Pausar áudio");
                        check(next!=null && next.performClick(),"replacement control did not pause");
                        check(!original.get().isPlaying(),"replacement control left audio playing");
                        Button resume=button(messageBox.get().getChildAt(0),"Reproduzir áudio");
                        check(resume!=null && resume.performClick(),"replacement control did not resume");
                    });
                    waitPlaying(expected);
                }
            }
            // The last, short sample ends after a seek; completion must release
            // the player and restore the play control.
            ui(()->{MediaPlayer player=(MediaPlayer)field("voicePlayer");player.seekTo(Math.max(0,player.getDuration()-200));});
            long endDeadline=SystemClock.uptimeMillis()+10000;
            while(SystemClock.uptimeMillis()<endDeadline){AtomicBoolean stopped=new AtomicBoolean();ui(()->stopped.set(field("voicePlayer")==null));if(stopped.get())break;SystemClock.sleep(100);}
            ui(()->{check(field("voicePlayer")==null,"player not released at completion");check(button(messageBox.get().getChildAt(3),"Reproduzir áudio")!=null,"play control not restored after completion");});
            CountDownLatch audioBusy=new CountDownLatch(1),releaseAudio=new CountDownLatch(1);
            ui(()->{
                java.util.concurrent.ExecutorService audio=(java.util.concurrent.ExecutorService)field("audioWorker");
                audio.execute(()->{audioBusy.countDown();try {releaseAudio.await(20,TimeUnit.SECONDS);} catch(InterruptedException e) {Thread.currentThread().interrupt();}});
            });
            try {
                check(audioBusy.await(5,TimeUnit.SECONDS),"audio worker did not start");
                ui(()->{
                    ((java.util.concurrent.ExecutorService)field("audioWorker")).execute(()->{});
                    Button play=button(messageBox.get().getChildAt(1),"Reproduzir áudio");
                    check(play!=null && play.performClick(),"audio saturation click failed");
                    check(field("voicePlayer")==null && field("playingMessage")==null,"rejected request left player active");
                    check(button(messageBox.get().getChildAt(1),"Reproduzir áudio")!=null,"rejected request left button stuck");
                });
                sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK);waitForIdleSync();
            } finally { releaseAudio.countDown(); }
            byte[] pending=new byte[]{42,43,44};
            BackendProvider.voiceStarted=new CountDownLatch(1);BackendProvider.voiceContinue=new CountDownLatch(1);BackendProvider.voiceCompleted=new CountDownLatch(1);
            Class<?> resultType=Class.forName("one.gentoober.privmsg.MainActivity$Result");
            Object callback=java.lang.reflect.Proxy.newProxyInstance(resultType.getClassLoader(),new Class<?>[]{resultType},(proxy,method,args)->null);
            ui(()->{
                Field data=MainActivity.class.getDeclaredField("voiceData");data.setAccessible(true);data.set(activity,pending);
                Field sending=MainActivity.class.getDeclaredField("voiceSending");sending.setAccessible(true);sending.setBoolean(activity,true);
                Method call=MainActivity.class.getDeclaredMethod("call",String.class,JSONObject.class,resultType,boolean.class);call.setAccessible(true);
                call.invoke(activity,"send_voice",new JSONObject().put("audio",pending),callback,true);
            });
            check(BackendProvider.voiceStarted.await(10,TimeUnit.SECONDS),"voice backend did not start");
            ui(()->activity.finish());waitForIdleSync();
            check(pending[0]==42,"audio wiped while backend was using it");
            BackendProvider.voiceContinue.countDown();
            check(BackendProvider.voiceCompleted.await(10,TimeUnit.SECONDS),"voice backend did not complete");
            long wipedDeadline=SystemClock.uptimeMillis()+10000;
            while(pending[0]!=0 && SystemClock.uptimeMillis()<wipedDeadline)SystemClock.sleep(20);
            check(pending[0]==0 && pending[1]==0 && pending[2]==0,"audio was not wiped after backend completed");
            result.putString("result","PASS: compact sent/received audio, long-press actions, WAV/M4A/Ogg, pause/resume/alternation/completion and voice buffer wipe");
            finish(0,result);
        } catch(Throwable failure) {
            result.putString("error",failure.toString()+" cause="+failure.getCause());
            try { if(activity!=null)ui(()->activity.finish()); } catch(Exception ignored) { }
            finish(1,result);
        }
    }
}
