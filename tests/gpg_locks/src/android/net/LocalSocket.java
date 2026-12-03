package android.net;
import java.io.*;
public class LocalSocket implements AutoCloseable {
 public void connect(LocalSocketAddress a) throws IOException { throw new IOException("unexpected socket"); }
 public void setSoTimeout(int n) {} public InputStream getInputStream() { return null; } public OutputStream getOutputStream() { return null; } public void close() {}
}
