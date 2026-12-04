package one.gentoober.privmsg;

import android.app.Instrumentation;
import android.content.Intent;
import android.media.MediaPlayer;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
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
        if(view instanceof Button && text.contentEquals(((Button)view).getText()))return (Button)view;
        if(view instanceof ViewGroup) { ViewGroup group=(ViewGroup)view;for(int i=0;i<group.getChildCount();i++){Button found=button(group.getChildAt(i),text);if(found!=null)return found;} }
        return null;
    }
    private void waitPlaying(String expectedMessage,int expectedCount)throws Exception {
        long deadline=SystemClock.elapsedRealtime()+15000;
        while(SystemClock.elapsedRealtime()<deadline) {
            AtomicBoolean playing=new AtomicBoolean();
            ui(()->{MediaPlayer player=(MediaPlayer)field("voicePlayer"); if(player!=null)try{playing.set(player.isPlaying());}catch(IllegalStateException ignored){} });
            if(BackendProvider.voicePreviews>=expectedCount && expectedMessage.equals(BackendProvider.lastVoiceMessage) && playing.get()) return;
            SystemClock.sleep(100);
        }
        throw new Exception("voice playback did not start for expected message");
    }
    @Override public void onStart() {
        Bundle result=new Bundle();
        try {
            check(PACKAGE.equals(getTargetContext().getPackageName()) && PACKAGE.equals(getContext().getPackageName()),"test package mismatch");
            BackendProvider.voicePreviews=0;BackendProvider.audioChunks=0;BackendProvider.lastVoiceMessage=null;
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
            JSONObject view=new JSONObject().put("alias","Sintético").put("state","verified").put("local_verified",true).put("peer_verified",true).put("messages",messages);
            AtomicReference<LinearLayout> messageBox=new AtomicReference<>();
            ui(()->{
                invoke("updateConversation",JSONObject.class,view);
                LinearLayout box=(LinearLayout)field("messages");messageBox.set(box);
                check(box.getChildCount()==4,"unexpected message count");
                for(int i=0;i<4;i++) {
                    check(button(box.getChildAt(i),"Ouvir áudio")!=null,"play control absent for audio "+i);
                    check(button(box.getChildAt(i),"Salvar arquivo")!=null,"save option absent for audio "+i);
                }
            });
            String[] ids={outgoing,incoming,m4a,ogg};
            for(int i=0;i<ids.length;i++) {
                final int index=i;final String expected=ids[i];
                int chunksBefore=BackendProvider.audioChunks;
                ui(()->{Button play=button(messageBox.get().getChildAt(index),"Ouvir áudio");check(play!=null && play.performClick(),"play click failed");});
                waitPlaying(expected,i+1);
                check(BackendProvider.audioChunks>chunksBefore,"audio data not read for expected message");
                ui(()->{Button stop=button(messageBox.get().getChildAt(index),"Parar áudio");check(stop!=null && stop.performClick(),"stop control unavailable");});
                ui(()->{check(field("voicePlayer")==null,"player still active after stop");check(button(messageBox.get().getChildAt(index),"Ouvir áudio")!=null,"play control not restored");});
            }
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
            result.putString("result","PASS: sent/received WAV, M4A and Ogg play/stop; send buffer wiped after activity destruction and backend completion");
            finish(0,result);
        } catch(Throwable failure) {
            result.putString("error",failure.getClass().getSimpleName()+": voice UI probe failed");
            try { if(activity!=null)ui(()->activity.finish()); } catch(Exception ignored) { }
            finish(1,result);
        }
    }
}
