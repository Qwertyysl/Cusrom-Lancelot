package my.cusrom.recents.launcher;

import android.animation.ValueAnimator;
import android.app.ActivityManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.database.ContentObserver;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.content.res.ColorStateList;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.util.Log;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.WindowInsets;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.OverScroller;
import android.widget.PopupWindow;
import android.widget.TextView;
import com.android.launcher3.popup.SystemShortcut;
import com.android.quickstep.views.LauncherRecentsView;
import com.android.quickstep.views.OverviewActionsView;
import com.android.quickstep.views.RecentsView;
import com.android.quickstep.views.TaskContainer;
import com.android.quickstep.views.TaskView;
import com.android.systemui.shared.recents.model.Task;
import com.android.wm.shell.shared.GroupedTaskInfo;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Recents CusRom: tindanan (iOS), kad besar (Pixel) atau grid (HyperOS). repack/gantikelas.py menukar nama kelas
 * LauncherRecentsView dalam overview_panel.xml kepada kelas ini (nama mesti 47 aksara).
 *
 * Launcher tetap menyusun, menatal dan melancarkan kad seperti biasa; kad hanya DILUKIS di tempat lain melalui
 * View.setAnimationMatrix, yang tidak disentuh oleh launcher. App yang sedang berjalan ialah permukaan lain di
 * bawah tetingkap ini dan kad depannya hanya lubang. Tindanan tidak pernah mengalihkan kad depan, jadi app itu
 * kekal hidup dan susunan sudah siap sepanjang gerak isyarat; grid mengalihkannya, jadi ia menunggu gambar dahulu.
 * Sebarang ralat = Recents Android kembali. Tiga kali ranap sejurus selepas gaya masuk = gaya dimatikan.
 */
public final class CusRomLauncherRecent extends LauncherRecentsView implements ViewTreeObserver.OnPreDrawListener {
    private static final String TAG = "CusRomRecents", KEY = "cusrom_recents", CUBA = "cuba";
    private static final int ASAL = 0, TINDAN = 1, BESAR = 2, GRID = 3;
    private static final PathInterpolator LEMBUT = new PathInterpolator(0.2f, 0.9f, 0.25f, 1f);

    private final Handler utama = new Handler(Looper.getMainLooper());
    private final int slop;
    private final float dp;
    private int gaya = -1;
    private static boolean ditanda;
    private boolean dalam, isyarat, menunggu, rosak, gambar;
    /** 0 = susunan launcher, 1 = gaya penuh */
    private float t;
    private ValueAnimator anim;

    private final Matrix m = new Matrix(), n = new Matrix(), kosong = new Matrix();
    /** Matriks terakhir setiap paparan (skala, x, y): tiada kerja atau objek baharu jika tidak berubah */
    private final java.util.WeakHashMap<View, float[]> akhir = new java.util.WeakHashMap<>();
    private final float[] nilai = new float[9];
    private final ArrayList<TaskView> senarai = new ArrayList<>();
    private final Rect r = new Rect();
    private final RectF petak = new RectF();
    private final Path potong = new Path();
    private final TextPaint nama = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final OverScroller tatal;
    private float gy, gyMaks, geserX;
    private View geser, tekan;
    private int buka = -1, sentuhan;
    private float x0, y0, xl, yl;
    private boolean bergerak, menegak, dipegang;
    private VelocityTracker laju;

    private LinearLayout bar;
    private TextView ram;
    private Meter meter;
    /** 1 = dalam Recents, pudar ke 0 bila keluar */
    private float nampak;
    private ValueAnimator pudarA;
    private PopupWindow menu;

    public CusRomLauncherRecent(Context c, AttributeSet a) {
        super(c, a);
        slop = ViewConfiguration.get(c).getScaledTouchSlop();
        dp = c.getResources().getDisplayMetrics().density;
        tatal = new OverScroller(c);
        nama.setTextSize(13 * c.getResources().getDisplayMetrics().scaledDensity);
        nama.setTypeface(android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, 600, false));
    }

    // ---------------------------------------------------------------- gaya dan keadaan
    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        getViewTreeObserver().addOnPreDrawListener(this);
        if (gaya < 0) try {
            getContext().getContentResolver().registerContentObserver(Settings.Global.getUriFor(KEY), false, new ContentObserver(utama) {
                @Override public void onChange(boolean self) { baca(); }
            });
        } catch (Throwable e) { gagal("pemerhati", e); }
        baca();
    }

    @Override protected void onDetachedFromWindow() {
        getViewTreeObserver().removeOnPreDrawListener(this);
        super.onDetachedFromWindow();
    }

    private SharedPreferences simpan() { return getContext().getSharedPreferences("cusrom_recents", 0); }

    private void baca() {
        int g = ASAL;
        try {
            int mahu = Settings.Global.getInt(getContext().getContentResolver(), KEY, TINDAN);
            SharedPreferences s = simpan();
            if (s.getInt("gaya", mahu) != mahu) s.edit().putInt(CUBA, 0).apply();   // pilihan baharu: beri peluang semula
            s.edit().putInt("gaya", mahu).apply();
            if (!rosak && mahu >= TINDAN && mahu <= GRID && s.getInt(CUBA, 0) < 3) g = mahu;
        } catch (Throwable e) { Log.w(TAG, "tetapan", e); }
        if (g == gaya) return;
        gaya = g;
        lepas();
        try {
            setDisallowScrollToClearAll(gaya != ASAL);
            setChildrenDrawingOrderEnabled(gaya == TINDAN || gaya == GRID);
            pasangBar();
        } catch (Throwable e) { gagal("gaya", e); }
        Log.i(TAG, "gaya " + gaya);
    }

    private void gagal(String di, Throwable e) {
        Log.w(TAG, di, e);
        if (rosak) return;
        rosak = true;
        gaya = ASAL;
        lepas();
        try {
            setDisallowScrollToClearAll(false);
            setChildrenDrawingOrderEnabled(false);
            pasangBar();
        } catch (Throwable u) { Log.w(TAG, "pulih", u); }
    }

    /** Kembali serta-merta kepada susunan launcher. */
    private void lepas() {
        if (anim != null) anim.cancel();
        t = 0;
        gy = geserX = 0;
        geser = tekan = null;
        buka = -1;
        if (menu != null) menu.dismiss();
        for (int i = getChildCount() - 1; i >= 0; i--) {
            tetap(getChildAt(i), kosong);
            if (getChildAt(i) instanceof TaskView) cip((TaskView) getChildAt(i), 1);
        }
        invalidate();
    }

    @Override public void setOverviewStateEnabled(boolean on) {
        super.setOverviewStateEnabled(on);
        dalam = on;
        if (gaya <= ASAL) return;
        if (on && gaya == TINDAN && !isyarat) sedia();
        if (on) { pudar(1); utama.postDelayed(this::kiraRam, 320); tunggu(); }     // selepas animasi masuk
        else { pudar(0); if (menu != null) menu.dismiss(); }
    }

    @Override public void onGestureAnimationStart(GroupedTaskInfo i) {
        isyarat = true;
        gambar = false;
        if (gaya == TINDAN) sedia(); else lepas();
        super.onGestureAnimationStart(i);
    }

    @Override public void onGestureAnimationEnd() {
        super.onGestureAnimationEnd();
        isyarat = false;
        // tukar app pantas juga tamat di sini; hanya isyarat yang berakhir dalam Recents mempunyai app hidup
        if (dalam && getEnableDrawingLiveTile()) tunggu();
    }

    @Override public void reset() { super.reset(); lepas(); }

    /** Tindanan penuh serta-merta: kad lama sudah berada di bawah kad depan sebelum ia kelihatan. */
    private void sedia() {
        if (anim != null) anim.cancel();
        t = isSplitSelectionActive() ? 0 : 1;
        invalidate();
    }

    private void tunggu() {
        if (menunggu || gaya <= ASAL) return;
        menunggu = true;
        utama.post(() -> {
            menunggu = false;
            if (!dalam || isyarat || gaya <= ASAL || t == 1 && gaya != TINDAN) return;
            try {
                List<TaskView> l = kad();
                // app hidup yang bukan kad pertama akan dialihkan oleh tindanan apabila ditatal
                boolean alih = gaya == GRID || gaya == TINDAN && !l.isEmpty() && l.get(0) != getRunningTaskView();
                if (alih && hidup()) jadiGambar(this::masuk);
                else masuk();
            } catch (Throwable e) { gagal("masuk", e); }
        });
    }

    /** Launcher tidak memadam penandanya selepas app menjadi gambar, jadi kita mengingatnya sendiri. */
    private boolean hidup() { return !gambar && getEnableDrawingLiveTile(); }

    private void jadiGambar(Runnable lepas) {
        switchToScreenshot(() -> finishRecentsAnimation(true, false, () -> utama.post(() -> { gambar = true; lepas.run(); })));
    }

    private void masuk() {
        if (!dalam || isyarat || gaya <= ASAL) return;
        if (!ditanda) {                            // sekali bagi setiap proses: ranap berulang bermula dengan proses baharu
            ditanda = true;
            simpan().edit().putInt(CUBA, simpan().getInt(CUBA, 0) + 1).apply();
            utama.postDelayed(() -> simpan().edit().putInt(CUBA, 0).apply(), 3000);
        }
        Log.i(TAG, "masuk gaya " + gaya + ", kad " + kad().size() + ", putaran " + putaran());
        if (gaya == TINDAN) sedia();
        else { gerak(1, 360, null); loadVisibleTaskData(); }
    }

    private void gerak(float ke, int ms, Runnable habis) {
        if (anim != null) anim.cancel();
        anim = ValueAnimator.ofFloat(t, ke);
        anim.setDuration(ms);
        anim.setInterpolator(LEMBUT);
        anim.addUpdateListener(v -> { t = (float) v.getAnimatedValue(); invalidate(); });
        if (habis != null) anim.addListener(new android.animation.AnimatorListenerAdapter() {
            boolean batal;
            @Override public void onAnimationCancel(android.animation.Animator a) { batal = true; }
            @Override public void onAnimationEnd(android.animation.Animator a) { if (!batal) habis.run(); }
        });
        anim.start();
    }

    // ---------------------------------------------------------------- susunan
    /** Kad mengikut turutan, terbaharu dahulu. */
    private List<TaskView> kad() {
        senarai.clear();
        for (int i = 0, n = getChildCount(); i < n; i++) if (getChildAt(i) instanceof TaskView) senarai.add((TaskView) getChildAt(i));
        return senarai;
    }

    private int putaran() { return getPagedOrientationHandler() == null ? 0 : Math.round(getPagedOrientationHandler().getDegreesRotated()) % 360; }

    /** Landskap: tetingkap launcher kekal potret dan kad diputar menghadap pengguna, jadi grid memakai susunan tindanan. */
    private int pakai() { return gaya == GRID && putaran() % 180 != 0 ? TINDAN : gaya; }

    private boolean aktif() { return gaya > ASAL && gaya != BESAR && t > 0 && !showAsGrid(); }

    @Override protected int getChildDrawingOrder(int n, int i) { return pakai() == TINDAN ? n - 1 - i : super.getChildDrawingOrder(n, i); }

    @Override public boolean onPreDraw() {
        if (bar == null && gaya <= ASAL) return true;
        try {
            letakBar();
            if (gaya <= ASAL || !dalam && t == 0) return true;
            if (tatal.computeScrollOffset()) { gy = tatal.getCurrY(); invalidate(); }
            if (gaya != BESAR && t == 1 && isSplitSelectionActive() && (anim == null || !anim.isRunning())) gerak(0, 220, null);
            susun();
        } catch (Throwable e) { gagal("susun", e); }
        return true;
    }

    /** Launcher menggerakkan tatalan di sini, iaitu selepas onPreDraw: tanpa susunan semula, kad belakang tertinggal satu bingkai. */
    @Override public void computeScroll() {
        super.computeScroll();
        if (gaya == TINDAN && aktif()) try { susun(); } catch (Throwable e) { gagal("tatal", e); }
    }

    private void susun() {
        if (!aktif()) return;
        List<TaskView> l = kad();
        for (int i = 0; i < getChildCount(); i++) {
            View v = getChildAt(i);
            if (v instanceof TaskView) continue;
            m.setScale(1 - t, 1 - t);
            tetap(v, m);
        }
        if (l.isEmpty()) return;
        if (pakai() == GRID) { hadGrid(l.size()); }
        boolean tegak = putaran() % 180 != 0;
        float jarak = jarak(l, tegak);
        for (int i = 0; i < l.size(); i++) {
            View v = l.get(i);
            if (pakai() == TINDAN) tindan(v, tegak, jarak); else grid(v, i);
            tetap(v, m);
            cip(l.get(i), pakai() == GRID ? 1 - t : 1);
        }
    }

    /** Label grid menggantikan cip nama launcher; alfanya diurus launcher, jadi kita kecilkan sahaja. */
    private void cip(TaskView v, float s) {
        TaskContainer k = v.getFirstTaskContainer();
        if (k == null || k.getIconView() == null) return;
        n.setScale(s, s);
        tetap(k.getIconView(), n);
    }

    private void tetap(View v, Matrix m) {
        m.getValues(nilai);
        float s = nilai[Matrix.MSCALE_X], x = nilai[Matrix.MTRANS_X], y = nilai[Matrix.MTRANS_Y];
        boolean biasa = s == 1 && x == 0 && y == 0;
        float[] a = akhir.get(v);
        if (a == null) { if (biasa) return; akhir.put(v, a = new float[] {1, 0, 0}); }
        if (a[0] == s && a[1] == x && a[2] == y) return;
        a[0] = s; a[1] = x; a[2] = y;
        v.setAnimationMatrix(biasa ? null : m);     // RenderNode menyalin nilainya
        if (v.getParent() == this) invalidate();    // potongan dalam drawChild bergantung pada kad sebelah
    }

    /** Jarak bertanda antara kad dengan kad yang lebih lama. */
    private float jarak(List<TaskView> l, boolean tegak) {
        float j = l.size() < 2 ? 0 : tegak ? l.get(1).getTop() - l.get(0).getTop() : l.get(1).getLeft() - l.get(0).getLeft();
        return j != 0 ? j : tegak ? -Math.max(1, getHeight()) : -Math.max(1, getWidth());
    }

    /** Kedudukan kad dalam halaman: 0 di tengah, 1 = satu kad lebih lama, -1 = satu kad lebih baharu. */
    private float halaman(View v, boolean tegak, float jarak) {
        float p = tegak ? v.getY() + v.getHeight() / 2f - getScrollY() - getHeight() / 2f : v.getX() + v.getWidth() / 2f - getScrollX() - getWidth() / 2f;
        return p / jarak;
    }

    /** Kad ke-HAD dan yang lebih lama terlindung sepenuhnya, jadi ia tidak dilukis langsung. */
    private static final float HAD = 4;
    /** Jarak tengah kad daripada kad depan (nisbah lebar kad); mendatar tepat pada HAD. */
    private static float tumpuk(float d) { float u = 1 - Math.min(d, HAD) / HAD; return 0.33f * (1 - u * u * u); }
    private static float kecil(float d) { return 1 / (1 + 0.055f * Math.min(d, HAD)); }

    /**
     * Lukis hanya jalur kad lama yang terkeluar dari kad di depannya: tanpa ini setiap piksel dilukis sekali bagi
     * setiap app dalam tindanan. Kad depan yang pudar, ditarik atau diputar tidak melindungi apa-apa.
     */
    private boolean lukisTindan(Canvas c, TaskView v, long masa) {
        List<TaskView> l = kad();
        int i = l.indexOf(v);
        boolean tegak = putaran() % 180 != 0;
        float j = jarak(l, tegak), d = halaman(v, tegak, j);
        if (i < 1 || d <= 0) return super.drawChild(c, v, masa);
        TaskView a = l.get(i - 1);
        boolean lindung = a.getVisibility() == VISIBLE && a.getAlpha() == 1 && a.getScaleX() == v.getScaleX() && a.getRotation() == v.getRotation()
                && Math.abs(tegak ? a.getTranslationX() - v.getTranslationX() : a.getTranslationY() - v.getTranslationY()) < 1;
        if (!lindung) return super.drawChild(c, v, masa);
        if (d >= HAD) return false;
        float p = halaman(a, tegak, j), saiz = tegak ? a.getHeight() : a.getWidth(), arah = Math.signum(j);
        float tengah = (tegak ? getScrollY() + getHeight() / 2f : getScrollX() + getWidth() / 2f) + (p <= 0 ? p * j : tumpuk(p) * arah * saiz);
        // tepi kad depan pada sisi kad lama, ditambah ruang bucu bulatnya
        float tepi = tengah + arah * (saiz * (p <= 0 ? 1 : kecil(p)) / 2 - 40 * dp);
        float besar = 1e5f;
        int s = c.save();
        if (tegak) c.clipRect(-besar, arah < 0 ? -besar : tepi, besar, arah < 0 ? tepi : besar);
        else c.clipRect(arah < 0 ? -besar : tepi, -besar, arah < 0 ? tepi : besar, besar);
        boolean lagi = super.drawChild(c, v, masa);
        c.restoreToCount(s);
        return lagi;
    }

    private void tindan(View v, boolean tegak, float jarak) {
        float d = halaman(v, tegak, jarak);
        m.reset();
        if (d <= 0) return;                        // kad depan dan yang lebih baharu kekal di tempat launcher
        float geser = (tumpuk(d) * Math.signum(jarak) * (tegak ? v.getHeight() : v.getWidth()) - d * jarak) * t, s = 1 - (1 - kecil(d)) * t;
        // HWUI: kedudukan = left/top + matriks ini * (translationX/Y kad * titik)
        m.setScale(s, s, v.getTranslationX() + v.getWidth() / 2f, v.getTranslationY() + v.getHeight() / 2f);
        if (tegak) m.postTranslate(0, geser); else m.postTranslate(geser, 0);
    }

    // ---------------------------------------------------------------- grid
    private int lajur() { return getWidth() > getHeight() ? 4 : 2; }
    private float gap() { return 14 * dp; }
    private float kepala() { return 34 * dp; }
    private float selW() { return (getWidth() - gap() * (lajur() + 1)) / lajur(); }
    private float selH() { return selW() * 0.86f; }
    private Rect tepi() {
        WindowInsets in = getRootWindowInsets();
        if (in == null) r.setEmpty();
        else { android.graphics.Insets s = in.getInsets(WindowInsets.Type.systemBars()); r.set(s.left, s.top, s.right, s.bottom); }
        return r;
    }

    private void hadGrid(int n) {
        Rect e = tepi();
        int baris = (n + lajur() - 1) / lajur();
        float isi = baris * (selH() + kepala() + gap()), ruang = getHeight() - e.top - e.bottom - 12 * dp - 84 * dp;
        gyMaks = Math.max(0, isi - ruang);
        if (gy > gyMaks || gy < 0) gy = Math.max(0, Math.min(gyMaks, gy));
    }

    /** Petak kad ke-i pada paparan (tanpa skrol RecentsView). */
    private RectF petak(int i) {
        float w = selW(), h = selH();
        float x = gap() + i % lajur() * (w + gap()), y = tepi().top + 12 * dp + i / lajur() * (h + kepala() + gap()) + kepala() - gy;
        petak.set(x, y, x + w, y + h);
        return petak;
    }

    private int gambarAtas(View v) {
        View[] s = ((TaskView) v).getSnapshotViews();
        if (s == null || s.length == 0) return 0;
        r.set(0, 0, 1, 1);
        offset((ViewGroup) v, s[0], r);
        return r.top;
    }

    private static void offset(ViewGroup p, View v, Rect r) {
        try { p.offsetDescendantRectToMyCoords(v, r); } catch (IllegalArgumentException e) { r.setEmpty(); }
    }

    private void grid(View v, int i) {
        RectF q = petak(i);
        float s = q.width() / Math.max(1, v.getWidth()), dx = v == geser ? geserX : 0;
        int atas = gambarAtas(v);
        float ax = q.left + dx + getScrollX() - v.getX(), ay = q.top - atas * s + getScrollY() - v.getY();
        float k = 1 + (s - 1) * t;
        m.setScale(k, k);
        m.postTranslate(ax * t + v.getTranslationX() * (1 - k), ay * t + v.getTranslationY() * (1 - k));
    }

    @Override protected boolean drawChild(Canvas c, View v, long masa) {
        if (!aktif() || !(v instanceof TaskView)) return super.drawChild(c, v, masa);
        if (pakai() == TINDAN) return t == 1 ? lukisTindan(c, (TaskView) v, masa) : super.drawChild(c, v, masa);
        int i = kad().indexOf(v);
        if (i == buka) return super.drawChild(c, v, masa);
        RectF q = petak(i);
        float dx = (v == geser ? geserX : 0) + getScrollX(), dy = getScrollY();
        if (t == 1 && (q.bottom < 0 || q.top - kepala() > getHeight())) return false;
        int s = c.save();
        // potongan bermula daripada seluruh kad launcher dan mengecil ke petak grid
        float a = v.getX(), b = v.getY();
        q.offset(dx, dy);
        q.set(q.left * t + a * (1 - t), q.top * t + b * (1 - t), q.right * t + (a + v.getWidth()) * (1 - t), q.bottom * t + (b + v.getHeight()) * (1 - t));
        potong.rewind();
        potong.addRoundRect(q, 18 * dp, 18 * dp, Path.Direction.CW);
        c.clipPath(potong);
        boolean lagi = super.drawChild(c, v, masa);
        c.restoreToCount(s);
        label(c, (TaskView) v, q);
        return lagi;
    }

    private void label(Canvas c, TaskView v, RectF q) {
        TaskContainer k = v.getFirstTaskContainer();
        Task g = k == null ? null : k.getTask();
        if (g == null) return;
        int a = Math.round(255 * t * v.getAlpha());
        float x = q.left + 4 * dp, y = q.top - kepala() + 5 * dp;
        Drawable d = g.icon;
        if (d != null) {
            int s = Math.round(22 * dp), alfa = d.getAlpha();
            r.set(d.getBounds());
            c.save();
            c.translate(x, y);
            d.setBounds(0, 0, s, s);
            d.setAlpha(a);
            d.draw(c);
            d.setAlpha(alfa);
            d.setBounds(r);
            c.restore();
            x += s + 8 * dp;
        }
        if (g.title == null) return;
        nama.setColor(gelap() ? 0xFFFFFFFF : 0xFF15171C);
        nama.setAlpha(a);
        CharSequence s = TextUtils.ellipsize(g.title, nama, q.right - x, TextUtils.TruncateAt.END);
        c.drawText(s, 0, s.length(), x, y + 11 * dp - (nama.ascent() + nama.descent()) / 2, nama);
    }

    /** Launcher hanya memuat dua kad di kiri dan kanan; grid perlukan semua yang nampak. */
    @Override public void loadVisibleTaskData() {
        super.loadVisibleTaskData();
        if (pakai() != GRID || !dalam || rosak) return;
        try {
            ArrayList<Integer> id = new ArrayList<>();
            List<TaskView> l = kad();
            for (int i = 0; i < l.size(); i++) {
                RectF q = petak(i);
                if (q.bottom < -selH() || q.top > getHeight() + selH()) continue;
                TaskContainer k = l.get(i).getFirstTaskContainer();
                if (k != null && k.getTask() != null) id.add(k.getTask().key.id);
            }
            if (id.isEmpty()) return;
            java.lang.reflect.Field f = RecentsView.class.getDeclaredField("mRecentsViewModel");
            f.setAccessible(true);
            Object vm = f.get(this);
            if (vm != null) vm.getClass().getMethod("updateVisibleTasks", List.class).invoke(vm, id);
        } catch (Throwable e) { gagal("muat", e); }
    }

    /** Pengawal leret launcher bekerja pada kedudukan asal kad, jadi dalam grid tiada kad untuknya. */
    @Override public boolean isTaskViewVisible(TaskView v) { return !(pakai() == GRID && t > 0) && super.isTaskViewVisible(v); }

    // ---------------------------------------------------------------- sentuhan
    private final Runnable lama = () -> {
        if (tekan == null || bergerak) return;
        dipegang = true;
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        menu((TaskView) tekan, x0, y0);
    };

    /** Kad paling atas pada titik yang dilihat. */
    private View di(float x, float y) {
        List<TaskView> l = kad();
        boolean tegak = putaran() % 180 != 0;
        float j = l.isEmpty() ? 1 : jarak(l, tegak);
        for (int i = 0; i < l.size(); i++) {
            TaskView v = l.get(i);
            if (v.getAlpha() < 0.1f) continue;
            if (pakai() == GRID && t > 0) {
                RectF q = petak(i);
                if (x >= q.left && x < q.right && y >= q.top - kepala() && y < q.bottom) return v;
                continue;
            }
            if (pakai() == TINDAN && t > 0) tindan(v, tegak, j); else m.reset();
            petak.set(0, 0, v.getWidth(), v.getHeight());
            petak.offset(v.getTranslationX(), v.getTranslationY());
            m.mapRect(petak);
            petak.offset(v.getLeft() - getScrollX(), v.getTop() - getScrollY());
            if (petak.contains(x, y)) return v;
        }
        return null;
    }

    @Override public boolean dispatchTouchEvent(MotionEvent e) {
        if (gaya <= ASAL || !dalam || isyarat || isSplitSelectionActive()) return super.dispatchTouchEvent(e);
        try {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    sentuhan++;
                    x0 = xl = e.getX();
                    y0 = yl = e.getY();
                    bergerak = dipegang = menegak = false;
                    tekan = di(x0, y0);
                    utama.removeCallbacks(lama);
                    if (tekan != null) utama.postDelayed(lama, ViewConfiguration.getLongPressTimeout());
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (!bergerak && Math.hypot(e.getX() - x0, e.getY() - y0) > slop) {
                        bergerak = true;
                        menegak = Math.abs(e.getY() - y0) > Math.abs(e.getX() - x0);
                        utama.removeCallbacks(lama);
                    }
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    utama.removeCallbacks(lama);
                    break;
                default:
            }
            if (dipegang) return batal(e);
            if (pakai() == GRID && t > 0) return sentuhGrid(e);
            if (pakai() == TINDAN && t > 0 && e.getActionMasked() == MotionEvent.ACTION_UP && !bergerak && tekan != null) {
                List<TaskView> l = kad();
                boolean tegak = putaran() % 180 != 0;
                if (halaman(tekan, tegak, jarak(l, tegak)) > 0.25f) {
                    // kad di belakang: bawa ke depan dahulu, kemudian buka dari situ
                    View v = tekan;
                    batal(e);
                    int ke = indexOfChild(v);
                    snapToPage(ke);
                    bukaBila(v, sentuhan, 0);
                    return true;
                }
            }
        } catch (Throwable x) { gagal("sentuh", x); }
        return super.dispatchTouchEvent(e);
    }

    private boolean batal(MotionEvent e) {
        MotionEvent c = MotionEvent.obtain(e);
        c.setAction(MotionEvent.ACTION_CANCEL);
        super.dispatchTouchEvent(c);
        c.recycle();
        return true;
    }

    /** Buka kad sebaik ia sampai di depan. Sentuhan baharu membatalkannya. */
    private void bukaBila(View v, int giliran, int cuba) {
        utama.postDelayed(() -> {
            if (giliran != sentuhan || !dalam || isyarat || v.getParent() != this) return;
            boolean tegak = putaran() % 180 != 0;
            if (Math.abs(halaman(v, tegak, jarak(kad(), tegak))) > 0.02f && cuba < 45) { bukaBila(v, giliran, cuba + 1); return; }
            Log.i(TAG, "buka kad " + indexOfChild(v));
            v.performClick();
        }, 16);
    }

    private boolean sentuhGrid(MotionEvent e) {
        if (buka >= 0) return true;
        float x = e.getX(), y = e.getY();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (!tatal.isFinished()) { tatal.abortAnimation(); tekan = null; }
                laju = VelocityTracker.obtain();
                break;
            case MotionEvent.ACTION_MOVE:
                if (bergerak && menegak) { gy = Math.max(0, Math.min(gyMaks, gy - (y - yl))); loadVisibleTaskData(); invalidate(); }
                else if (bergerak && tekan != null) { geser = tekan; geserX = x - x0; invalidate(); }
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                float vx = 0, vy = 0;
                if (laju != null) { laju.computeCurrentVelocity(1000); vx = laju.getXVelocity(); vy = laju.getYVelocity(); laju.recycle(); laju = null; }
                boolean habis = e.getActionMasked() == MotionEvent.ACTION_UP;
                if (geser != null) lepasGeser(habis && (Math.abs(geserX) > selW() * 0.45f || Math.abs(vx) > 900 * dp && vx * geserX > 0));
                else if (bergerak && menegak) { tatal.fling(0, (int) gy, 0, (int) -vy, 0, 0, 0, (int) gyMaks); utama.postDelayed(this::loadVisibleTaskData, 400); invalidate(); }
                else if (habis && tekan != null) bukaGrid((TaskView) tekan);
                break;
            default:
        }
        if (laju != null) laju.addMovement(e);
        xl = x;
        yl = y;
        return true;
    }

    private void lepasGeser(boolean buang) {
        TaskView v = (TaskView) geser;
        ValueAnimator a = ValueAnimator.ofFloat(geserX, buang ? Math.signum(geserX) * getWidth() : 0);
        a.setDuration(220);
        a.setInterpolator(LEMBUT);
        a.addUpdateListener(q -> { geserX = (float) q.getAnimatedValue(); invalidate(); });
        a.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator q) {
                try { if (buang && v.getParent() == CusRomLauncherRecent.this) { v.setAlpha(0); dismissTaskView(v, true); utama.postDelayed(CusRomLauncherRecent.this::kiraRam, 900); } }
                catch (Throwable e) { gagal("buang", e); }
                geser = null;
                geserX = 0;
                invalidate();
            }
        });
        a.start();
    }

    /** Kad membesar ke tempat yang launcher jangka, kemudian launcher membukanya seperti biasa. */
    private void bukaGrid(TaskView v) {
        int i = indexOfChild(v);
        if (i < 0) return;
        buka = kad().indexOf(v);
        setCurrentPage(i);
        gerak(0, 240, () -> { buka = -1; if (dalam) v.performClick(); });
    }

    // ---------------------------------------------------------------- menu kad
    private boolean gelap() { return (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES; }
    private int warna(int terang, int malam) { return getContext().getColor(gelap() ? malam : terang); }

    private GradientDrawable latar(int w, float j) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(w);
        g.setCornerRadius(j * dp);
        return g;
    }

    private void menu(TaskView v, float x, float y) {
        try {
            if (hidup()) {
                // selagi app hidup, butang kembali pergi kepadanya, bukan kepada menu: tukar kepada gambar dahulu seperti launcher asal
                int giliran = sentuhan;
                float mx = x, my = y;
                jadiGambar(() -> {
                    if (giliran == sentuhan && dalam && !isyarat && v.getParent() == this) menu(v, mx, my);
                });
                return;
            }
            TaskContainer k = v.getFirstTaskContainer();
            List<?> l = k == null ? null : getTaskOverlayFactory().getEnabledShortcuts(v, k);
            if (l == null || l.isEmpty()) return;
            LinearLayout b = new LinearLayout(getContext());
            b.setOrientation(LinearLayout.VERTICAL);
            b.setPadding(0, px(8), 0, px(8));
            b.setBackground(latar(warna(android.R.color.system_neutral1_10, android.R.color.system_neutral1_800), 24));
            b.setClipToOutline(true);
            int teks = warna(android.R.color.system_neutral1_900, android.R.color.system_neutral1_50);
            PopupWindow w = new PopupWindow(b, px(232), ViewGroup.LayoutParams.WRAP_CONTENT, true);
            for (Object o : l) {
                SystemShortcut s = (SystemShortcut) o;
                LinearLayout q = new LinearLayout(getContext());
                q.setGravity(Gravity.CENTER_VERTICAL);
                q.setPadding(px(20), 0, px(20), 0);
                q.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22808080), null, latar(0xFFFFFFFF, 0)));
                View ikon = new View(getContext());
                TextView n = new TextView(getContext());
                n.setTextSize(15);
                n.setTextColor(teks);
                s.setIconAndLabelFor(ikon, n);
                ikon.setBackgroundTintList(ColorStateList.valueOf(teks));
                q.addView(ikon, new LinearLayout.LayoutParams(px(22), px(22)));
                LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(0, -2, 1);
                np.leftMargin = px(16);
                q.addView(n, np);
                q.setContentDescription(n.getText());
                q.setOnClickListener(z -> { w.dismiss(); s.onClick(z); utama.postDelayed(this::kiraRam, 900); });
                b.addView(q, new LinearLayout.LayoutParams(-1, px(48)));
            }
            w.setElevation(12 * dp);
            w.setOutsideTouchable(true);
            w.setBackgroundDrawable(b.getBackground());
            int tinggi = l.size() * px(48) + px(16), pus = putaran();
            if (pus % 180 != 0) {
                int sisi = Math.max(tinggi, px(232));
                FrameLayout f = new FrameLayout(getContext());
                b.setRotation(pus);
                f.addView(b, new FrameLayout.LayoutParams(px(232), tinggi, Gravity.CENTER));
                w.setContentView(f);
                w.setWidth(sisi);
                w.setHeight(sisi);
                w.setBackgroundDrawable(null);
                w.setElevation(0);
                b.setElevation(12 * dp);
                y += (tinggi / 3f) - sisi / 2f;
                x += px(116) - sisi / 2f;
                tinggi = sisi;
                y += tinggi / 3f;
            }
            int[] at = new int[2];
            getLocationInWindow(at);
            int mx = Math.round(Math.max(px(12), Math.min(getWidth() - w.getWidth() - px(12), x - px(116))));
            int my = Math.round(Math.max(tepi().top + px(12), Math.min(getHeight() - tinggi - px(48), y - tinggi / 3f)));
            menu = w;
            w.setOnDismissListener(() -> menu = null);
            w.showAtLocation(this, Gravity.TOP | Gravity.LEFT, at[0] + mx, at[1] + my);
            Log.i(TAG, "menu " + l.size());
        } catch (Throwable e) { gagal("menu", e); }
    }

    // ---------------------------------------------------------------- RAM dan buang semua
    private int px(float v) { return Math.round(v * dp); }

    /** Bar kita dalam kandungan tetingkap launcher; butang asal launcher ditolak keluar skrin dan terus diurus launcher. */
    private void pasangBar() {
        OverviewActionsView a = getActionsView();
        ViewGroup akar = getRootView().findViewById(android.R.id.content);
        if (akar == null && getRootView() instanceof FrameLayout) akar = (ViewGroup) getRootView();   // Recents dalam tetingkap sendiri
        if (a == null || akar == null) { if (gaya > ASAL) utama.postDelayed(() -> { if (bar == null && gaya > ASAL && getActionsView() != null) pasangBar(); }, 500); return; }
        View asal = a.findViewById(getResources().getIdentifier("action_buttons", "id", getContext().getPackageName()));
        if (bar != null) { akar.removeView(bar); bar = null; }
        if (asal == null) return;
        asal.setTranslationY(gaya > ASAL ? 100000 : 0);
        if (gaya <= ASAL) return;
        int muka = warna(android.R.color.system_neutral2_50, android.R.color.system_neutral2_800);
        int teks = warna(android.R.color.system_neutral1_900, android.R.color.system_neutral1_50);
        int utamaW = warna(android.R.color.system_accent1_600, android.R.color.system_accent1_200);
        int atas = warna(android.R.color.system_accent1_0, android.R.color.system_accent1_800);
        bar = new LinearLayout(getContext());
        bar.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout kiri = new LinearLayout(getContext());
        kiri.setOrientation(LinearLayout.VERTICAL);
        kiri.setGravity(Gravity.CENTER_VERTICAL);
        kiri.setPadding(px(18), 0, px(18), 0);
        kiri.setBackground(latar(muka, 24));
        ram = teks(teks);
        meter = new Meter(getContext(), utamaW, teks & 0xFFFFFF | 0x26000000);
        kiri.addView(ram);
        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(-1, px(4));
        mp.topMargin = px(4);
        kiri.addView(meter, mp);
        bar.addView(kiri, new LinearLayout.LayoutParams(0, px(48), 1.15f));
        TextView semua = teks(atas);
        semua.setGravity(Gravity.CENTER);
        semua.setText(getResources().getIdentifier("recents_clear_all", "string", getContext().getPackageName()));
        semua.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33000000), latar(utamaW, 24), null));
        semua.setOnClickListener(v -> { if (t > 0 && pakai() == GRID) buangGrid(); else buangSemua(); });
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(0, px(48), 1);
        sp.leftMargin = px(10);
        bar.addView(semua, sp);
        bar.setElevation(6 * dp);
        bar.setClipChildren(false);
        bar.setVisibility(INVISIBLE);
        akar.addView(bar, new FrameLayout.LayoutParams(px(320), px(48), Gravity.TOP | Gravity.LEFT));
        kiraRam();
    }

    private TextView teks(int w) {
        TextView v = new TextView(getContext());
        v.setTextSize(14);
        v.setSingleLine();
        v.setTextColor(w);
        v.setTypeface(nama.getTypeface());
        return v;
    }

    @Override protected void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        if (bar != null) utama.post(() -> { try { pasangBar(); } catch (Throwable e) { gagal("bar", e); } });
    }

    private void pudar(float ke) {
        if (pudarA != null) pudarA.cancel();
        pudarA = ValueAnimator.ofFloat(nampak, ke);
        pudarA.setDuration(ke == 1 ? 220 : 140);
        pudarA.addUpdateListener(v -> { nampak = (float) v.getAnimatedValue(); if (bar != null) bar.invalidate(); });
        pudarA.start();
    }

    /** Dipanggil sebelum setiap bingkai: bar mengikut kad, bar navigasi dan arah telefon. */
    private void letakBar() {
        if (bar == null) return;
        float a = isSplitSelectionActive() || kad().isEmpty() ? 0 : t * nampak;
        int lihat = a > 0.01f ? VISIBLE : INVISIBLE;
        if (bar.getVisibility() != lihat) bar.setVisibility(lihat);
        if (lihat != VISIBLE) return;
        bar.setAlpha(a);
        int pus = putaran(), w = getWidth(), h = getHeight();
        boolean sisi = pus % 180 != 0;
        Rect e = tepi();
        int lebar = Math.min((sisi ? h - e.top - e.bottom : w) - px(40), px(420));
        if (bar.getLayoutParams().width != lebar && lebar > 0) {
            bar.getLayoutParams().width = lebar;
            utama.post(bar::requestLayout);
        }
        View k = kad().get(0);
        float cx = w / 2f, cy;
        if (sisi) {                                // bawah pengguna ialah sisi kiri (90) atau kanan (270) tetingkap
            float ruang = Math.max((w - k.getWidth()) / 4f, 32 * dp);
            cx = pus == 90 ? ruang + e.left : w - ruang - e.right;
            cy = (h + e.top - e.bottom) / 2f;
        } else {
            float bawah = h - e.bottom - 40 * dp;
            cy = pakai() == GRID ? bawah : Math.min(bawah, k.getTop() + k.getHeight() + 44 * dp);
        }
        bar.setRotation(sisi ? pus : 0);
        bar.setTranslationX(cx - bar.getWidth() / 2f);
        bar.setTranslationY(cy - bar.getHeight() / 2f);
    }

    private void buangGrid() {
        ValueAnimator a = ValueAnimator.ofFloat(1, 0);
        a.setDuration(200);
        a.addUpdateListener(q -> { for (TaskView v : kad()) v.setAlpha((float) q.getAnimatedValue()); });
        a.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator q) { buangSemua(); }
        });
        a.start();
    }

    private void buangSemua() {
        try { getClearAllButton().performClick(); } catch (Throwable e) { gagal("buang semua", e); }
        utama.postDelayed(this::kiraRam, 1200);
        Log.i(TAG, "buang semua");
    }

    private void kiraRam() {
        if (ram == null) return;
        ActivityManager.MemoryInfo i = new ActivityManager.MemoryInfo();
        getContext().getSystemService(ActivityManager.class).getMemoryInfo(i);
        double gb = 1024.0 * 1024 * 1024, guna = (i.totalMem - i.availMem) / gb, semua = i.totalMem / gb;
        ram.setText(String.format(Locale.ROOT, "RAM %.1f / %.1f GB", guna, semua));
        meter.isi((float) (guna / semua));
    }

    private static final class Meter extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int depan, belakang;
        private float isi;

        Meter(Context c, int depan, int belakang) { super(c); this.depan = depan; this.belakang = belakang; }

        void isi(float ke) {
            ValueAnimator a = ValueAnimator.ofFloat(isi, ke);
            a.setDuration(500);
            a.setInterpolator(LEMBUT);
            a.addUpdateListener(q -> { isi = (float) q.getAnimatedValue(); invalidate(); });
            a.start();
        }

        @Override protected void onDraw(Canvas c) {
            float h = getHeight();
            p.setColor(belakang);
            c.drawRoundRect(0, 0, getWidth(), h, h, h, p);
            p.setColor(depan);
            c.drawRoundRect(0, 0, getWidth() * isi, h, h, h, p);
        }
    }
}
