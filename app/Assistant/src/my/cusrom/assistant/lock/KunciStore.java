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
import my.cusrom.kunci.Wijet;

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

    static Wijet.Pilihan wijet(Context c) {
        Bundle b = new Bundle();
        for (String k : new String[] {"bulat", "kad", "nota"}) if (prefs(c).contains("w_" + k)) b.putString(k, prefs(c).getString("w_" + k, ""));
        return Wijet.Pilihan.dari(b);
    }

    /** Berkuat kuasa terus: tidak perlu memasang kertas dinding semula. */
    static void simpan(Context c, Wijet.Pilihan w) {
        Bundle b = w.ke();
        prefs(c).edit().putString("w_bulat", b.getString("bulat")).putString("w_kad", b.getString("kad")).putString("w_nota", b.getString("nota")).commit();
        if (on(c)) setOn(c, true);
    }

    /** Yang tidak boleh dibaca oleh SystemUI sendiri: acara kalendar dalam 24 jam dan iklan disekat hari ini. */
    static Bundle dataWijet(Context c) {
        Bundle b = new Bundle();
        long[][] s = my.cusrom.assistant.dns.Dns.days(c, 1);
        if (s[0][0] > 0) b.putLong("sekat", s[0][1]);
        if (c.checkSelfPermission(android.Manifest.permission.READ_CALENDAR) != android.content.pm.PackageManager.PERMISSION_GRANTED) return b;
        long kini = System.currentTimeMillis();
        android.net.Uri u = android.provider.CalendarContract.Instances.CONTENT_URI.buildUpon().appendPath(String.valueOf(kini)).appendPath(String.valueOf(kini + 86_400_000L)).build();
        // acara bermasa didahulukan daripada yang sepanjang hari
        try (android.database.Cursor q = c.getContentResolver().query(u, new String[] {"title", "begin", "end", "allDay"},
                "visible = 1 AND selfAttendeeStatus != 2 AND end > ?", new String[] {String.valueOf(kini)}, "allDay, begin")) {
            if (q != null && q.moveToFirst()) {
                b.putString("acara", q.getString(0));
                b.putLong("acara_mula", q.getLong(1));
                b.putLong("acara_tamat", q.getLong(2));
                b.putBoolean("acara_hari", q.getInt(3) == 1);
            }
        } catch (RuntimeException e) { Log.w("CusRomKunci", "kalendar", e); }
        return b;
    }

    /** "minta": sediakan nombor widget dan halaman tetapannya; "lupa": pulangkan nombor itu. Dibaca oleh ScrimKunciView. */
    static void mintaTetap(Context c, String apa, String k) {
        Settings.Global.putString(c.getContentResolver(), "cusrom_lock_cfg", apa + "\n" + k + "\n" + android.os.SystemClock.elapsedRealtimeNanos());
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
        e.remove("kabur").commit();
        try { kabur(c, id, out); } catch (Exception x) { Log.w("CusRomKunci", "kabur", x); }
        setOn(c, true);
    }

    private static final int KECIL = 4;
    private static File kabur(Context c, boolean objek) { return new File(c.getFilesDir(), objek ? "kabur-objek.webp" : "kabur-latar.webp"); }

    /**
     * Salinan 1/4 yang sudah kabur bagi kertas dinding skrin kunci dan subjeknya, untuk dipudarkan masuk bila kad notifikasi
     * naik. `w`: gambar yang baru dipasang (dikitar semula di sini), null = baca daripada sistem. Dikira sekali bagi setiap kertas dinding, termasuk yang tidak dipasang dari editor kita (tanpa subjek).
     */
    private static synchronized void kabur(Context c, int id, Bitmap w) throws Exception {
        SharedPreferences p = prefs(c);
        int[] s = screen(c);
        String kunci = id + " " + s[0] + "x" + s[1];
        if (kunci.equals(p.getString("kabur", null))) return;
        kabur(c, false).delete();
        kabur(c, true).delete();
        WallpaperManager wm = WallpaperManager.getInstance(c);
        for (int f : new int[] {WallpaperManager.FLAG_LOCK, WallpaperManager.FLAG_SYSTEM}) {
            if (w != null || wm.getWallpaperInfo(f) != null) break;                                       // kertas dinding hidup
            try (ParcelFileDescriptor q = wm.getWallpaperFile(f)) {
                android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
                o.inSampleSize = 2;
                if (q != null) w = android.graphics.BitmapFactory.decodeFileDescriptor(q.getFileDescriptor(), null, o);
            }
            if (w != null) break;
        }
        Paint cat = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
        int kw = s[0] / KECIL, kh = s[1] / KECIL;
        if (w != null) {
            Bitmap b = Bitmap.createBitmap(kw, kh, Bitmap.Config.ARGB_8888);
            float z = Math.max(kw / (float) w.getWidth(), kh / (float) w.getHeight()) * zoom();
            Matrix m = new Matrix();
            m.setScale(z, z);
            m.postTranslate((kw - w.getWidth() * z) / 2, (kh - w.getHeight() * z) / 2);
            new Canvas(b).drawBitmap(w, m, cat);
            w.recycle();
            simpan(b, kabur(c, false));
            Rect k = Rect.unflattenFromString(p.getString("box", ""));
            Bitmap cut = k == null || id != p.getInt("wall", -1) ? null : android.graphics.BitmapFactory.decodeFile(file(c).getPath());
            if (cut != null) {
                Bitmap o = Bitmap.createBitmap(kw, kh, Bitmap.Config.ARGB_8888);
                Canvas v = new Canvas(o);
                v.scale(1f / KECIL, 1f / KECIL);
                v.drawBitmap(cut, k.left, k.top, cat);
                cut.recycle();
                simpan(o, kabur(c, true));
            }
        }
        p.edit().putString("kabur", kunci).commit();
    }

    private static void simpan(Bitmap b, File f) throws java.io.IOException {
        if (Subjek.kaburkan(b, 2)) try (FileOutputStream os = new FileOutputStream(f)) { b.compress(Bitmap.CompressFormat.WEBP_LOSSLESS, 30, os); }
        b.recycle();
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
        out.putBundle("wijet", wijet(c).ke());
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
        try {
            WallpaperManager wm = WallpaperManager.getInstance(c);
            int id = wm.getWallpaperId(WallpaperManager.FLAG_LOCK);
            kabur(c, id > 0 ? id : wm.getWallpaperId(WallpaperManager.FLAG_SYSTEM), null);
            for (boolean o : new boolean[] {false, true}) if (kabur(c, o).length() > 0)
                out.putParcelable(o ? "kabur_objek" : "kabur_latar", ParcelFileDescriptor.open(kabur(c, o), ParcelFileDescriptor.MODE_READ_ONLY));
        } catch (Exception e) {
            Log.w("CusRomKunci", "kabur", e);
        }
        return out;
    }
}
