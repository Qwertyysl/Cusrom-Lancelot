package my.cusrom.assistant.theme;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.content.res.XmlResourceParser;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.util.Log;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import my.cusrom.assistant.ui.Ui;

/** Pratonton ikon sebenar dari setiap pek (dilukis dari APK overlay / pek ikon itu sendiri). */
final class IconPreview {
    private IconPreview() { }
    private static final String TAG = "CusRomIconPreview";

    /** Ikon sistem yang wujud dalam ketiga-tiga gaya overlay (sasaran "android"). */
    private static final String[] SYS = {"ic_wifi_signal_4", "ic_qs_bluetooth", "ic_qs_dnd", "ic_qs_flashlight", "ic_qs_auto_rotate", "ic_qs_airplane"};

    static List<Drawable> system(Context c, String style) {
        List<Drawable> out = new ArrayList<>();
        try {
            Resources r;
            String pkg;
            if (style == null) { r = Resources.getSystem(); pkg = "android"; }
            else { pkg = ThemeActivity.iconPkg(style, "android"); r = c.getPackageManager().getResourcesForApplication(pkg); }
            for (String n : SYS) {
                int id = r.getIdentifier(n, "drawable", pkg);
                if (id != 0) try { out.add(r.getDrawable(id, null)); } catch (Exception ignored) { }
            }
        } catch (Exception e) { Log.w(TAG, "system " + style, e); }
        return out;
    }

    /** App boleh dilancar (susunan pelancar) — untuk pratonton ikon app pengguna sendiri. */
    private static List<ComponentName> launchables(Context c) {
        List<ComponentName> out = new ArrayList<>();
        List<ResolveInfo> l = c.getPackageManager().queryIntentActivities(
                new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0);
        for (ResolveInfo ri : l) out.add(new ComponentName(ri.activityInfo.packageName, ri.activityInfo.name));
        return out;
    }

    /** Ikon bertema (grayscale_icon_map overlay) untuk app yang terpasang. */
    /** Hasil dicache per pek: appfilter/peta ikon beribu entri, jangan hurai setiap onResume. */
    private static final Map<String, List<Drawable>> CACHE = new HashMap<>();

    static List<Drawable> themed(Context c, String overlayPkg, int max) {
        List<Drawable> hit = CACHE.get("t:" + overlayPkg);
        if (hit != null) return hit;
        List<Drawable> out = new ArrayList<>();
        CACHE.put("t:" + overlayPkg, out);
        try {
            Resources r = c.getPackageManager().getResourcesForApplication(overlayPkg);
            int xid = r.getIdentifier("grayscale_icon_map", "xml", overlayPkg);
            if (xid == 0) return out;
            Map<String, Integer> map = new HashMap<>();
            try (XmlResourceParser x = r.getXml(xid)) {
                for (int t = x.getEventType(); t != XmlResourceParser.END_DOCUMENT; t = x.next()) {
                    if (t != XmlResourceParser.START_TAG || !"icon".equals(x.getName())) continue;
                    String p = x.getAttributeValue(null, "package");
                    int d = x.getAttributeResourceValue(null, "drawable", 0);
                    if (p != null && d != 0) map.put(p, d);
                }
            }
            for (ComponentName cn : launchables(c)) {
                Integer d = map.get(cn.getPackageName());
                if (d == null) continue;
                try { out.add(r.getDrawable(d, null)); } catch (Exception ignored) { }
                if (out.size() >= max) break;
            }
        } catch (Exception e) { Log.w(TAG, "themed " + overlayPkg, e); }
        return out;
    }

    /** Pek ikon luar (terpasang/import): ikon untuk app pengguna. */
    static List<Drawable> pack(Context c, IconPacks.Pack p, int max) {
        String key = "p:" + p.pkg + ":" + (p.file == null ? 0 : p.file.lastModified());
        List<Drawable> hit = CACHE.get(key);
        if (hit != null) return hit;
        List<Drawable> out = new ArrayList<>();
        CACHE.put(key, out);
        try {
            Resources r = IconPacks.resources(c, p);
            Map<String, String> m = IconPacks.parse(r, p.pkg);
            for (ComponentName cn : launchables(c)) {
                String dr = m.get(cn.getPackageName() + "/" + cn.getClassName());
                if (dr == null) dr = m.get(cn.getPackageName());
                if (dr == null) continue;
                int id = r.getIdentifier(dr, "drawable", p.pkg);
                if (id == 0) id = r.getIdentifier(dr, "mipmap", p.pkg);
                if (id == 0) continue;
                try { out.add(r.getDrawable(id, null)); } catch (Exception ignored) { }
                if (out.size() >= max) break;
            }
        } catch (Exception e) { Log.w(TAG, "pack " + p.pkg, e); }
        return out;
    }

    /** Ikon asal app (pilihan "Lalai"). */
    static List<Drawable> original(Context c, int max) {
        List<Drawable> out = new ArrayList<>();
        PackageManager pm = c.getPackageManager();
        for (ComponentName cn : launchables(c)) {
            try { out.add(pm.getActivityIcon(cn)); } catch (Exception ignored) { }
            if (out.size() >= max) break;
        }
        return out;
    }

    /**
     * Letak jalur pratonton di bawah tajuk baris pilihan.
     * mode 0 = ikon sistem (tint), 1 = ikon bertema (bulatan aksen), 2 = ikon penuh warna.
     */
    static void attach(Ui.Row r, List<Drawable> icons, int mode) {
        if (icons.isEmpty()) return;
        Context c = r.view.getContext();
        Ui.Pal p = Ui.pal(c);
        LinearLayout strip = new LinearLayout(c);
        strip.setPadding(0, Ui.dp(c, 10), 0, Ui.dp(c, 2));
        int size = Ui.dp(c, mode == 0 ? 24 : 36);
        for (Drawable d : icons) {
            ImageView iv = new ImageView(c);
            Drawable.ConstantState cs = d.getConstantState();
            iv.setImageDrawable(cs != null ? cs.newDrawable(c.getResources()).mutate() : d);
            if (mode == 0) iv.setImageTintList(ColorStateList.valueOf(p.onSurface));
            if (mode == 1) {
                GradientDrawable bg = new GradientDrawable();
                bg.setShape(GradientDrawable.OVAL);
                bg.setColor(p.primaryC);
                iv.setBackground(bg);
                int pad = Ui.dp(c, 7);
                iv.setPadding(pad, pad, pad, pad);
                iv.setImageTintList(ColorStateList.valueOf(p.onPrimaryC));
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size, size);
            lp.rightMargin = Ui.dp(c, mode == 0 ? 14 : 8);
            strip.addView(iv, lp);
        }
        LinearLayout txt = (LinearLayout) r.title.getParent();
        txt.addView(strip);
    }
}
