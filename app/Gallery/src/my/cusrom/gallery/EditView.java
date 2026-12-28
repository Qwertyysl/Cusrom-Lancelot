package my.cusrom.gallery;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;

/** Kanvas editor: pratonton langsung, bingkai potong dan lukisan jari. */
final class EditView extends View {
    static final int LOOK = 0, CROP = 1, DRAW = 2;

    interface Listener { void changed(); }

    private final Listener l;
    Edit e = new Edit();
    private Bitmap b;
    private Bitmap raw;
    private int w = 1, h = 1, mode;
    /** Nisbah lebar/tinggi potongan; 0 = bebas. */
    private float ratio;
    int color = 0xFFFF3B30;
    float width = 0.012f;
    private Edit.Stroke live;
    private boolean compare;
    private float s, ox, oy, lx, ly;
    private int grab;
    private final RectF view = new RectF(), start = new RectF();
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

    EditView(Context c, Listener l) { super(c); this.l = l; }

    /** `image` = pratonton berwarna, w x h = saiz gambar asal. */
    void image(Bitmap image, Bitmap original, int w, int h) { b = image; raw = original; this.w = w; this.h = h; invalidate(); }
    void mode(int m) { mode = m; invalidate(); }
    void compare(boolean on) { compare = on; invalidate(); }

    void ratio(float r) {
        ratio = r;
        if (r > 0) {
            float fr = (float) e.fw(w, h) / e.fh(w, h), cw = 1, ch = fr / r;
            if (ch > 1) { cw = 1 / ch; ch = 1; }
            e.crop.set((1 - cw) / 2, (1 - ch) / 2, (1 + cw) / 2, (1 + ch) / 2);
            l.changed();
        }
        invalidate();
    }

    private void layout0() {
        int pad = U.dp(getContext(), mode == CROP ? 24 : 0);
        float fw = e.fw(w, h), fh = e.fh(w, h);
        RectF c = mode == CROP ? new RectF(0, 0, 1, 1) : e.crop;
        float cw = c.width() * fw, ch = c.height() * fh;
        s = Math.min((getWidth() - 2f * pad) / cw, (getHeight() - 2f * pad) / ch);
        ox = (getWidth() - cw * s) / 2 - c.left * fw * s;
        oy = (getHeight() - ch * s) / 2 - c.top * fh * s;
        view.set(ox + e.crop.left * fw * s, oy + e.crop.top * fh * s, ox + e.crop.right * fw * s, oy + e.crop.bottom * fh * s);
    }

    @Override protected void onDraw(Canvas c) {
        if (b == null || getWidth() == 0) return;
        layout0();
        RectF all = new RectF(ox, oy, ox + e.fw(w, h) * s, oy + e.fh(w, h) * s);
        c.save();
        c.clipRect(mode == CROP ? all : view);
        c.translate(ox, oy);
        c.scale(s, s);
        if (compare) {
            Edit g = e.copy();
            g.strokes = new java.util.ArrayList<>();
            g.draw(c, raw, w, h, null);
        } else e.draw(c, b, w, h, live);
        c.restore();
        if (!compare) e.vignette(c, view);
        if (mode != CROP) return;
        p.setStyle(Paint.Style.FILL);
        p.setColor(0x99000000);
        c.drawRect(all.left, all.top, all.right, view.top, p);
        c.drawRect(all.left, view.bottom, all.right, all.bottom, p);
        c.drawRect(all.left, view.top, view.left, view.bottom, p);
        c.drawRect(view.right, view.top, all.right, view.bottom, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(U.dp(getContext(), 1));
        p.setColor(0x80FFFFFF);
        for (int i = 1; i < 3; i++) {
            float x = view.left + view.width() * i / 3, y = view.top + view.height() * i / 3;
            c.drawLine(x, view.top, x, view.bottom, p);
            c.drawLine(view.left, y, view.right, y, p);
        }
        p.setColor(0xFFFFFFFF);
        c.drawRect(view, p);
        p.setStrokeWidth(U.dp(getContext(), 4));
        p.setStrokeCap(Paint.Cap.ROUND);
        float k = Math.min(U.dp(getContext(), 20), Math.min(view.width(), view.height()) / 3);
        for (int i = 0; i < 4; i++) {
            float x = i % 2 == 0 ? view.left : view.right, y = i < 2 ? view.top : view.bottom, dx = i % 2 == 0 ? k : -k, dy = i < 2 ? k : -k;
            c.drawLine(x, y, x + dx, y, p);
            c.drawLine(x, y, x, y + dy, p);
        }
    }

    @Override public boolean onTouchEvent(MotionEvent m) {
        if (b == null) return false;
        float x = m.getX(), y = m.getY();
        int a = m.getActionMasked();
        if (mode == LOOK) {   // tahan = lihat asal
            if (a == MotionEvent.ACTION_DOWN) { getParent().requestDisallowInterceptTouchEvent(true); postDelayed(hold, 180); }
            else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) { removeCallbacks(hold); compare(false); }
            return true;
        }
        return mode == DRAW ? draw(a, x, y) : crop(a, x, y);
    }

    private final Runnable hold = () -> compare(true);

    private float[] toImage(float x, float y) {
        Matrix inv = new Matrix();
        if (!e.frame(w, h).invert(inv)) return new float[] {0, 0};
        float[] q = {(x - ox) / s, (y - oy) / s};
        inv.mapPoints(q);
        return new float[] {q[0] / w, q[1] / h};
    }

    private boolean draw(int a, float x, float y) {
        switch (a) {
            case MotionEvent.ACTION_DOWN -> {
                live = new Edit.Stroke();
                live.color = color;
                live.width = width;
                live.pts.add(toImage(x, y));
                lx = x; ly = y;
            }
            case MotionEvent.ACTION_MOVE -> {
                if (live != null && Math.hypot(x - lx, y - ly) > 3) { live.pts.add(toImage(x, y)); lx = x; ly = y; }
            }
            case MotionEvent.ACTION_UP -> { if (live != null) { e.strokes.add(live); live = null; l.changed(); } }
            case MotionEvent.ACTION_CANCEL -> live = null;
        }
        invalidate();
        return true;
    }

    /** grab: bit 1 kiri, 2 kanan, 4 atas, 8 bawah; 16 = alih. */
    private boolean crop(int a, float x, float y) {
        if (a == MotionEvent.ACTION_DOWN) {
            float t = U.dp(getContext(), 28);
            grab = 0;
            boolean in = y > view.top - t && y < view.bottom + t && x > view.left - t && x < view.right + t;
            if (!in) return true;
            if (Math.abs(x - view.left) < t) grab |= 1; else if (Math.abs(x - view.right) < t) grab |= 2;
            if (Math.abs(y - view.top) < t) grab |= 4; else if (Math.abs(y - view.bottom) < t) grab |= 8;
            if (grab == 0) grab = 16;
            lx = x; ly = y;
            start.set(e.crop);
            return true;
        }
        if (grab == 0) return true;
        if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
            grab = 0;
            if (!start.equals(e.crop)) l.changed();
            return true;
        }
        float fw = e.fw(w, h) * s, fh = e.fh(w, h) * s, dx = (x - lx) / fw, dy = (y - ly) / fh;
        RectF r = new RectF(start);
        if (grab == 16) {
            dx = Math.max(-r.left, Math.min(1 - r.right, dx));
            dy = Math.max(-r.top, Math.min(1 - r.bottom, dy));
            r.offset(dx, dy);
        } else {
            float min = 0.06f;
            if ((grab & 1) != 0) r.left = Math.max(0, Math.min(r.right - min, r.left + dx));
            if ((grab & 2) != 0) r.right = Math.min(1, Math.max(r.left + min, r.right + dx));
            if ((grab & 4) != 0) r.top = Math.max(0, Math.min(r.bottom - min, r.top + dy));
            if ((grab & 8) != 0) r.bottom = Math.min(1, Math.max(r.top + min, r.bottom + dy));
            if (ratio > 0) {   // nisbah tetap: tinggi ikut lebar (atau sebaliknya bila hanya tepi atas/bawah ditarik)
                float k = fw / fh / ratio;
                if ((grab & 3) != 0) {
                    float nh = Math.min(r.width() * k, (grab & 4) != 0 ? r.bottom : 1 - r.top), nw = nh / k;
                    if ((grab & 1) != 0) r.left = r.right - nw; else r.right = r.left + nw;
                    if ((grab & 4) != 0) r.top = r.bottom - nh; else r.bottom = r.top + nh;
                } else {
                    float nw = Math.min(r.height() / k, 1 - r.left), nh = nw * k;
                    r.right = r.left + nw;
                    if ((grab & 4) != 0) r.top = r.bottom - nh; else r.bottom = r.top + nh;
                }
            }
        }
        e.crop.set(r);
        invalidate();
        return true;
    }
}
