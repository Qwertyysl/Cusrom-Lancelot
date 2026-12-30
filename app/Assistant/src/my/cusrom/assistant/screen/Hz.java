package my.cusrom.assistant.screen;

import android.content.Context;
import android.provider.Settings;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Pilihan kadar segar semula. Servis sistem CusRom (RefreshRate) yang melaksanakannya. */
public final class Hz {
    static final int[] RATES = {60, 75, 90};
    static final int TEST_S = 15;
    static final String KEY = "cusrom_hz", FORCE = "cusrom_hz_force", TEST = "cusrom_hz_test", STATE = "cusrom_hz_state";

    private Hz() { }

    static String state(Context c) {
        String s = Settings.Global.getString(c.getContentResolver(), STATE);
        return s == null ? "" : s;
    }

    static String word(String s, String name) {
        Matcher m = Pattern.compile("\\b" + name + "=(\\S+)").matcher(s);
        return m.find() ? m.group(1) : "";
    }

    static float number(String s, String name) {
        try { return Float.parseFloat(word(s, name)); } catch (NumberFormatException e) { return 0; }
    }

    static boolean supported(Context c) { return "1".equals(word(state(c), "support")); }

    public static int chosen(Context c) {
        int v = Settings.Global.getInt(c.getContentResolver(), KEY, 0);
        return v == 75 || v == 90 ? v : 60;
    }

    static boolean forced(Context c) { return Settings.Global.getInt(c.getContentResolver(), FORCE, 0) == 1; }

    static boolean put(Context c, String k, String v) {
        try { return Settings.Global.putString(c.getContentResolver(), k, v); }
        catch (RuntimeException e) { return false; }
    }
}
