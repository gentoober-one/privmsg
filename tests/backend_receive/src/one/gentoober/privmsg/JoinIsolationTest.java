package one.gentoober.privmsg;

import android.content.Context;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

/** Synthetic identities and real GnuPG: no unverified key may enter the durable keyring. */
public final class JoinIsolationTest {
    static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    static String id(int n){return String.format(Locale.ROOT,"%064x",n);}
    static byte[] exportAll(GpgEngine g)throws Exception {
        GpgEngine.Result r=g.run(Arrays.asList("--export"),new byte[0],65536);
        check(r.exitCode==0,"falha ao exportar chaveiro"); return r.stdout;
    }
    static final class Peer {
        final OpenPgp g; final GpgEngine engine; final String fpr; final byte[] pub; final String onion;
        Peer(File root,String name,byte[] recipient,String onion)throws Exception {
            Context ctx=new Context(new File(root,name)); engine=new GpgEngine(ctx,id(100)); g=new OpenPgp(engine);
            fpr=g.generate(); pub=g.exportPublic(fpr); g.importPublic(recipient); this.onion=onion;
        }
        byte[] frame(String relation,String local,String token,int msgId)throws Exception {
            JSONObject join=new JSONObject().put("v",1).put("conversation",relation).put("sender",fpr).put("recipient",local)
                .put("type","join").put("id",id(msgId)).put("token",token).put("onion",onion);
            byte[] cipher=g.seal(join,fpr,local);
            return new JSONObject().put("kind","join").put("public_key",Base64.getUrlEncoder().encodeToString(pub))
                .put("payload",Base64.getUrlEncoder().encodeToString(cipher)).toString().getBytes(StandardCharsets.UTF_8);
        }
        String verify(byte[] response,String relation,String local,int msgId)throws Exception {
            byte[] payload=Base64.getUrlDecoder().decode(new JSONObject(new String(response,StandardCharsets.UTF_8)).getString("payload"));
            JSONObject ack=g.open(payload,local,fpr,relation,new HashSet<>(Arrays.asList("joined","join_rejected")));
            check(id(msgId).equals(ack.getString("reference")),"referência incorreta");
            return ack.getString("type");
        }
    }
    public static void main(String[] args)throws Exception {
        File root=new File(args[0],"join-isolation"); Context rc=new Context(new File(root,"receiver"));
        AndroidBackend receiver=new AndroidBackend(rc); receiver.call("create_profile",new JSONObject());
        TorBackend.networkSuspended=true;
        receiver.call("create_invite",new JSONObject().put("alias","synthetic"));
        JSONObject contacts=ReceiveRaceTest.state(receiver).getJSONObject("contacts"); String relation=contacts.keys().next();
        JSONObject contact=contacts.getJSONObject(relation); String token=contact.getString("token"), local=contact.getString("local_fpr");
        GpgEngine engine=new GpgEngine(rc,relation); OpenPgp recipient=new OpenPgp(engine); byte[] original=exportAll(engine), localPub=recipient.exportPublic(local);
        Peer p=new Peer(root,"p",localPub,"d573yaiy5tu4qm777cyzcui7gf5jaa5jspe5lk3dbd5pv5lyxcvgy4yd.onion"), q=new Peer(root,"q",localPub,"rmrm3cusegdu37ziuuxqpljkmigrvirrr6u3g4c6fvaev5airolll4id.onion");
        byte[] wrongToken=p.frame(relation,local,id(999),1);
        ExecutorService threads=Executors.newFixedThreadPool(2);
        ReceiveRaceTest.Gate stalledJoin=new ReceiveRaceTest.Gate(rc,relation,"--decrypt");
        Future<byte[]> pending=threads.submit(()->ReceiveRaceTest.receive(receiver,relation,wrongToken));
        stalledJoin.waitEntered();
        try {
            Future<JSONObject> status=threads.submit(()->receiver.call("status",new JSONObject()));
            check(status.get(8,TimeUnit.SECONDS).getBoolean("profile"),"status bloqueado pelo join");
        } finally { stalledJoin.free(); }
        ReceiveRaceTest.rejected(pending);
        check(Arrays.equals(original,exportAll(engine)),"token inválido poluiu chaveiro");
        byte[] signedByQ=q.frame(relation,local,token,2);
        JSONObject bad=new JSONObject(new String(signedByQ,StandardCharsets.UTF_8)); bad.put("public_key",Base64.getUrlEncoder().encodeToString(p.pub));
        BackendTest.reject(()->ReceiveRaceTest.receive(receiver,relation,bad.toString().getBytes(StandardCharsets.UTF_8)),"assinatura de terceiro aceita");
        check(Arrays.equals(original,exportAll(engine)),"assinatura incorreta poluiu chaveiro");
        JSONObject unsigned=new JSONObject().put("v",1).put("conversation",relation).put("sender",p.fpr).put("recipient",local)
            .put("type","join").put("id",id(5)).put("token",token).put("onion",p.onion);
        GpgEngine.Result encrypted=p.engine.run(Arrays.asList("--trust-model","always","--recipient",local,"--encrypt"),unsigned.toString().getBytes(StandardCharsets.UTF_8),65536);
        check(encrypted.exitCode==0,"não foi possível preparar join sem assinatura");
        JSONObject unsignedFrame=new JSONObject().put("kind","join").put("public_key",Base64.getUrlEncoder().encodeToString(p.pub))
            .put("payload",Base64.getUrlEncoder().encodeToString(encrypted.stdout));
        BackendTest.reject(()->ReceiveRaceTest.receive(receiver,relation,unsignedFrame.toString().getBytes(StandardCharsets.UTF_8)),"join sem assinatura aceito");
        check(Arrays.equals(original,exportAll(engine)),"join sem assinatura poluiu chaveiro");
        byte[] frameP=p.frame(relation,local,token,3), frameQ=q.frame(relation,local,token,4);
        Future<byte[]> fp=threads.submit(()->ReceiveRaceTest.receive(receiver,relation,frameP));
        Future<byte[]> fq=threads.submit(()->ReceiveRaceTest.receive(receiver,relation,frameQ));
        byte[] rp=null,rq=null;
        try{rp=fp.get(90,TimeUnit.SECONDS);}catch(ExecutionException expected){}
        try{rq=fq.get(90,TimeUnit.SECONDS);}catch(ExecutionException expected){}
        check(rp!=null && rq!=null,"resposta autenticada ausente");
        String typeP=p.verify(rp,relation,local,3), typeQ=q.verify(rq,relation,local,4);
        check(("joined".equals(typeP) && "join_rejected".equals(typeQ)) || ("join_rejected".equals(typeP) && "joined".equals(typeQ)),"não houve exatamente um aceite e uma recusa autenticada");
        boolean pWon="joined".equals(typeP);
        Peer winner=pWon?p:q, loser=pWon?q:p; byte[] frame=pWon?frameP:frameQ, rejectedFrame=pWon?frameQ:frameP; int number=pWon?3:4, rejectedNumber=pWon?4:3;
        check(winner.fpr.equals(ReceiveRaceTest.state(receiver).getJSONObject("contacts").getJSONObject(relation).getString("peer_fpr")),"fingerprint fixada incorreta");
        byte[] committed=exportAll(engine);
        check("join_rejected".equals(loser.verify(ReceiveRaceTest.receive(receiver,relation,rejectedFrame),relation,local,rejectedNumber)),"segundo aceite aprovado");
        check(Arrays.equals(committed,exportAll(engine)),"segundo aceite poluiu chaveiro");
        check("joined".equals(winner.verify(ReceiveRaceTest.receive(receiver,relation,frame),relation,local,number)),"duplicata não confirmou aceite original");
        check(Arrays.equals(committed,exportAll(engine)),"duplicata alterou chaveiro");
        for(File f:rc.getFilesDir().listFiles()) check(!f.getName().startsWith("join-keybox-"),"chaveiro temporário não removido");
        threads.shutdownNow();System.out.println("PASS: joins adulterados não poluem chaveiro; um aceite concorrente e reenvio idempotente");
    }
}
