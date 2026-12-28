package my.cusrom.kunci;

import android.animation.TimeInterpolator;
import android.content.Context;
import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.text.format.DateFormat;
import android.util.Log;
import android.view.View;
import android.view.animation.PathInterpolator;
import java.util.Calendar;
import java.util.Locale;

/**
 * Jam skrin kunci: tarikh, angka, dan objek foto di HADAPAN angka (depth). Editor dalam Assistant dan SystemUI
 * memakai kelas yang sama, jadi yang dilihat semasa memilih ialah yang dipaparkan.
 */
public final class Muka extends View {
    private static final TimeInterpolator LEMBUT = new PathInterpolator(0.16f, 1f, 0.3f, 1f);
    private static final long MASUK = 700, LANGKAH = 45, GULUNG = 480, TUKAR = 380;

    private final Paint pena = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final Paint hari = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final Paint gambar = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Matrix objekDi = new Matrix();
    private final Rect ukur = new Rect();
    private final RectF kotak = new RectF();
    private final AssetManager aset;
    private Jam jam = new Jam();
    private Bitmap objek, latarKabur, objekKabur;
    private float kabur;
    private boolean tepi;
    private final RectF ke = new RectF();
    private String jj = "", mm = "", lamaJ = "", lamaM = "", tarikh = "";
    private boolean tetap, rosak, ringkas;
    private float ringkasY, ringkasT;
    private long masukPada = -9999, gulungPada = -9999, tukarPada = -9999;
    private Typeface huruf, hurufHari;
    private int hurufFon = -1, hurufTebal = -1;

    /** `aset`: aset APK Assistant (fon jam). */
    public Muka(Context c, AssetManager aset) {
        super(c);
        this.aset = aset;
        hari.setTextAlign(Paint.Align.CENTER);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        detik();
    }

    private float dp(float v) { return v * getResources().getDisplayMetrics().density; }

    // ---------------------------------------------------------------- kandungan
    public void jam(Jam j) { jam = j; invalidate(); }

    /** `di`: piksel objek -> piksel paparan ini; null = tanpa depth. */
    public void objek(Bitmap b, Matrix di) {
        objek = b;
        if (di != null) objekDi.set(di);
        invalidate();
    }

    /** Salinan kecil yang sudah kabur, sebesar skrin potret; objek null jika tiada depth. */
    public void salinanKabur(Bitmap latar, Bitmap objek) { latarKabur = latar; objekKabur = objek; invalidate(); }

    /** 0 = kertas dinding asal, 1 = kabur. Jam tidak berubah, dan tetap di belakang objek. */
    public void kabur(float v) { if (v != kabur) { kabur = v; invalidate(); } }

    /** Landskap: jam di sebelah kiri, notifikasi di kanan. */
    public void tepi(boolean ya) { if (ya != tepi) { tepi = ya; invalidate(); } }

    /** Penapis warna foto (pratonton); dalam SystemUI objek sudah siap ditapis. */
    public void penapis(android.graphics.ColorFilter f) { gambar.setColorFilter(f); invalidate(); }

    /** Ada notifikasi: satu baris kecil dalam jalur bermula `y` setinggi `t` piksel; kembali ke rupa penuh dengan pudar. */
    public void ringkas(boolean ya, float y, float t) {
        if (ya) { ringkasY = y; ringkasT = t; }
        if (ya == ringkas) return;
        ringkas = ya;
        tukarPada = SystemClock.uptimeMillis();
        invalidate();
    }

    public void detik() {
        if (tetap) return;
        Calendar k = Calendar.getInstance();
        boolean h24 = DateFormat.is24HourFormat(getContext());
        int h = k.get(Calendar.HOUR_OF_DAY);
        if (!h24) h = (h + 11) % 12 + 1;
        Locale l = getResources().getConfiguration().getLocales().get(0);
        String a = String.format(Locale.ROOT, h24 ? "%02d" : "%d", h), b = String.format(Locale.ROOT, "%02d", k.get(Calendar.MINUTE));
        tarikh = DateFormat.format(DateFormat.getBestDateTimePattern(l, "EEEEdMMMM"), k).toString();
        if (!a.equals(jj) || !b.equals(mm)) {
            if (!jj.isEmpty()) { lamaJ = jj; lamaM = mm; gulungPada = SystemClock.uptimeMillis(); }
            jj = a;
            mm = b;
        }
        invalidate();
    }

    /** Masa tetap untuk pratonton gaya dan ujian. */
    public void tetap(String j, String m) { tetap = true; jj = j; mm = m; invalidate(); }

    public void masuk() { masukPada = SystemClock.uptimeMillis(); invalidate(); }

    /** Kotak angka dan tarikh pada paparan ini, untuk pemegang editor. */
    public RectF kotak() { susun(jam, getWidth(), getHeight(), null, 1f, 1f, false); return kotak; }

    /** Lukisan gagal: pemanggil patut kembali kepada jam Android. */
    public boolean rosak() { return rosak; }

    // ---------------------------------------------------------------- lukisan
    @Override protected void onDraw(Canvas c) {
        if (rosak) return;
        int s = c.save();
        try { lukis(c); } catch (Throwable t) { Log.w("CusRomKunci", "lukis", t); rosak = true; }
        c.restoreToCount(s);
    }

    private void lukis(Canvas c) {
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0 || jj.isEmpty()) return;
        long t = SystemClock.uptimeMillis();
        float p = LEMBUT.getInterpolation(had((t - tukarPada) / (float) TUKAR)), penuh = ringkas ? 1 - p : p;
        if (kabur > 0.004f) {
            if (latarKabur != null) {
                // potret: tepat sebesar skrin; landskap: tengahnya, dibesarkan memenuhi lebar
                float z = Math.max(w / (float) latarKabur.getWidth(), h / (float) latarKabur.getHeight());
                float lw = latarKabur.getWidth() * z / 2, lh = latarKabur.getHeight() * z / 2;
                ke.set(w / 2f - lw, h / 2f - lh, w / 2f + lw, h / 2f + lh);
                gambar.setAlpha(Math.round(255 * had(kabur)));
                c.drawBitmap(latarKabur, null, ke, gambar);
            } else c.drawColor(Math.round(56 * had(kabur)) << 24);
        }
        if (penuh > 0.01f) {
            susun(jam, w, h, c, penuh, 0.92f + 0.08f * penuh, false);
            if (objek != null && !objek.isRecycled()) {
                // objek tajam kekal penuh sehingga salinan kaburnya menutupnya, supaya jam tidak tembus semasa bertukar
                float kb = objekKabur == null || latarKabur == null ? 0 : had(kabur);
                gambar.setAlpha(Math.round(255 * penuh * had(2 - 2 * kb)));
                c.drawBitmap(objek, objekDi, gambar);
                if (kb > 0.004f) {
                    gambar.setAlpha(Math.round(255 * penuh * had(2 * kb)));
                    ke.set(0, 0, w, h);
                    c.drawBitmap(objekKabur, null, ke, gambar);
                }
            }
        }
        if (penuh < 0.99f) susun(jam, w, h, c, 1 - penuh, 1f, true);
        if (t - tukarPada < TUKAR || t - gulungPada < GULUNG || t - masukPada < MASUK + LANGKAH * 4) postInvalidateOnAnimation();
    }

    private static float had(float v) { return Math.max(0f, Math.min(1f, v)); }

    public static Typeface huruf(AssetManager aset, int fon, int tebal) {
        String f = Jam.FON[fon];
        Typeface v = null;
        if (f != null && aset != null) try {
            v = new Typeface.Builder(aset, "jam/" + f).setWeight(tebal).setItalic(false).setFontVariationSettings("'wght' " + tebal).build();
        } catch (RuntimeException e) { Log.w("CusRomKunci", "fon", e); }
        return v != null ? v : Typeface.create(f == null ? Typeface.SERIF : Typeface.DEFAULT, tebal, false);
    }

    private void pena(Jam j, float size) {
        if (hurufFon != j.fon || hurufTebal != j.tebal) {
            huruf = huruf(aset, j.fon, j.tebal);
            hurufHari = Typeface.create(Jam.FON[j.fon] == null ? Typeface.SERIF : Typeface.DEFAULT, 500, false);
            hurufFon = j.fon;
            hurufTebal = j.tebal;
        }
        pena.setTypeface(huruf);
        pena.setTextSize(size);
        hari.setTypeface(hurufHari);
    }

    /** Kira susun atur dan, jika `c` ada, lukis. `kecil`: rupa ringkas ketika ada notifikasi. */
    private void susun(Jam j, float w, float h, Canvas c, float alfa, float zum, boolean kecil) {
        float u = Math.min(w, h);
        boolean dua = !kecil && (j.susun == Jam.DUA || j.susun == Jam.KIRI);
        String a = dua && jj.length() == 1 ? "0" + jj : jj;
        // ukur pada 100 px, kemudian skala: lebar digit sama supaya jam tidak bergerak setiap minit
        pena(j, 100f);
        float dw = 0;
        for (char d = '0'; d <= '9'; d++) dw = Math.max(dw, pena.measureText(String.valueOf(d)));
        float kolon = pena.measureText(":") * 1.1f;
        pena.getTextBounds("0", 0, 1, ukur);
        float tinggi = ukur.height(), lebar = dua ? dw * 2 : dw * (a.length() + 2) + kolon;
        float mahu = kecil ? 0f : (j.susun == Jam.DUA ? 0.62f : j.susun == Jam.KIRI ? 0.46f : j.susun == Jam.TINGGI ? 0.8f : 0.7f) * u * j.saiz;
        if (!dua && !kecil) mahu *= lebar / (dw * 4 + kolon);      // jam satu digit (12 jam): saiz angka tetap
        float tarik = !kecil && j.susun == Jam.TINGGI ? 1.75f : 1f;
        float k = kecil ? Math.min(ringkasT / tinggi, 0.6f * u / lebar) : Math.min(mahu, w * 0.94f) / lebar;
        float jarak = tinggi * 0.2f, blok = dua ? tinggi * 2 + jarak : tinggi * tarik;
        float hs = kecil ? u * 0.044f : j.susun == Jam.KIRI ? u * 0.05f : u * 0.047f, ht = j.tarikh ? hs * 1.75f : 0;
        if (!kecil) k = Math.min(k, (h * 0.72f - ht) / blok);
        float bw = lebar * k, bt = blok * k;
        float x = kecil ? (w - bw) / 2 : Math.max(w * 0.03f, Math.min(w * 0.97f - bw, w * (tepi ? 0.27f : j.x) - bw / 2));
        float y = kecil ? ringkasY : Math.max(0, Math.min(h * 0.86f - bt - ht, h * j.atas));
        boolean bawah = !kecil && j.susun == Jam.KIRI;             // majalah: tarikh di bawah angka
        float ay = bawah ? y : y + ht, hy = bawah ? y + bt + hs * 1.45f : y + hs;
        if (!kecil) kotak.set(x, y, x + bw, y + bt + ht);
        if (c == null) return;

        long t = SystemClock.uptimeMillis();
        boolean cerah = (j.warna >> 8 & 255) > 110;
        pena.setColor(j.warna);
        hari.setColor(j.warna);
        // bayang lembut hanya untuk angka cerah, supaya terbaca di atas foto cerah
        if (cerah) { pena.setShadowLayer(dp(10) / k, 0, dp(1) / k, 0x40000000); hari.setShadowLayer(dp(5), 0, dp(1), 0x59000000); }
        else { pena.clearShadowLayer(); hari.clearShadowLayer(); }
        int s = c.save();
        c.scale(zum, zum, x + bw / 2, y);
        if (j.tarikh) {
            hari.setTextSize(hs);
            hari.setTextAlign(bawah ? Paint.Align.LEFT : Paint.Align.CENTER);
            hari.setAlpha(Math.round(245 * alfa * LEMBUT.getInterpolation(had((t - masukPada) / (float) MASUK))));
            float tw = hari.measureText(tarikh) / 2, tx = bawah ? x + dw * k * 0.06f : Math.max(tw + w * 0.03f, Math.min(w * 0.97f - tw, x + bw / 2));
            c.drawText(tarikh, tx, hy, hari);
        }
        c.translate(x, ay);
        c.scale(k, k * tarik);
        float dasar = -ukur.top;
        if (dua) {
            baris(c, a, lamaJ.length() == 1 ? "0" + lamaJ : lamaJ, 0, dasar, dw, tinggi, alfa, t, 0);
            baris(c, mm, lamaM, 0, dasar + tinggi + jarak, dw, tinggi, alfa, t, 2);
        } else {
            baris(c, a, lamaJ, 0, dasar, dw, tinggi, alfa, t, 0);
            float kx = dw * a.length();
            pena.setAlpha(Math.round(255 * alfa * LEMBUT.getInterpolation(had((t - masukPada) / (float) MASUK))));
            // titik bertindih di tengah tinggi angka, bukan di garis dasar
            c.drawText(":", kx + (kolon - pena.measureText(":")) / 2, dasar - tinggi * 0.09f, pena);
            baris(c, mm, lamaM, kx + kolon, dasar, dw, tinggi, alfa, t, a.length());
        }
        c.restoreToCount(s);
    }

    private void baris(Canvas c, String s, String lama, float x, float y, float dw, float tinggi, float alfa, long t, int mula) {
        for (int i = 0; i < s.length(); i++, x += dw) {
            float p = LEMBUT.getInterpolation(had((t - masukPada - LANGKAH * (mula + i)) / (float) MASUK));
            float g = lama.length() == s.length() && lama.charAt(i) != s.charAt(i) ? LEMBUT.getInterpolation(had((t - gulungPada) / (float) GULUNG)) : 1f;
            float yy = y + (1 - p) * tinggi * 0.3f;
            if (g < 1f) digit(c, lama.charAt(i), x, yy - g * tinggi * 0.35f, dw, alfa * p * (1 - g) * (1 - g));
            digit(c, s.charAt(i), x, yy + (1 - g) * tinggi * 0.35f, dw, alfa * p * g);
        }
    }

    private void digit(Canvas c, char d, float x, float y, float dw, float a) {
        if (a < 0.01f) return;
        String s = String.valueOf(d);
        pena.setAlpha(Math.round(255 * a));
        c.drawText(s, x + (dw - pena.measureText(s)) / 2, y, pena);
    }
}
