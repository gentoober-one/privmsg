package android.content;
import java.io.File;
import android.content.pm.ApplicationInfo;
public class Context {
    public static final int MODE_PRIVATE=0;
    private final File root, libs;
    public Context(File root, File libs) { this.root=root; this.libs=libs; }
    public File getDir(String name,int mode) { File d=new File(root,name); d.mkdirs(); return d; }
    public ApplicationInfo getApplicationInfo() { ApplicationInfo a=new ApplicationInfo(); a.nativeLibraryDir=libs.getAbsolutePath(); return a; }
}
