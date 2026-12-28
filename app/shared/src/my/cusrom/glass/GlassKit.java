package my.cusrom.glass;

import android.app.Activity;
import android.content.Context;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import java.io.File;
import java.io.FileOutputStream;

/**
 * Tema kaca kongsi Assistant, Kamera dan Browser (sumber yang sama dikompil ke dalam setiap app).
 * Latar = kertas dinding yang sudah dikaburkan dan diwarnakan oleh Rust dalam Assistant (GlassProvider), kira-kira
 * 90x200 piksel, dilukis legap. Tiada kabur masa nyata. Tiada Assistant (app dipasang pada phone lain) = tema legap.
 */
public final class GlassKit {
    /** Settings.Global: 1 (lalai) = kaca, 0 = legap. Ditulis dari UI/UX. */
    public static final String KEY = "cusrom_glass";
    private static final Uri SRC = Uri.parse("content://my.cusrom.assistant.glass");

    private static Bitmap wall;
    private static int wallTint;
    private static boolean wallDark;

    private GlassKit() { }

    public static boolean on(Context c) {
        try {
            return Settings.Global.getInt(c.getContentResolver(), KEY, 1) == 1;
        } catch (Throwable t) {
            return false;
        }
    }

    // ------------------------------------------------------------------ latar
    private static final long CHECK_MS = 20_000;
    private static long checkedAt;

    /**
     * Kertas dinding kabur untuk tema semasa; null = guna latar legap. Simpanan dipakai serta-merta dan disemak di
     * latar belakang, jadi kertas dinding baharu muncul pada pembukaan berikutnya. Hanya panggilan pertama selepas
     * pasang (tiada simpanan) menunggu Assistant.
     */
    public static synchronized Bitmap wall(Context c, int tint, boolean dark) {
        if (!on(c)) return null;
        Context app = c.getApplicationContext() != null ? c.getApplicationContext() : c;
        File f = new File(app.getCacheDir(), "kaca-" + Integer.toHexString(tint) + (dark ? "g" : "c") + ".png");
        boolean same = wall != null && wallTint == tint && wallDark == dark, fetched = false;
        if (!same) {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inScaled = false;
            wall = f.isFile() ? BitmapFactory.decodeFile(f.getPath(), o) : null;
            if (wall == null) { wall = fetch(app, tint, dark, f); fetched = true; }
            wallTint = tint;
            wallDark = dark;
        }
        long now = android.os.SystemClock.uptimeMillis();
        if (fetched) checkedAt = now;
        else if (!same || now - checkedAt > CHECK_MS) {
            checkedAt = now;
            new Thread(() -> {
                Bitmap n = fetch(app, tint, dark, f);
                if (n != null) synchronized (GlassKit.class) { if (wallTint == tint && wallDark == dark) wall = n; }
            }, "kaca").start();
        }
        return wall;
    }

    private static Bitmap fetch(Context c, int tint, boolean dark, File cache) {
        try {
            Bundle in = new Bundle();
            in.putInt("tint", tint);
            in.putBoolean("dark", dark);
            Bundle r = c.getContentResolver().call(SRC, "wall", null, in);
            Bitmap b = r == null ? null : r.getParcelable("bmp", Bitmap.class);
            if (b == null) return null;
            File t = new File(cache.getPath() + "." + Thread.currentThread().getId());
            try (FileOutputStream os = new FileOutputStream(t)) { b.compress(Bitmap.CompressFormat.PNG, 100, os); }
            if (!t.renameTo(cache)) t.delete();
            return b;
        } catch (Throwable e) {
            return null;   // tiada Assistant CusRom
        }
    }

    /** Latar halaman; false = pemanggil kekal dengan warna legap. */
    public static boolean page(Activity a, int bg, boolean dark) {
        Bitmap b = wall(a, bg, dark);
        if (b == null) return false;
        a.getWindow().setBackgroundDrawable(new Backdrop(b));
        return true;
    }

    /** Bitmap kecil dibentang memenuhi kawasan (dipotong di tengah; potret dan landskap) dengan penapisan bilinear. */
    public static class Backdrop extends Drawable {
        protected final Bitmap b;
        protected final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
        private final Rect src = new Rect();

        public Backdrop(Bitmap b) { this.b = b; }

        @Override protected void onBoundsChange(Rect r) {
            if (r.isEmpty()) return;
            float s = Math.max(r.width() / (float) b.getWidth(), r.height() / (float) b.getHeight());
            int w = Math.max(1, Math.round(r.width() / s)), h = Math.max(1, Math.round(r.height() / s));
            src.set((b.getWidth() - w) / 2, (b.getHeight() - h) / 2, (b.getWidth() - w) / 2 + w, (b.getHeight() - h) / 2 + h);
        }

        @Override public void draw(Canvas c) { c.drawBitmap(b, src, getBounds(), p); }
        @Override public void setAlpha(int a) { p.setAlpha(a); invalidateSelf(); }
        @Override public void setColorFilter(ColorFilter f) { p.setColorFilter(f); }
        @Override public int getOpacity() { return PixelFormat.OPAQUE; }
    }

    /** Helaian/popup kaca: latar yang sama, dicerahkan sedikit, sudut bulat dan tepi bercahaya. */
    public static Drawable sheet(Bitmap b, boolean dark, float top, float bottom) {
        return new Sheet(b, dark, top, bottom);
    }

    private static final class Sheet extends Backdrop {
        private final Path path = new Path();
        private final Rim rim;
        private final float[] rad;
        private final Paint lift = new Paint(Paint.ANTI_ALIAS_FLAG);

        Sheet(Bitmap b, boolean dark, float top, float bottom) {
            super(b);
            rad = new float[] {top, top, top, top, bottom, bottom, bottom, bottom};
            rim = new Rim(dark);
            lift.setColor(dark ? 0x12FFFFFF : 0x40FFFFFF);
        }

        @Override protected void onBoundsChange(Rect r) {
            if (r.isEmpty()) return;
            BitmapShader sh = new BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            float s = Math.max(r.width() / (float) b.getWidth(), r.height() / (float) b.getHeight());
            Matrix m = new Matrix();
            m.setScale(s, s);
            m.postTranslate(r.left + (r.width() - b.getWidth() * s) / 2, r.top + (r.height() - b.getHeight() * s) / 2);
            sh.setLocalMatrix(m);
            p.setShader(sh);
            path.reset();
            path.addRoundRect(new RectF(r), rad, Path.Direction.CW);
        }

        @Override public void draw(Canvas c) {
            Rect r = getBounds();
            c.drawPath(path, p);
            c.drawPath(path, lift);
            rim.draw(c, r.left, r.top, r.right, r.bottom, rad);
        }

        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        @Override public void getOutline(android.graphics.Outline o) { o.setPath(path); }
    }

    // ------------------------------------------------------------------ jubin
    /** Warna kad lut cahaya atas latar kaca: biasa dan lebih terang. */
    public static int card(boolean dark) { return dark ? 0x1CFFFFFF : 0x73FFFFFF; }
    public static int cardHi(boolean dark) { return dark ? 0x26FFFFFF : 0x8CFFFFFF; }

    /** Bentuk berwarna; warna lut cahaya mendapat tepi yang memantulkan cahaya, warna penuh sama seperti biasa. */
    public static final class Pane extends GradientDrawable {
        private final Rim rim;
        private float[] rad = new float[8];
        private boolean oval, lit;

        public Pane(boolean dark) { rim = new Rim(dark); }

        @Override public void setCornerRadius(float r) {
            super.setCornerRadius(r);
            rad = new float[] {r, r, r, r, r, r, r, r};
        }

        @Override public void setCornerRadii(float[] r) {
            super.setCornerRadii(r);
            rad = r == null ? new float[8] : r.clone();
        }

        @Override public void setShape(int s) { super.setShape(s); oval = s == OVAL; }

        @Override public void setColor(int argb) {
            super.setColor(argb);
            int a = argb >>> 24;
            lit = a > 0 && a < 0xF0;
        }

        /** Topeng riak legap dengan bentuk yang sama (jubin lut cahaya akan melemahkan riak). */
        public GradientDrawable mask() {
            GradientDrawable g = new GradientDrawable();
            g.setColor(0xFFFFFFFF);
            g.setShape(oval ? OVAL : RECTANGLE);
            g.setCornerRadii(rad);
            return g;
        }

        @Override public void draw(Canvas c) {
            super.draw(c);
            if (!lit) return;
            Rect b = getBounds();
            if (oval) {
                float q = Math.min(b.width(), b.height()) / 2f;
                rim.draw(c, b.left, b.top, b.right, b.bottom, q);
            } else rim.draw(c, b.left, b.top, b.right, b.bottom, rad);
        }
    }

    /** Garis cahaya nipis: lembut di atas, hilang di tengah, terang di bawah. */
    public static final class Rim {
        private static final float[] AT = {0f, 0.35f, 0.62f, 1f};
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final RectF r = new RectF();
        private final float[] in = new float[8];
        private final float w = Math.max(1.5f, Resources.getSystem().getDisplayMetrics().density * 1.1f);
        private final int[] col;
        private float[] last = new float[12];

        public Rim(boolean dark) {
            col = dark ? new int[] {0x47FFFFFF, 0x0FFFFFFF, 0x0FFFFFFF, 0x73FFFFFF}
                    : new int[] {0xB3FFFFFF, 0x40FFFFFF, 0x40FFFFFF, 0xE6FFFFFF};
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(w);
        }

        public void draw(Canvas c, float l, float t, float rt, float b, float rad) {
            java.util.Arrays.fill(in, rad);
            draw(c, l, t, rt, b, in);
        }

        public void draw(Canvas c, float l, float t, float rt, float b, float[] rad) {
            if (rt - l < 2 * w || b - t < 2 * w) return;
            boolean same = last[0] == l && last[1] == t && last[2] == rt && last[3] == b;
            for (int i = 0; same && i < 8; i++) same = last[4 + i] == rad[i];
            if (!same) {
                last[0] = l; last[1] = t; last[2] = rt; last[3] = b;
                System.arraycopy(rad, 0, last, 4, 8);
                float max = Math.min(rt - l, b - t) / 2f;
                float[] q = new float[8];
                for (int i = 0; i < 8; i++) q[i] = Math.max(0f, Math.min(rad[i], max) - w / 2);
                r.set(l + w / 2, t + w / 2, rt - w / 2, b - w / 2);
                path.reset();
                path.addRoundRect(r, q, Path.Direction.CW);
                p.setShader(new LinearGradient(0, t, 0, b, col, AT, Shader.TileMode.CLAMP));
            }
            c.drawPath(path, p);
        }
    }

    public static Drawable mask(Drawable d) { return d instanceof Pane ? ((Pane) d).mask() : null; }
}
