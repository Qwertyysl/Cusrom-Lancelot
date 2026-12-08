package my.cusrom.assistant.theme;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.TextView;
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
    /** Pek ikon sistem: satu overlay bagi setiap sasaran (overlays/gen.py ICON_TARGETS). */
    private static final String CAT_ICON = "android.theme.customization.icon_pack.";
    private static final String[] ICON_TARGETS = {"android", "systemui", "settings", "launcher"};
    static final String[] ICON_STYLES = {null, "circular", "filled", "rounded"};
    static final int[] ICON_NAMES = {
        R.string.theme_icon_default, R.string.theme_icon_circular, R.string.theme_icon_filled, R.string.theme_icon_rounded,
    };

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

    /** Topeng bentuk (viewport 100x100), sama dengan overlays/gen.py SHAPES; indeks sepadan SHAPES. */
    static final String[] SHAPE_PATHS = {
        null,
        "M50,0 C10,0 0,10 0,50 0,90 10,100 50,100 90,100 100,90 100,50 100,10 90,0 50,0 Z",
        "M50,0 L88,0 C94.6,0 100,5.4 100,12 L100,88 C100,94.6 94.6,100 88,100 L12,100 "
            + "C5.4,100 0,94.6 0,88 L0,12 C0,5.4 5.4,0 12,0 L50,0 Z",
        "M50,0 A50,50,0,0,1,100,50 L100,85 A15,15,0,0,1,85,100 L50,100 A50,50,0,0,1,50,0 Z",
        "M55,0 C25,0 0,25 0,50 0,78 28,100 55,100 85,100 100,85 100,58 100,30 86,0 55,0 Z",
        "M50,0 A50,30,0,0,1,100,30 L100,70 A50,30,0,0,1,0,70 L0,30 A50,30,0,0,1,50,0 Z",
    };

    private final List<Ui.Row> fontRows = new ArrayList<>(), shapeRows = new ArrayList<>(), iconRows = new ArrayList<>();
    private final List<String> iconShown = new ArrayList<>();
    private ThemePreview preview;
    /** Pilihan belum digunakan (pakej overlay; null = lalai). */
    private String pendFont, pendShape, pendIcon;
    private TextView applyBtn, resetBtn, undoBtn;
    private final Handler h = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = Ui.page(this, getString(R.string.theme_title_short), getString(R.string.theme_page_sub));
        JSONObject cur = current();
        pendFont = emptyNull(cur.optString(CAT_FONT, null));
        pendShape = emptyNull(cur.optString(CAT_SHAPE, null));
        pendIcon = iconStyle(cur);

        preview = new ThemePreview(this);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(-1, -2);
        plp.setMargins(Ui.dp(this, 16), Ui.dp(this, 12), Ui.dp(this, 16), 0);
        root.addView(preview, plp);
        LinearLayout btns = Ui.hrow(root);
        btns.setPadding(Ui.dp(this, 16), 0, Ui.dp(this, 16), 0);
        resetBtn = Ui.button(btns, getString(R.string.theme_cancel), Ui.BTN_TEXT, this::resetPending);
        applyBtn = Ui.button(btns, getString(R.string.theme_apply), Ui.BTN_FILLED, this::confirmApply);
        for (TextView t : new TextView[]{resetBtn, applyBtn}) {
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) t.getLayoutParams();
            lp.width = 0; lp.weight = 1; lp.leftMargin = Ui.dp(this, 6); lp.rightMargin = Ui.dp(this, 6);
        }
        undoBtn = Ui.button(root, getString(R.string.theme_undo), Ui.BTN_TONAL, () -> {});
        ((LinearLayout.LayoutParams) undoBtn.getLayoutParams()).setMargins(Ui.dp(this, 22), Ui.dp(this, 8), Ui.dp(this, 22), 0);
        undoBtn.setVisibility(View.GONE);

        Ui.section(root, getString(R.string.theme_sec_font));
        LinearLayout fg = Ui.group(root);
        for (String[] f : FONTS) if (f[1] == null || installed(f[1])) {
            String label = f[1] == null ? getString(R.string.theme_font_default) : f[0];
            Ui.Row r = Ui.choice(fg, label, null, () -> { pendFont = f[1]; refresh(); });
            Typeface tf = f[1] == null ? null : previewFont(f[0]);
            if (tf != null) r.title.setTypeface(tf);
            fontRows.add(r);
        }
        Ui.section(root, getString(R.string.theme_sec_shape));
        LinearLayout sg = Ui.group(root);
        for (int i = 0; i < SHAPES.length; i++) {
            final String pkg = SHAPES[i][1];
            if (pkg == null || installed(pkg))
                shapeRows.add(Ui.choice(sg, getString(SHAPE_NAMES[i]), null, () -> { pendShape = pkg; refresh(); }));
        }
        Ui.section(root, getString(R.string.theme_sec_icons));
        LinearLayout ig = Ui.group(root);
        for (int i = 0; i < ICON_STYLES.length; i++) {
            final String st = ICON_STYLES[i];
            if (st != null && !installed(iconPkg(st, "android"))) continue;
            iconShown.add(st);
            Ui.Row ir = Ui.choice(ig, getString(ICON_NAMES[i]), null, () -> { pendIcon = st; refresh(); });
            IconPreview.attach(ir, IconPreview.system(this, st), 0);
            iconRows.add(ir);
        }
        Ui.nav(Ui.group(root), R.drawable.ic_m_palette, getString(R.string.iconpack_nav), getString(R.string.iconpack_nav_sub),
                () -> startActivity(new android.content.Intent(this, IconPackActivity.class)));
        Ui.note(root, getString(R.string.theme_note));
        refresh();
        showUndo();
    }

    @Override
    protected void onDestroy() {
        h.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    private static String emptyNull(String s) { return s == null || s.isEmpty() ? null : s; }

    private static String fontName(String pkg) {
        for (String[] f : FONTS) if (pkg != null && pkg.equals(f[1])) return f[0];
        return null;
    }

    private String label(String[][] opts, String pkg, boolean font) {
        for (int i = 0; i < opts.length; i++) {
            if (pkg == null ? opts[i][1] == null : pkg.equals(opts[i][1])) {
                if (font) return opts[i][1] == null ? getString(R.string.theme_font_default) : opts[i][0];
                return getString(SHAPE_NAMES[i]);
            }
        }
        return "?";
    }

    private void resetPending() {
        JSONObject cur = current();
        pendFont = emptyNull(cur.optString(CAT_FONT, null));
        pendShape = emptyNull(cur.optString(CAT_SHAPE, null));
        pendIcon = iconStyle(cur);
        refresh();
    }

    /** Pilihan C: dialog pengesahan sebelum overlay digunakan. */
    private void confirmApply() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.theme_confirm_title)
                .setMessage(getString(R.string.theme_confirm_msg,
                        label(FONTS, pendFont, true), label(SHAPES, pendShape, false), iconLabel(pendIcon)))
                .setPositiveButton(R.string.theme_apply, (d, w) -> applyPending())
                .setNegativeButton(R.string.theme_cancel, null)
                .show();
    }

    /**
     * Overlay fon/bentuk menukar laluan aset -> activity ini dicipta semula dalam beberapa saat.
     * Nilai sebelum + masa tamat Undur disimpan dalam prefs supaya butang kekal selepas itu.
     */
    private android.content.SharedPreferences undoPrefs() {
        return getSharedPreferences("theme_undo", MODE_PRIVATE);
    }

    private void applyPending() {
        JSONObject before = current();
        undoPrefs().edit()
                .putString("font", emptyNull(before.optString(CAT_FONT, null)))
                .putString("shape", emptyNull(before.optString(CAT_SHAPE, null)))
                .putString("icon", iconStyle(before))
                .putLong("until", android.os.SystemClock.elapsedRealtime() + 10_000)
                .apply();
        applyAll(pendFont, pendShape, pendIcon);
        refresh();
        showUndo();
    }

    private void showUndo() {
        long left = undoPrefs().getLong("until", 0) - android.os.SystemClock.elapsedRealtime();
        if (left <= 0) { undoBtn.setVisibility(View.GONE); return; }
        undoBtn.setText(getString(R.string.theme_applied_undo));
        undoBtn.setOnClickListener(v -> {
            String f = undoPrefs().getString("font", null), sh = undoPrefs().getString("shape", null);
            String ic = undoPrefs().getString("icon", null);
            undoPrefs().edit().clear().apply();
            applyAll(f, sh, ic);
            pendFont = f; pendShape = sh; pendIcon = ic;
            undoBtn.setVisibility(View.GONE);
            refresh();
        });
        undoBtn.setVisibility(View.VISIBLE);
        h.removeCallbacksAndMessages(null);
        h.postDelayed(() -> undoBtn.setVisibility(View.GONE), left);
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

    static String iconPkg(String style, String target) {
        return "my.cusrom.overlay.iconpack." + style + "." + target;
    }

    /** Gaya ikon semasa (dari overlay sasaran "android"); null = lalai. */
    static String iconStyle(JSONObject o) {
        String p = o.optString(CAT_ICON + "android", "");
        String pre = "my.cusrom.overlay.iconpack.";
        if (!p.startsWith(pre) || !p.endsWith(".android")) return null;
        return p.substring(pre.length(), p.length() - ".android".length());
    }

    private String iconLabel(String st) {
        for (int i = 0; i < ICON_STYLES.length; i++)
            if (java.util.Objects.equals(st, ICON_STYLES[i])) return getString(ICON_NAMES[i]);
        return "?";
    }

    private void applyAll(String font, String shape, String icon) {
        try {
            JSONObject o = current();
            if (font == null) o.remove(CAT_FONT); else o.put(CAT_FONT, font);
            if (shape == null) o.remove(CAT_SHAPE); else o.put(CAT_SHAPE, shape);
            for (String t : ICON_TARGETS) {
                String pkg = icon == null ? null : iconPkg(icon, t);
                if (pkg == null || !installed(pkg)) o.remove(CAT_ICON + t); else o.put(CAT_ICON + t, pkg);
            }
            o.put("_applied_timestamp", System.currentTimeMillis());
            Settings.Secure.putString(getContentResolver(), KEY, o.toString());
        } catch (Exception e) { Log.w("CusRomTheme", "apply", e); }
    }

    private void refresh() {
        mark(fontRows, FONTS, pendFont);
        mark(shapeRows, SHAPES, pendShape);
        for (int i = 0; i < iconRows.size(); i++) iconRows.get(i).mark(java.util.Objects.equals(iconShown.get(i), pendIcon));
        preview.setFont(previewFont(fontName(pendFont)));
        String path = null;
        for (int i = 0; i < SHAPES.length; i++)
            if (pendShape != null && pendShape.equals(SHAPES[i][1])) path = SHAPE_PATHS[i];
        preview.setShape(path);
        JSONObject cur = current();
        boolean changed = !java.util.Objects.equals(pendFont, emptyNull(cur.optString(CAT_FONT, null)))
                || !java.util.Objects.equals(pendShape, emptyNull(cur.optString(CAT_SHAPE, null)))
                || !java.util.Objects.equals(pendIcon, iconStyle(cur));
        applyBtn.setEnabled(changed);
        applyBtn.setAlpha(changed ? 1f : 0.4f);
        resetBtn.setEnabled(changed);
        resetBtn.setAlpha(changed ? 1f : 0.4f);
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
