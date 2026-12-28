package my.cusrom.assistant.notif;

import android.os.Handler;
import android.os.SystemClock;
import java.util.ArrayList;
import java.util.List;

/**
 * Gelung animasi kecil yang hidup selama muzik atau panggilan berjalan. ValueAnimator tanpa henti melukis setiap vsync
 * (60 kali sesaat), dan setiap bingkai turut membangunkan GPU serta SurfaceFlinger; dalam log peranti itulah kerja CPU
 * terbesar app ini. Di sini semua langkah berkongsi satu bingkai, 15 kali sesaat, dan berhenti bila tidak kelihatan.
 */
final class Pace implements Runnable {
    static final long STEP = 66;

    interface Step { void at(long ms); }

    private final Handler h;
    private final List<Step> steps = new ArrayList<>();
    private boolean shown = true, on;
    private long start;

    Pace(Handler h) { this.h = h; }

    void add(Step s) {
        if (steps.isEmpty()) start = SystemClock.uptimeMillis();
        steps.add(s);
        s.at(0);
        update();
    }

    void show(boolean v) { shown = v; update(); }

    void clear() { steps.clear(); update(); }

    private void update() {
        boolean want = shown && !steps.isEmpty();
        if (want == on) return;
        on = want;
        h.removeCallbacks(this);
        if (on) h.postDelayed(this, STEP);
    }

    @Override public void run() {
        if (!on) return;
        long t = SystemClock.uptimeMillis() - start;
        for (Step s : steps) s.at(t);
        h.postDelayed(this, STEP);
    }

    /** 0 -> 1 -> 0 yang licin; `half` = masa sehala. Sebelum bermula (t < 0) kekal 0. */
    static float swing(long t, int half) {
        return t <= 0 ? 0 : (float) (0.5 - 0.5 * Math.cos(Math.PI * (t % (2L * half)) / half));
    }
}
