package android.system;
public class OsConstants { public static final int ENOENT=2, ECONNREFUSED=111; public static boolean S_ISDIR(int m) { return m==1; } public static boolean S_ISSOCK(int m) { return m==2; } }
