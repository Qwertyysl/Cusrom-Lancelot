package my.cusrom.assistant.keyboard;

import android.content.ContentResolver;
import android.content.Context;
import android.provider.Settings;
import android.util.Log;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodManager;
import java.util.LinkedHashSet;
import java.util.Set;

/** Papan kekunci lalai CusRom: HeliBoard (dalam ROM) atau Gboard (dari Play Store). */
public final class Keyboards {
    public static final String HELI = "helium314.keyboard";
    public static final String GBOARD = "com.google.android.inputmethod.latin";
    static final String AOSP = "com.android.inputmethod.latin";

    private Keyboards() { }

    public static InputMethodInfo find(Context c, String pkg) {
        for (InputMethodInfo i : c.getSystemService(InputMethodManager.class).getInputMethodList()) {
            if (i.getPackageName().equals(pkg)) return i;
        }
        return null;
    }

    public static String current(Context c) {
        String id = Settings.Secure.getString(c.getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD);
        return id == null ? "" : id.substring(0, Math.max(0, id.indexOf('/')));
    }

    /** Hidupkan & jadikan lalai (WRITE_SECURE_SETTINGS, app sistem). */
    public static boolean makeDefault(Context c, String pkg) {
        InputMethodInfo imi = find(c, pkg);
        if (imi == null) return false;
        ContentResolver cr = c.getContentResolver();
        String en = Settings.Secure.getString(cr, Settings.Secure.ENABLED_INPUT_METHODS);
        Set<String> set = new LinkedHashSet<>();
        if (en != null && !en.isEmpty()) for (String s : en.split(":")) set.add(s);
        boolean has = false;
        for (String s : set) if (s.startsWith(imi.getId())) has = true;
        if (!has) set.add(imi.getId());
        Settings.Secure.putString(cr, Settings.Secure.ENABLED_INPUT_METHODS, String.join(":", set));
        Settings.Secure.putString(cr, Settings.Secure.DEFAULT_INPUT_METHOD, imi.getId());
        Settings.Secure.putInt(cr, "selected_input_method_subtype", -1);
        return true;
    }

    /** Papan kekunci yang dibawa ROM: Gboard (jika dibina bersama ROM) atau HeliBoard. */
    public static String bundled(Context c) {
        InputMethodInfo g = find(c, GBOARD);
        if (g != null && (g.getServiceInfo().applicationInfo.flags
                & android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0) return GBOARD;
        return find(c, HELI) != null ? HELI : null;
    }

    /** Boot pertama: papan kekunci ROM ganti papan kekunci AOSP (sekali sahaja; pilihan pengguna dihormati). */
    public static void firstRun(Context c) {
        android.content.SharedPreferences p = c.getSharedPreferences("keyboard", Context.MODE_PRIVATE);
        if (p.getBoolean("init", false)) return;
        String cur = current(c);
        String pick = bundled(c);
        if (pick == null) return; // belum siap/ tiada dalam build ini: cuba lagi boot seterusnya
        if (cur.isEmpty() || cur.equals(AOSP)) {
            boolean ok = makeDefault(c, pick);
            Log.i("CusRomKb", pick + " lalai: " + ok);
        }
        p.edit().putBoolean("init", true).apply();
    }
}
