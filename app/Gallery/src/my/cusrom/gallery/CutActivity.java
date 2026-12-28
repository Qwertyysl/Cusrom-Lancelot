package my.cusrom.gallery;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.widget.LinearLayout;
import java.io.InputStream;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/** Buang latar: objek dikesan dan dipotong oleh Rust, tepinya boleh dibetulkan dengan jari. */
public class CutActivity extends Tool {
    private static final int CLEAR = 0, BLUR = 1;
    private static final int[] FILL = {CLEAR, BLUR, 0xFFFFFFFF, 0xFF000000, 0xFF0A84FF, 0xFF34C759, 0xFFFFD60A, 0xFFFF6B7A};

    private Media.Item it;
    /** Saiz kerja (<= 1.5 MP): gambar, topeng 8 bit dan hasil. */
    private Bitmap pic, blurred;
    private final Bitmap[] out = new Bitmap[2];
    private int turn, w, h;
    private byte[] mask;
    private long tone;
    private final int[] full = new int[2];
    private Cut view;
    private int fill = CLEAR;
    /** 0 = alih/zum, 1 = tambah, 2 = padam. */
    private int brush;
    private float size = 0.05f;
    
    private Uri saved;
    // sedikit di bawah UI, seperti pembantu Rust: skrin kekal licin semasa objek dicari
    private final ExecutorService work = Executors.newSingleThreadExecutor(r -> new Thread(() -> {
        android.os.Process.setThreadPriority(5);
        r.run();
    }, "potong"));
    private static final AtomicInteger IDS = new AtomicInteger();
    private final int id = IDS.incrementAndGet();
    private final AtomicInteger seq = new AtomicInteger();

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Uri d = getIntent().getData();
        if (d == null || !Rs.OK) { finish(); return; }
        it = Media.foreign(this, d, getIntent().getType());
        List<Media.Item> l = Media.around(this, d);
        if (l != null) for (Media.Item i : l) if (i.uri.equals(d)) it = i;
        view = new Cut(this);
        stage.addView(view);
        fillTop();
        tabs.setVisibility(View.GONE);
        busy(R.string.finding, -1);
        work.execute(() -> {
            try (InputStream in = getResources().openRawResource(R.raw.subjek)) {
                long t = System.currentTimeMillis();
                Bitmap p = Store.decode(this, d, 1_500_000, full);
                byte[] m = new byte[p.getWidth() * p.getHeight()];
                boolean ok = Rs.find(in.readAllBytes(), p, m, id);
                Log.i(Media.TAG, "objek " + ok + " " + (System.currentTimeMillis() - t) + " ms");
                if (isDestroyed()) return;
                pic = p;
                w = p.getWidth();
                h = p.getHeight();
                mask = m;
                out[0] = p.copy(Bitmap.Config.ARGB_8888, true);
                out[1] = p.copy(Bitmap.Config.ARGB_8888, true);
                int k = Math.max(1, Math.max(w, h) / 48);
                blurred = Bitmap.createScaledBitmap(Bitmap.createScaledBitmap(p, Math.max(1, w / k), Math.max(1, h / k), true), Math.max(1, w / 4), Math.max(1, h / 4), true);
                if (ok) { tone = Rs.tone(p, m); }
                render();
                ui.post(() -> {
                    if (isDestroyed()) return;
                    busy(0, 0);
                    if (!ok) { u.toast(R.string.no_subject); brush = 1; }
                    fillPanel();
                });
            } catch (Throwable e) {
                Log.w(Media.TAG, "potong", e);
                ui.post(() -> { u.toast(R.string.cannot_open); finish(); });
            }
        });
    }

    @Override protected void onDestroy() {
        if (Rs.OK) Rs.stopFind(id);
        work.execute(() -> { Rs.toneFree(tone); tone = 0; });
        work.shutdown();
        super.onDestroy();
    }

    @Override protected boolean dirty() { return false; }

    /** Thread kerja: hasil daripada topeng semasa. */
    private void render() {
        Bitmap o = out[turn ^= 1];
        o.setHasAlpha(true);
        Paint p = new Paint();
        p.setBlendMode(android.graphics.BlendMode.SRC);
        new Canvas(o).drawBitmap(pic, 0, 0, p);
        if (tone == 0) tone = Rs.tone(pic, mask);
        if (tone == 0 || !Rs.cut(o, mask, tone)) return;
        ui.post(() -> view.show(o));
    }

    private void refresh(boolean end) {
        final int me = seq.incrementAndGet();
        work.execute(() -> {
            if (end) { Rs.toneFree(tone); tone = 0; }
            if (end || me == seq.get()) render();
        });
    }

    // ------------------------------------------------------------------ UI
    @Override protected void fillTop() {
        top.addView(u.icon(R.drawable.ic_close, R.string.cancel, v -> leave()));
        top.addView(space());
        top.addView(u.icon(R.drawable.ic_share, R.string.share, v -> store(true)));
        top.addView(save(v -> store(false)));
    }

    private void fillPanel() {
        panel.removeAllViews();
        LinearLayout c = column();
        if (brush != 0) c.addView(slider(R.string.thickness, 0.01f, 0.15f, size, "", (v, end) -> size = v));
        LinearLayout t = strip(c);
        int[] n = {R.string.move, R.string.add, R.string.erase};
        for (int i = 0; i < 3; i++) { final int at = i; t.addView(u.pill(getString(n[i]), brush == i, v -> { brush = at; fillPanel(); }), gap(this)); }
        LinearLayout r = strip(c);
        for (int k : FILL) {
            if (k == CLEAR || k == BLUR) {
                r.addView(u.pill(getString(k == CLEAR ? R.string.transparent : R.string.blur), fill == k, v -> { fill = k; saved = null; view.invalidate(); fillPanel(); }), gap(this));
                continue;
            }
            View d = new View(this);
            android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
            g.setShape(android.graphics.drawable.GradientDrawable.OVAL);
            g.setColor(k);
            g.setStroke(u.dp(fill == k ? 3 : 1), fill == k ? u.accent : 0x66FFFFFF);
            d.setBackground(g);
            d.setContentDescription(String.format(java.util.Locale.ROOT, "#%06X", k & 0xFFFFFF));
            d.setOnClickListener(v -> { fill = k; saved = null; view.invalidate(); fillPanel(); });
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(u.dp(34), u.dp(34));
            p.setMargins(u.dp(6), u.dp(6), u.dp(6), u.dp(6));
            r.addView(d, p);
        }
        panel.addView(c);
    }

    private void store(boolean share) {
        if (mask == null) return;
        if (saved != null) { deliver(saved, share); return; }
        busy(R.string.saving, -1);
        final int bg = fill;
        work.execute(() -> {
            Uri r = null;
            try {
                int[] k = new int[4];
                if (!Rs.box(mask, w, k)) throw new IllegalStateException("kosong");
                Bitmap f = Store.decode(this, it.uri, Store.MAX);
                f.setHasAlpha(true);
                if (tone == 0) tone = Rs.tone(pic, mask);
                if (!Rs.cut(f, mask, tone)) throw new IllegalStateException("enjin");
                float sx = (float) f.getWidth() / w, sy = (float) f.getHeight() / h;
                Bitmap o;
                if (bg == CLEAR) {   // tepat pada objek, tanpa ruang kosong di sekeliling
                    Rect b = new Rect((int) (k[0] * sx), (int) (k[1] * sy), Math.min(f.getWidth(), (int) Math.ceil(k[2] * sx)), Math.min(f.getHeight(), (int) Math.ceil(k[3] * sy)));
                    o = Bitmap.createBitmap(f, b.left, b.top, b.width(), b.height());
                } else {
                    o = Bitmap.createBitmap(f.getWidth(), f.getHeight(), Bitmap.Config.ARGB_8888);
                    Canvas c = new Canvas(o);
                    if (bg == BLUR) c.drawBitmap(blurred, null, new Rect(0, 0, o.getWidth(), o.getHeight()), new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG));
                    else c.drawColor(bg);
                    c.drawBitmap(f, 0, 0, null);
                }
                r = Store.image(this, o, Store.base(it.name) + "_cut", bg == CLEAR, bg == CLEAR ? 100 : 95, it);
            } catch (Throwable e) { Log.w(Media.TAG, "simpan potongan", e); }
            final Uri u0 = r;
            ui.post(() -> {
                busy(0, 0);
                if (u0 == null) { u.toast(R.string.not_saved); return; }
                saved = u0;
                deliver(u0, share);
            });
        });
    }

    private void deliver(Uri r, boolean share) {
        if (!share) { u.toast(R.string.saved); finish(); return; }
        Media.Item i = Media.foreign(this, r, fill == CLEAR ? "image/png" : "image/jpeg");
        Actions.share(this, List.of(i));
    }

    @Override protected void onActivityResult(int q, int r, Intent d) { }

    // ------------------------------------------------------------------ kanvas
    private final class Cut extends View {
        private Bitmap b;
        private final Matrix m = new Matrix();
        private final Paint img = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG), p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint checks = new Paint();
        private float lx, ly;
        private boolean multi;
        private boolean finger;
        private final ScaleGestureDetector pinch = new ScaleGestureDetector(CutActivity.this, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            private float fx, fy;
            @Override public boolean onScaleBegin(ScaleGestureDetector d) { fx = d.getFocusX(); fy = d.getFocusY(); return true; }
            @Override public boolean onScale(ScaleGestureDetector d) {
                m.postScale(d.getScaleFactor(), d.getScaleFactor(), d.getFocusX(), d.getFocusY());
                m.postTranslate(d.getFocusX() - fx, d.getFocusY() - fy);
                fx = d.getFocusX(); fy = d.getFocusY();
                limit();
                invalidate();
                return true;
            }
        });

        Cut(Context c) {
            super(c);
            int s = u.dp(10);
            Bitmap k = Bitmap.createBitmap(2 * s, 2 * s, Bitmap.Config.ARGB_8888);
            k.eraseColor(0xFF3A3A40);
            Canvas q = new Canvas(k);
            Paint z = new Paint();
            z.setColor(0xFF2A2A2F);
            q.drawRect(0, 0, s, s, z);
            q.drawRect(s, s, 2 * s, 2 * s, z);
            checks.setShader(new BitmapShader(k, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT));
            setContentDescription(getString(R.string.cutout));
        }

        void show(Bitmap n) { boolean first = b == null; b = n; if (first) fit(); invalidate(); }

        private float base() { return Math.min((float) getWidth() / w, (float) getHeight() / h) * 0.96f; }

        private void fit() {
            if (b == null || getWidth() == 0) return;
            float s = base();
            m.setScale(s, s);
            m.postTranslate((getWidth() - w * s) / 2, (getHeight() - h * s) / 2);
        }

        private void limit() {
            float s = m.mapRadius(1), lo = base(), k = Math.max(lo, Math.min(lo * 10, s)) / s;
            if (k != 1) m.postScale(k, k, getWidth() / 2f, getHeight() / 2f);
            RectF r = new RectF(0, 0, w, h);
            m.mapRect(r);
            float dx = r.width() <= getWidth() ? getWidth() / 2f - r.centerX() : r.left > 0 ? -r.left : r.right < getWidth() ? getWidth() - r.right : 0;
            float dy = r.height() <= getHeight() ? getHeight() / 2f - r.centerY() : r.top > 0 ? -r.top : r.bottom < getHeight() ? getHeight() - r.bottom : 0;
            m.postTranslate(dx, dy);
        }

        @Override protected void onSizeChanged(int a, int c, int d, int e) { fit(); }

        @Override protected void onDraw(Canvas c) {
            if (b == null) return;
            RectF r = new RectF(0, 0, w, h);
            m.mapRect(r);
            if (fill == CLEAR) c.drawRect(r, checks);
            else if (fill == BLUR) c.drawBitmap(blurred, null, r, img);
            else { p.setStyle(Paint.Style.FILL); p.setColor(fill); c.drawRect(r, p); }
            if (brush == 1) { img.setAlpha(90); c.drawBitmap(pic, m, img); img.setAlpha(255); }   // yang boleh ditambah
            c.drawBitmap(b, m, img);
            if (finger) {
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(u.dp(2));
                p.setColor(brush == 1 ? u.accent : 0xFFFF6B7A);
                c.drawCircle(lx, ly, m.mapRadius(size * Math.min(w, h)), p);
            }
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            if (b == null) return false;
            pinch.onTouchEvent(e);
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) { multi = false; lx = e.getX(); ly = e.getY(); }
            if (e.getPointerCount() > 1) { multi = true; finger = false; }
            if (!multi && brush == 0 && a == MotionEvent.ACTION_MOVE) {
                m.postTranslate(e.getX() - lx, e.getY() - ly);
                limit();
            } else if (!multi && brush != 0 && (a == MotionEvent.ACTION_MOVE || a == MotionEvent.ACTION_UP)) {
                finger = a == MotionEvent.ACTION_MOVE;
                paint(lx, ly, e.getX(), e.getY());
                saved = null;
                refresh(a == MotionEvent.ACTION_UP);
            } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) finger = false;
            if (!multi) { lx = e.getX(); ly = e.getY(); }
            invalidate();
            return true;
        }

        /** Berus bulat bertepi lembut pada topeng, sepanjang garis. */
        private void paint(float x0, float y0, float x1, float y1) {
            Matrix inv = new Matrix();
            if (!m.invert(inv)) return;
            float[] q = {x0, y0, x1, y1};
            inv.mapPoints(q);
            float r = size * Math.min(w, h), d = (float) Math.hypot(q[2] - q[0], q[3] - q[1]);
            int n = Math.max(1, Math.round(d / Math.max(1, r * 0.3f)));
            for (int i = 0; i <= n; i++) dab(q[0] + (q[2] - q[0]) * i / n, q[1] + (q[3] - q[1]) * i / n, r);
        }

        private void dab(float cx, float cy, float r) {
            for (int y = Math.max(0, (int) (cy - r)); y <= Math.min(h - 1, (int) (cy + r)); y++)
                for (int x = Math.max(0, (int) (cx - r)); x <= Math.min(w - 1, (int) (cx + r)); x++) {
                    float k = Math.min(1, (r - (float) Math.hypot(x - cx, y - cy)) / (r * 0.25f));
                    if (k <= 0) continue;
                    int i = y * w + x, v = mask[i] & 255, t = Math.round(255 * k);
                    mask[i] = (byte) (brush == 1 ? Math.max(v, t) : Math.min(v, 255 - t));
                }
        }
    }
}
