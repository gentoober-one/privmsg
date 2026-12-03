package one.gentoober.privmsg;

import android.content.Context;
import org.json.JSONObject;
import java.io.File;
import java.lang.reflect.*;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** Bounds and rejection happen before keyring initialization or GnuPG. */
public final class ReceivePrefilterTest {
    static void check(boolean value,String message){if(!value)throw new AssertionError(message);}
    static byte[] frame(Object kind,Object payload,Object key)throws Exception{
        JSONObject j=new JSONObject();
        if(kind!=null)j.put("kind",kind);
        if(payload!=null)j.put("payload",payload);
        if(key!=null)j.put("public_key",key);
        return j.toString().getBytes(StandardCharsets.UTF_8);
    }
    static void rejected(byte[] raw)throws Exception{
        try { AndroidBackend.parseIncomingFrame(raw); throw new AssertionError("quadro inválido aceito"); }
        catch(AssertionError e){throw e;} catch(Exception expected){}
    }
    static void rejectedReceive(AndroidBackend backend,String id,byte[] raw)throws Exception{
        Method m=AndroidBackend.class.getDeclaredMethod("receive",String.class,byte[].class);m.setAccessible(true);
        try {m.invoke(backend,id,raw);throw new AssertionError("quadro inválido aceito");}
        catch(InvocationTargetException expected){}
        Field f=AndroidBackend.class.getDeclaredField("keyrings");f.setAccessible(true);
        check(((Map<?,?>)f.get(backend)).isEmpty(),"pré-filtro inicializou GnuPG");
    }
    public static void main(String[] args)throws Exception{
        String small=Base64.getUrlEncoder().encodeToString(new byte[]{1,2,3});
        String maxCipher=Base64.getUrlEncoder().encodeToString(new byte[512*1024]);
        String tooLargeCipher=Base64.getUrlEncoder().encodeToString(new byte[512*1024+1]);
        String maxKey=Base64.getUrlEncoder().encodeToString(new byte[65536]);
        String tooLargeKey=Base64.getUrlEncoder().encodeToString(new byte[65537]);
        check(AndroidBackend.parseIncomingFrame(frame("message",maxCipher,null)).payload.length==512*1024,"limite máximo de anexo recusado");
        check(AndroidBackend.parseIncomingFrame(frame("join",small,maxKey)).publicKey.length==65536,"limite máximo de chave recusado");
        check(AndroidBackend.parseIncomingFrame(frame("message","AQ",null)).payload.length==1,"Base64 sem padding recusado");
        rejected(frame("message",tooLargeCipher,null));
        rejected(frame("join",small,tooLargeKey));
        rejected(frame("message","A".repeat(699052),null)); // same encoded length but decoded one byte too large
        rejected(frame("unknown",small,null)); rejected(frame(1,small,null)); rejected(frame(null,small,null));
        rejected(frame("message",1,null)); rejected(frame("message","",null));
        rejected(frame("message","A",null)); rejected(frame("message","AA!A",null));
        rejected(frame("message","AA=A",null)); rejected(frame("message","AA===",null));
        rejected(frame("join",small,1)); rejected(frame("join",small,null));
        rejected(new byte[1024*1024+1]);
        AndroidBackend b=new AndroidBackend(new Context(new File(args[0],"prefilter")));
        String id="a".repeat(64);
        rejectedReceive(b,id,frame("message",tooLargeCipher,null));
        rejectedReceive(b,id,frame("join",small,tooLargeKey));
        rejectedReceive(b,id,frame("unknown",small,null));
        Field f=AndroidBackend.class.getDeclaredField("state");f.setAccessible(true);
        JSONObject state=(JSONObject)f.get(b);
        state.getJSONObject("contacts").put(id,new JSONObject().put("invite_used",false).put("invite_expires",1));
        rejectedReceive(b,id,frame("join",small,small));
        AndroidBackend.AuthenticationGate gate=new AndroidBackend.AuthenticationGate();
        long second=TimeUnit.SECONDS.toNanos(1), t=second;
        for(int i=0;i<7;i++){check(gate.allow(t),"limite antecipado");gate.failed(t);}
        check(gate.allow(t),"oitava tentativa rejeitada");gate.failed(t);
        check(!gate.allow(t+29*second),"cooldown não aplicado");
        check(gate.allow(t+30*second),"cooldown não terminou");
        for(int i=0;i<7;i++)gate.failed(t+31*second);
        gate.succeeded();gate.failed(t+32*second);
        check(gate.allow(t+32*second),"sucesso não restaurou relação");
        for(int i=0;i<7;i++)gate.failed(t+93*second); // window elapsed
        check(gate.allow(t+93*second),"janela não expirou");
        // Exercise the actual GnuPG rejection path, not just the gate clock.
        String realId="b".repeat(64);
        Context local=new Context(new File(args[0],"real-receiver"));
        AndroidBackend real=new AndroidBackend(local);
        OpenPgp receiver=new OpenPgp(new GpgEngine(local,realId));
        String localFpr=receiver.generate();
        Context remote=new Context(new File(args[0],"real-sender"));
        OpenPgp sender=new OpenPgp(new GpgEngine(remote,realId));
        String remoteFpr=sender.generate();
        receiver.importPublic(sender.exportPublic(remoteFpr));
        JSONObject realState=(JSONObject)f.get(real);
        realState.getJSONObject("contacts").put(realId,new JSONObject().put("local_fpr",localFpr).put("peer_fpr",remoteFpr));
        Method receive=AndroidBackend.class.getDeclaredMethod("receive",String.class,byte[].class);receive.setAccessible(true);
        byte[] forged=frame("message",Base64.getUrlEncoder().encodeToString(new byte[]{1,2,3}),null);
        for(int i=0;i<8;i++) {
            try { receive.invoke(real,realId,forged);throw new AssertionError("cifra inválida aceita"); }
            catch(InvocationTargetException expected) { check(expected.getCause() instanceof OpenPgp.AuthenticationFailure,"falha não classificada como autenticação"); }
        }
        try { receive.invoke(real,realId,forged);throw new AssertionError("cooldown ignorado"); }
        catch(InvocationTargetException expected) { check(!(expected.getCause() instanceof OpenPgp.AuthenticationFailure),"nona tentativa chegou ao GnuPG"); }
        System.out.println("PASS: pré-filtro sem GPG, limites compatíveis com anexos e rate limit monotônico com falhas OpenPGP reais");
    }
}
