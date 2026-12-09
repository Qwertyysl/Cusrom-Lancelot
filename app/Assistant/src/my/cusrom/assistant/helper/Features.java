package my.cusrom.assistant.helper;

import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.provider.Settings;
import android.util.Log;
import java.util.HashSet;
import java.util.Set;

/** Tetapan bersama Game Space / Kunci app / Mod poket + hidupkan servis pembantu sistem bila perlu. */
public final class Features {
    public static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("features", Context.MODE_PRIVATE);
    }

    public static Set<String> set(Context c, String key) {
        return new HashSet<>(prefs(c).getStringSet(key, new HashSet<>()));
    }

    public static void putSet(Context c, String key, Set<String> v) {
        prefs(c).edit().putStringSet(key, new HashSet<>(v)).apply();
        sync(c);
    }

    public static boolean on(Context c, String key, boolean def) { return prefs(c).getBoolean(key, def); }

    public static void put(Context c, String key, boolean v) {
        prefs(c).edit().putBoolean(key, v).apply();
        sync(c);
    }

    /** Servis pembantu diperlukan jika mana-mana ciri aktif. */
    public static boolean needed(Context c) {
        return on(c, "game_enabled", true) || !set(c, "locked").isEmpty() || on(c, "pocket", false)
                || my.cusrom.assistant.cc.Cc.enabled(c) || my.cusrom.assistant.cc.Cc.ncEnabled(c)
                || my.cusrom.assistant.lockscreen.Ls.enabled(c);
    }

    /** Daftar/buang servis pembantu dalam senarai kebolehcapaian sistem (WRITE_SECURE_SETTINGS). */
    public static void sync(Context c) {
        String me = new ComponentName(c, SystemHelperService.class).flattenToString();
        try {
            String cur = Settings.Secure.getString(c.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            StringBuilder out = new StringBuilder();
            if (cur != null) for (String s : cur.split(":")) {
                if (s.isEmpty() || s.equalsIgnoreCase(me) || s.startsWith("my.cusrom.battery/")) continue;  // app lama
                if (out.length() > 0) out.append(':');
                out.append(s);
            }
            if (needed(c)) { if (out.length() > 0) out.append(':'); out.append(me); }
            Settings.Secure.putString(c.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, out.toString());
            if (out.length() > 0) Settings.Secure.putInt(c.getContentResolver(), Settings.Secure.ACCESSIBILITY_ENABLED, 1);
        } catch (Exception e) {
            Log.w("CusRomHelper", "sync", e);
        }
    }
}
