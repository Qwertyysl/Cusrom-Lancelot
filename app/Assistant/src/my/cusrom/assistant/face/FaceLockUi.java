package my.cusrom.assistant.face;

import android.content.Context;
import android.graphics.PixelFormat;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.WindowManager;
import my.cusrom.assistant.helper.SystemHelperService;

/**
 * Ikon Face ID di atas skrin kunci (tengah atas, bawah bar status), ditunjukkan hanya semasa
 * imbasan dan keputusannya. Tetingkap TYPE_ACCESSIBILITY_OVERLAY milik SystemHelperService:
 * satu-satunya jenis tetingkap app yang dilukis di atas keyguard tanpa kebenaran sistem.
 * Tidak boleh disentuh / difokus, jadi skrin kunci berfungsi seperti biasa di bawahnya.
 * Tanpa servis aksesibiliti CusRom, ikon tidak dipaparkan (face unlock tetap jalan).
 */
public final class FaceLockUi {
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static FaceGlyphView view;
    private static SystemHelperService owner;
    private static final Runnable HIDE = FaceLockUi::hideNow;
    /** Pengguna dah leret ke pad PIN: jangan lukis di atas teks PIN sehingga skrin mati / dikunci semula. */
    private static volatile boolean suppressed;

    private FaceLockUi() { }

    static boolean enabled(Context c) {
        return c.getSharedPreferences("face", Context.MODE_PRIVATE).getBoolean("lock_icon", true);
    }

    /** Kamera dibuka: muka dalam bulatan + lengkok berputar. */
    static void scanning(Context c) {
        if (!enabled(c) || suppressed) return;
        main.post(() -> {
            if (suppressed || !FaceTrustAgent.isLocked() || !ensure()) return;
            main.removeCallbacks(HIDE);
            view.set(FaceGlyphView.SCAN);
        });
    }

    /** Muka padan: mangga terbuka. Kekal sehingga skrin kunci dibuka / skrin mati. */
    static void matched() {
        main.post(() -> {
            if (view == null) return;
            main.removeCallbacks(HIDE);
            view.set(FaceGlyphView.OPEN);
            main.postDelayed(HIDE, 15000);   // jaring keselamatan
        });
    }

    /** Muka dikesan tetapi tak padan: gegar; kali terakhir (PIN akan muncul) terus sembunyi. */
    static void failed(boolean last) {
        main.post(() -> {
            if (view == null) return;
            main.removeCallbacks(HIDE);
            view.set(FaceGlyphView.FAIL);
            if (last) { main.postDelayed(HIDE, 500); return; }
            main.postDelayed(() -> { if (view != null && view.state() == FaceGlyphView.FAIL) view.set(FaceGlyphView.LOCK); }, 700);
            main.postDelayed(HIDE, 2500);
        });
    }

    /** Imbasan tamat tanpa muka: kembali ke mangga tertutup, kemudian sembunyi. */
    static void idle() {
        main.post(() -> {
            if (view == null || view.state() == FaceGlyphView.OPEN) return;
            main.removeCallbacks(HIDE);
            view.set(FaceGlyphView.LOCK);
            main.postDelayed(HIDE, 1500);
        });
    }

    /** Skrin mati / kunci dibuka (dari SystemHelperService). */
    public static void hide() { main.post(HIDE); }

    /** Pad PIN dibuka oleh pengguna. */
    static void suppress() { suppressed = true; hide(); }

    /** Skrin mati / peranti dikunci semula: ikon boleh muncul lagi. */
    public static void reset() { suppressed = false; hide(); }

    private static boolean ensure() {
        SystemHelperService s = SystemHelperService.get();
        if (s == null) return false;
        if (view != null && owner == s && view.isAttachedToWindow()) return true;
        hideNow();
        try {
            int size = Math.round(38 * s.getResources().getDisplayMetrics().density);   // kecil: elak bertindih teks skrin kunci
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(size, size,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
            lp.y = statusBar(s);   // tetingkap 38 dp, glyph 26 dp di tengah: ruang untuk gegaran
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
            lp.setFitInsetsTypes(0);   // y diukur dari tepi atas skrin
            lp.setTitle("CusRomFaceGlyph");
            FaceGlyphView v = new FaceGlyphView(s);
            s.getSystemService(WindowManager.class).addView(v, lp);
            view = v;
            owner = s;
            return true;
        } catch (Exception e) {
            Log.w(FaceTrustAgent.TAG, "ikon kunci", e);
            view = null;
            owner = null;
            return false;
        }
    }

    private static int statusBar(Context c) {
        int id = c.getResources().getIdentifier("status_bar_height", "dimen", "android");
        return id > 0 ? c.getResources().getDimensionPixelSize(id) : 0;
    }

    private static void hideNow() {
        main.removeCallbacks(HIDE);
        if (view == null) return;
        try { owner.getSystemService(WindowManager.class).removeViewImmediate(view); } catch (Exception ignored) { }
        view = null;
        owner = null;
    }
}
