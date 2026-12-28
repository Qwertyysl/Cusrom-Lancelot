package my.cusrom.assistant.cc;

import android.animation.ValueAnimator;
import android.view.Choreographer;
import android.view.View;
import java.util.ArrayList;
import java.util.List;

/**
 * Enjin gerakan panel: setiap jubin ada spring sendiri untuk buka/tutup, tekan dan tolakan jiran, jadi
 * gerakan boleh dipintas bila-bila masa tanpa lompatan. Satu-satunya pemilik translation/scale/alpha
 * jubin di luar mod suai. Berhenti sendiri bila semuanya diam.
 */
final class Pegas implements Choreographer.FrameCallback {
    private static final class B {
        final View v;
        float x, vx, sx = 1, vsx, sy = 1, vsy, dx, vdx, dy, vdy;
        /** Tolakan bertangguh (riak merebak ke jiran). */
        float wait, px, py;
        boolean hide;

        B(View v) { this.v = v; }
    }

    private final List<B> items = new ArrayList<>();
    private final int look = Gaya.cur;
    private final float d;
    private final View fade;
    private float goal;
    private long last, closeBy;
    private boolean running, parked;
    private Runnable closed;

    /** fade: lapisan latar yang pudar bersama panel. */
    Pegas(View fade) {
        this.fade = fade;
        d = fade.getResources().getDisplayMetrics().density;
    }

    /** Senarai paparan semasa; paparan baharu mula dalam keadaan terbuka penuh. */
    void items(List<? extends View> tiles, View... heads) {
        List<View> want = new ArrayList<>(java.util.Arrays.asList(heads));
        want.addAll(tiles);
        items.removeIf(b -> !want.contains(b.v));
        for (View v : want) {
            boolean has = false;
            for (B b : items) has |= b.v == v;
            if (has) continue;
            B b = new B(v);
            b.x = goal;
            items.add(b);
        }
    }

    private B of(View v) {
        for (B b : items) if (b.v == v) return b;
        return null;
    }

    float goal() { return goal; }

    void snap(float x) {
        goal = x;
        for (B b : items) {
            b.x = x;
            b.vx = b.dx = b.dy = b.vdx = b.vdy = b.vsx = b.vsy = b.wait = 0;
            b.sx = b.sy = 1;
            place(b);
        }
        fade.setAlpha(Math.max(0f, Math.min(1f, x)));
    }

    /** Sasaran buka: 0 = tertutup, 1 = terbuka, lebih 1 = regangan getah. */
    void to(float g) {
        if (parked) return;
        goal = g;
        run();
    }

    /** Tambah halaju (bahagian panel sesaat) daripada leretan jari. */
    void fling(float v) { for (B b : items) b.vx += v; }

    void close(Runnable then) {
        parked = false;
        goal = -0.12f;   // melepasi tepi supaya hujungnya tidak merangkak
        closed = then;
        closeBy = android.os.SystemClock.uptimeMillis() + 520;
        run();
    }

    /** Mod suai: grid memiliki kedudukan jubin sehingga park(false). */
    void park(boolean on) {
        if (on) { stop(); snap(1f); }
        parked = on;
    }

    void stop() {
        running = false;
        Choreographer.getInstance().removeFrameCallback(this);
    }

    /** Jubin digantikan sementara oleh paparan besar. */
    void hide(View v, boolean on) {
        B b = of(v);
        if (b != null) b.hide = on;
        v.setAlpha(on ? 0f : 1f);
    }

    /** Jubin ditekan: ia menganjal dan jirannya bertindak balas ikut gaya. */
    void tap(View v, float force) {
        B a = of(v);
        if (a == null || parked) return;
        float s = force * (look == Gaya.PIXEL ? 2.6f : look == Gaya.KAPSUL ? -2.0f : 2.1f);
        a.vsx += s;
        a.vsy += look == Gaya.PIXEL ? 0 : s;
        float cx = v.getLeft() + v.getWidth() / 2f, cy = v.getTop() + v.getHeight() / 2f;
        for (B b : items) {
            if (b == a || b.v.getParent() != v.getParent()) continue;
            float x = b.v.getLeft() + b.v.getWidth() / 2f - cx, y = b.v.getTop() + b.v.getHeight() / 2f - cy;
            float len = Math.max(1f, (float) Math.sqrt(x * x + y * y));
            if (look == Gaya.PIXEL && Math.abs(y) < 8 * d) {
                b.vdx += Math.signum(x) * 210 * d * force * (float) Math.exp(-Math.abs(x) / (170 * d));
                b.vsx -= 1.5f * force * (float) Math.exp(-Math.abs(x) / (130 * d));
            } else if (look == Gaya.KAPSUL && len < 230 * d) {
                float f = 130 * d * force * (1 - len / (230 * d));
                b.wait = 0.0004f * len / d + 0.001f;
                b.px = x / len * f;
                b.py = y / len * f;
            }
        }
        run();
    }

    /** Kad mengembang dari v: jubin lain tertolak keluar (dir 1) atau tertarik masuk (-1). */
    void burst(View v, int dir) {
        if (v == null || parked) return;
        float cx = v.getLeft() + v.getWidth() / 2f, cy = v.getTop() + v.getHeight() / 2f;
        for (B b : items) {
            if (b.v == v || b.v.getParent() != v.getParent()) continue;
            float x = b.v.getLeft() + b.v.getWidth() / 2f - cx, y = b.v.getTop() + b.v.getHeight() / 2f - cy;
            float len = Math.max(1f, (float) Math.sqrt(x * x + y * y));
            b.vdx += dir * x / len * 130 * d;
            b.vdy += dir * y / len * 130 * d;
        }
        run();
    }

    private void run() {
        if (running) return;
        running = true;
        last = 0;
        Choreographer.getInstance().postFrameCallback(this);
    }

    @Override public void doFrame(long now) {
        if (!running) return;
        float scale = ValueAnimator.getDurationScale();
        if (scale <= 0f) {   // animasi dimatikan dalam sistem
            boolean end = closed != null;
            snap(end ? 0f : goal);
            finish(end);
            return;
        }
        float dt = last == 0 ? 0.008f : Math.min(0.032f, (now - last) / 1e9f) / Math.max(0.3f, scale);
        last = now;
        boolean busy = false;
        float top = 0, sum = 0;
        int steps = Math.max(1, (int) Math.ceil(dt / 0.009f));
        float h = dt / steps;
        for (B b : items) {
            float cy = b.v.getTop() + b.v.getHeight() / 2f, e = cy / d;
            float k = look == Gaya.KAPSUL ? Math.max(95f, 270f - e * 0.24f) : look == Gaya.PIXEL ? 240f : Math.max(140f, 310f - e * 0.2f);
            float c = look == Gaya.KAPSUL ? 15f : look == Gaya.PIXEL ? 17f : 19f;
            if (closed != null) { k *= 1.5f; c *= 1.5f; }
            if (b.wait > 0 && (b.wait -= dt) <= 0) { b.wait = 0; b.vdx += b.px; b.vdy += b.py; }
            for (int i = 0; i < steps; i++) {
                b.vx += (-k * (b.x - goal) - c * b.vx) * h;
                b.x += b.vx * h;
                b.vsx += (-420 * (b.sx - 1) - 15 * b.vsx) * h;
                b.sx += b.vsx * h;
                b.vsy += (-420 * (b.sy - 1) - 15 * b.vsy) * h;
                b.sy += b.vsy * h;
                b.vdx += (-300 * b.dx - 14 * b.vdx) * h;
                b.dx += b.vdx * h;
                b.vdy += (-300 * b.dy - 14 * b.vdy) * h;
                b.dy += b.vdy * h;
            }
            boolean rest = Math.abs(b.x - goal) < 0.0012f && Math.abs(b.vx) < 0.012f && Math.abs(b.sx - 1) < 0.0012f
                    && Math.abs(b.vsx) < 0.02f && Math.abs(b.sy - 1) < 0.0012f && Math.abs(b.vsy) < 0.02f
                    && Math.abs(b.dx) < 0.3f && Math.abs(b.vdx) < 4f && Math.abs(b.dy) < 0.3f && Math.abs(b.vdy) < 4f && b.wait == 0;
            if (rest) {
                b.x = goal;
                b.vx = b.dx = b.dy = b.vdx = b.vdy = b.vsx = b.vsy = 0;
                b.sx = b.sy = 1;
            } else busy = true;
            place(b);
            top = Math.max(top, b.x);
            sum += b.x;
        }
        fade.setAlpha(Math.max(0f, Math.min(1f, items.isEmpty() ? goal : sum / items.size())));
        boolean end = closed != null && (top < 0.03f || android.os.SystemClock.uptimeMillis() > closeBy);
        if (busy && !end) Choreographer.getInstance().postFrameCallback(this);
        else finish(end);
    }

    private void finish(boolean end) {
        running = false;
        if (android.util.Log.isLoggable("CusRomSusun", android.util.Log.DEBUG)) {
            int[] at = new int[2];
            if (goal == 1f) for (B b : items) if (b.v instanceof Tile) {   // ujian: titik tengah jubin
                b.v.getLocationOnScreen(at);
                android.util.Log.d("CusRomSusun", "titik " + ((Tile) b.v).id + " " + (at[0] + b.v.getWidth() / 2) + " " + (at[1] + b.v.getHeight() / 2));
            }
            android.util.Log.d("CusRomSusun", "tenang " + goal);
        }
        Runnable r = end ? closed : null;
        if (end) closed = null;
        if (r != null) r.run();
    }

    private void place(B b) {
        View v = b.v;
        float off = 1 - b.x, x = b.x, cy = v.getTop() + v.getHeight() / 2f, tx = b.dx, ty, sx = b.sx, sy = b.sy;
        if (look == Gaya.IOS) {
            View p = (View) v.getParent();
            float mid = p == null ? 0 : p.getWidth() / 2f, s = 0.7f + 0.3f * Math.min(x, 1.25f);
            tx += (mid - v.getLeft() - v.getWidth() / 2f) * off * 0.25f;
            ty = -off * 150 * d;
            sx *= s;
            sy *= s;
        } else if (look == Gaya.PIXEL) {
            ty = -off * (130 * d + cy * 0.55f);
            if (x > 1) sy *= 1 + (x - 1) * 0.35f;
        } else {
            ty = -off * (200 * d + cy * 0.45f);
            sx *= 0.9f + 0.1f * Math.min(1f, x);
            sy *= 1 + Math.max(-0.12f, Math.min(0.12f, b.vx * 0.032f));
        }
        v.setTranslationX(tx);
        v.setTranslationY(ty + b.dy);
        v.setScaleX(Math.max(0f, sx));
        v.setScaleY(Math.max(0f, sy));
        v.setAlpha(b.hide ? 0f : Math.max(0f, Math.min(1f, x * 1.5f - 0.12f)));
    }
}
