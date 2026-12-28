package my.cusrom.assistant.cc;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.hardware.HardwareBuffer;
import android.os.Handler;
import android.os.SystemClock;
import android.util.Log;
import android.view.Display;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import my.cusrom.assistant.helper.Features;

/**
 * Tema kaca Pusat Kawalan. Skrin digambar SEKALI semasa panel dibuka, kemudian dikecilkan dan dikaburkan
 * dalam Rust (app/rust/core/src/glass.rs). Bitmap kecil itu dilukis sebagai latar legap, jadi kos GPU setiap
 * bingkai sama seperti latar warna rata; tiada kabur masa nyata.
 *
 * Gagal di mana-mana (pustaka tiada, gambar ditolak, lambat) = latar legap biasa.
 */
public final class Glass {
    /** Tetapan app: true (lalai) = kaca, false = legap. */
    public static final String KEY = "cc_glass";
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

    private static native boolean backdrop(Bitmap src, Bitmap out, int radius, int tint, float mix, float sat);

    public static boolean enabled(Context c) {
        return LIB && Features.prefs(c).getBoolean(KEY, true);
    }

    public static void setEnabled(Context c, boolean on) {
        Features.prefs(c).edit().putBoolean(KEY, on).apply();
    }

    /**
     * Hantar latar kabur skrin kepada `done` pada thread utama; null jika tidak dapat. `keep`: panel dibina semula
     * (tema bertukar), jadi gambar yang sama diwarnakan semula; gambar baharu akan mengandungi panel itu sendiri.
     */
    static void capture(AccessibilityService svc, Handler h, int tint, boolean keep, Consumer<Bitmap> done) {
        long t0 = SystemClock.uptimeMillis();
        if (raw != null && (keep || t0 - rawAt < REUSE_MS)) {
            done.accept(tinted(raw, tint));
            return;
        }
        if (keep) { done.accept(null); return; }
        final boolean dk = dark;
        try {
            svc.takeScreenshot(Display.DEFAULT_DISPLAY, WORK, new AccessibilityService.TakeScreenshotCallback() {
                @Override public void onSuccess(AccessibilityService.ScreenshotResult r) {
                    Bitmap small = null, out = null;
                    try (HardwareBuffer hb = r.getHardwareBuffer()) {
                        small = shrink(Bitmap.wrapHardwareBuffer(hb, r.getColorSpace()), dk);
                        out = small == null ? null : tinted(small, tint);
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

    private static Bitmap shrink(Bitmap hw, boolean dark) {
        if (hw == null) return null;
        Bitmap sw = hw.copy(Bitmap.Config.ARGB_8888, false);
        hw.recycle();
        if (sw == null) return null;
        Bitmap out = Bitmap.createBitmap(Math.max(1, sw.getWidth() / SHRINK), Math.max(1, sw.getHeight() / SHRINK),
                Bitmap.Config.ARGB_8888);
        boolean ok = backdrop(sw, out, RADIUS, 0, 0f, dark ? 1.25f : 1.35f);
        sw.recycle();
        return ok ? out : null;
    }

    /** Campuran cukup kuat supaya teks kekal terbaca di atas apa-apa gambar. */
    private static Bitmap tinted(Bitmap small, int tint) {
        Bitmap out = Bitmap.createBitmap(small.getWidth(), small.getHeight(), Bitmap.Config.ARGB_8888);
        return backdrop(small, out, 0, tint & 0xFFFFFF, dark ? 0.58f : 0.62f, 1f) ? out : null;
    }

    /** Kandungan skrin tidak disimpan selepas panel ditutup. */
    static void forget() { raw = null; }

    /** Bitmap kecil dibentang ke seluruh tetingkap dengan penapisan bilinear. */
    static final class Backdrop extends Drawable {
        private final Bitmap b;
        private final Paint p = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);

        Backdrop(Bitmap b) { this.b = b; }

        @Override public void draw(Canvas c) { c.drawBitmap(b, null, getBounds(), p); }
        @Override public void setAlpha(int a) { p.setAlpha(a); }
        @Override public void setColorFilter(ColorFilter f) { p.setColorFilter(f); }
        @Override public int getOpacity() { return PixelFormat.OPAQUE; }
    }

    /** Bentuk jubin; dalam tema kaca, tepinya memantulkan cahaya. Tema legap: sama seperti GradientDrawable. */
    static GradientDrawable shape() { return active ? new Pane() : new GradientDrawable(); }

    private static final class Pane extends GradientDrawable {
        private final Rim rim = new Rim();
        private float rad;
        private boolean oval, lit = true;

        @Override public void setCornerRadius(float r) { super.setCornerRadius(r); rad = r; }
        @Override public void setShape(int s) { super.setShape(s); oval = s == OVAL; }
        /** Jubin hidup berwarna penuh: tiada pantulan kaca. */
        @Override public void setColor(int argb) { super.setColor(argb); lit = (argb >>> 24) < 0xF0; }

        @Override public void draw(Canvas c) {
            super.draw(c);
            Rect b = getBounds();
            if (lit) rim.draw(c, b.left, b.top, b.right, b.bottom, oval ? Math.min(b.width(), b.height()) / 2f : rad);
        }
    }

    /** Garis cahaya nipis: lembut di atas, hilang di tengah, terang di bawah. */
    static final class Rim {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private float top = Float.NaN, bottom;

        void draw(Canvas c, float l, float t, float rt, float b, float rad) {
            float w = Math.max(1.5f, Resources.getSystem().getDisplayMetrics().density * 1.1f);
            if (t != top || b != bottom) {
                top = t;
                bottom = b;
                int hi = dark ? 0x47FFFFFF : 0xB3FFFFFF, mid = dark ? 0x0FFFFFFF : 0x40FFFFFF, lo = dark ? 0x73FFFFFF : 0xE6FFFFFF;
                p.setStyle(Paint.Style.STROKE);
                p.setShader(new LinearGradient(0, t, 0, b, new int[] {hi, mid, mid, lo},
                        new float[] {0f, 0.35f, 0.62f, 1f}, Shader.TileMode.CLAMP));
            }
            p.setStrokeWidth(w);
            r.set(l + w / 2, t + w / 2, rt - w / 2, b - w / 2);
            float q = Math.max(0f, Math.min(rad, Math.min(rt - l, b - t) / 2f) - w / 2);
            c.drawRoundRect(r, q, q, p);
        }
    }
}
