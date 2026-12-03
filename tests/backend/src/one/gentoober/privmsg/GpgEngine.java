package one.gentoober.privmsg;
import java.io.*; import java.util.*; import java.nio.charset.StandardCharsets;
public class GpgEngine {
  interface RunHook { void after(String home,List<String> args) throws IOException; }
  static volatile RunHook afterRun;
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
  public Result run(List<String> args, byte[] input, int limit) throws IOException {
    List<String> command=new ArrayList<>(Arrays.asList("gpg","--homedir",home,"--no-options","--batch","--no-tty","--no-auto-key-retrieve","--auto-key-locate","clear","--status-fd","2","--max-output",Integer.toString(limit)));
    command.addAll(args); Process p=new ProcessBuilder(command).start();
    ByteArrayOutputStream out=new ByteArrayOutputStream(), err=new ByteArrayOutputStream();
    Thread t1=new Thread(()->{try{p.getInputStream().transferTo(out);}catch(Exception e){}}); Thread t2=new Thread(()->{try{p.getErrorStream().transferTo(err);}catch(Exception e){}}); t1.start();t2.start();
    try {p.getOutputStream().write(input);p.getOutputStream().close(); Result r=new Result();r.exitCode=p.waitFor();t1.join();t2.join();r.stdout=out.toByteArray();r.status=err.toString("UTF-8");RunHook hook=afterRun;if(hook!=null)hook.after(home,args);return r;} catch(InterruptedException e){Thread.currentThread().interrupt();p.destroy();throw new IOException(e);}
  }
}
