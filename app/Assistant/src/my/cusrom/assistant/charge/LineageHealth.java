package my.cusrom.assistant.charge;

import android.os.IBinder;
import android.os.Parcel;

/**
 * Klien binder mentah untuk perkhidmatan "lineagehealth" (lineageos.health.IHealthInterface).
 * Kawalan cas LineageOS menjeda cas melalui HAL kesihatan peranti; ini bukan pass-through
 * (bypass) sebenar — tampalan kernel bypass sudah dibuang, jadi bateri mungkin turun sedikit
 * lalu dicas semula. Setter pulang true jika berjaya; binder tiada/ralat -> false.
 */
public final class LineageHealth {
    static final String DESC = "lineageos.health.IHealthInterface";
    public static final int MODE_NONE = 0, MODE_AUTO = 1, MODE_MANUAL = 2, MODE_LIMIT = 3;

    // susunan kaedah dalam IHealthInterface.aidl (FIRST_CALL_TRANSACTION = 1)
    static final int IS_SUPPORTED = 1, GET_ENABLED = 2, SET_ENABLED = 3, GET_MODE = 4, SET_MODE = 5,
            GET_LIMIT = 10, SET_LIMIT = 11;

    private LineageHealth() { }

    static IBinder binder() {
        try {
            return (IBinder) Class.forName("android.os.ServiceManager")
                    .getMethod("getService", String.class).invoke(null, "lineagehealth");
        } catch (Throwable t) {
            return null;
        }
    }

    private static int call(int code, Integer arg, boolean bool) {
        IBinder b = binder();
        if (b == null) return -1;
        Parcel d = Parcel.obtain(), r = Parcel.obtain();
        try {
            d.writeInterfaceToken(DESC);
            if (arg != null) {
                if (bool) d.writeBoolean(arg != 0); else d.writeInt(arg);
            }
            b.transact(code, d, r, 0);
            r.readException();
            return r.readInt(); // boolean ditulis sebagai int
        } catch (Throwable t) {
            return -1;
        } finally {
            d.recycle();
            r.recycle();
        }
    }

    public static boolean supported() { return call(IS_SUPPORTED, null, false) == 1; }
    public static boolean enabled() { return call(GET_ENABLED, null, false) == 1; }
    public static boolean setEnabled(boolean on) { return call(SET_ENABLED, on ? 1 : 0, true) == 1; }
    public static int mode() { return call(GET_MODE, null, false); }
    public static boolean setMode(int m) { return call(SET_MODE, m, false) == 1; }
    public static int limit() { return call(GET_LIMIT, null, false); }
    public static boolean setLimit(int l) { return call(SET_LIMIT, l, false) == 1; }
}
