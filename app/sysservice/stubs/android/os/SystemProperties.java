package android.os;

/** Stub compile sahaja — kelas sebenar (tersembunyi) ada dalam framework.jar. */
public class SystemProperties {
    public static String get(String key, String def) { return def; }
    public static int getInt(String key, int def) { return def; }
    public static void set(String key, String val) { }
}
