package one.gentoober.privmsg;
import java.io.*; import java.util.*; import java.nio.charset.StandardCharsets;
public class GpgEngine {
  interface RunHook { void after(String home,List<String> args) throws IOException; }
  static volatile RunHook afterRun;
  static volatile RunHook beforeProtection;
  final String home;
  public static void deleteRelation(android.content.Context c, String relation) throws IOException {
    File directory=new File(c.getFilesDir(), "gpg-" + relation);
    if (!directory.exists()) return;
    try { new ProcessBuilder("gpgconf", "--homedir", directory.getAbsolutePath(), "--kill", "gpg-agent").start().waitFor(); }
    catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException(e); }
    try (java.util.stream.Stream<java.nio.file.Path> paths = java.nio.file.Files.walk(directory.toPath())) {
      for (java.nio.file.Path path : paths.sorted(java.util.Comparator.reverseOrder()).toList())
        java.nio.file.Files.deleteIfExists(path);
    }
  }
  public GpgEngine(android.content.Context c, String relation) { this(new File(c.getFilesDir(), "gpg-" + relation).getAbsolutePath()); }
  public GpgEngine(String h) { home=h; new File(h).mkdirs(); new File(h).setReadable(false,false);new File(h).setReadable(true,true);new File(h).setWritable(false,false);new File(h).setWritable(true,true);new File(h).setExecutable(false,false);new File(h).setExecutable(true,true); }
  public static final class Result { public int exitCode; public byte[] stdout; public String status; }
  public Result runWithPassphrase(List<String> args,byte[] input,int limit,byte[] secret) throws IOException {
    File dir=new File(home,"fifo-test");dir.mkdirs();File fifo=new File(dir,"pass-"+UUID.randomUUID());
    try {
      Process mk=new ProcessBuilder("mkfifo","-m","600",fifo.getAbsolutePath()).start();
      if(mk.waitFor()!=0) throw new IOException("fifo");
      Thread writer=new Thread(()->{try(OutputStream out=new FileOutputStream(fifo)){out.write(secret);out.write('\n');}catch(IOException ignored){}});writer.setDaemon(true);writer.start();
      List<String> command=new ArrayList<>(Arrays.asList("--pinentry-mode","loopback","--passphrase-file",fifo.getAbsolutePath()));command.addAll(args);
      Result result=run(command,input,limit);writer.join(5000);if(writer.isAlive())throw new IOException("fifo");return result;
    } catch(InterruptedException e){Thread.currentThread().interrupt();throw new IOException(e);}
    finally {java.nio.file.Files.deleteIfExists(fifo.toPath());}
  }
  private void killAgent() throws IOException {
    try {new ProcessBuilder("gpgconf","--homedir",home,"--kill","gpg-agent").start().waitFor();}
    catch(InterruptedException e){Thread.currentThread().interrupt();throw new IOException(e);}
  }
  void protectSecretKeys(String fpr,byte[] secret) throws IOException {
    RunHook hook=beforeProtection;if(hook!=null)hook.after(home,Arrays.asList("protect"));
    byte[] challenge="privmsg-key-protection-check".getBytes(StandardCharsets.US_ASCII);
    Result encrypted=run(Arrays.asList("--trust-model","always","--recipient",fpr,"--encrypt"),challenge,65536);
    if(encrypted.exitCode!=0)throw new IOException("encryption");
    Result changed=runWithPassphrase(Arrays.asList("--passwd",fpr),new byte[0],65536,secret);
    if(changed.exitCode!=0)throw new IOException("passwd");
    byte[] bad="privmsg-senha-incorreta".getBytes(StandardCharsets.US_ASCII);
    killAgent();if(runWithPassphrase(Arrays.asList("--local-user",fpr,"--sign"),challenge,65536,bad).exitCode==0)throw new IOException("key not protected");
    killAgent();if(runWithPassphrase(Arrays.asList("--local-user",fpr,"--sign"),challenge,65536,secret).exitCode!=0)throw new IOException("key unavailable");
    killAgent();if(runWithPassphrase(Arrays.asList("--decrypt"),encrypted.stdout,65536,bad).exitCode==0)throw new IOException("subkey not protected");
    killAgent();Result opened=runWithPassphrase(Arrays.asList("--decrypt"),encrypted.stdout,65536,secret);
    if(opened.exitCode!=0 || !Arrays.equals(challenge,opened.stdout))throw new IOException("subkey unavailable");
  }
  public Result run(List<String> args, byte[] input, int limit) throws IOException {
    List<String> command=new ArrayList<>(Arrays.asList("gpg","--homedir",home,"--no-options","--batch","--no-tty","--no-auto-key-retrieve","--auto-key-locate","clear","--status-fd","2","--max-output",Integer.toString(limit)));
    command.addAll(args); Process p=new ProcessBuilder(command).start();
    ByteArrayOutputStream out=new ByteArrayOutputStream(), err=new ByteArrayOutputStream();
    Thread t1=new Thread(()->{try{p.getInputStream().transferTo(out);}catch(Exception e){}}); Thread t2=new Thread(()->{try{p.getErrorStream().transferTo(err);}catch(Exception e){}}); t1.start();t2.start();
    try {p.getOutputStream().write(input);p.getOutputStream().close(); Result r=new Result();r.exitCode=p.waitFor();t1.join();t2.join();r.stdout=out.toByteArray();r.status=err.toString("UTF-8");RunHook hook=afterRun;if(hook!=null)hook.after(home,args);return r;} catch(InterruptedException e){Thread.currentThread().interrupt();p.destroy();throw new IOException(e);}
  }
}
