package one.gentoober.privmsg;
import java.io.*; import java.util.*; import java.nio.charset.StandardCharsets;
public class GpgEngine {
  final String home;
  String fakeTime;
  boolean decryptionAttempted;
  int processCount;
  public GpgEngine(String h) { home=h; new File(h).mkdirs(); new File(h).setReadable(false,false);new File(h).setReadable(true,true);new File(h).setWritable(false,false);new File(h).setWritable(true,true);new File(h).setExecutable(false,false);new File(h).setExecutable(true,true); }
  public static final class Result { public int exitCode; public byte[] stdout; public String status; }
  public Result runWithPassphrase(List<String> args,byte[] input,int limit,byte[] secret) throws IOException { throw new IOException("não disponível nesta sonda"); }
  void protectSecretKeys(String fingerprint,byte[] secret) throws IOException { throw new IOException("não disponível nesta sonda"); }
  public Result run(List<String> args, byte[] input, int limit) throws IOException {
    processCount++;
    List<String> command=new ArrayList<>(Arrays.asList("gpg","--homedir",home,"--no-options","--batch","--no-tty","--no-auto-key-retrieve","--auto-key-locate","clear","--status-fd","2","--max-output",Integer.toString(limit)));
    if (args.contains("--decrypt")) decryptionAttempted = true;
    if (fakeTime != null) { command.add("--faked-system-time"); command.add(fakeTime); }
    command.addAll(args); Process p=new ProcessBuilder(command).start();
    ByteArrayOutputStream out=new ByteArrayOutputStream(), err=new ByteArrayOutputStream();
    Thread t1=new Thread(()->{try{p.getInputStream().transferTo(out);}catch(Exception e){}}); Thread t2=new Thread(()->{try{p.getErrorStream().transferTo(err);}catch(Exception e){}}); t1.start();t2.start();
    try {p.getOutputStream().write(input);p.getOutputStream().close(); Result r=new Result();r.exitCode=p.waitFor();t1.join();t2.join();r.stdout=out.toByteArray();r.status=err.toString("UTF-8");return r;} catch(InterruptedException e){throw new IOException(e);}
  }
}
