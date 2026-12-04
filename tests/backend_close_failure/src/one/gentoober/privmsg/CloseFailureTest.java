package one.gentoober.privmsg;
import android.content.Context;
import java.io.*;
import java.nio.file.*;
import java.lang.reflect.*;
import org.json.*;
public final class CloseFailureTest {
    public static void main(String[] args) throws Exception {
        File root=new File(args[0],"close-failure"); root.mkdirs();
        AndroidBackend backend=new AndroidBackend(new Context(root));
        String relation="a".repeat(64), message="b".repeat(64);
        byte[] sample="conteudo sintetico de teste".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        Field stateField=AndroidBackend.class.getDeclaredField("state"); stateField.setAccessible(true);
        JSONObject state=(JSONObject)stateField.get(backend);
        JSONObject item=new JSONObject().put("id",message).put("type","attachment").put("size",sample.length);
        state.getJSONObject("contacts").put(relation,new JSONObject().put("messages",new JSONArray().put(item)));
        Field storeField=AndroidBackend.class.getDeclaredField("attachments"); storeField.setAccessible(true);
        ((AttachmentStore)storeField.get(backend)).put(relation,message,0,sample);
        Path target=new File(root,"output.bin").toPath();
        Method save=AndroidBackend.class.getDeclaredMethod("saveAttachment",String.class,String.class,String.class); save.setAccessible(true);
        try { save.invoke(backend,relation,message,target.toString()); throw new AssertionError("close failure not propagated"); }
        catch(InvocationTargetException expected) {
            if(!(expected.getCause() instanceof IOException) || !"synthetic provider close failure".equals(expected.getCause().getMessage())) throw expected;
            System.out.println("close failure propagated: "+expected.getCause().getMessage());
        }
        long size=Files.size(target);
        System.out.println("destination length="+size+", provider opens="+AttachmentFiles.opens);
        if(size!=0 || AttachmentFiles.opens!=2) throw new AssertionError("destination was not truncated after close failure");
        System.out.println("PASS: failure on close truncates destination");
    }
}
