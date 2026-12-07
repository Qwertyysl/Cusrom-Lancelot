package my.cusrom.assistant.theme;

import android.app.Activity;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.provider.Settings;
import android.util.Log;
import android.widget.LinearLayout;
import android.graphics.Typeface;
import java.util.ArrayList;
import java.util.List;
import my.cusrom.assistant.R;
import my.cusrom.assistant.ui.Ui;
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

    /** {nama keluarga fon (pratonton), pakej overlay}; baris pakej null = lalai (label R.string.theme_font_default). */
    static final String[][] FONTS = {
        {null, null},
        {"Inter", "my.cusrom.overlay.font.inter"},
        {"Manrope", "my.cusrom.overlay.font.manrope"},
        {"Lexend", "my.cusrom.overlay.font.lexend"},
        {"Nunito", "my.cusrom.overlay.font.nunito"},
        {"Outfit", "my.cusrom.overlay.font.outfit"},
    };
    /** {kunci, pakej overlay}; label dalam SHAPE_NAMES (indeks sepadan). */
    static final String[][] SHAPES = {
        {"default", null},
        {"squircle", "my.cusrom.overlay.shape.squircle"},
        {"roundedrect", "my.cusrom.overlay.shape.roundedrect"},
        {"teardrop", "my.cusrom.overlay.shape.teardrop"},
        {"pebble", "my.cusrom.overlay.shape.pebble"},
        {"cylinder", "my.cusrom.overlay.shape.cylinder"},
    };
    static final int[] SHAPE_NAMES = {
        R.string.theme_shape_default, R.string.theme_shape_squircle, R.string.theme_shape_roundedrect,
        R.string.theme_shape_teardrop, R.string.theme_shape_pebble, R.string.theme_shape_cylinder,
    };

    private final List<Ui.Row> fontRows = new ArrayList<>(), shapeRows = new ArrayList<>();

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = Ui.page(this, getString(R.string.theme_title_short), getString(R.string.theme_page_sub));
        Ui.section(root, getString(R.string.theme_sec_font));
        LinearLayout fg = Ui.group(root);
        for (String[] f : FONTS) if (f[1] == null || installed(f[1])) {
            String label = f[1] == null ? getString(R.string.theme_font_default) : f[0];
            Ui.Row r = Ui.choice(fg, label, null, () -> { apply(CAT_FONT, f[1]); refresh(); });
            Typeface tf = f[1] == null ? null : previewFont(f[0]);
            if (tf != null) r.title.setTypeface(tf);
            fontRows.add(r);
        }
        Ui.section(root, getString(R.string.theme_sec_shape));
        LinearLayout sg = Ui.group(root);
        for (int i = 0; i < SHAPES.length; i++) {
            final String pkg = SHAPES[i][1];
            if (pkg == null || installed(pkg))
                shapeRows.add(Ui.choice(sg, getString(SHAPE_NAMES[i]), null, () -> { apply(CAT_SHAPE, pkg); refresh(); }));
        }
        Ui.note(root, getString(R.string.theme_note));
        refresh();
    }

    /** Pratonton: fon dipasang sebagai keluarga bernama dalam fonts_customization.xml. */
    private static Typeface previewFont(String name) {
        if (name == null) return null;
        Typeface t = Typeface.create(name.toLowerCase(), Typeface.NORMAL);
        return t == Typeface.DEFAULT ? null : t;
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
        mark(fontRows, FONTS, o.optString(CAT_FONT, null));
        mark(shapeRows, SHAPES, o.optString(CAT_SHAPE, null));
    }

    private void mark(List<Ui.Row> radios, String[][] opts, String sel) {
        int i = 0;
        for (String[] opt : opts) {
            if (opt[1] != null && !installed(opt[1])) continue;
            boolean on = opt[1] == null ? (sel == null || sel.isEmpty()) : opt[1].equals(sel);
            if (i < radios.size()) radios.get(i++).mark(on);
        }
    }

}
