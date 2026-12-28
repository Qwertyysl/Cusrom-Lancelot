package my.cusrom.kunci.sysui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.util.Log;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.accessibility.AccessibilityManager;
import android.widget.ImageView;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.WeakHashMap;

/**
 * Notifikasi skrin kunci: ikon sahaja di bawah; seret ikon ke atas (atau ketik) dan kad naik dari bawah.
 *
 * Kad ialah baris notifikasi SystemUI yang sebenar: hanya senarainya dialihkan dan dipudarkan, jadi kandungan sulit, balas,
 * buang dan buka kunci tetap diurus oleh Android. Senarai itu dikongsi dengan panel notifikasi, jadi lepas() memulihkannya
 * setiap kali skrin kunci tidak kelihatan. Seretan yang tidak bermula pada ikon atau kad kekal milik Android (buka kunci).
 */
final class Naik extends View {
    private static final String TAG = "CusRomKunci";
    private static final int MAKS = 5;

    private static final class Ikon { Drawable asal, d; int warna; float x, y; long lahir; }

    private final ViewGroup senarai;
    private final View petunjuk;
    private final Method tinggi, ikonRak;
    private final Class<?> kelasBaris;
    private Method warnaIkon;
    private final Paint cat = new Paint(Paint.ANTI_ALIAS_FLAG), huruf = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final WeakHashMap<View, Ikon> ikon = new WeakHashMap<>();
    private final ArrayList<View> baris = new ArrayList<>();
    private final int[] di = new int[2];
    private final Rect potong = new Rect();
    private final AccessibilityManager akses;
    private final float slop;

    private float p, v, ke, skrol, laju, lebih;      // p: 0 ikon, 1 kad; skrol: senarai yang lebih tinggi daripada ruangnya
    private float akhirY, akhirX, dasar, atasKad, jarak;
    private boolean pegang, terpakai, lama;
    private long kini;
    private VelocityTracker vt;
    private float downX, downY, lastY;
    private int mod;                                  // 0 tiada, 1 pada ikon, 2 pada kad (diteruskan), 3 menyeret, 4 leret sisi

    Naik(Context c, ViewGroup senarai, View petunjuk) throws ReflectiveOperationException {
        super(c);
        if (senarai == null) throw new IllegalStateException("tiada senarai notifikasi");
        this.senarai = senarai;
        this.petunjuk = petunjuk;
        ClassLoader l = senarai.getClass().getClassLoader();
        tinggi = Class.forName("com.android.systemui.statusbar.notification.row.ExpandableView", false, l).getMethod("getIntrinsicHeight");
        Class<?> b = Class.forName("com.android.systemui.statusbar.notification.row.ExpandableNotificationRow", false, l);
        kelasBaris = b;
        ikonRak = b.getMethod("getShelfIcon");
        try { warnaIkon = b.getMethod("getOriginalIconColor"); } catch (NoSuchMethodException e) { Log.i(TAG, "warna ikon tiada"); }
        akses = c.getSystemService(AccessibilityManager.class);
        slop = ViewConfiguration.get(c).getScaledTouchSlop();
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        setVisibility(INVISIBLE);
    }

    private float dp(float x) { return x * getResources().getDisplayMetrics().density; }
    private static float had(float x) { return Math.max(0f, Math.min(1f, x)); }
    private static float campur(float a, float b, float t) { return a + (b - a) * t; }

    private float tengahX, lebarX, dasarLog;
    private int lebarAsal, lebarKita = -1;            // landskap: lebar susun atur senarai dipinjam supaya muat di sebelah jam

    private void lebar(int px) {
        ViewGroup.LayoutParams l = senarai.getLayoutParams();
        if (l == null) return;
        if (px < 0) {
            if (lebarKita < 0) return;
            if (l.width == lebarKita) { l.width = lebarAsal; senarai.setLayoutParams(l); }
            lebarKita = -1;
        } else if (l.width != px) {
            if (l.width != lebarKita || lebarKita < 0) lebarAsal = l.width;
            l.width = lebarKita = px;
            senarai.setLayoutParams(l);
        }
    }

    /** Tepi kanan (tetingkap) yang tidak dipotong oleh induk senarai. */
    private int kananBebas(int w) {
        int k = w;
        for (android.view.ViewParent q = senarai.getParent(); q instanceof ViewGroup; q = q.getParent()) {
            ViewGroup g = (ViewGroup) q;
            if (!g.getClipChildren() || g.getWidth() == 0) continue;
            g.getLocationInWindow(di);
            k = Math.min(k, di[0] + g.getWidth() - (g.getClipToPadding() ? g.getPaddingRight() : 0));
        }
        return k;
    }

    /** Untuk kad widget: tepi atas ikon notifikasi (juga semasa tiada notifikasi, supaya kad tidak melompat), dan ruang landskap. */
    float atasIkon() { return dasar - dp(44); }
    float tengah() { return tengahX; }
    float lebar() { return lebarX; }

    void tutup() { p = v = ke = skrol = laju = 0; mod = 0; }

    /** Pulangkan senarai kepada SystemUI. */
    void lepas() {
        if (getVisibility() != INVISIBLE) setVisibility(INVISIBLE);
        if (!terpakai) return;
        terpakai = false;
        tutup();
        senarai.setTranslationY(0);
        senarai.setTranslationX(0);
        senarai.setTransitionAlpha(1f);
        senarai.setClipBounds(null);
        lebar(-1);
    }

    // ---------------------------------------------------------------- setiap bingkai (sebelum lukisan tetingkap)
    /** `a`: kelegapan skrin kunci; `bawahJam`: piksel. Pulang p semasa. */
    float ikut(float a, int bawahJam) throws ReflectiveOperationException {
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0) { if (getVisibility() != VISIBLE) setVisibility(VISIBLE); return 0; }
        if (terpakai && Math.abs(senarai.getTranslationY() - akhirY) > 1 && !lama) { lama = true; Log.w(TAG, "SystemUI menulis translationY " + senarai.getTranslationY()); }
        gerak();
        if (akses.isTouchExplorationEnabled()) { p = ke = 1; v = 0; }      // pembaca skrin: kad sentiasa boleh dicapai

        WindowInsets in = getRootWindowInsets();
        int nav = in == null ? 0 : in.getInsets(WindowInsets.Type.systemBars()).bottom;
        dasar = h - Math.max(nav, dp(16)) - dp(8);
        if (petunjuk != null && petunjuk.isShown() && petunjuk.getHeight() > 0) {
            petunjuk.getLocationInWindow(di);
            if (di[1] > h / 2) dasar = Math.min(dasar, di[1] - dp(4));
        }
        baris.clear();
        float atas = Float.MAX_VALUE, bawah = 0;
        for (int i = 0; i < senarai.getChildCount(); i++) {
            View x = senarai.getChildAt(i);
            String n = x.getClass().getSimpleName();
            if (x.getVisibility() == GONE || n.equals("NotificationShelf") || n.startsWith("Footer") || n.startsWith("EmptyShade")) continue;
            if (kelasBaris.isInstance(x)) baris.add(x);
            if (x.getVisibility() != VISIBLE || !tinggi.getDeclaringClass().isInstance(x)) continue;
            int t = (Integer) tinggi.invoke(x);
            if (t <= 0) continue;
            atas = Math.min(atas, x.getY());
            bawah = Math.max(bawah, x.getY() + t);
        }
        if (bawah <= atas) { atas = bawah = 0; if (baris.isEmpty()) { ke = 0; if (mod == 3) mod = 0; } }

        boolean landskap = w > h;
        float kad0 = w * 0.4f, kad1 = landskap ? kananBebas(w) : w;     // landskap: kad di kanan, jam di kiri
        tengahX = landskap ? (kad0 + kad1) / 2 : w / 2f;
        lebarX = kad1 - kad0;
        lebar(landskap ? Math.round(Math.min(kad1 - kad0, dp(560))) : -1);
        senarai.getLocationInWindow(di);
        float asasY = di[1] - senarai.getTranslationY(), asasX = di[0] - senarai.getTranslationX();
        float had0 = landskap ? dp(28) : Math.min(bawahJam + dp(16), h * 0.66f), isi = bawah - atas, muat = Math.min(isi, dasar - had0);
        lebih = Math.max(0, isi - muat);
        skrol = Math.min(skrol, lebih + dp(80));
        atasKad = dasar - muat;
        jarak = Math.max(dp(160), Math.min(muat, dp(280)));
        float y = atasKad - (asasY + atas) - skrol + (1 - p) * dp(96);
        float x = landskap ? tengahX - senarai.getWidth() / 2f - asasX : 0;
        akhirY = y * a;
        akhirX = x * a;
        float k = had((p - 0.1f) / 0.5f);
        if (senarai.getTranslationY() != akhirY) senarai.setTranslationY(akhirY);
        if (landskap || senarai.getTranslationX() != 0 && terpakai) if (senarai.getTranslationX() != akhirX) senarai.setTranslationX(akhirX);
        float al = campur(1, k * k * (3 - 2 * k), a);
        if (senarai.getTransitionAlpha() != al) senarai.setTransitionAlpha(al);
        if (lebih > 0 && p > 0.5f) {
            potong.set(-w, Math.round(had0 - asasY - akhirY), 2 * w, 4 * h);
            if (!potong.equals(senarai.getClipBounds())) senarai.setClipBounds(potong);
        } else if (senarai.getClipBounds() != null) senarai.setClipBounds(null);
        terpakai = true;
        if (getVisibility() != VISIBLE) setVisibility(VISIBLE);
        if (getAlpha() != a) setAlpha(a);
        susunIkon(asasX + akhirX);
        return had(p);
    }

    private void gerak() {
        long t = SystemClock.uptimeMillis();
        float d = Math.min(0.032f, Math.max(0, t - kini) / 1000f);
        kini = t;
        if (pegang) return;
        boolean hidup = false;
        if (p != ke || v != 0) {
            // spring dengan lantunan kecil, dikira dalam langkah pendek supaya stabil pada 60 Hz yang tersangkut
            for (int i = 0; i < 4; i++) { v += (-260f * (p - ke) - 25f * v) * d / 4; p += v * d / 4; }
            if (Math.abs(p - ke) < 0.001f && Math.abs(v) < 0.01f) { p = ke; v = 0; }
            hidup = true;
        }
        float sah = Math.max(0, Math.min(lebih, skrol));
        if (skrol != sah) { skrol += (sah - skrol) * Math.min(1, d * 14); if (Math.abs(sah - skrol) < 0.5f) skrol = sah; laju = 0; hidup = true; }
        else if (laju != 0) { skrol += laju * d; laju *= (float) Math.exp(-3.2 * d); if (Math.abs(laju) < dp(12)) laju = 0; hidup = true; }
        if (hidup) postInvalidateOnAnimation();
    }

    private float kiri;
    private int bil = -1;

    private void susunIkon(float kiriSenarai) throws ReflectiveOperationException {
        int n = Math.min(MAKS, baris.size()), slot = n + (baris.size() > MAKS ? 1 : 0);
        float langkah = dp(44), tengah = tengahX;
        long t = SystemClock.uptimeMillis();
        for (int i = 0; i < baris.size(); i++) {
            View b = baris.get(i);
            Object s = ikonRak.invoke(b);
            Drawable d = s instanceof ImageView ? ((ImageView) s).getDrawable() : null;
            Ikon k = ikon.get(b);
            float x = tengah + (Math.min(i, MAKS) - (slot - 1) / 2f) * langkah;
            if (k == null) { k = new Ikon(); k.lahir = t; k.x = x; ikon.put(b, k); }
            if (d != null && d != k.asal) {
                k.asal = d;
                Drawable.ConstantState cs = d.getConstantState();
                k.d = cs == null ? null : cs.newDrawable(getResources()).mutate();
                if (k.d != null) k.d.setTint(0xFFFFFFFF);
                int c = 0;
                if (warnaIkon != null) try { c = (Integer) warnaIkon.invoke(b); } catch (ReflectiveOperationException | ClassCastException e) { warnaIkon = null; }
                k.warna = warna(c);
                invalidate();
            }
            if (Math.abs(k.x - x) > 0.5f) { k.x += (x - k.x) * 0.22f; postInvalidateOnAnimation(); } else k.x = x;
            float y = dasar - dp(17), kadY = b.getVisibility() == VISIBLE ? senarai.getTop() + senarai.getTranslationY() + b.getY() + dp(36) : y;
            k.y = campur(y, kadY, had(p));
            if (t - k.lahir < 420) postInvalidateOnAnimation();
        }
        kiri = kiriSenarai;
        if (baris.size() != bil || dasar != dasarLog) { bil = baris.size(); dasarLog = dasar; Log.i(TAG, "ikon " + bil + " di " + Math.round(tengah) + " " + Math.round(dasar - dp(17))); }
    }

    /** Warna app, cukup gelap untuk ikon putih. */
    private static int warna(int c) {
        if (c >>> 24 == 0 || c == 1) return 0xFF3A4350;
        float[] f = new float[3];
        android.graphics.Color.colorToHSV(c, f);
        if (f[1] < 0.12f) return 0xFF3A4350;
        f[2] = Math.min(f[2], 0.72f);
        return android.graphics.Color.HSVToColor(f);
    }

    @Override protected void onDraw(Canvas c) {
        float pudar = 1 - had((p - 0.35f) / 0.35f);
        if (pudar <= 0) return;
        long t = SystemClock.uptimeMillis();
        float r = dp(17), s = dp(10);
        for (int i = Math.min(MAKS, baris.size()) - 1; i >= 0; i--) {
            Ikon k = ikon.get(baris.get(i));
            if (k == null) continue;
            float u = had((t - k.lahir) / 420f) - 1, z = 1 + 2.2f * u * u * u + 1.2f * u * u;   // masuk dengan lantunan kecil
            float x = campur(k.x, kiri + dp(36), had(p));
            cat.setColor(k.warna);
            cat.setAlpha(Math.round(255 * pudar));
            c.drawCircle(x, k.y, r * Math.max(0, z), cat);
            if (k.d == null) continue;
            float g = s * Math.max(0, z);
            k.d.setBounds(Math.round(x - g), Math.round(k.y - g), Math.round(x + g), Math.round(k.y + g));
            k.d.setAlpha(Math.round(255 * pudar));
            k.d.draw(c);
        }
        if (baris.size() > MAKS) {
            Ikon k = ikon.get(baris.get(MAKS));
            huruf.setColor(0xFFFFFFFF);
            huruf.setAlpha(Math.round(255 * pudar));
            huruf.setTextSize(dp(14));
            huruf.setTextAlign(Paint.Align.CENTER);
            huruf.setShadowLayer(dp(4), 0, dp(1), 0x66000000);
            if (k != null) c.drawText("+" + (baris.size() - MAKS), k.x, dasar - dp(17) + dp(5), huruf);
        }
    }

    // ---------------------------------------------------------------- sentuhan
    private boolean padaIkon(float x, float y) {
        if (baris.isEmpty() || p > 0.5f) return false;
        int n = Math.min(MAKS + 1, baris.size());
        float c = tengahX, l = Math.max(dp(80), n * dp(22) + dp(24));
        return Math.abs(x - c) < l && y > dasar - dp(56) && y < dasar + dp(12);
    }

    private void hantar(MotionEvent e, int aksi) {
        MotionEvent m = MotionEvent.obtain(e);
        senarai.getLocationInWindow(di);
        int dx = di[0], dy = di[1];
        getLocationInWindow(di);
        m.offsetLocation(di[0] - dx, di[1] - dy);
        m.setAction(aksi);
        senarai.dispatchTouchEvent(m);
        m.recycle();
    }

    private void seret(float y) {
        float d = lastY - y;                          // ke atas = positif
        lastY = y;
        if (p >= 1 && (d > 0 || skrol > 0)) {
            float b = skrol + d * (skrol + d > lebih || skrol + d < 0 ? 0.3f : 1f);
            if (b >= 0) { skrol = b; return; }
            skrol = 0;
            d = b;
        }
        p = Math.max(0, Math.min(1, p + d / jarak));
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        float x = e.getX(), y = e.getY();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                mod = 0;
                senarai.getLocationInWindow(di);
                boolean ikonKena = padaIkon(x, y);
                if (!ikonKena && !(p > 0.5f && y > atasKad && y < dasar && x > di[0] && x < di[0] + senarai.getWidth())) return false;
                mod = ikonKena ? 1 : 2;
                downX = x; downY = lastY = y;
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                vt = VelocityTracker.obtain();
                vt.addMovement(e);
                if (mod == 2) { laju = 0; hantar(e, MotionEvent.ACTION_DOWN); }
                return true;
            case MotionEvent.ACTION_MOVE:
                if (mod == 0) return false;
                vt.addMovement(e);
                if (mod != 3) {
                    float dx = Math.abs(x - downX), dy = Math.abs(y - downY);
                    if (dy > slop && dy > dx && mod != 4) {
                        if (mod == 2) hantar(e, MotionEvent.ACTION_CANCEL);
                        mod = 3;
                        pegang = true;
                        v = 0;
                        lastY = y;
                    } else {
                        if (mod == 2 && dx > slop) mod = 4;            // leret ke sisi: milik kad itu
                        if (mod == 2 || mod == 4) hantar(e, MotionEvent.ACTION_MOVE);
                    }
                }
                if (mod == 3) { seret(y); invalidate(); }
                return true;
            default:
                if (mod == 0) return false;
                boolean angkat = e.getActionMasked() == MotionEvent.ACTION_UP;
                if (!angkat && e.getActionMasked() != MotionEvent.ACTION_CANCEL) return true;     // jari kedua diabaikan
                vt.addMovement(e);
                vt.computeCurrentVelocity(1000);
                float vy = -vt.getYVelocity();
                vt.recycle();
                vt = null;
                pegang = false;
                kini = SystemClock.uptimeMillis();
                if (mod == 1 && angkat) buka(true);
                else if (mod == 2 || mod == 4) hantar(e, e.getActionMasked());
                else if (mod == 3) {
                    if (p >= 1 && (vy >= 0 || skrol > 0)) { ke = 1; laju = lebih > 0 ? vy : 0; }
                    else { v = Math.max(-9, Math.min(9, vy / jarak)); buka(Math.abs(vy) > dp(300) ? vy > 0 : p > (ke > 0.5f ? 0.75f : 0.3f)); }
                }
                mod = 0;
                invalidate();
                return true;
        }
    }

    private void buka(boolean ya) {
        ke = ya ? 1 : 0;
        if (!ya) skrol = 0;
        Log.i(TAG, ya ? "kad naik, " + baris.size() + " notifikasi" : "kad turun");
        postInvalidateOnAnimation();
    }
}
