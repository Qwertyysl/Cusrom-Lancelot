package my.cusrom.glass.launcher;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Handler;
import android.os.Looper;
import android.util.AttributeSet;
import android.util.Log;
import com.android.launcher3.views.ScrimView;
import java.io.File;
import java.io.FileOutputStream;
import my.cusrom.glass.GlassKit;

/**
 * Laci app dan Recents Launcher3 dengan latar kaca. apkglass.py menukar nama kelas dalam layout launcher.xml
 * kepada kelas ini (nama mesti 37 aksara, sama panjang dengan kelas asal); kod launcher tidak disentuh.
 *
 * Launcher melukis sheet laci sebagai satu Path berwarna rata melalui kanvas ini. Path yang sama dilukis dengan
 * kertas dinding kabur, jadi bilangan lukisan setiap bingkai hampir tidak berubah. Sebarang ralat = lukisan asal.
 *
 * Launcher yang ranap = phone tanpa skrin utama, jadi pembina tidak boleh melontar apa-apa, dan jika launcher mati tiga
 * kali tidak lama selepas kaca dihidupkan, kaca dimatikan sehari. Diuji pada Android sebenar oleh app/uji-kaca.sh.
 */
public final class ScrimInGlass extends ScrimView {
    private static final String TAG = "CusRomGlass";
    private static final int MAX_TRY = 3;
    private static final long ALIVE_MS = 20_000, RETRY_MS = 86_400_000;
    private static boolean tried;
    private Sheet sheet;
    private final Paint back = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
    private boolean dark;
    private int recents, tint;
    private Bitmap wall;
    private volatile boolean broken;
    private boolean loading;

    public ScrimInGlass(Context c, AttributeSet a) {
        super(c, a);
        try {
            dark = (c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                    == Configuration.UI_MODE_NIGHT_YES;
            tint = c.getColor(dark ? android.R.color.system_neutral1_900 : android.R.color.system_neutral1_10);
            recents = attr(c, "overviewScrimColor");
        } catch (Throwable t) {
            Log.w(TAG, "bina", t);
            broken = true;
        }
    }

    /** Kiraan (saiz fail) ditulis sebelum kaca pertama dilukis dan dibuang selepas launcher hidup ALIVE_MS. */
    private boolean allowed(Context c) {
        if (tried) return true;
        File f = new File(c.getNoBackupFilesDir(), "kaca-cuba");
        int n = f.isFile() && System.currentTimeMillis() - f.lastModified() < RETRY_MS ? (int) f.length() : 0;
        if (n >= MAX_TRY) { Log.i(TAG, "kaca dimatikan: launcher mati " + n + " kali"); return false; }
        try (FileOutputStream o = new FileOutputStream(f)) {
            o.write(new byte[n + 1]);
        } catch (java.io.IOException e) { Log.w(TAG, "kiraan", e); }
        tried = true;
        new Handler(Looper.getMainLooper()).postDelayed(f::delete, ALIVE_MS);
        return true;
    }

    private static int attr(Context c, String name) {
        int id = c.getResources().getIdentifier(name, "attr", c.getPackageName());
        android.util.TypedValue v = new android.util.TypedValue();
        if (id == 0 || !c.getTheme().resolveAttribute(id, v, true)) return 0;
        if (v.resourceId != 0) try { return c.getColor(v.resourceId); } catch (RuntimeException e) { return 0; }
        return v.data;
    }

    /** Thread lain: launcher bermula sebelum Assistant semasa but dan tidak boleh menunggunya. */
    private void load() {
        if (loading || broken) return;
        loading = true;
        Context c = getContext();
        new Thread(() -> {
            Bitmap b = null;
            try { if (allowed(c)) b = GlassKit.wall(c, tint, dark); else broken = true; } catch (Throwable t) { Log.w(TAG, "latar", t); }
            final Bitmap r = b;
            post(() -> {
                loading = false;
                if (r == wall) return;
                wall = r;
                if (sheet != null) sheet.shader = null;
                back.setShader(null);
                invalidate();
            });
        }, "kaca").start();
    }

    @Override public void onVisibilityAggregated(boolean v) {
        super.onVisibilityAggregated(v);
        if (v) load();
    }

    private Shader shader() {
        BitmapShader s = new BitmapShader(wall, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        float k = Math.max(getWidth() / (float) wall.getWidth(), getHeight() / (float) wall.getHeight());
        Matrix m = new Matrix();
        m.setScale(k, k);
        m.postTranslate((getWidth() - wall.getWidth() * k) / 2, (getHeight() - wall.getHeight() * k) / 2);
        s.setLocalMatrix(m);
        return s;
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        if (sheet != null) sheet.shader = null;
        back.setShader(null);
    }

    @Override public void onDraw(Canvas c) {
        if (wall == null || broken || getWidth() == 0) { super.onDraw(c); return; }
        int save = c.save();
        try {
            int bg = getBackgroundColor();
            if (recents != 0 && (bg & 0xFFFFFF) == (recents & 0xFFFFFF) && bg >>> 24 != 0) {
                if (back.getShader() == null) back.setShader(shader());
                back.setAlpha(bg >>> 24);
                c.drawRect(0, 0, getWidth(), getHeight(), back);
            }
            if (sheet == null) sheet = new Sheet();
            if (sheet.shader == null) sheet.shader = shader();
            sheet.to = c;
            super.onDraw(sheet);
        } catch (Throwable t) {
            Log.w(TAG, "lukis", t);
            broken = true;
            c.restoreToCount(save);
            super.onDraw(c);
            return;
        } finally {
            if (sheet != null) sheet.to = null;
        }
        c.restoreToCount(save);
    }

    /** Kanvas perantara: bentuk sheet diisi kaca; keadaan kanvas diteruskan. */
    private final class Sheet extends Canvas {
        Canvas to;
        Shader shader;
        private final Paint glass = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
        private final Paint lift = new Paint(Paint.ANTI_ALIAS_FLAG), rim = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF box = new RectF();
        private final Matrix move = new Matrix();
        private LinearGradient light;
        private int lightH;

        @Override public void drawPath(Path p, Paint asal) {
            int a = asal.getAlpha();
            if (a == 0) return;
            glass.setShader(shader);
            glass.setAlpha(a);
            to.drawPath(p, glass);
            lift.setColor(0xFFFFFFFF);
            lift.setAlpha((dark ? 0x12 : 0x40) * a / 255);
            to.drawPath(p, lift);
            p.computeBounds(box, true);
            // tepi atas sahaja bercahaya: sheet sampai ke bawah skrin. Gradien dicipta sekali dan digerakkan sahaja
            if (light == null || lightH != getHeight()) {
                lightH = getHeight();
                light = new LinearGradient(0, 0, 0, lightH * 0.25f, dark ? 0x59FFFFFF : 0xE6FFFFFF, 0x00FFFFFF,
                        Shader.TileMode.CLAMP);
                rim.setStyle(Paint.Style.STROKE);
                rim.setStrokeWidth(getResources().getDisplayMetrics().density * 1.1f);
            }
            move.setTranslate(0, box.top);
            light.setLocalMatrix(move);
            rim.setShader(light);
            rim.setAlpha(a);
            to.drawPath(p, rim);
        }

        @Override public void drawRect(float l, float t, float r, float b, Paint p) { to.drawRect(l, t, r, b, p); }
        @Override public void drawRect(RectF r, Paint p) { to.drawRect(r, p); }
        @Override public void drawRoundRect(RectF r, float x, float y, Paint p) { to.drawRoundRect(r, x, y, p); }
        @Override public int save() { return to.save(); }
        @Override public void restore() { to.restore(); }
        @Override public int getSaveCount() { return to.getSaveCount(); }
        @Override public void restoreToCount(int n) { to.restoreToCount(n); }
        @Override public void translate(float x, float y) { to.translate(x, y); }
        @Override public void scale(float x, float y) { to.scale(x, y); }
        @Override public int getWidth() { return to.getWidth(); }
        @Override public int getHeight() { return to.getHeight(); }
        @Override public boolean isHardwareAccelerated() {
            return to != null && to.isHardwareAccelerated();   // dipanggil oleh pembina Canvas, sebelum 'to' diisi
        }
    }
}
