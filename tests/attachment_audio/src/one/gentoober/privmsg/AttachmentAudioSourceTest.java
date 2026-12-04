package one.gentoober.privmsg;
import java.io.IOException;
import java.util.Arrays;
import java.util.concurrent.*;
import org.json.JSONObject;

public final class AttachmentAudioSourceTest {
    private static final int CHUNK = 256 * 1024;
    private static final String REL = new String(new char[64]).replace('\0','a');
    private static final String MSG = new String(new char[64]).replace('\0','b');
    private static void check(boolean value, String reason) { if(!value)throw new AssertionError(reason); }
    private static boolean empty(byte[] bytes) { for(byte b:bytes)if(b!=0)return false;return true; }
    private static final class Fake implements PrivmsgBackend {
        final byte[] fixture; byte[] last; int calls, shortIndex = -1;
        volatile CountDownLatch entered, release;
        Fake(int size) { fixture=new byte[size]; for(int i=0;i<size;i++) fixture[i]=(byte)(i%251+1); }
        @Override public JSONObject call(String action,JSONObject args) throws Exception {
            check("audio_chunk".equals(action),"ação inesperada");
            check(REL.equals(args.getString("relation")) && MSG.equals(args.getString("message")),"contexto incorreto");
            int index=args.getInt("index");calls++;
            if(entered!=null) {entered.countDown();release.await();}
            int from=index*CHUNK,to=Math.min(from+CHUNK,fixture.length);
            last=Arrays.copyOfRange(fixture,from,index==shortIndex ? Math.max(from,to-1) : to);
            return new JSONObject().put("ok",true).put("data",last);
        }
    }
    public static void main(String[] args) throws Exception {
        Fake backend=new Fake(CHUNK*2+17);
        AttachmentAudioSource source=new AttachmentAudioSource(backend,REL,MSG,backend.fixture.length,CHUNK);
        check(source.getSize()==backend.fixture.length,"tamanho");
        byte[] read=new byte[60];
        check(source.readAt(CHUNK-20,read,3,40)==40,"leitura entre blocos");
        check(Arrays.equals(Arrays.copyOfRange(read,3,43),Arrays.copyOfRange(backend.fixture,CHUNK-20,CHUNK+20)),"conteúdo entre blocos");
        check(backend.calls==2,"número de blocos");byte[] second=backend.last;
        check(source.readAt(CHUNK+1,read,0,10)==10 && backend.calls==2,"cache não reutilizado");
        check(source.readAt(CHUNK*2,read,0,60)==17,"último bloco truncado");
        check(empty(second),"bloco anterior não apagado");byte[] last=backend.last;
        check(source.readAt(backend.fixture.length,read,0,1)==-1,"fim de arquivo");
        check(source.readAt(backend.fixture.length,read,0,0)==0,"leitura de tamanho zero");
        try { source.readAt(-1,read,0,1);throw new AssertionError("posição negativa aceita"); } catch(IOException expected) { }
        try { source.readAt(0,read,59,2);throw new AssertionError("limite do buffer aceito"); } catch(IOException expected) { }
        source.close();check(empty(last),"cache não apagado ao fechar");
        try { source.readAt(0,read,0,1);throw new AssertionError("fonte fechada aceitou leitura"); } catch(IOException expected) { }
        try { new AttachmentAudioSource(backend,REL,MSG,0,CHUNK);throw new AssertionError("vazio aceito"); } catch(IOException expected) { }
        try { new AttachmentAudioSource(backend,REL,MSG,CHUNK,123);throw new AssertionError("chunk inválido aceito"); } catch(IOException expected) { }
        Fake bad=new Fake(CHUNK+10);bad.shortIndex=1;
        AttachmentAudioSource malformed=new AttachmentAudioSource(bad,REL,MSG,bad.fixture.length,CHUNK);
        byte[] partial=new byte[10];
        try { malformed.readAt(CHUNK-5,partial,0,10);throw new AssertionError("fragmento truncado aceito"); }
        catch(IOException expected) { }
        check(empty(partial),"leitura parcial inválida conservou bytes em claro");
        check(empty(bad.last),"fragmento truncado não apagado");malformed.close();
        try { new AttachmentAudioSource(backend,REL,MSG,50L*1024*1024+1,CHUNK);throw new AssertionError("arquivo grande aceito"); } catch(IOException expected) { }
        Fake slow=new Fake(CHUNK);slow.entered=new CountDownLatch(1);slow.release=new CountDownLatch(1);
        AttachmentAudioSource racing=new AttachmentAudioSource(slow,REL,MSG,CHUNK,CHUNK);
        ExecutorService executor=Executors.newSingleThreadExecutor();
        Future<?> loading=executor.submit(()->{try{racing.readAt(0,new byte[16],0,16);throw new AssertionError("leitura fechada concluída");}catch(IOException expected){}});
        check(slow.entered.await(5,TimeUnit.SECONDS),"backend não iniciou");
        long started=System.nanoTime();racing.close();
        check(TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-started)<1000,"close aguardou I/O");
        slow.release.countDown();loading.get(5,TimeUnit.SECONDS);check(empty(slow.last),"bloco tardio não apagado");executor.shutdownNow();
        System.out.println("PASS: leitura autenticada por blocos, cache limitado, apagamento e fechamento durante I/O");
    }
}
