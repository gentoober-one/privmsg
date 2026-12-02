package android.content;
import java.io.File;
public class Context {
    private final File files;
    public Context(File directory) { files = directory; files.mkdirs(); }
    public Context getApplicationContext() { return this; }
    public File getFilesDir() { return files; }
}
