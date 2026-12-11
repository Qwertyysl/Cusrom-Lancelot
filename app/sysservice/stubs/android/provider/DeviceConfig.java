package android.provider;

/** Stub compile sahaja — kelas sebenar (@SystemApi) ada dalam framework.jar. */
public final class DeviceConfig {
    public static final String NAMESPACE_ACTIVITY_MANAGER = "activity_manager";
    public static boolean setProperty(String namespace, String name, String value, boolean makeDefault) {
        return false;
    }
    public static String getProperty(String namespace, String name) { return null; }
}
