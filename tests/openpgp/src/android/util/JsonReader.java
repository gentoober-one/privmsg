package android.util;
import java.io.Reader;
import java.io.IOException;
public class JsonReader implements AutoCloseable {
  final com.google.gson.stream.JsonReader r;
  public JsonReader(Reader in) { r = new com.google.gson.stream.JsonReader(in); }
  public void setLenient(boolean b) {r.setLenient(b);}
  public JsonToken peek() throws IOException { return JsonToken.valueOf(r.peek().name()); }
  public void beginObject() throws IOException { r.beginObject(); }
  public void endObject() throws IOException { r.endObject(); }
  public void beginArray() throws IOException { r.beginArray(); }
  public void endArray() throws IOException { r.endArray(); }
  public boolean hasNext() throws IOException { return r.hasNext(); }
  public String nextName() throws IOException {return r.nextName();}
  public String nextString() throws IOException {return r.nextString();}
  public boolean nextBoolean() throws IOException {return r.nextBoolean();}
  public void nextNull() throws IOException {r.nextNull();}
  public void close() throws IOException {r.close();}
}
