package one.gentoober.privmsg;

import android.content.Context;
import java.io.File;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/** Real Arti key generation without bootstrap, using disposable identities. */
public final class ArtiLocalIdentityTest {
    private static String id(char value) {
        char[] chars=new char[64]; Arrays.fill(chars,value); return new String(chars);
    }
    private static void check(boolean value,String message) {
        if(!value) throw new AssertionError(message);
    }
    private static String readAddress(Context context,String id) throws Exception {
        File root=context.getDir("privmsg-arti",Context.MODE_PRIVATE);
        File config=new File(root,"verify-local.toml");
        String data="[storage]\nstate_dir=\""+new File(root,"state")+"\"\ncache_dir=\""+new File(root,"cache")+"\"\n"
            +"[proxy]\nsocks_listen=[]\ndns_listen=[]\n[logging]\nconsole=\"error\"\n"
            +"[onion_services.\""+id+"\"]\nproxy_ports=[[\"*\",\"destroy\"]]\n";
        Files.write(config.toPath(),data.getBytes(StandardCharsets.UTF_8));
        try {
            Method read=ArtiBackend.class.getDeclaredMethod("hss",File.class,String.class,boolean.class);
            read.setAccessible(true); return (String)read.invoke(null,config,id,false);
        } finally { Files.deleteIfExists(config.toPath()); }
    }
    public static void main(String[] args) throws Exception {
        Context context=new Context(new File(args[0],"local-identity"),args[1]);
        ArtiBackend.registerKnownRelations(context,Collections.emptyList());
        String first=id('a'),second=id('b'),missing=id('c');
        CountDownLatch gate=new CountDownLatch(1);
        FutureTask<String> one=new FutureTask<>(() -> { gate.await(); return ArtiBackend.createLocalIdentity(context,first); });
        FutureTask<String> two=new FutureTask<>(() -> { gate.await(); return ArtiBackend.createLocalIdentity(context,second); });
        new Thread(one).start(); new Thread(two).start(); gate.countDown();
        String addressOne=one.get(60,TimeUnit.SECONDS),addressTwo=two.get(60,TimeUnit.SECONDS);
        check(OnionAddress.valid(addressOne) && OnionAddress.valid(addressTwo) && !addressOne.equals(addressTwo),"identidades locais inválidas");
        File root=context.getDir("privmsg-arti",Context.MODE_PRIVATE);
        File secret=new File(root,"state/keystore/hss/"+first+"/ks_hs_id.ed25519_expanded_private");
        byte[] original=Files.readAllBytes(secret.toPath());
        ArtiBackend.registerKnownRelations(context,Arrays.asList(first,second,missing));
        check(addressOne.equals(readAddress(context,first)) && addressTwo.equals(readAddress(context,second)),"identidade mudou após reinício");
        boolean refused=false;
        try { ArtiBackend.createLocalIdentity(context,first); } catch(Exception expected) { refused=true; }
        check(refused && Arrays.equals(original,Files.readAllBytes(secret.toPath())),"identidade persistida foi substituída");
        check(ArtiBackend.identityUnavailable(missing),"chave antiga ausente não foi sinalizada");
        System.out.println("PASS: geração onion offline simultânea, persistência, reinício e recusa de substituir identidade");
    }
}
