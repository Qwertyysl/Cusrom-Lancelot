package my.cusrom.assistant.lock;

import android.app.WallpaperManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.Display;
import java.io.File;
import java.io.FileOutputStream;
import my.cusrom.kunci.Jam;

/**
 * Skrin kunci yang disimpan. Kertas dinding dan subjek dibuat daripada gambar dan kedudukan yang sama, jadi
 * subjek jatuh tepat di atas dirinya. Jika kertas dinding skrin kunci kemudian ditukar dari tempat lain, subjek
 * tidak dihantar lagi (jam kekal).
 */
public final class KunciStore {
    /** Settings.Global: 0 = skrin kunci Android; selain itu nombor versi yang naik pada setiap perubahan. */
    public static final String KEY = "cusrom_lock";

    static final int KUNCI = 0, DUA = 1, UTAMA = 2;

    private KunciStore() { }

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("skrin_kunci", 0); }
    private static File file(Context c) { return new File(c.getFilesDir(), "subjek.webp"); }

    public static boolean on(Context c) { return Settings.Global.getInt(c.getContentResolver(), KEY, 0) > 0; }

    static void setOn(Context c, boolean on) {
        int v = on ? (int) (System.currentTimeMillis() / 1000 & 0x7FFFFFFF) : 0;
        Settings.Global.putInt(c.getContentResolver(), "cusrom_lock_try", 0);
        Settings.Global.putInt(c.getContentResolver(), KEY, v);
    }

    /** Saiz skrin potret sebenar. */
    public static int[] screen(Context c) {
        DisplayMetrics m = new DisplayMetrics();
        c.getSystemService(android.hardware.display.DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(m);
        return new int[] {Math.min(m.widthPixels, m.heightPixels), Math.max(m.widthPixels, m.heightPixels)};
    }

    /** Sistem membesarkan kertas dinding sebanyak ini dari tengah skrin. */
    static float zoom() {
        Resources r = Resources.getSystem();
        int id = r.getIdentifier("config_wallpaperMaxScale", "dimen", "android");
        try { return id == 0 ? 1f : Math.max(1f, r.getFloat(id)); } catch (RuntimeException e) { return 1f; }
    }

    static Jam jam(Context c) {
        SharedPreferences p = prefs(c);
        if (!p.contains("susun")) return null;
        Bundle b = new Bundle();
        for (String k : new String[] {"susun", "fon", "tebal", "warna"}) b.putInt(k, p.getInt(k, 0));
        for (String k : new String[] {"saiz", "x", "atas"}) b.putFloat(k, p.getFloat(k, 0));
        b.putBoolean("tarikh", p.getBoolean("tarikh", true));
        return Jam.dari(b);
    }

    private static void simpan(SharedPreferences.Editor e, Jam j) {
        e.putInt("susun", j.susun).putInt("fon", j.fon).putInt("tebal", j.tebal).putInt("warna", j.warna)
                .putFloat("saiz", j.saiz).putFloat("x", j.x).putFloat("atas", j.atas).putBoolean("tarikh", j.tarikh);
    }

    /** SystemUI ROM ini boleh melukis jam kita (ditulis oleh ScrimKunciView). */
    static boolean boleh(Context c) { return Settings.Global.getInt(c.getContentResolver(), "cusrom_lock_capable", 0) == 1; }

    /**
     * Pasang kertas dinding skrin kunci dan subjeknya. `at`: piksel gambar -> piksel skrin seperti yang dilihat.
     * `mask` null = tanpa subjek; `utama` = gambar yang sama untuk skrin utama juga.
     */
    static void apply(Context c, Bitmap photo, Bitmap mask, Matrix at, Jam jam, ColorFilter penapis, int ke) throws Exception {
        int[] s = screen(c);
        Paint p = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
        p.setColorFilter(penapis);
        Bitmap out = Bitmap.createBitmap(s[0], s[1], Bitmap.Config.ARGB_8888);
        Matrix m = new Matrix(at);
        float z = 1 / zoom();
        m.postScale(z, z, s[0] / 2f, s[1] / 2f);
        new Canvas(out).drawBitmap(photo, m, p);
        WallpaperManager wm = WallpaperManager.getInstance(c);
        // dua panggilan: skrin kunci mesti ada nombor kertas dindingnya sendiri
        if (ke != KUNCI && wm.setBitmap(out, null, true, WallpaperManager.FLAG_SYSTEM) == 0) throw new IllegalStateException("skrin utama ditolak");
        if (ke == UTAMA) { out.recycle(); return; }          // jam dan gambar skrin kunci tidak disentuh
        int id = wm.setBitmap(out, null, false, WallpaperManager.FLAG_LOCK);
        if (id == 0) throw new IllegalStateException("kertas dinding ditolak");
        SharedPreferences.Editor e = prefs(c).edit().putInt("wall", id).remove("box");
        simpan(e, jam);
        file(c).delete();
        if (mask != null) {
            Bitmap cut = Subjek.cut(photo, mask, null);
            // jam tidak pernah melepasi 86% skrin, jadi bahagian bawah tidak perlu disimpan
            Bitmap scr = Bitmap.createBitmap(s[0], Math.round(s[1] * 0.9f), Bitmap.Config.ARGB_8888);
            new Canvas(scr).drawBitmap(cut, at, p);
            cut.recycle();
            Rect b = bounds(scr);
            if (b != null) {
                Bitmap crop = Bitmap.createBitmap(scr, b.left, b.top, b.width(), b.height());
                File t = new File(file(c).getPath() + ".baru");
                try (FileOutputStream os = new FileOutputStream(t)) { crop.compress(Bitmap.CompressFormat.WEBP_LOSSLESS, 30, os); }
                if (t.renameTo(file(c))) e.putString("box", b.flattenToString());
            }
            scr.recycle();
        }
        e.commit();
        out.recycle();
        setOn(c, true);
    }

    /** Kotak piksel yang tidak lut sinar; null jika kosong. */
    private static Rect bounds(Bitmap b) {
        int w = b.getWidth(), h = b.getHeight(), l = w, t = -1, r = -1, d = -1;
        int[] row = new int[w];
        for (int y = 0; y < h; y++) {
            b.getPixels(row, 0, w, 0, y, w, 1);
            for (int x = 0; x < w; x++) if (row[x] >>> 24 > 8) {
                if (t < 0) t = y;
                d = y;
                if (x < l) l = x;
                if (x > r) r = x;
            }
        }
        return t < 0 ? null : new Rect(l, t, r + 1, d + 1);
    }

    /** Untuk SystemUI (melalui KunciProvider): rupa jam dan fail subjek. */
    static Bundle data(Context c) {
        SharedPreferences p = prefs(c);
        Bundle out = new Bundle();
        Jam j = jam(c);
        out.putBundle("jam", (j == null ? Jam.siap(0) : j).ke());
        try {
            Rect b = Rect.unflattenFromString(p.getString("box", ""));
            int id = WallpaperManager.getInstance(c).getWallpaperId(WallpaperManager.FLAG_LOCK);
            if (b != null && id > 0 && id == p.getInt("wall", -1)) {
                out.putParcelable("subject", ParcelFileDescriptor.open(file(c), ParcelFileDescriptor.MODE_READ_ONLY));
                out.putParcelable("box", b);
                out.putIntArray("screen", screen(c));
            }
        } catch (Exception e) {
            Log.w("CusRomKunci", "data", e);
        }
        return out;
    }
}
