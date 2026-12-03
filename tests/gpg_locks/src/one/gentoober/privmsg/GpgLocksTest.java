package one.gentoober.privmsg;

import android.content.Context;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicReference;

public class GpgLocksTest {
    static void check(boolean ok,String message) { if(!ok) throw new AssertionError(message); }
    static void await(File marker) throws Exception {
        long deadline=System.nanoTime()+5_000_000_000L;
        while(!marker.exists() && System.nanoTime()<deadline) Thread.sleep(10);
        check(marker.exists(),"marker ausente: "+marker);
    }
    static Thread worker(AtomicReference<Throwable> error, RunnableWithException action) {
        Thread t=new Thread(() -> { try { action.run(); } catch(Throwable e) { error.compareAndSet(null,e); } });
        t.start(); return t;
    }
    interface RunnableWithException { void run() throws Exception; }
    static void join(Thread t) throws Exception { t.join(6000); check(!t.isAlive(),"thread travada"); }
    public static void main(String[] args) throws Exception {
        File root=new File(args[0]); File libs=new File(root,"lib"); check(libs.mkdir(),"libs");
        File exe=new File(libs,"libgpg.so");
        Files.write(exe.toPath(),("#!/bin/sh\nfor last do :; done\ntouch \"$GNUPGHOME/running-$last\"\nwhile [ ! -e \"$GNUPGHOME/release-$last\" ]; do sleep 0.05; done\n").getBytes(StandardCharsets.UTF_8));
        check(exe.setExecutable(true),"chmod");
        File agent=new File(libs,"libgpg-agent.so"); Files.write(agent.toPath(),new byte[0]); check(agent.setExecutable(true),"agent chmod");
        Context ctx=new Context(root,libs);
        String a="a".repeat(64), b="b".repeat(64), alias="a".repeat(32)+"c".repeat(32);
        GpgEngine first=new GpgEngine(ctx,a), same=new GpgEngine(ctx,alias), other=new GpgEngine(ctx,b);
        File ha=new File(root,"gpg/"+a.substring(0,32)), hb=new File(root,"gpg/"+b.substring(0,32));
        AtomicReference<Throwable> error=new AtomicReference<>();
        Thread one=worker(error, () -> first.run(Arrays.asList("one"),new byte[0],1024)); await(new File(ha,"running-one"));
        Thread two=worker(error, () -> same.run(Arrays.asList("two"),new byte[0],1024));
        Thread parallel=worker(error, () -> other.run(Arrays.asList("parallel"),new byte[0],1024));
        await(new File(hb,"running-parallel"));
        Thread.sleep(150); check(!new File(ha,"running-two").exists(),"mesmo homedir executou simultaneamente");
        // A thread aguardando o mesmo lock deve aceitar cancelamento sem atingir gpg.
        AtomicReference<Throwable> cancelError=new AtomicReference<>();
        Thread cancel=new Thread(() -> {
            try { same.run(Arrays.asList("cancel"),new byte[0],1024); cancelError.set(new AssertionError("cancelamento ignorado")); }
            catch(IOException expected) { if(!Thread.currentThread().isInterrupted()) cancelError.set(new AssertionError("interrupção perdida")); }
        });
        cancel.start(); Thread.sleep(100); cancel.interrupt(); join(cancel);
        check(cancelError.get()==null && !new File(ha,"running-cancel").exists(),"cancelamento falhou");
        Thread constructor=worker(error, () -> new GpgEngine(ctx,a));
        Thread.sleep(100); check(constructor.isAlive(),"construção não aguardou operação");
        Thread remove=worker(error, () -> GpgEngine.deleteRelation(ctx,a));
        Thread.sleep(100); check(remove.isAlive() && ha.exists(),"exclusão não aguardou operação");
        Files.createFile(new File(hb,"release-parallel").toPath()); join(parallel);
        Files.createFile(new File(ha,"release-one").toPath()); join(one); await(new File(ha,"running-two"));
        check(remove.isAlive(),"exclusão simultânea ao segundo processo");
        Files.createFile(new File(ha,"release-two").toPath()); join(two); join(constructor); join(remove);
        check(!ha.exists(),"chaveiro não removido");
        try { first.run(Arrays.asList("old"),new byte[0],1024); throw new AssertionError("instância antiga recriou chaveiro"); }
        catch(IOException expected) { check(!ha.exists(),"chaveiro antigo recriado"); }
        if(error.get()!=null) throw new AssertionError("erro concorrente",error.get());
        java.lang.reflect.Field locks = GpgEngine.class.getDeclaredField("HOME_LOCKS"); locks.setAccessible(true);
        check(((java.util.Map<?,?>) locks.get(null)).isEmpty(), "registro de locks retido após conclusão");
        System.out.println("GpgEngine home locks: PASS");
    }
}
