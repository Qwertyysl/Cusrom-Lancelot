package my.cusrom.assistant.game;

import android.content.Context;
import android.provider.Settings;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Resolusi render per game (Game Mode "downscaleFactor"). Assistant hanya menyimpan pilihan dalam
 * Settings.Global; servis CusRom dalam system_server (GameScaler) yang mengenakannya pada
 * GameManagerService dan menulis semula nilai berkesan.
 */
public final class GameScale {
    static final String KEY = "cusrom_game_scale";
    static final String KEY_STATE = "cusrom_game_scale_state";
    /** Pilihan: 1 = asal (tiada override). */
    public static final String[] VALUES = {"1", "0.9", "0.8", "0.7"};

    private GameScale() { }

    static Map<String, String> read(Context c, String key) {
        Map<String, String> m = new LinkedHashMap<>();
        String v = Settings.Global.getString(c.getContentResolver(), key);
        if (v == null) return m;
        for (String p : v.split(",")) {
            int i = p.indexOf('=');
            if (i > 0) m.put(p.substring(0, i), p.substring(i + 1));
        }
        return m;
    }

    /** Nilai pilihan pengguna ("1" bila tiada). */
    public static String get(Context c, String pkg) {
        String v = read(c, KEY).get(pkg);
        return v == null ? "1" : v;
    }

    /**
     * Nilai yang Android benar-benar guna: null = belum dilapor, "-1" = ditolak (bukan kategori
     * game / game urus mod sendiri).
     */
    public static String effective(Context c, String pkg) {
        return read(c, KEY_STATE).get(pkg);
    }

    public static void set(Context c, String pkg, String scale) {
        Map<String, String> m = read(c, KEY);
        if ("1".equals(scale)) m.remove(pkg); else m.put(pkg, scale);
        StringBuilder b = new StringBuilder();
        for (Map.Entry<String, String> e : m.entrySet()) {
            if (b.length() > 0) b.append(',');
            b.append(e.getKey()).append('=').append(e.getValue());
        }
        try { Settings.Global.putString(c.getContentResolver(), KEY, b.toString()); } catch (Exception ignored) { }
    }

    public static String percent(String v) {
        try { return Math.round(Float.parseFloat(v) * 100) + "%"; } catch (Exception e) { return v; }
    }
}
