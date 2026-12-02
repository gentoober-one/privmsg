package org.torproject.jni;
import android.content.Context;
import android.os.IBinder;
import java.io.File;
public class TorService {
    private final Thread torThread;
    public TorService(Thread thread) { torThread=thread; }
    public static File getTorrc(Context context) { return new File(context.getDir("tor",0),"torrc"); }
    public int getSocksPort() { return 0; }
    public String getInfo(String key) { return null; }
    public class LocalBinder implements IBinder { public TorService getService() { return TorService.this; } }
}
