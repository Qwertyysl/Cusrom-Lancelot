package my.cusrom.assistant.cc;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.drawable.GradientDrawable;
import android.hardware.HardwareBuffer;
import android.os.Handler;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;
import android.view.Display;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import my.cusrom.glass.GlassKit;

/**
 * Tema kaca Pusat Kawalan. Skrin digambar SEKALI semasa panel dibuka, kemudian dikecilkan dan dikaburkan
 * dalam Rust (app/rust/core/src/glass.rs). Bitmap kecil itu dilukis sebagai latar legap, jadi kos GPU setiap
 * bingkai sama seperti latar warna rata; tiada kabur masa nyata.
 *
 * Gagal di mana-mana (pustaka tiada, gambar ditolak, lambat) = latar legap biasa.
 */
public final class Glass {
    /** Panel tidak menunggu gambar lebih lama daripada ini. */
    static final long WAIT_MS = 220;
    /** Android menolak gambar kedua dalam 333 ms; gambar lama yang masih segar dipakai semula. */
    static final long REUSE_MS = 700;
    private static final int SHRINK = 12, RADIUS = 3;

    private static final boolean LIB;
    private static final ExecutorService WORK = Executors.newSingleThreadExecutor(r -> new Thread(r, "cusrom-kaca"));
    /** Gambar kecil tanpa warna tema. */
    private static Bitmap raw;
    private static long rawAt;

    /** Panel yang sedang dibina memakai kaca (ditetapkan oleh Cc.theme). */
    static boolean active;
    static boolean dark;

    static {
        boolean ok = false;
        try {
            System.loadLibrary("cusassistant");
            ok = true;
        } catch (Throwable t) {
            Log.w(Cc.TAG, "kaca: pustaka", t);
        }
        LIB = ok;
    }

    private Glass() { }

    private static native boolean backdrop(Bitmap src, Bitmap out, int radius, int tint, float mix, float lo, float hi,
            float chroma);

    public static boolean enabled(Context c) { return LIB && GlassKit.on(c); }

    /** Berkuat kuasa di semua app CusRom, Pusat Kawalan dan laci app. */
    public static void setEnabled(Context c, boolean on) {
        Settings.Global.putInt(c.getContentResolver(), GlassKit.KEY, on ? 1 : 0);
    }

    /**
     * Hantar latar kabur skrin kepada `done` pada thread utama; null jika tidak dapat. `keep`: panel dibina semula
     * (tema bertukar), jadi gambar yang sama diwarnakan semula; gambar baharu akan mengandungi panel itu sendiri.
     */
    static void capture(AccessibilityService svc, Handler h, int tint, boolean keep, Consumer<Bitmap> done) {
        long t0 = SystemClock.uptimeMillis();
        if (raw != null && (keep || t0 - rawAt < REUSE_MS)) {
            done.accept(tinted(raw, tint, dark));
            return;
        }
        if (keep) { done.accept(null); return; }
        final boolean dk = dark;
        try {
            svc.takeScreenshot(Display.DEFAULT_DISPLAY, WORK, new AccessibilityService.TakeScreenshotCallback() {
                @Override public void onSuccess(AccessibilityService.ScreenshotResult r) {
                    Bitmap small = null, out = null;
                    try (HardwareBuffer hb = r.getHardwareBuffer()) {
                        small = shrink(Bitmap.wrapHardwareBuffer(hb, r.getColorSpace()));
                        out = small == null ? null : tinted(small, tint, dk);
                    } catch (Throwable t) {
                        Log.w(Cc.TAG, "kaca", t);
                    }
                    final Bitmap keepRaw = small, res = out;
                    h.post(() -> {
                        raw = keepRaw;
                        rawAt = SystemClock.uptimeMillis();
                        Log.i(Cc.TAG, "kaca " + (res != null) + " " + (rawAt - t0) + " ms");
                        done.accept(res);
                    });
                }

                @Override public void onFailure(int code) {
                    Log.w(Cc.TAG, "kaca: gambar skrin ditolak " + code);
                    h.post(() -> done.accept(null));
                }
            });
        } catch (Throwable t) {
            Log.w(Cc.TAG, "kaca: gambar skrin", t);
            done.accept(null);
        }
    }

    private static Bitmap shrink(Bitmap hw) {
        if (hw == null) return null;
        Bitmap sw = hw.copy(Bitmap.Config.ARGB_8888, false);
        hw.recycle();
        if (sw == null) return null;
        Bitmap out = blurred(sw, sw.getWidth() / SHRINK, sw.getHeight() / SHRINK, RADIUS);
        sw.recycle();
        return out;
    }

    /** Kecilkan dan kaburkan (dipotong di tengah jika nisbahnya berbeza); null jika saiz sumber terlalu kecil. */
    static Bitmap blurred(Bitmap src, int w, int h, int radius) {
        if (!LIB) return null;
        w = Math.max(1, w);
        h = Math.max(1, h);
        Bitmap in = GlassProvider.crop(src, h / (float) w), out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        return backdrop(in, out, radius, 0, 0f, 0f, 255f, 1f) ? out : null;
    }

    /** Warna tema dan julat kecerahan yang menjamin kontras teks (diuji dalam glass.rs dengan nilai yang sama). */
    static Bitmap tinted(Bitmap small, int tint, boolean dark) {
        Bitmap out = Bitmap.createBitmap(small.getWidth(), small.getHeight(), Bitmap.Config.ARGB_8888);
        return backdrop(small, out, 0, tint & 0xFFFFFF, 0.25f, dark ? 14f : 196f, dark ? 62f : 247f, 0.42f) ? out : null;
    }

    /** Kandungan skrin tidak disimpan selepas panel ditutup. */
    static void forget() { raw = null; }

    /** Bentuk jubin; dalam tema kaca, tepinya memantulkan cahaya. */
    static GradientDrawable shape() { return active ? new GlassKit.Pane(dark) : new GradientDrawable(); }
}
