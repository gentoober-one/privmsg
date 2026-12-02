package android.content;
import java.io.File;
public class Context {
    public static final int MODE_PRIVATE=0, BIND_AUTO_CREATE=1;
    private final File base;
    public Context(File base) { this.base=base; }
    public Context getApplicationContext() { return this; }
    public File getDir(String name,int mode) { File f=new File(base,name); f.mkdirs(); return f; }
    public boolean bindService(Intent intent,ServiceConnection connection,int flags) { return false; }
    public void unbindService(ServiceConnection connection) { }
}
