package my.cusrom.battery.theme;

import android.app.Activity;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.provider.Settings;
import android.util.Log;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import java.util.ArrayList;
import java.util.List;
import my.cusrom.battery.ui.Ui;
import org.json.JSONObject;

/**
 * Paparan › Fon & bentuk ikon.
 * Menulis pilihan ke Settings.Secure "theme_customization_overlay_packages" — enjin tema SystemUI
 * (ThemeOverlayController) sendiri yang menghidupkan overlay, sama seperti "Wallpaper & style".
 */
public class ThemeActivity extends Activity {
    private static final String KEY = "theme_customization_overlay_packages";
    private static final String CAT_FONT = "android.theme.customization.font";
    private static final String CAT_SHAPE = "android.theme.customization.adaptive_icon_shape";

    static final String[][] FONTS = {
        {"Lalai (Google Sans Flex)", null},
        {"Inter", "my.cusrom.overlay.font.inter"},
        {"Manrope", "my.cusrom.overlay.font.manrope"},
        {"Lexend", "my.cusrom.overlay.font.lexend"},
        {"Nunito", "my.cusrom.overlay.font.nunito"},
        {"Outfit", "my.cusrom.overlay.font.outfit"},
    };
    static final String[][] SHAPES = {
        {"Lalai (bulat)", null},
        {"Squircle", "my.cusrom.overlay.shape.squircle"},
        {"Segi empat bucu bulat", "my.cusrom.overlay.shape.roundedrect"},
        {"Titisan air", "my.cusrom.overlay.shape.teardrop"},
        {"Batu kerikil", "my.cusrom.overlay.shape.pebble"},
        {"Silinder", "my.cusrom.overlay.shape.cylinder"},
    };

    private final List<RadioButton> fontRadios = new ArrayList<>(), shapeRadios = new ArrayList<>();

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = Ui.page(this, "Fon & bentuk ikon");
        Ui.header(root, "Fon sistem");
        for (String[] f : FONTS) if (f[1] == null || installed(f[1]))
            fontRadios.add(Ui.radio(root, f[0], null, v -> { apply(CAT_FONT, f[1]); refresh(); }));
        Ui.header(root, "Bentuk ikon");
        for (String[] s : SHAPES) if (s[1] == null || installed(s[1]))
            shapeRadios.add(Ui.radio(root, s[0], null, v -> { apply(CAT_SHAPE, s[1]); refresh(); }));
        Ui.note(root, "Perubahan dikenakan oleh sistem dalam beberapa saat. Sesetengah app perlu dibuka "
                + "semula untuk melihat fon/bentuk baharu. Fon berlesen SIL Open Font License.");
        refresh();
    }

    private boolean installed(String pkg) {
        try { getPackageManager().getPackageInfo(pkg, 0); return true; }
        catch (PackageManager.NameNotFoundException e) { return false; }
    }

    private JSONObject current() {
        try {
            String s = Settings.Secure.getString(getContentResolver(), KEY);
            return s == null || s.isEmpty() ? new JSONObject() : new JSONObject(s);
        } catch (Exception e) { return new JSONObject(); }
    }

    private void apply(String cat, String pkg) {
        try {
            JSONObject o = current();
            if (pkg == null) o.remove(cat); else o.put(cat, pkg);
            o.put("_applied_timestamp", System.currentTimeMillis());
            Settings.Secure.putString(getContentResolver(), KEY, o.toString());
        } catch (Exception e) { Log.w("CusRomTheme", "apply", e); }
    }

    private void refresh() {
        JSONObject o = current();
        mark(fontRadios, FONTS, o.optString(CAT_FONT, null));
        mark(shapeRadios, SHAPES, o.optString(CAT_SHAPE, null));
    }

    private void mark(List<RadioButton> radios, String[][] opts, String sel) {
        int i = 0;
        for (String[] opt : opts) {
            if (opt[1] != null && !installed(opt[1])) continue;
            boolean on = opt[1] == null ? (sel == null || sel.isEmpty()) : opt[1].equals(sel);
            if (i < radios.size()) radios.get(i++).setChecked(on);
        }
    }

    @Override public boolean onNavigateUp() { finish(); return true; }
}
