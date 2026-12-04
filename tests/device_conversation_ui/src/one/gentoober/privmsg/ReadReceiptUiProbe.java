package one.gentoober.privmsg;

import android.app.Dialog;
import android.app.Instrumentation;
import android.content.Intent;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.json.JSONArray;
import org.json.JSONObject;

/** Tests only a synthetic UI/backend. Never inspects real app data. */
public final class ReadReceiptUiProbe extends Instrumentation {
    private MainActivity activity;
    private interface Checked { void run() throws Exception; }
    @Override public void onCreate(Bundle args) { super.onCreate(args); start(); }
    private void ui(Checked task) throws Exception {
        AtomicReference<Throwable> error=new AtomicReference<>();
        runOnMainSync(() -> { try { task.run(); } catch(Throwable failure) { error.set(failure); } });
        if(error.get()!=null) throw new Exception("UI assertion",error.get());
    }
    private Object field(String name) throws Exception {
        Field f=MainActivity.class.getDeclaredField(name);f.setAccessible(true);return f.get(activity);
    }
    private void set(String name,Object value) throws Exception {
        Field f=MainActivity.class.getDeclaredField(name);f.setAccessible(true);f.set(activity,value);
    }
    private void invoke(String name) throws Exception {
        Method m=MainActivity.class.getDeclaredMethod(name);m.setAccessible(true);m.invoke(activity);
    }
    private void invoke(String name,Class<?> type,Object value) throws Exception {
        Method m=MainActivity.class.getDeclaredMethod(name,type);m.setAccessible(true);m.invoke(activity,value);
    }
    private static void check(boolean value,String detail) throws Exception { if(!value)throw new Exception(detail); }
    private static String id(int n) { return String.format(java.util.Locale.ROOT,"%064x",n); }
    private static String audioId() { return new String(new char[64]).replace('\0','a'); }
    private static boolean contains(View v,String value) {
        if(v instanceof TextView && value.contentEquals(((TextView)v).getText()))return true;
        if(v instanceof ViewGroup) { ViewGroup g=(ViewGroup)v;for(int i=0;i<g.getChildCount();i++)if(contains(g.getChildAt(i),value))return true; }
        return false;
    }
    private static boolean described(View v,String value) {
        if(v.getContentDescription()!=null && value.contentEquals(v.getContentDescription()))return true;
        if(v instanceof ViewGroup) { ViewGroup g=(ViewGroup)v;for(int i=0;i<g.getChildCount();i++)if(described(g.getChildAt(i),value))return true; }
        return false;
    }
    private static JSONObject fixture() throws Exception {
        JSONArray messages=new JSONArray();
        messages.put(new JSONObject().put("id",id(1)).put("direction","out").put("text","Pendente").put("delivery","queued").put("read",true));
        messages.put(new JSONObject().put("id",id(2)).put("direction","out").put("text","Entregue teste").put("delivery","delivered"));
        messages.put(new JSONObject().put("id",id(3)).put("direction","out").put("text","Visualizada teste").put("delivery","delivered").put("read",true));
        messages.put(new JSONObject().put("id",id(4)).put("direction","in").put("text","Recebida revista").put("edit_revision",2).put("edited",true));
        messages.put(new JSONObject().put("id",audioId()).put("direction","in").put("type","attachment").put("mime","audio/wav").put("name","voz.wav"));
        for(int i=6;i<=30;i++)messages.put(new JSONObject().put("id",id(i)).put("direction","in").put("text","Item sintético "+i));
        return new JSONObject().put("alias","Sintético").put("state","verified").put("local_verified",true).put("peer_verified",true).put("messages",messages);
    }
    private View card(int index) throws Exception {
        LinearLayout box=(LinearLayout)field("messages");return ((ViewGroup)box.getChildAt(index)).getChildAt(0);
    }
    private View content(int index) throws Exception {
        View card=card(index); Field f=card.getClass().getDeclaredField("content");f.setAccessible(true);return (View)f.get(card);
    }
    private boolean reported(String target) throws Exception {
        synchronized(BackendProvider.readRequests) {
            for(JSONObject request:BackendProvider.readRequests) {
                JSONArray items=request.getJSONArray("items");
                for(int i=0;i<items.length();i++) if(target.equals(items.getJSONObject(i).getString("id"))) return true;
            }
        }
        return false;
    }
    private Set<String> visibleIncoming() throws Exception {
        Set<String> visible=new HashSet<>(); LinearLayout box=(LinearLayout)field("messages");
        float density=activity.getResources().getDisplayMetrics().density;
        for(int i=0;i<box.getChildCount();i++) {
            View item=card(i);Object tag=item.getTag();
            if(!(tag instanceof JSONObject)) continue;
            JSONObject data=(JSONObject)tag;if(!"in".equals(data.optString("direction")))continue;
            Rect rect=new Rect();
            if(item.getGlobalVisibleRect(rect) && rect.width()>0 && rect.height()>=Math.min((item.getHeight()+1)/2,(int)(64*density+.5f)))visible.add(data.optString("id"));
        }
        return visible;
    }
    private void assertRequests(Set<String> visible,String relation,boolean requireRevisionTwo) throws Exception {
        boolean sawRevision=false;
        synchronized(BackendProvider.readRequests) {
            check(!BackendProvider.readRequests.isEmpty(),"no visible read receipt");
            for(JSONObject request:BackendProvider.readRequests) {
                check(relation.equals(request.getString("relation")),"wrong relation");
                JSONArray items=request.getJSONArray("items");check(items.length()>0 && items.length()<=100,"invalid batch size");
                for(int i=0;i<items.length();i++) {
                    JSONObject item=items.getJSONObject(i);String id=item.getString("id");
                    check(visible.contains(id),"receipt for item outside viewport: "+id);
                    if(id.equals(id(4))) {check(item.getLong("revision")==2,"wrong edit revision");sawRevision=true;}
                }
            }
        }
        if(requireRevisionTwo)check(sawRevision,"visible edited message not marked");
    }
    @Override public void onStart() {
        Bundle result=new Bundle();Dialog overlay=null;
        try {
            activity=(MainActivity)startActivitySync(new Intent(getTargetContext(),MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            SystemClock.sleep(900);waitForIdleSync();
            ui(() -> { ((android.os.Handler)field("main")).removeCallbacks((Runnable)field("poll"));invoke("openConversation",String.class,id(99)); });
            SystemClock.sleep(900);waitForIdleSync();
            JSONObject state=fixture();
            BackendProvider.readRequests.clear();
            ui(() -> {set("activityVisible",false);invoke("updateConversation",JSONObject.class,state);});
            SystemClock.sleep(500);waitForIdleSync();
            check(BackendProvider.readRequests.isEmpty(),"loading while background generated a receipt");
            ui(() -> {
                ((ScrollView)field("pageScroll")).scrollTo(0,0);
                View pending=card(0),delivered=card(1),read=card(2);
                check(!contains(pending,"Você") && !contains(delivered,"Você") && !contains(read,"Você"),"own bubble still shows sender label");
                check(!described(pending,"Entregue") && !described(pending,"Visualizada") && !contains(pending,"✓✓"),"pending message appears delivered or viewed");
                check(described(delivered,"Entregue") && contains(delivered,"✓"),"delivery tick absent");
                check(described(read,"Visualizada") && contains(read,"✓✓") && !described(read,"Lida"),"viewed ticks absent");
                float density=activity.getResources().getDisplayMetrics().density;
                check(delivered.getHeight()<=75*density,"own message bubble unnecessarily tall");
            });
            BackendProvider.readRequests.clear();
            AtomicReference<Set<String>> visible=new AtomicReference<>();
            ui(() -> {set("activityVisible",true);visible.set(visibleIncoming());invoke("reportVisibleMessages");});
            SystemClock.sleep(300);waitForIdleSync();
            check(BackendProvider.readRequests.isEmpty(),"message was marked before it was drawn in the foreground");
            ui(() -> {
                View item=card(3);Field drawn=item.getClass().getDeclaredField("drawnGeneration");drawn.setAccessible(true);
                drawn.setLong(item,((Long)field("readVisibilityGeneration")).longValue());
                invoke("reportVisibleMessages");
            });
            SystemClock.sleep(300);waitForIdleSync();
            check(BackendProvider.readRequests.isEmpty(),"message was marked before its frame was committed");
            ui(() -> invoke("scheduleVisibleReadReceipts"));
            SystemClock.sleep(1400);waitForIdleSync();
            assertRequests(visible.get(),id(99),true);
            check(!reported(id(30)),"message outside viewport generated a receipt");
            // A card with a transparent message body may occupy the viewport,
            // but its text is not displayed and cannot produce a receipt.
            BackendProvider.readRequests.clear();
            ui(() -> { ((java.util.Map<?,?>)field("readReported")).clear();content(3).setAlpha(0);invoke("scheduleVisibleReadReceipts"); });
            SystemClock.sleep(1000);waitForIdleSync();
            check(!reported(id(4)),"invisible message body generated a receipt");
            BackendProvider.readRequests.clear();
            ui(() -> {content(3).setAlpha(1);visible.set(visibleIncoming());invoke("scheduleVisibleReadReceipts");});
            SystemClock.sleep(1400);waitForIdleSync();
            assertRequests(visible.get(),id(99),true);
            // Simulate a persisted receipt and later expiry of its marker. A
            // still-visible revision must be reportable again in this session.
            state.getJSONArray("messages").getJSONObject(3).put("read_marked_revision",2);
            ui(() -> invoke("updateConversation",JSONObject.class,state));
            SystemClock.sleep(700);waitForIdleSync();
            state.getJSONArray("messages").getJSONObject(3).remove("read_marked_revision");
            BackendProvider.readRequests.clear();
            ui(() -> {visible.set(visibleIncoming());invoke("updateConversation",JSONObject.class,state);});
            SystemClock.sleep(1400);waitForIdleSync();
            assertRequests(visible.get(),id(99),true);
            BackendProvider.readRequests.clear();
            ui(() -> {set("activityVisible",false);((ScrollView)field("pageScroll")).fullScroll(View.FOCUS_DOWN);invoke("scheduleVisibleReadReceipts");});
            SystemClock.sleep(1000);waitForIdleSync();
            check(BackendProvider.readRequests.isEmpty(),"background activity sent read receipt");
            AtomicReference<Dialog> dlg=new AtomicReference<>();
            ui(() -> {set("activityVisible",true);Dialog d=new Dialog(activity);d.setContentView(new TextView(activity));d.show();dlg.set(d);});
            overlay=dlg.get();SystemClock.sleep(500);waitForIdleSync();BackendProvider.readRequests.clear();
            ui(() -> invoke("scheduleVisibleReadReceipts"));
            SystemClock.sleep(1000);waitForIdleSync();
            check(BackendProvider.readRequests.isEmpty(),"unfocused window sent read receipt");
            BackendProvider.readRequests.clear();
            ui(() -> {visible.set(visibleIncoming());dlg.get().dismiss();});overlay=null;
            SystemClock.sleep(1400);waitForIdleSync();
            assertRequests(visible.get(),id(99),false);
            // Visibility of a received audio bubble is sufficient. Waveform
            // preparation may fetch data, but playback must never be started.
            BackendProvider.readRequests.clear();
            ui(() -> {
                ((java.util.Map<?,?>)field("readReported")).remove(audioId());
                View row=(View)card(4).getParent();
                ((ScrollView)field("pageScroll")).scrollTo(0,row.getTop());
                invoke("scheduleVisibleReadReceipts");
            });
            SystemClock.sleep(1400);waitForIdleSync();
            check(reported(audioId()),"visible audio did not produce viewed receipt");
            ui(() -> check(field("voicePlayer")==null && field("playingMessage")==null,
                    "viewing audio unexpectedly started playback"));
            result.putString("result","PASS: compact own bubbles, pending/delivery/read ticks, viewport, revision, pause and window focus");finish(0,result);
        } catch(Throwable failure) {
            if(overlay!=null) { Dialog dialog=overlay;try { ui(dialog::dismiss); } catch(Exception ignored) { } }
            result.putString("error",failure.toString()+" cause="+failure.getCause());finish(1,result);
        }
    }
}
