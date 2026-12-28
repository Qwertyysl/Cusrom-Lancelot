package my.cusrom.launcher;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.BlendMode;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;
import android.util.Log;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;
import org.xmlpull.v1.XmlPullParserFactory;

/**
 * Pek ikon: app pek ikon biasa (appfilter.xml, format ADW/Nova), atau set ikon garis dalam ROM (Lawnicons, Arcticons) yang
 * diwarnakan mengikut tema. Dipakai pada thread ikon sahaja.
 */
final class Pek {
    private static final String TAG = "CusRomLancar", GARIS = "my.cusrom.overlay.themed.";
    private static final String[][] DALAM = {{GARIS + "lawnicons", "Lawnicons"}, {GARIS + "arcticons", "Arcticons"}};
    private static final String[] NIAT = {"org.adw.launcher.THEMES", "com.novalauncher.THEME", "com.gau.go.launcherex.theme",
        "com.teslacoilsw.launcher.THEME", "com.anddoes.launcher.THEME"};

    final String id;
    final boolean garis;
    private final Resources r;
    private final Map<String, String> nama = new HashMap<>();       // "pakej/kelas" atau "pakej" -> drawable
    private final Map<String, Integer> no = new HashMap<>();        // set garis: pakej -> drawable
    private final List<String> belakang = new ArrayList<>();
    private String topeng, atas;
    private float skala = 1;

    /** {id, nama}; "" = ikon asal app. */
    static List<String[]> semua(Context c) {
        PackageManager pm = c.getPackageManager();
        Map<String, String> o = new LinkedHashMap<>();
        o.put("", c.getString(R.string.t_pek_asal));
        for (String[] d : DALAM) try { pm.getPackageInfo(d[0], 0); o.put(d[0], d[1]); } catch (PackageManager.NameNotFoundException e) { Log.d(TAG, "tiada " + d[1]); }
        for (String n : NIAT) for (ResolveInfo i : pm.queryIntentActivities(new Intent(n), 0)) o.putIfAbsent(i.activityInfo.packageName, String.valueOf(i.activityInfo.applicationInfo.loadLabel(pm)));
        List<String[]> l = new ArrayList<>();
        o.forEach((k, v) -> l.add(new String[]{k, v}));
        return l;
    }

    static String lalai(Context c) {
        try { c.getPackageManager().getPackageInfo(DALAM[0][0], 0); return DALAM[0][0]; } catch (PackageManager.NameNotFoundException e) { return ""; }
    }

    /** null = ikon asal, atau pek itu sudah dibuang atau rosak. */
    static Pek buka(Context c, String id) {
        if (id.isEmpty()) return null;
        try {
            Pek p = new Pek(c, id);
            Log.i(TAG, "pek " + id + ": " + (p.garis ? p.no.size() : p.nama.size()) + " ikon");
            return p.no.isEmpty() && p.nama.isEmpty() ? null : p;
        } catch (PackageManager.NameNotFoundException | IOException | XmlPullParserException | RuntimeException e) { Log.w(TAG, "pek " + id, e); return null; }
    }

    private Pek(Context c, String id) throws PackageManager.NameNotFoundException, IOException, XmlPullParserException {
        this.id = id;
        garis = id.startsWith(GARIS);
        r = c.getPackageManager().getResourcesForApplication(id);
        int x = r.getIdentifier(garis ? "grayscale_icon_map" : "appfilter", "xml", id);
        if (x != 0) { try (android.content.res.XmlResourceParser p = r.getXml(x)) { baca(p); } return; }
        try (InputStream in = r.getAssets().open("appfilter.xml")) {
            XmlPullParser p = XmlPullParserFactory.newInstance().newPullParser();
            p.setInput(in, null);
            baca(p);
        }
    }

    private void baca(XmlPullParser p) throws IOException, XmlPullParserException {
        for (int e = p.getEventType(); e != XmlPullParser.END_DOCUMENT; e = p.next()) {
            if (e != XmlPullParser.START_TAG) continue;
            String t = p.getName(), d = p.getAttributeValue(null, "drawable");
            if (garis) {
                String k = p.getAttributeValue(null, "package");
                int n = k == null ? 0 : ((android.util.AttributeSet) p).getAttributeResourceValue(null, "drawable", 0);
                if (n != 0) no.put(k, n);
                continue;
            }
            switch (t) {
                case "item": {
                    String k = p.getAttributeValue(null, "component");
                    if (k == null || d == null || !k.startsWith("ComponentInfo{") || !k.endsWith("}")) break;
                    ComponentName n = ComponentName.unflattenFromString(k.substring(14, k.length() - 1));
                    if (n == null) break;
                    nama.putIfAbsent(n.getPackageName() + "/" + n.getClassName(), d);
                    nama.putIfAbsent(n.getPackageName(), d);
                    break;
                }
                case "iconback": for (int i = 0; i < p.getAttributeCount(); i++) if (p.getAttributeName(i).startsWith("img")) belakang.add(p.getAttributeValue(i)); break;
                case "iconmask": topeng = satu(p); break;
                case "iconupon": atas = satu(p); break;
                case "scale": try { skala = Math.max(0.3f, Math.min(1.5f, Float.parseFloat(p.getAttributeValue(null, "factor")))); } catch (NumberFormatException | NullPointerException x) { skala = 1; } break;
                default:
            }
        }
    }
    private static String satu(XmlPullParser p) { return p.getAttributeCount() > 0 ? p.getAttributeValue(0) : null; }

    private Drawable lukisan(String n) {
        if (n == null) return null;
        int i = r.getIdentifier(n, "drawable", id);
        if (i == 0) i = r.getIdentifier(n, "mipmap", id);
        try { return i == 0 ? null : r.getDrawable(i, null); } catch (Resources.NotFoundException e) { return null; }
    }

    Drawable ikon(ComponentName c) {
        if (garis) {
            Integer n = no.get(c.getPackageName());
            try { return n == null ? null : r.getDrawable(n, null); } catch (Resources.NotFoundException e) { return null; }
        }
        Drawable d = lukisan(nama.get(c.getPackageName() + "/" + c.getClassName()));
        return d != null ? d : lukisan(nama.get(c.getPackageName()));
    }

    /** App yang tiada dalam pek: ikon asalnya di atas plat pek itu. null jika pek tidak menyediakan plat. */
    Bitmap plat(Drawable d, ComponentName c, int n) {
        if (belakang.isEmpty()) return null;
        Drawable b = lukisan(belakang.get(Math.floorMod(c.getPackageName().hashCode(), belakang.size())));
        if (b == null) return null;
        Bitmap isi = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888), o = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888);
        Canvas k = new Canvas(isi);
        int m = Math.round(n * (1 - skala) / 2);
        d.setBounds(m, m, n - m, n - m);
        d.draw(k);
        Drawable t = lukisan(topeng);
        if (t != null) {
            Paint p = new Paint();
            p.setBlendMode(BlendMode.DST_OUT);
            k.saveLayer(0, 0, n, n, p);
            t.setBounds(0, 0, n, n);
            t.draw(k);
            k.restore();
        }
        k = new Canvas(o);
        b.setBounds(0, 0, n, n);
        b.draw(k);
        k.drawBitmap(isi, 0, 0, null);
        isi.recycle();
        Drawable u = lukisan(atas);
        if (u != null) { u.setBounds(0, 0, n, n); u.draw(k); }
        return o;
    }
}
