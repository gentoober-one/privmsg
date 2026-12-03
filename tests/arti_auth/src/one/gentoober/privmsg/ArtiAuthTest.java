package one.gentoober.privmsg;
import android.content.Context;
import java.io.File;
import java.lang.reflect.*;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.*;

public final class ArtiAuthTest {
    static void check(boolean value,String why){if(!value)throw new AssertionError(why);}
    static void set(String name,Object instance,Object value)throws Exception{Field f=ArtiBackend.class.getDeclaredField(name);f.setAccessible(true);f.set(instance,value);}
    static Object get(String name)throws Exception{Field f=ArtiBackend.class.getDeclaredField(name);f.setAccessible(true);return f.get(null);}
    public static void main(String[] args)throws Exception {
        File root=new File(args[0]), dir=new File(root,"auth"),bin=new File(root,"bin");check(dir.mkdir()&&bin.mkdir(),"diretórios");
        Files.copy(Path.of(args[1]),new File(bin,"libonion-auth.so").toPath());new File(bin,"libonion-auth.so").setExecutable(true);
        Context context=new Context(new File(root,"ctx"),bin.toString());
        String[] pair=ArtiBackend.generateClientAuth(context), next=ArtiBackend.generateClientAuth(context);
        check(pair.length==2 && pair[0].matches("[A-Z2-7]{51}[AQ]") && pair[1].matches("[A-Z2-7]{51}[AQ]"),"par inválido");
        check(!pair[0].equals(next[0]),"não aleatório");
        String id="a".repeat(64), id2="b".repeat(64), onion="d573yaiy5tu4qm777cyzcui7gf5jaa5jspe5lk3dbd5pv5lyxcvgy4yd.onion";
        ArtiBackend backend=new ArtiBackend(context,id,data->data,pair[1],null,null);
        try {new ArtiBackend(context,id,data->data,"A".repeat(51)+"B",null,null);throw new AssertionError("base32 não canônico aceito");} catch(IllegalArgumentException expected){}
        set("clientAuthDir",null,dir);
        @SuppressWarnings("unchecked") Map<String,ArtiBackend> relations=(Map<String,ArtiBackend>)get("RELATIONS");relations.put(id,backend);
        Process process=new ProcessBuilder("sleep","120").start();
        Class<?> rt=Class.forName("one.gentoober.privmsg.ArtiBackend$RuntimeState");Constructor<?> ctor=rt.getDeclaredConstructor(Process.class);ctor.setAccessible(true);set("runtime",null,ctor.newInstance(process));
        try {
            backend.setPeerAuth(onion,pair[0]);Path stored=new File(dir,id+".auth_private").toPath();
            check(Files.readString(stored).equals(onion.substring(0,56)+":descriptor:x25519:"+pair[0]+"\n"),"formato");
            check(Files.getPosixFilePermissions(stored).equals(PosixFilePermissions.fromString("rw-------")),"permissões");
            long mtime=Files.getLastModifiedTime(stored).toMillis();backend.setPeerAuth(onion,pair[0]);check(mtime==Files.getLastModifiedTime(stored).toMillis(),"não idempotente");
            Files.writeString(stored,"inválido");backend.setPeerAuth(onion,pair[0]);check(Files.readString(stored).contains(pair[0]),"reparo");
            try{backend.setPeerAuth(onion,next[0]);throw new AssertionError("substituição aceita");}catch(java.io.IOException expected){}
            ArtiBackend other=new ArtiBackend(context,id2,data->data,next[1],null,null);relations.put(id2,other);
            try{other.setPeerAuth(onion,next[0]);throw new AssertionError("destino duplicado aceito");}catch(java.io.IOException expected){}
            relations.remove(id2);
            set("onion",backend,onion);Files.delete(stored);
            try{backend.send(onion,new byte[]{1});throw new AssertionError("envio sem credencial aceito");}catch(java.io.IOException expected){}
            backend.setPeerAuth(onion,pair[0]);check(Files.exists(stored),"recriação de credencial");
            String otherOnion="rmrm3cusegdu37ziuuxqpljkmigrvirrr6u3g4c6fvaev5airolll4id.onion";relations.put(id2,other);
            Files.setPosixFilePermissions(dir.toPath(),PosixFilePermissions.fromString("r-x------"));
            try{other.setPeerAuth(otherOnion,next[0]);throw new AssertionError("erro de escrita ignorado");}catch(java.io.IOException expected){}
            finally{Files.setPosixFilePermissions(dir.toPath(),PosixFilePermissions.fromString("rwx------"));}
            relations.remove(id2);
            Method cleanup=ArtiBackend.class.getDeclaredMethod("cleanupClientAuth");cleanup.setAccessible(true);cleanup.invoke(null);
            check(!Files.exists(stored),"credencial não removida");
        } finally {relations.clear();set("runtime",null,null);process.destroyForcibly();process.waitFor();}
        System.out.println("PASS: geração, provisionamento, permissões, idempotência e remoção das credenciais sintéticas");
    }
}
