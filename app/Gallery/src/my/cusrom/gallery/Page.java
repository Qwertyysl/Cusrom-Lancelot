package my.cusrom.gallery;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorSpace;
import android.graphics.ImageDecoder;
import android.graphics.Matrix;
import android.graphics.SurfaceTexture;
import android.graphics.drawable.AnimatedImageDrawable;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.util.Size;
import android.view.Surface;
import android.view.TextureView;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Satu foto (zum dan alih) atau video dalam pemapar. */
final class Page extends FrameLayout {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService IO = Executors.newFixedThreadPool(2);
    /** Had nyahkod penuh: 16 MP sebagai bitmap perkakasan = 64 MB. */
    private static final int FULL = 16_000_000;

    final Media.Item it;
    private Drawable d;
    private int iw, ih, level;
    private float s = 1, tx, ty, fit = 1;
    private boolean dead, loadingFull;
    private ValueAnimator an;
    private TextureView tv;
    private Surface surface;
    boolean failed;
    Runnable onFail;

    Page(Context c, Media.Item it) {
        super(c);
        this.it = it;
        setWillNotDraw(false);
        iw = Math.max(1, it.w);
        ih = Math.max(1, it.h);
        setContentDescription(it.name);
        Bitmap t = it.id >= 0 ? Thumbs.get(it) : null;
        if (t != null && it.w > 0) put(new BitmapDrawable(getResources(), t), 0);
        IO.execute(this::load);
    }

    private void load() {
        if (dead) return;
        try {
            if (it.video) {
                Bitmap b = it.id >= 0 ? getContext().getContentResolver().loadThumbnail(it.uri, new Size(1080, 1080), null) : frame();
                if (b != null) post(b, it.w > 0 ? it.w : b.getWidth(), it.h > 0 ? it.h : b.getHeight(), 1);
                return;
            }
            android.util.DisplayMetrics m = getResources().getDisplayMetrics();
            decode(Math.max(m.widthPixels, m.heightPixels) * (long) Math.min(m.widthPixels, m.heightPixels) * 3 / 2, 1);
        } catch (Throwable e) {
            Log.w(Media.TAG, "buka " + it.mime, e);
            MAIN.post(() -> { if (!dead && d == null) { failed = true; if (onFail != null) onFail.run(); } });
        }
    }

    private Bitmap frame() throws Exception {
        try (android.media.MediaMetadataRetriever r = new android.media.MediaMetadataRetriever()) {
            r.setDataSource(getContext(), it.uri);
            String du = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION);
            if (du != null) it.dur = Long.parseLong(du);
            return r.getFrameAtTime(0);
        }
    }

    private void decode(long max, int lv) throws Exception {
        int[] full = new int[2];
        Drawable r = ImageDecoder.decodeDrawable(ImageDecoder.createSource(getContext().getContentResolver(), it.uri), (dec, info, src) -> {
            Size z = info.getSize();
            full[0] = z.getWidth();
            full[1] = z.getHeight();
            double k = Math.sqrt((double) max / ((long) full[0] * full[1]));
            if (k < 1) dec.setTargetSize(Math.max(1, (int) (full[0] * k)), Math.max(1, (int) (full[1] * k)));
            dec.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB));
            dec.setOnPartialImageListener(e -> true);   // fail terpotong: papar bahagian yang ada
        });
        MAIN.post(() -> { if (!dead) { iw = full[0]; ih = full[1]; it.w = iw; it.h = ih; put(r, lv); } });
    }

    private void post(Bitmap b, int w, int h, int lv) {
        MAIN.post(() -> { if (!dead) { iw = w; ih = h; put(new BitmapDrawable(getResources(), b), lv); } });
    }

    private void put(Drawable n, int lv) {
        if (lv < level) return;
        boolean first = d == null || level == 0;
        level = lv;
        if (d instanceof AnimatedImageDrawable a) a.stop();
        d = n;
        d.setBounds(0, 0, iw, ih);
        d.setCallback(this);
        if (d instanceof BitmapDrawable b) b.setFilterBitmap(true);
        if (d instanceof AnimatedImageDrawable a) a.start();
        if (first) reset();
        invalidate();
    }

    @Override protected boolean verifyDrawable(Drawable who) { return who == d || super.verifyDrawable(who); }

    void free() {
        dead = true;
        stop();
        if (d instanceof AnimatedImageDrawable a) a.stop();
        d = null;
    }

    // ------------------------------------------------------------------ zum
    private void reset() {
        if (getWidth() == 0) return;
        fit = Math.min((float) getWidth() / iw, (float) getHeight() / ih);
        s = fit;
        center();
    }

    private void center() {
        float w = iw * s, h = ih * s;
        tx = w <= getWidth() ? (getWidth() - w) / 2 : Math.max(getWidth() - w, Math.min(0, tx));
        ty = h <= getHeight() ? (getHeight() - h) / 2 : Math.max(getHeight() - h, Math.min(0, ty));
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        reset();
        if (tv != null) shape();
    }

    boolean zoomed() { return !it.video && s > fit * 1.01f; }

    void stop() { if (an != null) an.cancel(); }

    void zoomBy(float k, float x, float y) {
        if (it.video || d == null) return;
        float n = Math.max(fit * 0.7f, Math.min(Math.max(fit * 8, 3), s * k));
        k = n / s;
        tx = x - (x - tx) * k;
        ty = y - (y - ty) * k;
        s = n;
        if (s > fit) center();
        full();
        invalidate();
    }

    /** Kekalkan bakinya untuk halaman seterusnya bila sudah sampai ke tepi. */
    float pan(float dx, float dy) {
        float w = iw * s, ox = tx;
        tx = w <= getWidth() ? tx : Math.max(getWidth() - w, Math.min(0, tx + dx));
        ty += dy;
        float used = tx - ox;
        center();
        invalidate();
        return dx - used;
    }

    void release() { if (s < fit) to(fit, getWidth() / 2f, getHeight() / 2f); }

    void doubleTap(float x, float y) {
        if (it.video || d == null) return;
        float cover = Math.max((float) getWidth() / iw, (float) getHeight() / ih);
        to(zoomed() ? fit : cover > fit * 1.35f ? cover : fit * 2.5f, x, y);
    }

    private void to(float target, float x, float y) {
        stop();
        final float from = s;
        an = ValueAnimator.ofFloat(0, 1);
        an.setDuration(220);
        an.setInterpolator(new DecelerateInterpolator(1.6f));
        an.addUpdateListener(v -> {
            float n = from + (target - from) * (float) v.getAnimatedValue(), k = n / s;
            tx = x - (x - tx) * k;
            ty = y - (y - ty) * k;
            s = n;
            center();
            invalidate();
        });
        an.start();
        if (target > fit) full(target);
    }

    void fling(float vx, float vy) {
        stop();
        an = ValueAnimator.ofFloat(1, 0);
        an.setDuration(500);
        final long[] last = {0};
        an.addUpdateListener(v -> {
            long t = v.getCurrentPlayTime(), dt = t - last[0];
            last[0] = t;
            float k = (float) v.getAnimatedValue();
            pan(vx * k * k * dt / 1000, vy * k * k * dt / 1000);
        });
        an.setInterpolator(null);
        an.start();
    }

    private void full() { full(s); }

    private void full(float scale) {
        if (loadingFull || level != 1 || it.video || d instanceof AnimatedImageDrawable || scale < fit * 1.5f) return;
        loadingFull = true;
        IO.execute(() -> {
            if (dead) return;
            try { decode(FULL, 2); } catch (Throwable e) { Log.w(Media.TAG, "penuh", e); }
        });
    }

    @Override protected void onDraw(Canvas c) {
        if (d == null) return;
        c.save();
        c.translate(tx, ty);
        c.scale(s, s);
        d.draw(c);
        c.restore();
    }

    // ------------------------------------------------------------------ video
    void surface(java.util.function.Consumer<Surface> ready) {
        if (tv != null) return;
        tv = new TextureView(getContext());
        tv.setAlpha(0);
        tv.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override public void onSurfaceTextureAvailable(SurfaceTexture t, int w, int h) { surface = new Surface(t); shape(); ready.accept(surface); }
            @Override public void onSurfaceTextureSizeChanged(SurfaceTexture t, int w, int h) { shape(); }
            @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture t) { if (surface != null) surface.release(); surface = null; return true; }
            @Override public void onSurfaceTextureUpdated(SurfaceTexture t) { if (tv != null && tv.getAlpha() == 0) tv.setAlpha(1); }
        });
        addView(tv, new LayoutParams(-1, -1));
    }

    void videoSize(int w, int h) { if (w > 0 && h > 0) { iw = w; ih = h; it.w = w; it.h = h; if (d != null) d.setBounds(0, 0, w, h); reset(); shape(); invalidate(); } }

    private void shape() {
        if (tv == null || getWidth() == 0) return;
        float k = Math.min((float) getWidth() / iw, (float) getHeight() / ih);
        Matrix m = new Matrix();
        m.setScale(iw * k / getWidth(), ih * k / getHeight(), getWidth() / 2f, getHeight() / 2f);
        tv.setTransform(m);
    }

    void noSurface() {
        if (tv == null) return;
        TextureView t = tv;
        tv = null;
        removeView(t);
    }
}
