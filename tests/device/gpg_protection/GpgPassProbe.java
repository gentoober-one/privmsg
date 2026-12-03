package one.gentoober.privmsg;
import android.app.Activity;
import android.os.Bundle;
import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.system.Os;
import android.system.OsConstants;
import android.system.ErrnoException;
import android.util.Log;
import android.util.Base64;
import android.widget.TextView;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Isolated ARM64 passphrase/migration probe. Synthetic data; logs phases only. */
public final class GpgPassProbe extends Activity {
 private static final String TAG="PrivmsgGpgPass";
 private String run; private TextView view;
 private void report(String s) {String line="RUN="+run+" "+s;Log.i(TAG,line);runOnUiThread(()->view.setText(line));}
 private static void require(boolean b,String step) throws Exception {if(!b)throw new IOException(step);}
 private static final class Feeder implements AutoCloseable {
  final File path; final Thread writer; volatile boolean cancelled; volatile Throwable error;
  Feeder(File dir,byte[] secret) throws Exception {
   path=new File(dir,"secret-"+UUID.randomUUID().toString());Os.mkfifo(path.getAbsolutePath(),0600);
   writer=new Thread(()->{java.io.FileDescriptor fd=null;try {
    long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(40);
    while(!cancelled && System.nanoTime()<until) {try{fd=Os.open(path.getAbsolutePath(),OsConstants.O_WRONLY|OsConstants.O_NONBLOCK,0);break;}catch(ErrnoException e){if(e.errno!=OsConstants.ENXIO)throw e;Thread.sleep(10);}}
    if(fd==null)throw new IOException("fifo timeout");
    byte[] bytes=Arrays.copyOf(secret,secret.length+1);bytes[bytes.length-1]='\n';int off=0;
    try{while(off<bytes.length)off+=Os.write(fd,bytes,off,bytes.length-off);}finally{Arrays.fill(bytes,(byte)0);}
   }catch(Throwable t){error=t;}finally{if(fd!=null)try{Os.close(fd);}catch(Exception ignored){}}},"synthetic-fifo");writer.start();
  }
  public void close() throws IOException {cancelled=true;try{writer.join(5000);}catch(InterruptedException e){Thread.currentThread().interrupt();throw new IOException("interrompido");}Files.deleteIfExists(path.toPath());if(writer.isAlive())throw new IOException("writer blocked");}
 }
 private static GpgEngine.Result run(GpgEngine engine,File dir,byte[] secret,List<String> args,byte[] data) throws Exception {
  try(Feeder f=new Feeder(dir,secret)) {
   List<String> cmd=new ArrayList<>();cmd.add("--pinentry-mode");cmd.add("loopback");cmd.add("--passphrase-file");cmd.add(f.path.getAbsolutePath());cmd.addAll(args);
   GpgEngine.Result result=engine.run(cmd,data,1<<20); f.writer.join(5000); if(f.writer.isAlive()||f.error!=null)throw new IOException("fifo failure");return result;
  }
 }
 private static void killAgent(File home) throws Exception {
  File path=new File(home,"S.gpg-agent");if(!path.exists())return;
  try(LocalSocket s=new LocalSocket()) {
   s.connect(new LocalSocketAddress(path.getAbsolutePath(),LocalSocketAddress.Namespace.FILESYSTEM));s.setSoTimeout(3000);
   BufferedReader in=new BufferedReader(new InputStreamReader(s.getInputStream(),StandardCharsets.US_ASCII));String line=in.readLine();
   if(line==null||!line.startsWith("OK"))throw new IOException("agent greeting");
   s.getOutputStream().write("KILLAGENT\n".getBytes(StandardCharsets.US_ASCII));s.getOutputStream().flush();
   try{in.readLine();}catch(IOException ignored){}
  }
  long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);while(path.exists()&&System.nanoTime()<end)Thread.sleep(20);
 }
 private static int countProtected(File dir) throws Exception {File[] fs=dir.listFiles((d,n)->n.endsWith(".key"));if(fs==null)throw new IOException("missing keys");int n=0;for(File f:fs)if(new String(Files.readAllBytes(f.toPath()),StandardCharsets.US_ASCII).contains("protected-private-key"))n++;return n;}
 private void perform() throws Exception {
  byte[] pass=new byte[32];new SecureRandom().nextBytes(pass);byte[] encoded=Base64.encode(pass,Base64.NO_WRAP|Base64.NO_PADDING|Base64.URL_SAFE);Arrays.fill(pass,(byte)0);
  byte[] wrong="synthetic-wrong".getBytes(StandardCharsets.US_ASCII), data="synthetic".getBytes(StandardCharsets.UTF_8),empty=new byte[0];
  String id=run+new String(new char[48]).replace('\0','a');GpgEngine engine=new GpgEngine(this,id);File home=new File(getDir("gpg",MODE_PRIVATE),id.substring(0,32));File tmp=new File(home,"tmp");
  GpgEngine.Result generated=engine.run(Arrays.asList("--pinentry-mode","loopback","--passphrase-fd","0","--quick-generate-key","Synthetic Test","ed25519","sign","1y"),new byte[]{'\n'},65536);require(generated.exitCode==0,"generate");
  GpgEngine.Result listed=engine.run(Arrays.asList("--with-colons","--fingerprint","--list-secret-keys"),empty,65536);String fpr=null;
  for(String line:new String(listed.stdout,StandardCharsets.UTF_8).split("\\n")){String[] cols=line.split(":",-1);if(cols.length>9&&cols[0].equals("fpr")&&cols[9].matches("(?:[A-F0-9]{40}|[A-F0-9]{64})")){fpr=cols[9];break;}}
  require(fpr!=null,"fingerprint");
  GpgEngine.Result sub=engine.run(Arrays.asList("--pinentry-mode","loopback","--passphrase-fd","0","--quick-add-key",fpr,"cv25519","encrypt","1y"),new byte[]{'\n'},65536);require(sub.exitCode==0,"subkey");
  File[] originalKeys=new File(home,"private-keys-v1.d").listFiles((d,n)->n.endsWith(".key"));require(originalKeys!=null&&originalKeys.length==2,"legacy keys");
  byte[][] legacyKeys={Files.readAllBytes(originalKeys[0].toPath()),Files.readAllBytes(originalKeys[1].toPath())};
  GpgEngine.Result encrypted=engine.run(Arrays.asList("--trust-model","always","--recipient",fpr,"--encrypt"),data,65536);require(encrypted.exitCode==0,"encrypt");
  killAgent(home);report("PREPARED PASS");
  engine.protectSecretKeys(fpr,encoded);
  require(countProtected(new File(home,"private-keys-v1.d"))==2,"key protection");report("MIGRATE PASS");
  killAgent(home);GpgEngine.Result badSign=run(engine,tmp,wrong,Arrays.asList("--local-user",fpr,"--sign"),data);require(badSign.exitCode!=0,"bad signature allowed");
  killAgent(home);GpgEngine.Result goodSign=run(engine,tmp,encoded,Arrays.asList("--local-user",fpr,"--sign"),data);require(goodSign.exitCode==0,"correct signature denied");
  killAgent(home);GpgEngine.Result badOpen=run(engine,tmp,wrong,Arrays.asList("--decrypt"),encrypted.stdout);require(badOpen.exitCode!=0,"bad decryption allowed");
  killAgent(home);GpgEngine.Result goodOpen=run(engine,tmp,encoded,Arrays.asList("--decrypt"),encrypted.stdout);require(goodOpen.exitCode==0 && Arrays.equals(goodOpen.stdout,data),"correct decryption denied");
  report("RESTART PASS");
  for(int i=0;i<originalKeys.length;i++) {
   File mixedKey=originalKeys[i];killAgent(home);
   try(FileOutputStream out=new FileOutputStream(mixedKey)){out.write(legacyKeys[i]);out.getFD().sync();}Arrays.fill(legacyKeys[i],(byte)0);
   File stale=new File(mixedKey.getAbsolutePath()+".tmp");require(stale.createNewFile(),"stale fixture");
   engine.protectSecretKeys(fpr,encoded);
   require(!stale.exists() && countProtected(new File(home,"private-keys-v1.d"))==2,"retry");
  }
  report("RETRY PASS");Arrays.fill(encoded,(byte)0);killAgent(home);GpgEngine.deleteRelation(this,id);report("FINAL PASS");
 }
 @Override public void onCreate(Bundle b){super.onCreate(b);run=getIntent().getStringExtra("run_id");if(run==null||!run.matches("[a-f0-9]{16}")){finish();return;}view=new TextView(this);view.setText("Sonda sintética GPG");setContentView(view);new Thread(()->{try{perform();}catch(Exception e){String msg=e.getMessage();if(msg==null||!msg.matches("[A-Za-zÀ-ÿ 0-9-]{1,120}"))msg="erro";report("FINAL FAIL class="+e.getClass().getSimpleName()+" reason="+msg);}},"gpg-pass-test").start();}
}
