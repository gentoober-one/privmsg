package android.system;
public class OsConstants { public static final int ENOENT=2, ENXIO=6, ECONNREFUSED=111, O_WRONLY=1, O_NONBLOCK=2048; public static boolean S_ISDIR(int m) { return m==1; } public static boolean S_ISSOCK(int m) { return m==2; } }
