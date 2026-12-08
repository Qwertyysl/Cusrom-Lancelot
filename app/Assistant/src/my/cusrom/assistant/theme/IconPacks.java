package my.cusrom.assistant.theme;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Resources;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.util.Log;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserFactory;

/**
 * Pek ikon luar (format ADW/Nova: appfilter.xml) untuk permukaan yang dilukis CusRom sendiri
 * (menu Mula & bar tugas Mod PC). Sumber: app pek ikon yang dipasang, atau fail APK yang
 * diimport (disalin ke files/iconpacks, dibaca terus tanpa dipasang).
 * Pelancar Trebuchet tidak menyokong pek ikon — ia hanya guna ikon bertema (ThemedIcons).
 */
public final class IconPacks {
    private static final String TAG = "CusRomIconPack";
    private static final String[] ACTIONS = {
        "org.adw.launcher.THEMES", "com.novalauncher.THEME", "com.gau.go.launcherex.theme",
        "com.teslacoilsw.launcher.THEME", "com.anddoes.launcher.THEME",
    };
    private static final String PREF = "iconpack", KEY = "pkg";

    /** Satu pek: pakej, label, fail APK import (null jika dipasang). */
    public static final class Pack {
        public final String pkg, label;
        public final File file;
        Pack(String pkg, String label, File file) { this.pkg = pkg; this.label = label; this.file = file; }
    }

    private static Pack sLoadedFor;
    private static Resources sRes;
    private static Map<String, String> sMap; // "pkg/cls" atau "pkg" -> nama drawable
    private static final Map<String, Integer> sIds = new HashMap<>();

    private IconPacks() { }

    static File dir(Context c) {
        File d = new File(c.getFilesDir(), "iconpacks");
        d.mkdirs();
        return d;
    }

    /** Semua pek: dipasang dahulu, kemudian yang diimport. */
    public static List<Pack> list(Context c) {
        PackageManager pm = c.getPackageManager();
        Map<String, Pack> out = new LinkedHashMap<>();
        for (String a : ACTIONS) {
            for (ResolveInfo ri : pm.queryIntentActivities(new Intent(a), 0)) {
                String p = ri.activityInfo.packageName;
                if (!out.containsKey(p)) out.put(p, new Pack(p, String.valueOf(ri.loadLabel(pm)), null));
            }
        }
        File[] fs = dir(c).listFiles();
        if (fs != null) for (File f : fs) {
            if (!f.getName().endsWith(".apk")) continue;
            String p = f.getName().substring(0, f.getName().length() - 4);
            if (out.containsKey(p)) continue;
            PackageInfo pi = pm.getPackageArchiveInfo(f.getPath(), 0);
            String label = p;
            if (pi != null && pi.applicationInfo != null) {
                pi.applicationInfo.sourceDir = pi.applicationInfo.publicSourceDir = f.getPath();
                label = String.valueOf(pi.applicationInfo.loadLabel(pm));
            }
            out.put(p, new Pack(p, label, f));
        }
        return new ArrayList<>(out.values());
    }

    public static String selected(Context c) {
        return c.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY, null);
    }

    public static void select(Context c, String pkg) {
        c.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putString(KEY, pkg).apply();
        synchronized (IconPacks.class) { sLoadedFor = null; sRes = null; sMap = null; sIds.clear(); }
        my.cusrom.assistant.pc.shell.Shell.iconsChanged();   // bar tugas & menu Mula guna ikon baharu
    }

    /**
     * Import fail APK pek ikon (SAF). Mesti ada appfilter.xml.
     * @return pakej, atau null jika bukan pek ikon yang sah.
     */
    public static String importApk(Context c, Uri uri) {
        File tmp = new File(dir(c), "import.tmp");
        try (InputStream in = c.getContentResolver().openInputStream(uri);
             OutputStream o = new FileOutputStream(tmp)) {
            byte[] b = new byte[64 * 1024];
            long total = 0;
            for (int n; (n = in.read(b)) > 0; ) {
                total += n;
                if (total > 300L * 1024 * 1024) throw new IllegalStateException("terlalu besar");
                o.write(b, 0, n);
            }
        } catch (Exception e) {
            Log.w(TAG, "import", e);
            tmp.delete();
            return null;
        }
        PackageInfo pi = c.getPackageManager().getPackageArchiveInfo(tmp.getPath(), 0);
        if (pi == null || pi.packageName == null || !pi.packageName.matches("[A-Za-z0-9_.]+")) {
            tmp.delete();
            return null;
        }
        File dst = new File(dir(c), pi.packageName + ".apk");
        if (!tmp.renameTo(dst)) { tmp.delete(); return null; }
        dst.setReadOnly(); // Android 14+: kod/aset dimuat dari fail tulis-boleh ditolak
        try {
            Resources r = resources(c, new Pack(pi.packageName, pi.packageName, dst));
            if (parse(r, pi.packageName).isEmpty()) throw new IllegalStateException("tiada appfilter");
        } catch (Exception e) {
            Log.w(TAG, "bukan pek ikon", e);
            dst.delete();
            return null;
        }
        return pi.packageName;
    }

    public static void remove(Context c, Pack p) {
        if (p.file != null) p.file.delete();
        if (p.pkg.equals(selected(c))) select(c, null);
    }

    static Resources resources(Context c, Pack p) throws Exception {
        PackageManager pm = c.getPackageManager();
        if (p.file == null) return pm.getResourcesForApplication(p.pkg);
        PackageInfo pi = pm.getPackageArchiveInfo(p.file.getPath(), 0);
        ApplicationInfo ai = pi.applicationInfo;
        ai.sourceDir = ai.publicSourceDir = p.file.getPath();
        return pm.getResourcesForApplication(ai);
    }

    /** appfilter: res/xml/appfilter atau assets/appfilter.xml. */
    static Map<String, String> parse(Resources r, String pkg) {
        Map<String, String> m = new HashMap<>();
        XmlPullParser x = null;
        InputStream in = null;
        try {
            int id = r.getIdentifier("appfilter", "xml", pkg);
            if (id != 0) {
                x = r.getXml(id);
            } else {
                in = r.getAssets().open("appfilter.xml");
                x = XmlPullParserFactory.newInstance().newPullParser();
                x.setInput(in, null);
            }
            for (int t = x.getEventType(); t != XmlPullParser.END_DOCUMENT; t = x.next()) {
                if (t != XmlPullParser.START_TAG || !"item".equals(x.getName())) continue;
                String comp = x.getAttributeValue(null, "component");
                String dr = x.getAttributeValue(null, "drawable");
                if (comp == null || dr == null || !comp.startsWith("ComponentInfo{") || !comp.endsWith("}")) continue;
                String cn = comp.substring(14, comp.length() - 1);
                if (!m.containsKey(cn)) m.put(cn, dr);
                int s = cn.indexOf('/');
                if (s > 0 && !m.containsKey(cn.substring(0, s))) m.put(cn.substring(0, s), dr);
            }
        } catch (Exception e) {
            Log.w(TAG, "appfilter " + pkg, e);
        } finally {
            try { if (in != null) in.close(); } catch (Exception ignored) { }
        }
        return m;
    }

    private static synchronized boolean ensure(Context c) {
        String sel = selected(c);
        if (sel == null) return false;
        if (sLoadedFor != null && sLoadedFor.pkg.equals(sel)) return sMap != null;
        for (Pack p : list(c)) {
            if (!p.pkg.equals(sel)) continue;
            sLoadedFor = p;
            try {
                sRes = resources(c, p);
                sMap = parse(sRes, p.pkg);
            } catch (Exception e) {
                Log.w(TAG, "muat " + sel, e);
                sMap = null;
            }
            return sMap != null;
        }
        return false;
    }

    /** Ikon dari pek terpilih untuk komponen ini, atau null (guna ikon asal). */
    public static Drawable icon(Context c, ComponentName cn) {
        if (!ensure(c)) return null;
        String dr;
        synchronized (IconPacks.class) {
            dr = sMap.get(cn.getPackageName() + "/" + cn.getClassName());
            if (dr == null) dr = sMap.get(cn.getPackageName());
            if (dr == null) return null;
            Integer id = sIds.get(dr);
            if (id == null) {
                id = sRes.getIdentifier(dr, "drawable", sLoadedFor.pkg);
                if (id == 0) id = sRes.getIdentifier(dr, "mipmap", sLoadedFor.pkg);
                sIds.put(dr, id);
            }
            if (id == 0) return null;
            try { return sRes.getDrawable(id, null); } catch (Exception e) { return null; }
        }
    }
}
