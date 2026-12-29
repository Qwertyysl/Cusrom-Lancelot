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
 * Notifikasi skrin kunci: ikon sahaja di atas gembok; seret ikon ke atas (atau ketik) dan kad keluar satu demi satu
 * daripada ikonnya, bersama tajuk dan butang Kosongkan.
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
    private final Method tinggi, ikonRak, kosong, bolehBuang;
    private final Class<?> kelasBaris;
    private Method warnaIkon, kiraTinggi, bolehKosong, buangKad;
    private java.lang.reflect.Field hadBil;             // bilangan kad yang SystemUI benarkan di skrin kunci
    private static final int SEMUA = 99;
    private int hadAsal = -1;
    private final Paint cat = new Paint(Paint.ANTI_ALIAS_FLAG), huruf = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final WeakHashMap<View, Ikon> ikon = new WeakHashMap<>();
    private final ArrayList<View> baris = new ArrayList<>(), kad = new ArrayList<>();
    private final WeakHashMap<View, Boolean> diubah = new WeakHashMap<>();      // baris yang matriks atau alfanya kita tulis
    private final android.graphics.Matrix gerakKad = new android.graphics.Matrix();
    private final android.graphics.RectF butang = new android.graphics.RectF();
    private float ada, adaButang, muatHalus = -1;      // 0..1: ruang ikon, butang Kosongkan; tinggi kad yang dilicinkan
    private long kosongPada;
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
    private int mod;                                  // 0 tiada, 1 pada ikon, 2 pada kad (diteruskan), 3 menyeret, 4 leret sisi, 5 Kosongkan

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
        bolehBuang = b.getMethod("canViewBeDismissed");
        kosong = senarai.getClass().getMethod("clearNotifications", int.class, boolean.class, boolean.class);
        try { buangKad = b.getMethod("performDismiss", boolean.class); } catch (NoSuchMethodException e) { Log.w(TAG, "performDismiss tiada"); }
        try { warnaIkon = b.getMethod("getOriginalIconColor"); } catch (NoSuchMethodException e) { Log.i(TAG, "warna ikon tiada"); }
        // SystemUI menyembunyikan kad yang tidak muat dalam susun aturnya sendiri; ruang kita lain dan senarai kita boleh ditatal
        try {
            hadBil = senarai.getClass().getDeclaredField("mMaxDisplayedNotifications");
            kiraTinggi = senarai.getClass().getDeclaredMethod("updateContentHeight");
            hadBil.setAccessible(true);
            kiraTinggi.setAccessible(true);
        } catch (NoSuchFieldException | NoSuchMethodException e) { hadBil = null; Log.w(TAG, "had bilangan kad tiada", e); }
        for (Method m : senarai.getClass().getDeclaredMethods()) {
            Class<?>[] q = m.getParameterTypes();
            if (m.getName().equals("includeChildInClearAll") && java.lang.reflect.Modifier.isStatic(m.getModifiers()) && q.length == 2 && q[0].isAssignableFrom(b) && q[1] == int.class) {
                m.setAccessible(true);
                bolehKosong = m;
            }
        }
        if (bolehKosong == null) Log.i(TAG, "includeChildInClearAll tiada");
        sediaRuang();
        akses = c.getSystemService(AccessibilityManager.class);
        slop = ViewConfiguration.get(c).getScaledTouchSlop();
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        setVisibility(INVISIBLE);
    }

    private float dp(float x) { return x * getResources().getDisplayMetrics().density; }
    private static float had(float x) { return Math.max(0f, Math.min(1f, x)); }
    private static float campur(float a, float b, float t) { return a + (b - a) * t; }

    private float tengahX, lebarX, dasarLog;
    private float turun, bawahKad;                    // kad yang tidak muat turun menggantikan gembok, yang pudar
    View mangga;                                      // gembok Android

    private int ukurLog;
    private java.lang.reflect.Field klipBulat, tinggiSusun, tinggiIsi;
    private Method pulangKlip, pulangTinggi, susunSemula;
    private Object keadaan;                           // AmbientState senarai

    /**
     * SystemUI menganggap senarai berada di tempat asalnya: ia memotong lukisan pada tepi panelnya dan menyembunyikan kad
     * selepas tinggi senarai. Kita menganjak dan menatal senarai itu sendiri, jadi kedua-duanya dilepaskan semasa ia milik kita.
     */
    private void sediaRuang() {
        Class<?> k = senarai.getClass();
        try {
            klipBulat = medan(k, "mShouldUseRoundedRectClipping");
            pulangKlip = kaedah(k, "updateUseRoundedRectClipping");
        } catch (ReflectiveOperationException e) { klipBulat = null; Log.w(TAG, "klip senarai tiada", e); }
        try {
            keadaan = medan(k, "mAmbientState").get(senarai);
            tinggiSusun = medan(keadaan.getClass(), "mLayoutHeight");
            tinggiIsi = medan(keadaan.getClass(), "mContentHeight");
            pulangTinggi = kaedah(k, "updateAlgorithmHeightAndPadding");
            susunSemula = kaedah(k, "requestChildrenUpdate");
        } catch (ReflectiveOperationException e) { tinggiSusun = null; Log.w(TAG, "tinggi senarai tiada", e); }
    }

    private static java.lang.reflect.Field medan(Class<?> k, String n) throws NoSuchFieldException {
        java.lang.reflect.Field f = k.getDeclaredField(n);
        f.setAccessible(true);
        return f;
    }

    private static Method kaedah(Class<?> k, String n) throws NoSuchMethodException {
        Method m = k.getDeclaredMethod(n);
        m.setAccessible(true);
        return m;
    }

    /** Dua bacaan medan setiap bingkai; hanya menulis apabila SystemUI baru sahaja mengubahnya. */
    private void ruang() throws ReflectiveOperationException {
        if (klipBulat != null && klipBulat.getBoolean(senarai)) { klipBulat.setBoolean(senarai, false); senarai.invalidate(); }
        if (tinggiSusun == null) return;
        int isi = (int) Math.ceil(tinggiIsi.getFloat(keadaan));
        if (tinggiSusun.getFloat(keadaan) >= isi) return;
        if (tinggiSusun.getType() == int.class) tinggiSusun.setInt(keadaan, isi); else tinggiSusun.setFloat(keadaan, isi);
        susunSemula.invoke(senarai);
    }

    private void pulangRuang() {
        try {
            if (klipBulat != null) pulangKlip.invoke(senarai);
            if (tinggiSusun != null) { pulangTinggi.invoke(senarai); susunSemula.invoke(senarai); }
        } catch (ReflectiveOperationException e) { Log.w(TAG, "pulang ruang", e); }
    }

    private void pudarGembok(float t) {
        for (View x : new View[]{mangga, petunjuk}) if (x != null && x.getTransitionAlpha() != t) x.setTransitionAlpha(t);
    }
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

    /** Untuk kad widget: naik ke atas ikon hanya semasa ada notifikasi, dan ruang landskap. */
    float atasIkon() { return dasar - dp(44) * ada * ada * (3 - 2 * ada); }
    boolean tenang() { return ada == 0 || ada == 1; }
    float tengah() { return tengahX; }
    float lebar() { return lebarX; }

    private void hadKad(boolean semua) {
        if (hadBil == null) return;
        try {
            int n = hadBil.getInt(senarai);
            if (semua ? n < 0 || n == SEMUA : n != SEMUA) return;           // -1: SystemUI sendiri tidak mengehadkan
            if (semua) hadAsal = n;
            hadBil.setInt(senarai, semua ? SEMUA : hadAsal);
            kiraTinggi.invoke(senarai);
        } catch (ReflectiveOperationException e) { hadBil = null; Log.w(TAG, "had bilangan kad", e); }
    }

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
        for (View x : diubah.keySet()) if (x != null) { x.setAnimationMatrix(null); x.setTransitionAlpha(1f); }
        diubah.clear();
        muatHalus = -1;
        lebar(-1);
        hadKad(false);
        turun = 0;
        pudarGembok(1);
        pulangRuang();
    }

    // ---------------------------------------------------------------- setiap bingkai (sebelum lukisan tetingkap)
    /** `a`: kelegapan skrin kunci; `bawahJam`: piksel; `gembok`: kedudukan susun atur gembok (kosong jika tiada). Pulang p semasa. */
    float ikut(float a, int bawahJam, Rect gembok) throws ReflectiveOperationException {
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0) { if (getVisibility() != VISIBLE) setVisibility(VISIBLE); return 0; }
        if (terpakai && Math.abs(senarai.getTranslationY() - akhirY) > 1 && !lama) { lama = true; Log.w(TAG, "SystemUI menulis translationY " + senarai.getTranslationY()); }
        gerak();
        if (akses.isTouchExplorationEnabled()) { p = ke = 1; v = 0; }      // pembaca skrin: kad sentiasa boleh dicapai

        WindowInsets in = getRootWindowInsets();
        int nav = in == null ? 0 : in.getInsets(WindowInsets.Type.systemBars()).bottom;
        dasar = h - Math.max(nav, dp(16)) - dp(8);
        float penuh = dasar;
        if (petunjuk != null && petunjuk.isShown() && petunjuk.getHeight() > 0) {
            petunjuk.getLocationInWindow(di);
            if (di[1] > h / 2) dasar = Math.min(dasar, di[1] - dp(4));
        }
        boolean landskap = w > h;
        if (!landskap && gembok.top > h / 2) dasar = Math.min(dasar, gembok.top - dp(6));
        terpakai = true;       // sebelum apa-apa disentuh, supaya lepas() memulangkannya walaupun bingkai ini gagal
        hadKad(true);
        ruang();
        baris.clear();
        kad.clear();
        float atas = Float.MAX_VALUE, bawah = 0;
        for (int i = 0; i < senarai.getChildCount(); i++) {
            View x = senarai.getChildAt(i);
            String n = x.getClass().getSimpleName();
            if (x.getVisibility() == GONE || n.equals("NotificationShelf") || n.startsWith("Footer") || n.startsWith("EmptyShade")) continue;
            if (kelasBaris.isInstance(x)) baris.add(x);
            if (x.getVisibility() != VISIBLE || !tinggi.getDeclaringClass().isInstance(x)) continue;
            int t = (Integer) tinggi.invoke(x);
            if (t <= 0) continue;
            kad.add(x);
            atas = Math.min(atas, x.getY());
            bawah = Math.max(bawah, x.getY() + t);
        }
        if (bawah <= atas) { atas = bawah = 0; if (baris.isEmpty()) { ke = 0; if (mod == 3) mod = 0; } }

        float kad0 = w * 0.4f, kad1 = landskap ? kananBebas(w) : w;     // landskap: kad di kanan, jam di kiri
        if (landskap && gembok.bottom > h / 2 && gembok.right > kad0 && gembok.right < w * 0.62f) kad0 = gembok.right;   // kad di sebelah gembok
        tengahX = landskap ? (kad0 + kad1) / 2 : w / 2f;
        lebarX = kad1 - kad0;
        lebar(landskap ? Math.round(Math.min(kad1 - kad0, dp(560))) : -1);
        senarai.getLocationInWindow(di);
        float asasY = di[1] - senarai.getTranslationY(), asasX = di[0] - senarai.getTranslationX();
        float kepala = dp(48);
        float had0 = (landskap ? dp(28) : Math.min(bawahJam + dp(16), h * 0.6f)) + kepala, isi = bawah - atas;
        float turunKe = landskap ? 0 : Math.max(0, Math.min(penuh - dasar, isi - (dasar - had0)));
        if (p < 0.98f || pegang) turun = turunKe;
        else if (Math.abs(turun - turunKe) > 0.5f) { turun += (turunKe - turun) * 0.2f; postInvalidateOnAnimation(); } else turun = turunKe;
        bawahKad = dasar + turun * had(p);
        pudarGembok(1 - had(turun / dp(12)) * had(p / 0.6f) * a);
        float muat = Math.min(isi, bawahKad - had0);
        // kad dibuang: yang tinggal menggelongsor ke tempatnya, bukan melompat
        if (muatHalus < 0 || p < 0.98f || pegang) muatHalus = muat;
        else if (Math.abs(muatHalus - muat) > 0.5f) { muatHalus += (muat - muatHalus) * 0.2f; postInvalidateOnAnimation(); } else muatHalus = muat;
        lebih = Math.max(0, isi - muat);
        skrol = Math.min(skrol, lebih + dp(80));
        atasKad = bawahKad - muatHalus;
        jarak = Math.max(dp(160), Math.min(muat, dp(280)));
        float y = atasKad - (asasY + atas) - skrol + (1 - p) * dp(24);
        float x = landskap ? tengahX - senarai.getWidth() / 2f - asasX : 0;
        akhirY = y * a;
        akhirX = x * a;
        float k = had(p / 0.12f);
        if (senarai.getTranslationY() != akhirY) senarai.setTranslationY(akhirY);
        if (landskap || senarai.getTranslationX() != 0 && terpakai) if (senarai.getTranslationX() != akhirX) senarai.setTranslationX(akhirX);
        float al = campur(1, k * k * (3 - 2 * k), a);
        if (senarai.getTransitionAlpha() != al) senarai.setTransitionAlpha(al);
        if (lebih > 0 && p > 0.5f) {
            potong.set(-w, Math.round(had0 - asasY - akhirY), 2 * w, 4 * h);
            if (!potong.equals(senarai.getClipBounds())) senarai.setClipBounds(potong);
        } else if (senarai.getClipBounds() != null) senarai.setClipBounds(null);
        int ukur = Math.round(isi) * 31 + kad.size();
        if (p == 1 && ukur != ukurLog) { ukurLog = ukur; Log.i(TAG, "senarai " + kad.size() + " kad, isi " + Math.round(isi) + ", bawah " + Math.round(bawah) + " daripada " + senarai.getHeight() + ", anjak " + Math.round(akhirY)); }
        satuSatu(a);
        boolean buang = false;
        for (int i = 0; i < baris.size() && !buang; i++) buang = (Boolean) (bolehKosong != null ? bolehKosong.invoke(null, baris.get(i), 0) : bolehBuang.invoke(baris.get(i)));
        ada = dekat(ada, baris.isEmpty() ? 0 : 1, 0.07f);
        adaButang = dekat(adaButang, buang ? 1 : 0, 0.12f);
        if (getVisibility() != VISIBLE) setVisibility(VISIBLE);
        if (getAlpha() != a) setAlpha(a);
        susunIkon(asasX + akhirX);
        return had(p);
    }

    private float dekat(float x, float ke, float langkah) {
        if (x == ke) return x;
        postInvalidateOnAnimation();
        return x < ke ? Math.min(ke, x + langkah) : Math.max(ke, x - langkah);
    }

    /** Kad keluar satu demi satu. Hanya matriks animasi dan alfa peralihan: kedudukan dan alfa sebenar milik SystemUI. */
    private void satuSatu(float a) {
        kad.sort((x, y) -> Float.compare(x.getY(), y.getY()));
        for (int i = 0; i < kad.size(); i++) {
            View x = kad.get(i);
            int n = Math.min(i, 5);
            float q = had((p - 0.06f - n * 0.09f) / 0.46f);
            q = 1 - (1 - q) * (1 - q) * (1 - q);
            q = campur(1, q, a);
            if (q >= 1) {
                if (diubah.remove(x) != null) { x.setAnimationMatrix(null); x.setTransitionAlpha(1f); }
                continue;
            }
            float z = 0.9f + 0.1f * q;
            gerakKad.setScale(z, z, x.getWidth() / 2f, 0);
            gerakKad.postTranslate(0, (1 - q) * dp(90));
            x.setAnimationMatrix(gerakKad);
            x.setTransitionAlpha(q);
            diubah.put(x, true);
        }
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
            k.y = campur(y, kadY, ikonKe(i));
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

    /** Ikon ke-i menuju kadnya, sedikit lewat daripada yang sebelumnya. */
    private float ikonKe(int i) { float q = had((p - Math.min(i, 5) * 0.09f) / 0.5f); return q * q * (3 - 2 * q); }

    private boolean gelap() { return (getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES; }

    private float butangLog;

    /** "Notifikasi" di kiri dan Kosongkan di kanan, betul-betul di atas kad pertama. */
    private void lukisKepala(Canvas c) {
        float q = had((p - 0.35f) / 0.5f) * ada;
        if (q <= 0) { butang.setEmpty(); return; }
        q = q * q * (3 - 2 * q);
        boolean ms = "ms".equals(getResources().getConfiguration().getLocales().get(0).getLanguage());
        // sejajar dengan tepi kad sebenar: jidarnya lain dalam landskap
        View kad = baris.isEmpty() ? null : baris.get(0);
        boolean ukur = kad != null && kad.getWidth() > 0;
        float kiriK = kiri + (ukur ? kad.getLeft() : dp(16)) + dp(4), kananK = kiri + (ukur ? kad.getRight() : senarai.getWidth() - dp(16)), tengah = atasKad - dp(26) + (1 - q) * dp(22);
        huruf.setTextAlign(Paint.Align.LEFT);
        huruf.setTypeface(android.graphics.Typeface.create(android.graphics.Typeface.create("sans-serif", 0), 600, false));
        huruf.setTextSize(dp(18));
        huruf.setColor(0xFFFFFFFF);
        huruf.setAlpha(Math.round(255 * q));
        huruf.setShadowLayer(dp(5), 0, dp(1), 0x80000000);
        c.drawText(ms ? "Notifikasi" : "Notifications", kiriK, tengah + dp(6.5f), huruf);
        huruf.clearShadowLayer();
        float b = q * adaButang;
        if (b <= 0) { butang.setEmpty(); return; }
        String s = ms ? "Kosongkan" : "Clear";
        huruf.setTextSize(dp(14));
        float l = huruf.measureText(s) + dp(32);
        butang.set(kananK - l, tengah - dp(18), kananK, tengah + dp(18));
        float z = (mod == 5 ? 0.95f : 1f) * (0.85f + 0.15f * b);
        c.save();
        c.scale(z, z, butang.centerX(), butang.centerY());
        boolean g = gelap();
        cat.setColor(getContext().getColor(g ? android.R.color.system_neutral1_800 : android.R.color.system_neutral1_50));
        cat.setAlpha(Math.round(255 * b));
        c.drawRoundRect(butang, dp(18), dp(18), cat);
        huruf.setColor(getContext().getColor(g ? android.R.color.system_neutral1_50 : android.R.color.system_neutral1_900));
        huruf.setAlpha(Math.round(255 * b));
        c.drawText(s, butang.left + dp(16), butang.centerY() + dp(5), huruf);
        c.restore();
        if (p == 1 && b == 1 && butangLog != butang.centerY()) { butangLog = butang.centerY(); Log.i(TAG, "kosongkan di " + Math.round(butang.centerX()) + " " + Math.round(butangLog)); }
    }

    /** Laluan "kosongkan semua" SystemUI sendiri: ia menganimasikan kad keluar dan mengekalkan notifikasi yang tidak boleh dibuang. */
    private void kosongkan() {
        long t = SystemClock.uptimeMillis();
        if (t - kosongPada < 800) return;
        kosongPada = t;
        try {
            kosong.invoke(senarai, 0, false, false);
            Log.i(TAG, "kosongkan " + baris.size());
        } catch (ReflectiveOperationException | RuntimeException e) { Log.w(TAG, "kosongkan", e); }
    }

    @Override protected void onDraw(Canvas c) {
        lukisKepala(c);
        long t = SystemClock.uptimeMillis();
        float r = dp(17), s = dp(10);
        for (int i = Math.min(MAKS, baris.size()) - 1; i >= 0; i--) {
            Ikon k = ikon.get(baris.get(i));
            float q = ikonKe(i), pudar = 1 - had((q - 0.55f) / 0.45f);
            if (k == null || pudar <= 0) continue;
            float u = had((t - k.lahir) / 420f) - 1, z = 1 + 2.2f * u * u * u + 1.2f * u * u;   // masuk dengan lantunan kecil
            float x = campur(k.x, kiri + dp(36), q);
            cat.setColor(k.warna);
            cat.setAlpha(Math.round(255 * pudar));
            c.drawCircle(x, k.y, r * Math.max(0, z), cat);
            if (k.d == null) continue;
            float g = s * Math.max(0, z);
            k.d.setBounds(Math.round(x - g), Math.round(k.y - g), Math.round(x + g), Math.round(k.y + g));
            k.d.setAlpha(Math.round(255 * pudar));
            k.d.draw(c);
        }
        if (baris.size() > MAKS && p < 0.4f) {           // bayang teks dilukis walaupun teksnya lut sinar
            Ikon k = ikon.get(baris.get(MAKS));
            huruf.setColor(0xFFFFFFFF);
            huruf.setAlpha(Math.round(255 * (1 - had(p / 0.4f))));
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
        return Math.abs(x - c) < l && y > dasar - dp(56) && y < dasar + dp(4);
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
                if (p > 0.7f && !butang.isEmpty() && Math.abs(x - butang.centerX()) < butang.width() / 2 + dp(8) && Math.abs(y - butang.centerY()) < dp(24)) {
                    mod = 5;
                    if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                    invalidate();
                    return true;
                }
                boolean ikonKena = padaIkon(x, y);
                if (!ikonKena && !(p > 0.5f && y > atasKad && y < bawahKad && x > di[0] && x < di[0] + senarai.getWidth())) return false;
                mod = ikonKena ? 1 : 2;
                downX = x; downY = lastY = y;
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                vt = VelocityTracker.obtain();
                vt.addMovement(e);
                if (mod == 2) { laju = 0; hantar(e, MotionEvent.ACTION_DOWN); }
                return true;
            case MotionEvent.ACTION_MOVE:
                if (mod == 0) return false;
                if (mod == 5) return true;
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
                if (mod == 5) {
                    if (angkat && Math.abs(x - butang.centerX()) < butang.width() / 2 + dp(20) && Math.abs(y - butang.centerY()) < dp(36)) {
                        performHapticFeedback(android.view.HapticFeedbackConstants.CONFIRM);
                        kosongkan();
                    }
                    mod = 0;
                    invalidate();
                    return true;
                }
                vt.addMovement(e);
                vt.computeCurrentVelocity(1000);
                float vy = -vt.getYVelocity(), vx = vt.getXVelocity();
                vt.recycle();
                vt = null;
                pegang = false;
                kini = SystemClock.uptimeMillis();
                if (mod == 1 && angkat) buka(true);
                else if (mod == 2 || mod == 4) {
                    float dx = x - downX;
                    boolean lempar = Math.abs(dx) > senarai.getWidth() * 0.45f || Math.abs(vx) > dp(700) && vx * dx > 0 && Math.abs(dx) > dp(72);
                    View b = mod == 4 && angkat && lempar ? barisDi(downY) : null;
                    hantar(e, e.getActionMasked());
                    if (b != null) postDelayed(() -> pastiBuang(b), 450);
                }
                else if (mod == 3) {
                    if (p >= 1 && (vy >= 0 || skrol > 0)) { ke = 1; laju = lebih > 0 ? vy : 0; }
                    else { v = Math.max(-9, Math.min(9, vy / jarak)); buka(Math.abs(vy) > dp(300) ? vy > 0 : p > (ke > 0.5f ? 0.75f : 0.3f)); }
                }
                mod = 0;
                invalidate();
                return true;
        }
    }

    private View barisDi(float y) {
        senarai.getLocationInWindow(di);
        float asas = di[1];
        getLocationInWindow(di);
        y += di[1] - asas;
        for (View b : baris) if (b.getVisibility() == VISIBLE && y >= b.getY() && y < b.getY() + b.getHeight()) return b;
        return null;
    }

    /**
     * Penapis "sentuhan dalam poket" Android kadangkala menolak leretan yang jelas pada kad. Kad kita hanya keluar selepas
     * ikon ditarik atau diketik, jadi kad yang sudah dilempar tetapi masih ada dibuang melalui laluan SystemUI sendiri.
     */
    private void pastiBuang(View b) {
        if (buangKad == null || !terpakai || p < 0.5f || senarai.indexOfChild(b) < 0 || !baris.contains(b)) return;
        try {
            if (!(Boolean) bolehBuang.invoke(b)) return;
            buangKad.invoke(b, false);
            Log.i(TAG, "kad dibuang walaupun leretan ditolak penapis");
        } catch (ReflectiveOperationException | RuntimeException e) { Log.w(TAG, "buang kad", e); }
    }

    private void buka(boolean ya) {
        ke = ya ? 1 : 0;
        ukurLog = 0;
        if (!ya) skrol = 0;
        Log.i(TAG, ya ? "kad naik, " + baris.size() + " notifikasi" : "kad turun");
        postInvalidateOnAnimation();
    }
}
