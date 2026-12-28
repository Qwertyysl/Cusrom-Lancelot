package my.cusrom.gallery;

import android.animation.ValueAnimator;
import android.content.Context;
import android.util.SparseArray;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import java.util.List;

/** Leret antara foto; semua gerakan sentuhan (halaman, zum, alih, tutup) diurus di sini. */
final class Pager extends FrameLayout {
    interface Listener {
        void page(int index);
        void tap();
        /** 0 = penuh, 1 = hampir ditutup. */
        void pull(float f);
        void close();
        void up();
    }

    private static final int IDLE = 0, PAGE = 1, PAN = 2, VERT = 3, SCALE = 4;
    private final Listener l;
    private final int slop, gap;
    private List<Media.Item> items = List.of();
    private final SparseArray<Page> pages = new SparseArray<>();
    private int at, mode;
    private float off, x0, y0, lx, ly, vert;
    private ValueAnimator an;
    private VelocityTracker vt;
    private final GestureDetector taps;
    private final ScaleGestureDetector pinch;

    Pager(Context c, Listener l) {
        super(c);
        this.l = l;
        slop = ViewConfiguration.get(c).getScaledTouchSlop();
        gap = U.dp(c, 16);
        taps = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onSingleTapConfirmed(MotionEvent e) { l.tap(); return true; }
            @Override public boolean onDoubleTap(MotionEvent e) { if (cur() != null) cur().doubleTap(e.getX(), e.getY()); return true; }
        });
        pinch = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            private float fx, fy;
            @Override public boolean onScaleBegin(ScaleGestureDetector d) {
                if (cur() == null || off != 0 || vert != 0) return false;
                fx = d.getFocusX(); fy = d.getFocusY();
                mode = SCALE;
                return true;
            }
            @Override public boolean onScale(ScaleGestureDetector d) {
                Page p = cur();
                if (p == null) return false;
                p.zoomBy(d.getScaleFactor(), d.getFocusX(), d.getFocusY());
                p.pan(d.getFocusX() - fx, d.getFocusY() - fy);
                fx = d.getFocusX(); fy = d.getFocusY();
                return true;
            }
        });
        pinch.setQuickScaleEnabled(false);
    }

    void set(List<Media.Item> list, int index) {
        items = list;
        for (int i = 0; i < pages.size(); i++) pages.valueAt(i).free();
        pages.clear();
        removeAllViews();
        at = Math.max(0, Math.min(list.size() - 1, index));
        off = vert = 0;
        fill();
    }

    int index() { return at; }
    Page cur() { return pages.get(at); }
    Media.Item item() { return at < items.size() ? items.get(at) : null; }

    private void fill() {
        for (int i = pages.size() - 1; i >= 0; i--)
            if (Math.abs(pages.keyAt(i) - at) > 1) {
                Page p = pages.valueAt(i);
                removeView(p);
                p.free();
                pages.removeAt(i);
            }
        for (int i : new int[] {at, at + 1, at - 1})
            if (i >= 0 && i < items.size() && pages.get(i) == null) {
                Page p = new Page(getContext(), items.get(i));
                pages.put(i, p);
                addView(p, new LayoutParams(-1, -1));
            }
        place();
    }

    private void place() {
        for (int i = 0; i < pages.size(); i++) {
            int k = pages.keyAt(i);
            Page p = pages.valueAt(i);
            p.setTranslationX((k - at) * (getWidth() + gap) + off);
            if (k == at) {
                float f = Math.min(1, Math.abs(vert) / Math.max(1, getHeight()));
                p.setTranslationY(vert);
                p.setScaleX(1 - f * 0.3f);
                p.setScaleY(1 - f * 0.3f);
            } else p.setTranslationY(0);
        }
    }

    @Override protected void onLayout(boolean c, int a, int b, int r, int d) { super.onLayout(c, a, b, r, d); place(); }
    @Override public boolean onInterceptTouchEvent(MotionEvent e) { return true; }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (vt == null) vt = VelocityTracker.obtain();
        vt.addMovement(e);
        taps.onTouchEvent(e);
        pinch.onTouchEvent(e);
        Page p = cur();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> {
                if (an != null) an.cancel();
                if (p != null) p.stop();
                x0 = lx = e.getX(); y0 = ly = e.getY();
                mode = off != 0 ? PAGE : IDLE;
            }
            case MotionEvent.ACTION_MOVE -> {
                if (pinch.isInProgress() || mode == SCALE || e.getPointerCount() > 1) return true;
                float dx = e.getX() - lx, dy = e.getY() - ly;
                if (mode == IDLE) {
                    float ax = Math.abs(e.getX() - x0), ay = Math.abs(e.getY() - y0);
                    if (Math.max(ax, ay) < slop) return true;
                    mode = p != null && p.zoomed() ? PAN : ax > ay ? PAGE : VERT;
                }
                lx = e.getX(); ly = e.getY();
                if (mode == PAN && p != null) {
                    float rest = p.pan(dx, dy);
                    if (Math.abs(rest) > 0.5f && Math.abs(dx) > Math.abs(dy)) { mode = PAGE; drag(rest); }
                } else if (mode == PAGE) drag(dx);
                else if (mode == VERT) { vert += dy; place(); l.pull(Math.max(0, Math.min(1, vert / (getHeight() * 0.5f)))); }
            }
            case MotionEvent.ACTION_POINTER_UP -> {
                int o = e.getActionIndex() == 0 ? 1 : 0;
                x0 = lx = e.getX(o); y0 = ly = e.getY(o);
                if (mode == SCALE && p != null && p.zoomed()) mode = PAN;
            }
            case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                vt.computeCurrentVelocity(1000);
                float vx = vt.getXVelocity(), vy = vt.getYVelocity();
                vt.recycle();
                vt = null;
                if (p != null) p.release();
                if (mode == PAGE) settle(vx);
                else if (mode == PAN && p != null && Math.hypot(vx, vy) > 400) p.fling(vx, vy);
                else if (mode == VERT) {
                    if (vert > getHeight() * 0.16f || vert > slop && vy > 1400) { l.close(); return true; }
                    if (vert < -getHeight() * 0.08f && vy < 200) l.up();
                    animate(vert, 0, v -> { vert = v; place(); l.pull(Math.max(0, v / (getHeight() * 0.5f))); }, null);
                }
                mode = IDLE;
            }
        }
        return true;
    }

    private void drag(float dx) {
        boolean end = off + dx > 0 && at == 0 || off + dx < 0 && at == items.size() - 1;
        off += end ? dx * 0.35f : dx;
        place();
    }

    private void settle(float v) {
        int w = getWidth() + gap, to = 0;
        if ((off < -w * 0.35f || off < 0 && v < -500) && at < items.size() - 1) to = 1;
        else if ((off > w * 0.35f || off > 0 && v > 500) && at > 0) to = -1;
        final int go = to;
        animate(off, -go * w, x -> { off = x; place(); }, () -> {
            if (go == 0) return;
            Page old = cur();
            at += go;
            off = 0;
            if (old != null) old.noSurface();
            fill();
            l.page(at);
        });
    }

    private interface Step { void at(float v); }

    private void animate(float a, float b, Step s, Runnable end) {
        final boolean[] cut = {false};
        an = ValueAnimator.ofFloat(a, b);
        an.setDuration(240);
        an.setInterpolator(new DecelerateInterpolator(1.8f));
        an.addUpdateListener(v -> s.at((float) v.getAnimatedValue()));
        an.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationCancel(android.animation.Animator x) { cut[0] = true; }
            @Override public void onAnimationEnd(android.animation.Animator x) { if (!cut[0] && end != null) end.run(); }
        });
        an.start();
    }

    @Override protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        if (an != null) an.cancel();
        for (int i = 0; i < pages.size(); i++) pages.valueAt(i).free();
    }

    static void hide(View v, boolean hide) {
        v.animate().cancel();
        if (!hide) v.setVisibility(View.VISIBLE);
        v.animate().alpha(hide ? 0 : 1).setDuration(160).withEndAction(hide ? () -> v.setVisibility(View.GONE) : null);
    }
}
