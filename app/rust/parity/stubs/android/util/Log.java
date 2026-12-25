package android.util;
/** Ujian hos: log ke stderr. */
public final class Log {
    public static int i(String t, String m) { System.err.println("  " + t + ": " + m); return 0; }
    public static int w(String t, String m) { return i(t, m); }
    public static int w(String t, String m, Throwable e) { return i(t, m + " " + e); }
    public static int e(String t, String m, Throwable e) { return i(t, m + " " + e); }
}
