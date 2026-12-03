package android.content;
import java.io.File;
import android.content.pm.ApplicationInfo;
public class Context {
 public static final int MODE_PRIVATE=0;
 private final File root;private final ApplicationInfo info=new ApplicationInfo();
 public Context(File root,String bin){this.root=root;root.mkdirs();info.nativeLibraryDir=bin;}
 public Context getApplicationContext(){return this;}
 public File getDir(String name,int mode){File f=new File(root,"app_"+name);f.mkdirs();return f;}
 public File getFilesDir(){File f=new File(root,"files");f.mkdirs();return f;}
 public ApplicationInfo getApplicationInfo(){return info;}
}
