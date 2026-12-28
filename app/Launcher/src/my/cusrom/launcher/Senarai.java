package my.cusrom.launcher;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.LauncherActivityInfo;
import android.content.pm.LauncherApps;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.UserHandle;
import android.os.UserManager;
import android.provider.AlarmClock;
import android.provider.MediaStore;
import android.provider.Settings;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Satu bacaan senarai app: kedudukan dalam `apps` sama dengan indeks app dalam enjin. */
final class Senarai {
    final List<LauncherActivityInfo> apps = new ArrayList<>();
    final List<String> kunci = new ArrayList<>(), nama = new ArrayList<>();
    final Map<String, Integer> ke = new HashMap<>();
    /** Empat app biasa, untuk contoh pek ikon. */
    final int[] contoh = {-1, -1, -1, -1};
    final String rekod;

    Senarai(Context c) {
        LauncherApps la = c.getSystemService(LauncherApps.class);
        UserManager um = c.getSystemService(UserManager.class);
        Map<String, Integer> peranan = peranan(c.getPackageManager());
        StringBuilder o = new StringBuilder();
        for (UserHandle u : la.getProfiles()) {
            long siri = um.getSerialNumberForUser(u);
            for (LauncherActivityInfo a : la.getActivityList(null, u)) {
                ComponentName n = a.getComponentName();
                if (n.getPackageName().equals(c.getPackageName())) continue;
                String k = n.flattenToString() + "#" + siri, t = String.valueOf(a.getLabel()).replaceAll("[\\t\\r\\n]+", " ");
                Integer p = siri == um.getSerialNumberForUser(android.os.Process.myUserHandle()) ? peranan.remove(n.getPackageName()) : null;
                ke.put(k, apps.size());
                int s = p == null ? -1 : java.util.Arrays.asList(1, 3, 4, 15).indexOf(p);
                if (s >= 0) contoh[s] = apps.size();
                apps.add(a); kunci.add(k); nama.add(t);
                o.append(k).append('\t').append(t).append('\t').append(p == null ? 0 : p).append('\t').append(kumpulan(a.getApplicationInfo(), p)).append('\n');
            }
        }
        rekod = o.toString();
    }

    /** Peranan 1..16 dalam susunan lalai (susun.rs): telefon, mesej, pelayar, kamera, galeri, muzik, fail, jam, kalendar, kalkulator, cuaca, peta, nota, e-mel, tetapan, gedung. */
    private static Map<String, Integer> peranan(PackageManager pm) {
        String cat = "android.intent.category.APP_";
        Intent[] q = { new Intent(Intent.ACTION_DIAL), new Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")), new Intent(Intent.ACTION_VIEW, Uri.parse("http://example.com")).addCategory(Intent.CATEGORY_BROWSABLE),
                new Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA), app(cat + "GALLERY"), app(cat + "MUSIC"), app(cat + "FILES"), new Intent(AlarmClock.ACTION_SHOW_ALARMS), app(cat + "CALENDAR"),
                app(cat + "CALCULATOR"), app(cat + "WEATHER"), app(cat + "MAPS"), new Intent("android.intent.action.CREATE_NOTE"), app(cat + "EMAIL"), new Intent(Settings.ACTION_SETTINGS), app(cat + "MARKET") };
        Map<String, Integer> m = new HashMap<>();
        for (int i = 0; i < q.length; i++) {
            ActivityInfo a = null;
            ResolveInfo r = pm.resolveActivity(q[i], PackageManager.MATCH_DEFAULT_ONLY);
            if (r != null && !"android".equals(r.activityInfo.packageName)) a = r.activityInfo;
            else {   // beberapa pilihan tanpa lalai: ambil app sistem yang pertama
                List<ResolveInfo> l = pm.queryIntentActivities(q[i], 0);
                for (ResolveInfo x : l) if ((x.activityInfo.applicationInfo.flags & ApplicationInfo.FLAG_SYSTEM) != 0) { a = x.activityInfo; break; }
                if (a == null && !l.isEmpty()) a = l.get(0).activityInfo;
            }
            if (a != null) m.putIfAbsent(a.packageName, i + 1);
        }
        return m;
    }
    private static Intent app(String cat) { return new Intent(Intent.ACTION_MAIN).addCategory(cat); }

    /** 1 sosial, 2 kerja, 3 media, 4 permainan, 5 alat */
    private static int kumpulan(ApplicationInfo a, Integer p) {
        if ((a.flags & ApplicationInfo.FLAG_IS_GAME) != 0) return 4;
        switch (a.category) {
            case ApplicationInfo.CATEGORY_GAME: return 4;
            case ApplicationInfo.CATEGORY_SOCIAL: case ApplicationInfo.CATEGORY_NEWS: return 1;
            case ApplicationInfo.CATEGORY_PRODUCTIVITY: case ApplicationInfo.CATEGORY_MAPS: return 2;
            case ApplicationInfo.CATEGORY_AUDIO: case ApplicationInfo.CATEGORY_VIDEO: case ApplicationInfo.CATEGORY_IMAGE: return 3;
            default:
        }
        if (p != null) switch (p) {
            case 1: case 2: return 1;
            case 3: case 7: case 9: case 12: case 13: case 14: return 2;
            case 4: case 5: case 6: return 3;
            default: return 5;
        }
        return 5;
    }

    /** Ikon n x n dalam bentuk pilihan. Berjalan pada thread latar; Rust memotong tepinya. */
    static Bitmap ikon(LauncherActivityInfo a, int n, int bentuk, boolean tema, int latar, int isi, Pek pek) {
        Drawable d = pek == null ? null : pek.ikon(a.getComponentName());
        if (d != null && !pek.garis && !(d instanceof AdaptiveIconDrawable)) {   // bentuknya sudah ditentukan oleh pek
            Bitmap b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888);
            lukis(d, new Canvas(b), 0, n);
            return keras(b);
        }
        if (d != null && pek.garis) {
            Bitmap b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(b);
            c.drawColor(latar);
            d = d.mutate();
            d.setTint(isi);
            int m = Math.round(n * 0.22f);
            lukis(d, c, m, n - m);
            Rs.ikon(b, bentuk);
            return keras(b);
        }
        if (d == null) {
            try { d = a.getIcon(0); } catch (RuntimeException e) { d = null; }
            if (d == null) return null;
            if (pek != null && pek.garis) tema = true;   // tiada dalam set: ikon asalnya diwarnakan supaya sepadan
            else if (pek != null) {
                Bitmap b = pek.plat(d, a.getComponentName(), n);
                if (b != null) return keras(b);
            }
        }
        Bitmap b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        if (d instanceof AdaptiveIconDrawable) {
            AdaptiveIconDrawable k = (AdaptiveIconDrawable) d;
            int lebih = Math.round(n * AdaptiveIconDrawable.getExtraInsetFraction());
            Drawable mono = tema ? k.getMonochrome() : null;
            if (mono != null) {
                c.drawColor(latar);
                mono = mono.mutate();
                mono.setTint(isi);
                lukis(mono, c, -lebih, n + lebih);
            } else {
                c.drawColor(0xFFFFFFFF);
                ColorFilter f = tema ? duaWarna(latar, isi) : null;
                for (Drawable l : new Drawable[]{k.getBackground(), k.getForeground()}) if (l != null) {
                    if (f != null) { l = l.mutate(); l.setColorFilter(f); }
                    lukis(l, c, -lebih, n + lebih);
                }
            }
        } else {
            lukis(d, c, 0, n);
            int plat = tema ? latar : Rs.plat(b);
            c.drawColor(plat);
            int m = Math.round(n * 0.16f);
            if (tema) { d = d.mutate(); d.setColorFilter(duaWarna(latar, isi)); }
            lukis(d, c, m, n - m);
        }
        Rs.ikon(b, bentuk);
        return keras(b);
    }
    private static Bitmap keras(Bitmap b) {
        Bitmap h = b.copy(Bitmap.Config.HARDWARE, false);
        if (h == null) return b;
        b.recycle();
        return h;
    }
    private static void lukis(Drawable d, Canvas c, int a, int b) { d.setBounds(a, a, b, b); d.draw(c); }

    /** Kecerahan asal dipetakan dari `isi` (gelap) ke `latar` (terang), atau sebaliknya. */
    private static ColorFilter duaWarna(int latar, int isi) {
        int g = lum(isi) < lum(latar) ? isi : latar, t = g == isi ? latar : isi;
        float[] m = new float[20];
        for (int i = 0; i < 3; i++) {
            float a = g >> (16 - 8 * i) & 255, k = ((t >> (16 - 8 * i) & 255) - a) / 255f;
            m[i * 5] = 0.299f * k; m[i * 5 + 1] = 0.587f * k; m[i * 5 + 2] = 0.114f * k; m[i * 5 + 4] = a;
        }
        m[18] = 1;
        return new ColorMatrixColorFilter(new ColorMatrix(m));
    }
    private static int lum(int c) { return (c >> 16 & 255) * 3 + (c >> 8 & 255) * 6 + (c & 255); }
}
