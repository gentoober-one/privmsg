package one.gentoober.privmsg;

import android.app.Instrumentation;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.inspector.WindowInspector;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.json.JSONArray;
import org.json.JSONObject;

/** Production UI with synthetic backend and synthetic text. Does not access the system clipboard. */
public final class MessageActionsUiProbe extends Instrumentation {
    private MainActivity activity;
    private interface Checked { void run() throws Exception; }
    @Override public void onCreate(Bundle args) { super.onCreate(args); start(); }
    private void ui(Checked task) throws Exception {
        AtomicReference<Throwable> failure=new AtomicReference<>();
        runOnMainSync(() -> { try { task.run(); } catch(Throwable t) { failure.set(t); } });
        if(failure.get()!=null) throw new Exception("UI assertion",failure.get());
    }
    private Object field(String name) throws Exception { Field f=MainActivity.class.getDeclaredField(name); f.setAccessible(true); return f.get(activity); }
    private void invoke(String name,Class<?> type,Object arg) throws Exception {
        Method m=MainActivity.class.getDeclaredMethod(name,type);m.setAccessible(true);m.invoke(activity,arg);
    }
    private void invoke(String name) throws Exception { Method m=MainActivity.class.getDeclaredMethod(name);m.setAccessible(true);m.invoke(activity); }
    private static void check(boolean value,String detail) throws Exception { if(!value) throw new Exception(detail); }
    private static String id(char ch) { return new String(new char[64]).replace('\0',ch); }
    private static View find(View root,String text) {
        if(root instanceof TextView && text.equals(((TextView)root).getText().toString())) return root;
        if(root instanceof ViewGroup) { ViewGroup group=(ViewGroup)root; for(int i=0;i<group.getChildCount();i++) { View v=find(group.getChildAt(i),text);if(v!=null)return v; } }
        return null;
    }
    private static EditText edit(View root) {
        if(root instanceof EditText) return (EditText)root;
        if(root instanceof ViewGroup) { ViewGroup group=(ViewGroup)root; for(int i=0;i<group.getChildCount();i++) { EditText v=edit(group.getChildAt(i));if(v!=null)return v; } }
        return null;
    }
    private static boolean containsText(View root,String text) {
        if(root instanceof TextView && ((TextView)root).getText().toString().contains(text)) return true;
        if(root instanceof ViewGroup) { ViewGroup group=(ViewGroup)root; for(int i=0;i<group.getChildCount();i++) if(containsText(group.getChildAt(i),text))return true; }
        return false;
    }
    private View windowWith(String text) {
        for(View root:WindowInspector.getGlobalWindowViews()) if(find(root,text)!=null)return root;
        return null;
    }
    private View card(int index) throws Exception {
        LinearLayout messages=(LinearLayout)field("messages");
        View row=messages.getChildAt(index);
        check(row instanceof ViewGroup,"message row missing");
        return ((ViewGroup)row).getChildAt(0);
    }
    private void longPress(View card) throws Exception {
        int[] xy=new int[2];
        ui(() -> card.getLocationOnScreen(xy));
        float x=xy[0]+card.getWidth()/2f, y=xy[1]+card.getHeight()/2f;
        long down=SystemClock.uptimeMillis();
        MotionEvent start=MotionEvent.obtain(down,down,MotionEvent.ACTION_DOWN,x,y,0);
        try { sendPointerSync(start); } finally { start.recycle(); }
        SystemClock.sleep(ViewConfiguration.getLongPressTimeout()+300);
        AtomicReference<Boolean> shownBeforeRelease=new AtomicReference<>(false);
        ui(() -> shownBeforeRelease.set(windowWith("Copiar")!=null));
        long now=SystemClock.uptimeMillis();
        MotionEvent end=MotionEvent.obtain(down,now,MotionEvent.ACTION_UP,x,y,0);
        try { sendPointerSync(end); } finally { end.recycle(); }
        waitForIdleSync();
        AtomicReference<Boolean> shownAfterRelease=new AtomicReference<>(false);
        ui(() -> shownAfterRelease.set(windowWith("Copiar")!=null));
        check(shownAfterRelease.get(),"long press menu: before release="+shownBeforeRelease.get()+", after release="+shownAfterRelease.get()+", point="+(int)x+","+(int)y);
    }
    private void swipeLeft(View card) throws Exception {
        int[] xy=new int[2]; ui(() -> card.getLocationOnScreen(xy));
        float density=activity.getResources().getDisplayMetrics().density;
        float x=xy[0]+card.getWidth()*.8f,y=xy[1]+card.getHeight()/2f;
        long down=SystemClock.uptimeMillis();
        for(int step=0;step<=3;step++) {
            int action=step==0?MotionEvent.ACTION_DOWN:step==3?MotionEvent.ACTION_UP:MotionEvent.ACTION_MOVE;
            float move=step==0?0:step==1?32:step==2?75:85;
            MotionEvent event=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,x-move*density,y,0);
            try { sendPointerSync(event); } finally { event.recycle(); }
            SystemClock.sleep(45);
        }
        waitForIdleSync();
    }
    private View menu() throws Exception {
        AtomicReference<View> menu=new AtomicReference<>();
        ui(() -> { View root=windowWith("Copiar"); check(root!=null,"long press did not open actions");menu.set(root); });
        return menu.get();
    }
    private static JSONObject fixture() throws Exception {
        JSONArray list=new JSONArray();
        list.put(new JSONObject().put("id",id('a')).put("direction","in").put("text","Oi"));
        list.put(new JSONObject().put("id",id('b')).put("direction","out").put("text","Resposta").put("delivery","delivered"));
        return new JSONObject().put("alias","Sintético").put("state","verified").put("local_verified",true).put("peer_verified",true).put("messages",list);
    }
    @Override public void onStart() {
        Bundle result=new Bundle();
        try {
            Intent intent=new Intent(getTargetContext(),MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            activity=(MainActivity)startActivitySync(intent);
            SystemClock.sleep(1000);waitForIdleSync();
            ui(() -> { ((android.os.Handler)field("main")).removeCallbacks((Runnable)field("poll")); invoke("openConversation",String.class,id('c')); });
            SystemClock.sleep(1000);waitForIdleSync();
            JSONObject value=fixture();
            ui(() -> invoke("updateConversation",JSONObject.class,value));
            waitForIdleSync();
            AtomicReference<View> incoming=new AtomicReference<>(),outgoing=new AtomicReference<>();
            ui(() -> {
                incoming.set(card(0));outgoing.set(card(1));
                check(incoming.get().getHeight()>0 && outgoing.get().getHeight()>0,"cards were not laid out");
                float density=activity.getResources().getDisplayMetrics().density;
                View row=(View)incoming.get().getParent();
                check(incoming.get().getWidth()<row.getWidth()*.7f,"short message bubble fills the row");
                check(incoming.get().getHeight()<=110*density,"short message bubble too tall");
                check(find(incoming.get(),"Responder")==null,"reply button consumes space in every bubble");
            });
            swipeLeft(outgoing.get());
            ui(() -> {
                check(id('b').equals(field("replyingTo")),"swipe reply selected wrong message");
                check(((View)field("replyPreview")).getVisibility()==View.VISIBLE,"swipe reply preview missing");
                invoke("clearReply");
            });
            longPress(incoming.get());
            View incomingMenu=menu();
            ui(() -> {
                check(find(incomingMenu,"Responder")!=null,"reply unavailable on received message");
                check(find(incomingMenu,"Editar")==null,"received message can be edited");
                check(find(incomingMenu,"Copiar")!=null,"copy unavailable on received message");
                check(find(incomingMenu,"Responder").performClick(),"reply option click failed");
                check(id('a').equals(field("replyingTo")),"reply selected wrong message");
                check(((View)field("replyPreview")).getVisibility()==View.VISIBLE,"reply preview missing");
                invoke("clearReply");
            });
            waitForIdleSync();
            longPress(outgoing.get());
            View outgoingMenu=menu();
            ui(() -> {
                check(find(outgoingMenu,"Responder")!=null && find(outgoingMenu,"Copiar")!=null,"actions missing on own message");
                View editOption=find(outgoingMenu,"Editar");check(editOption!=null && editOption.performClick(),"edit unavailable on own message");
            });
            waitForIdleSync();
            BackendProvider.lastEdit=null; BackendProvider.editCompleted=new CountDownLatch(1);
            ui(() -> {
                View saveRoot=windowWith("Salvar");check(saveRoot!=null,"edit dialog missing");
                EditText input=edit(saveRoot);check(input!=null,"edit input missing");
                check("Resposta".contentEquals(input.getText()),"edit input missing original text");
                input.setText("Resposta alterada");
                check(find(saveRoot,"Salvar").performClick(),"save edit failed");
            });
            check(BackendProvider.editCompleted.await(10,TimeUnit.SECONDS),"edit did not reach backend");
            JSONObject args=BackendProvider.lastEdit;
            check(id('c').equals(args.getString("relation")) && id('b').equals(args.getString("id")) && "Resposta alterada".equals(args.getString("text")),"incorrect edit payload");
            waitForIdleSync();
            value.getJSONArray("messages").getJSONObject(1).put("text","Resposta alterada").put("edited",true).put("edit_delivery","queued");
            ui(() -> {
                invoke("updateConversation",JSONObject.class,value);
                LinearLayout messages=(LinearLayout)field("messages");
                check(containsText(messages,"Editada"),"edited marker missing");
                check(containsText(messages,"Edição pendente"),"pending edit marker missing");
            });
            result.putString("result","PASS: real long press and swipe, received/own actions, reply, edit payload and compact bubbles; clipboard untouched");finish(0,result);
        } catch(Throwable failure) { result.putString("error",failure.toString()+" cause="+failure.getCause());finish(1,result); }
    }
}
