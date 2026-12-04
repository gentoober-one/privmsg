package android.content;
import android.content.pm.ApplicationInfo;
public class Context {
  private final ApplicationInfo info=new ApplicationInfo();
  public Context(String directory) { info.nativeLibraryDir=directory; }
  public Context getApplicationContext() { return this; }
  public ApplicationInfo getApplicationInfo() { return info; }
}
