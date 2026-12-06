package one.gentoober.privmsg;

import android.app.Instrumentation;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicReference;
import org.json.JSONArray;
import org.json.JSONObject;

/** UI test with synthetic messages and the production activity, no real backend. */
public final class ConversationUiProbe extends Instrumentation {
    @Override public void onCreate(Bundle args) { super.onCreate(args); start(); }
    private MainActivity activity;
    private Object field(String name) throws Exception {
        Field f=MainActivity.class.getDeclaredField(name); f.setAccessible(true); return f.get(activity);
    }
    private void set(String name,Object value) throws Exception {
        Field f=MainActivity.class.getDeclaredField(name); f.setAccessible(true); f.set(activity,value);
    }
    private void invoke(String name,Class<?> type,Object value) throws Exception {
        Method m=MainActivity.class.getDeclaredMethod(name,type); m.setAccessible(true); m.invoke(activity,value);
    }
    private interface Checked { void run() throws Exception; }
    private void ui(Checked task) throws Exception {
        AtomicReference<Throwable> failure=new AtomicReference<>();
        runOnMainSync(() -> { try { task.run(); } catch(Throwable t) { failure.set(t); } });
        if(failure.get()!=null) throw new Exception("UI test failed",failure.get());
    }
    private static void check(boolean value,String detail) throws Exception { if(!value) throw new Exception(detail); }
    private static String id(char ch) { return new String(new char[64]).replace('\0',ch); }
    private static boolean contains(View view,String text) {
        if(view instanceof TextView && text.equals(((TextView)view).getText().toString())) return true;
        if(view instanceof ViewGroup) {
            ViewGroup group=(ViewGroup)view;
            for(int i=0;i<group.getChildCount();i++) if(contains(group.getChildAt(i),text)) return true;
        }
        return false;
    }
    private static View find(View view,String text) {
        if(view instanceof TextView && text.equals(((TextView)view).getText().toString())) return view;
        if(view instanceof ViewGroup) {
            ViewGroup group=(ViewGroup)view;
            for(int i=0;i<group.getChildCount();i++) {
                View match=find(group.getChildAt(i),text);
                if(match!=null) return match;
            }
        }
        return null;
    }
    private static boolean described(View view,String description) {
        if(description.contentEquals(view.getContentDescription() == null ? "" : view.getContentDescription())) return true;
        if(view instanceof ViewGroup) {
            ViewGroup group=(ViewGroup)view;
            for(int i=0;i<group.getChildCount();i++) if(described(group.getChildAt(i),description)) return true;
        }
        return false;
    }
    private static JSONObject fixture() throws Exception {
        JSONArray list=new JSONArray();
        list.put(new JSONObject().put("id",id('a')).put("direction","in").put("text","Original"));
        list.put(new JSONObject().put("id",id('b')).put("direction","out").put("text","Resposta").put("reply_to",id('a')).put("delivery","queued"));
        for(int i=0;i<30;i++) list.put(new JSONObject().put("direction","in").put("text","Mensagem sintética " + i));
        return new JSONObject().put("alias","Primeiro").put("transport","tor").put("state","verified").put("local_verified",true).put("peer_verified",true).put("messages",list);
    }
    @Override public void onStart() {
        Bundle result=new Bundle();
        try {
            Intent intent=new Intent(getTargetContext(),MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            activity=(MainActivity)startActivitySync(intent);
            // Wait for the simulated home request, then stop periodic polling.
            SystemClock.sleep(1000); waitForIdleSync();
            ui(() -> { ((android.os.Handler)field("main")).removeCallbacks((Runnable)field("poll")); invoke("openConversation",String.class,id('c')); });
            SystemClock.sleep(1000); waitForIdleSync(); // allow the one-shot stub response
            JSONObject value=fixture();
            ui(() -> invoke("updateConversation",JSONObject.class,value));
            waitForIdleSync();
            AtomicReference<View> row=new AtomicReference<>();
            ui(() -> {
                LinearLayout box=(LinearLayout)field("messages");
                check(box.getChildCount()==32,"initial message count");
                check(contains(box,"↳ Primeiro: Original"),"initial reply summary");
                check(((Button)field("sendButton")).isEnabled(),"send should be enabled");
                check("Tor · Contato verificado".contentEquals(((TextView)field("stateLabel")).getText()),"verified contact state missing");
                check(contains(box,"Na fila"),"queued delivery state missing");
                row.set(box.getChildAt(0));
            });
            JSONObject awaitingJoin=new JSONObject(value.toString()).put("state","awaiting_join");
            ui(() -> {
                invoke("updateConversation",JSONObject.class,awaitingJoin);
                check("Tor · Aguardando confirmação do convite".contentEquals(((TextView)field("stateLabel")).getText()),"pending invitation receipt state missing");
                check(!((Button)field("sendButton")).isEnabled(),"send enabled before invitation receipt");
                check(!((Button)field("attachButton")).isEnabled(),"attachment enabled before invitation receipt");
                awaitingJoin.put("local_verified",false);
                invoke("updateConversation",JSONObject.class,awaitingJoin);
                check(!((Button)field("verifyButton")).isEnabled(),"verification enabled before invitation receipt");
            });
            for (String unavailable : new String[] {"key_changed", "blocked", "identity_unavailable", "invite_expired", "invite_used"}) {
                JSONObject suspended = new JSONObject(value.toString()).put("state", unavailable);
                ui(() -> {
                    invoke("updateConversation", JSONObject.class, suspended);
                    check(!((Button)field("sendButton")).isEnabled(), "send enabled in " + unavailable);
                    check(!((Button)field("attachButton")).isEnabled(), "attachment enabled in " + unavailable);
                    check(!((Button)field("verifyButton")).isEnabled(), "verification enabled in " + unavailable);
                    if ("invite_used".equals(unavailable)) check("Tor · Este convite já foi utilizado. Encerre esta conversa e peça um novo convite.".contentEquals(((TextView)field("stateLabel")).getText()), "used invite explanation missing");
                });
            }
            waitForIdleSync();
            ui(() -> {
                boolean dismissed=false;
                for (View window : android.view.inspector.WindowInspector.getGlobalWindowViews()) {
                    if (find(window,"Convite já utilizado") == null) continue;
                    View dismiss=find(window,"OK");
                    check(dismiss != null && dismiss.performClick(), "used invite popup did not dismiss");
                    dismissed=true;
                    break;
                }
                check(dismissed, "used invite popup missing");
            });
            JSONObject identical=new JSONObject(value.toString());
            identical.put("state","awaiting_identity").put("local_verified",false)
                .put("local_fingerprint",id('A')).put("peer_fingerprint","");
            ui(() -> {
                invoke("updateConversation",JSONObject.class,identical);
                check(!((Button)field("verifyButton")).isEnabled(),"verification enabled without peer identity");
                check("Aguardando as identidades para comparar as fingerprints.".contentEquals(((TextView)field("verificationHint")).getText()),"missing identity explanation absent");
            });
            identical.put("state","ready_to_compare").put("peer_fingerprint",id('B'));
            ui(() -> {
                invoke("updateConversation",JSONObject.class,identical);
                check(((LinearLayout)field("messages")).getChildAt(0)==row.get(),"unchanged rows rebuilt");
                check(!((Button)field("sendButton")).isEnabled(),"controls not updated without rebuild");
                check(((Button)field("verifyButton")).isEnabled(),"verification did not become available after invitation receipt");
                check("Tor · Pronto para comparar fingerprints".equals(((TextView)field("stateLabel")).getText().toString()),"state label stale");
            });
            JSONObject changingPhase=new JSONObject(value.toString());
            changingPhase.put("delivery_phases",new JSONObject().put(id('b'),"sending"));
            ui(() -> { invoke("updateConversation",JSONObject.class,changingPhase);check(contains((View)field("messages"),"Enviando"),"sending phase not rendered"); });
            changingPhase.getJSONObject("delivery_phases").put(id('b'),"awaiting_ack");
            ui(() -> { invoke("updateConversation",JSONObject.class,changingPhase);check(contains((View)field("messages"),"Aguardando confirmação de entrega"),"missing receipt phase not rendered"); });
            JSONObject changed=new JSONObject(value.toString());
            changed.getJSONArray("messages").getJSONObject(1).put("delivery","delivered");
            ui(() -> {
                invoke("updateConversation",JSONObject.class,changed);
                LinearLayout box=(LinearLayout)field("messages");
                check(box.getChildAt(0)!=row.get() && described(box,"Entregue"),"delivery update not rendered accessibly");
                check(!contains(activity.getWindow().getDecorView(),"Aguardando confirmação de entrega"),"obsolete delivery subtitle visible after delivery");
                check(((Button)field("sendButton")).isEnabled() && ((Button)field("attachButton")).isEnabled(),"verified contact controls were not restored");
                row.set(box.getChildAt(0));
            });
            changed.put("alias","Segundo");
            ui(() -> {
                invoke("updateConversation",JSONObject.class,changed);
                LinearLayout box=(LinearLayout)field("messages");
                check(box.getChildAt(0)!=row.get() && contains(box,"↳ Segundo: Original"),"alias/reply not rendered");
                row.set(box.getChildAt(0));
            });
            changed.getJSONArray("messages").getJSONObject(0).put("text","Texto alterado");
            ui(() -> {
                invoke("updateConversation",JSONObject.class,changed);
                LinearLayout box=(LinearLayout)field("messages");
                check(box.getChildAt(0)!=row.get() && contains(box,"↳ Segundo: Texto alterado"),"reply target not refreshed");
                row.set(box.getChildAt(0));
            });
            changed.getJSONArray("messages").put(new JSONObject().put("id",id('e')).put("direction","in").put("text","Nova"));
            ui(() -> {
                invoke("updateConversation",JSONObject.class,changed);
                LinearLayout box=(LinearLayout)field("messages");
                check(box.getChildCount()==33 && box.getChildAt(0)==row.get() && contains(box,"Nova"),"append did not reuse rows");
            });
            changed.getJSONArray("messages").remove(32);
            ui(() -> {
                invoke("updateConversation",JSONObject.class,changed);
                LinearLayout box=(LinearLayout)field("messages");
                check(box.getChildCount()==32 && box.getChildAt(0)!=row.get() && !contains(box,"Nova"),"removal not rendered");
            });
            changed.getJSONArray("messages").getJSONObject(1).put("reply_to",id('f'));
            ui(() -> {
                invoke("updateConversation",JSONObject.class,changed);
                LinearLayout box=(LinearLayout)field("messages");
                check(contains(box,"↳ Mensagem original indisponível"),"missing quote not rendered");
                row.set(box.getChildAt(0));
            });
            changed.getJSONArray("messages").put(new JSONObject().put("id",id('f')).put("direction","in").put("text","Chegou depois"));
            ui(() -> {
                invoke("updateConversation",JSONObject.class,changed);
                LinearLayout box=(LinearLayout)field("messages");
                check(box.getChildAt(0)!=row.get() && contains(box,"↳ Segundo: Chegou depois"),"late quote target not refreshed");
            });
            waitForIdleSync();
            ui(() -> {
                ScrollView scroll=(ScrollView)field("pageScroll"); scroll.scrollTo(0,0);
                row.set(((LinearLayout)field("messages")).getChildAt(0)); set("scrollToLatest",true);
                invoke("updateConversation",JSONObject.class,new JSONObject(changed.toString()));
                check(((LinearLayout)field("messages")).getChildAt(0)==row.get(),"scroll rebuilt unchanged rows");
            });
            SystemClock.sleep(400); waitForIdleSync();
            ui(() -> check(((ScrollView)field("pageScroll")).getScrollY()>0,"scroll to latest was skipped"));
            ui(() -> {
                ((ScrollView)field("pageScroll")).scrollTo(0,0);
                changed.getJSONArray("messages").getJSONObject(1).put("delivery","queued");
                invoke("updateConversation",JSONObject.class,new JSONObject(changed.toString()));
            });
            SystemClock.sleep(400); waitForIdleSync();
            ui(() -> check(((ScrollView)field("pageScroll")).getScrollY()==0,"delivery-only update scrolled the reader"));
            ui(() -> {
                changed.getJSONArray("messages").put(new JSONObject().put("id",id('9')).put("direction","in").put("text","Nova mensagem recebida"));
                invoke("updateConversation",JSONObject.class,new JSONObject(changed.toString()));
            });
            SystemClock.sleep(400); waitForIdleSync();
            ui(() -> check(((ScrollView)field("pageScroll")).getScrollY()>0,"new received message did not scroll to latest"));
            ui(() -> {
                invoke("openConversation",String.class,id('d'));
                invoke("updateConversation",JSONObject.class,new JSONObject(changed.toString()));
                LinearLayout box=(LinearLayout)field("messages");
                check(box.getChildCount()==34 && box.getChildAt(0)!=row.get(),"switching conversation retained old cache");
            });
            result.putString("result","PASS: reuse, append, removal, controls, delivery, alias, replies, scrolling and relation switch");
            finish(0,result);
        } catch(Throwable failure) {
            result.putString("error",failure.toString()); finish(1,result);
        }
    }
}
