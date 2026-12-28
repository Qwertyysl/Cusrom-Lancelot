package my.cusrom.assistant.vol;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.media.AudioManager;
import android.os.SystemClock;
import android.util.Log;
import android.view.Choreographer;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.WindowMetrics;
import java.util.ArrayList;
import java.util.List;
import my.cusrom.assistant.R;
import my.cusrom.assistant.ui.Ui;

/**
 * Lukisan dan gerakan panel volume. Semua ukuran dalam dp pada koordinat skrin; satu enjin spring
 * menggerakkan masuk/keluar, paras, tekanan, regangan di hujung dan kembangan ke senarai semua bunyi.
 */
final class Papan extends View implements Choreographer.FrameCallback {
    private static final int IOS = 1, PIXEL = 2, HYPER = 3, HONOR = 4, ONEUI = 5, PULAU = 6;
    private static final int[] STREAM = {AudioManager.STREAM_MUSIC, AudioManager.STREAM_RING, AudioManager.STREAM_ALARM, AudioManager.STREAM_VOICE_CALL};
    private static final int[] ICON = {R.drawable.ic_m_volume, R.drawable.ic_m_bell, R.drawable.ic_m_alarm, R.drawable.ic_m_call};
    private static final int[] NAME = {R.string.vol_media, R.string.vol_ring, R.string.vol_alarm, R.string.vol_call};
    private static final int MARGIN = 26;

    private static final class S {
        final float k, c;
        float x, v, t;
        S(float k, float c) { this.k = k; this.c = c; }
        void step(float d) {
            v += (-k * (x - t) - c * v) * d;
            x += v * d;
        }
        boolean rest() { return Math.abs(x - t) < 0.002f && Math.abs(v) < 0.02f; }
        void snap() { x = t; v = 0; }
    }

    final int style;
    private final Vol host;
    private final AudioManager am;
    private final float d, w, h, k, inL, inR, inT;
    private final boolean land, right, pct, dark;
    private final int cPanel, cTrack, cFill, cOnFill, cText;
    private final S in, wide, exp, stretch, press;
    private final S[] val = new S[4];
    private final S[] all;
    private final float[] to = new float[4];
    private final Drawable[] icons = new Drawable[4];
    private final Drawable iOff, iBell, iVib;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG), tp = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF(), closed = new RectF(), open = new RectF(), cur = new RectF();
    private final Path clip = new Path();
    private final int[] at = new int[2];
    private final List<Hit> hits = new ArrayList<>();
    private int lead = 0;
    private boolean running, big, seen;
    private long last;

    /** Kawasan sentuh: a = 0..3 bar strim, -1 kembang, -2 senyap/dering. */
    private static final class Hit {
        final RectF r;
        final int a;
        final boolean horiz;
        Hit(RectF r, int a, boolean horiz) { this.r = r; this.a = a; this.horiz = horiz; }
    }

    Papan(Context c, Vol host, int stream) {
        super(c);
        this.host = host;
        am = c.getSystemService(AudioManager.class);
        d = c.getResources().getDisplayMetrics().density;
        WindowMetrics m = c.getSystemService(WindowManager.class).getMaximumWindowMetrics();
        Rect b = m.getBounds();
        android.graphics.Insets i = m.getWindowInsets().getInsetsIgnoringVisibility(
                WindowInsets.Type.displayCutout() | WindowInsets.Type.navigationBars());
        w = b.width() / d;
        h = b.height() / d;
        inL = i.left / d;
        inR = i.right / d;
        inT = i.top / d;
        land = w > h;
        style = Math.max(1, Math.min(6, Vol.get(c, Vol.STYLE, 1)));
        right = Vol.get(c, Vol.SIDE, 0) == 0;
        k = new float[]{0.85f, 1f, 1.18f}[Math.max(0, Math.min(2, Vol.get(c, Vol.SIZE, 1)))];
        pct = Vol.get(c, Vol.PCT, 1) == 1;
        dark = Ui.isDark(c);
        int col = Vol.get(c, Vol.COLOR, 0);
        if (col == 1) { cPanel = 0xFF26262A; cTrack = 0xFF4A4A50; cFill = 0xFFFFFFFF; cOnFill = 0xFF3A3A40; cText = 0xFFFFFFFF; }
        else if (col == 2) { cPanel = 0xFFF4F4F8; cTrack = 0xFFD5D6DF; cFill = 0xFF3158D4; cOnFill = 0xFFFFFFFF; cText = 0xFF1B1C22; }
        else {
            Ui.Pal q = Ui.pal(c);
            cPanel = q.surface;
            cTrack = campur(q.surfaceHi, q.onSurface, 0.14f);
            cFill = q.primary;
            cOnFill = q.onPrimary;
            cText = q.onSurface;
        }
        in = new S(new float[]{260, 330, 240, 300, 260, 300}[style - 1], new float[]{27, 30, 16, 31, 24, 19}[style - 1]);
        wide = new S(210, 25);
        exp = new S(230, style == PIXEL || style == HONOR ? 28 : 20);
        stretch = new S(420, 17);
        press = new S(500, 30);
        all = new S[9];
        for (int j = 0; j < 4; j++) {
            all[j] = val[j] = new S(380, style == PIXEL ? 39 : 27);
            icons[j] = c.getDrawable(ICON[j]).mutate();
        }
        all[4] = in; all[5] = wide; all[6] = exp; all[7] = stretch; all[8] = press;
        iOff = c.getDrawable(R.drawable.ic_m_volume_off).mutate();
        iBell = icons[1];
        iVib = c.getDrawable(R.drawable.ic_m_vibrate).mutate();
        tp.setTypeface(Ui.medium());
        lead = index(stream);
        read();
        for (S s : val) s.snap();
        layoutRects();
    }

    private static int campur(int a, int b, float t) {
        int o = 0xFF;
        for (int s = 16; s >= 0; s -= 8) o = o << 8 | Math.round(((a >> s) & 255) * (1 - t) + ((b >> s) & 255) * t);
        return o;
    }

    private static float cl(float v, float a, float b) { return Math.max(a, Math.min(b, v)); }

    private static float mix(float a, float b, float t) { return a + (b - a) * t; }

    private static int index(int stream) {
        switch (stream) {
            case AudioManager.STREAM_VOICE_CALL: case 6: return 3;   // 6 = panggilan Bluetooth
            case AudioManager.STREAM_RING: case AudioManager.STREAM_NOTIFICATION: case AudioManager.STREAM_SYSTEM: return 1;
            case AudioManager.STREAM_ALARM: return 2;
            default: return 0;
        }
    }

    private void read() {
        for (int j = 0; j < 4; j++) {
            int s = STREAM[j], lo = am.getStreamMinVolume(s), hi = am.getStreamMaxVolume(s);
            to[j] = am.isStreamMute(s) ? 0f : (am.getStreamVolume(s) - lo) / (float) Math.max(1, hi - lo);
            val[j].t = to[j];
        }
    }

    boolean stale() {
        Rect b = getContext().getSystemService(WindowManager.class).getMaximumWindowMetrics().getBounds();
        return Math.abs(b.width() / d - w) > 1 || Ui.isDark(getContext()) != dark;
    }

    /** Butang ditekan: paras dikemas kini, panel masuk atau kekal. */
    void key(int stream) {
        int j = index(stream);
        if (exp.t == 0) lead = j;
        float old = to[j];
        boolean fresh = in.t == 0;
        read();
        if (to[j] == old && !fresh && (old >= 1f || old <= 0f)) stretch.v += old >= 1f ? 1.6f : -1.6f;   // sudah di hujung
        if (fresh && style == IOS) wide.x = 1f;
        val[j].v += Math.signum(to[j] - old) * 0.4f;
        setContentDescription(getContext().getString(NAME[lead]) + " " + Math.round(to[lead] * 100) + "%");
        alive();
    }

    private final Runnable thin = this::slim, leave = this::out, hold = this::held;

    private void slim() { if (press.t == 0 && exp.t == 0) { wide.t = 0; run(); } }

    private void out() { if (press.t == 0) { exp.t = 0; in.t = 0; run(); } }

    private void alive() {
        in.t = 1f;
        wide.t = 1f;
        removeCallbacks(thin);
        removeCallbacks(leave);
        if (style == IOS) postDelayed(thin, 1100);
        postDelayed(leave, exp.t > 0 ? 4200 : 2300);
        run();
    }

    private void expand(boolean on) {
        if (on && !big) { big = true; host.resize(window(true)); }
        exp.t = on ? 1f : 0f;
        alive();
        if (on) Log.i(Vol.TAG, "kembang");
    }

    void stop() {
        running = false;
        Choreographer.getInstance().removeFrameCallback(this);
        removeCallbacks(thin);
        removeCallbacks(leave);
        removeCallbacks(hold);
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
        boolean busy = false;
        if (scale <= 0f) for (S s : all) s.snap();
        else {
            float dt = (last == 0 ? 0.008f : Math.min(0.032f, (now - last) / 1e9f)) / Math.max(0.3f, scale);
            int n = Math.max(1, (int) Math.ceil(dt / 0.008f));
            for (S s : all) {
                for (int i = 0; i < n; i++) s.step(dt / n);
                if (s.rest()) s.snap(); else busy = true;
            }
        }
        last = now;
        invalidate();
        if (in.t == 0 && in.x < 0.02f) {
            running = false;
            host.remove();
            return;
        }
        if (big && exp.t == 0 && exp.x == 0) { big = false; host.resize(window(false)); }
        if (busy) Choreographer.getInstance().postFrameCallback(this);
        else {
            running = false;
            if (!seen) { seen = true; Log.i(Vol.TAG, "tenang"); }
        }
    }

    // ------------------------------------------------------------------ kedudukan
    private void side(RectF o, float width, float gap, float y, float height) {
        float x = right ? w - inR - width - gap : inL + gap;
        o.set(x, y, x + width, y + height);
    }

    private float railH() {
        return Math.min(h - (land ? 70 : 200), (style == HONOR ? 250 : style == HYPER ? 200 : style == PIXEL ? 190 : 178) * k);
    }

    private void closedRect(float wd) {
        float v = railH(), cy = land ? h / 2 : h * 0.36f, W, H;
        switch (style) {
            case IOS:
                W = mix(7, 54 * k, wd);
                H = mix(v * 0.8f, v, wd);
                side(closed, W, mix(6, 14, wd), cy - H / 2, H);
                break;
            case PIXEL:
                W = 62 * k;
                H = Math.min(v + W + 44, h - 24);
                side(closed, W, 12, Math.max(14, cy - H / 2), H);
                break;
            case HYPER:
                side(closed, 66 * k, 16, cy - v / 2, v);
                break;
            case HONOR:
                W = 44 * k;
                H = Math.min(v + W, h - 40);
                side(closed, W, 10, Math.max(20, cy - H / 2), H);
                break;
            case ONEUI:
                H = Math.min(v + 76, h - 24);
                side(closed, 74 * k, 12, Math.max(12, cy - H / 2), H);
                break;
            default:
                W = Math.min(230 * k, w - 24);
                closed.set((w - W) / 2, top(), (w + W) / 2, top() + 48 * k);
        }
    }

    private float top() { return land ? 8 : Math.max(8, inT + 4); }

    private void layoutRects() {
        closedRect(1f);
        float cy = land ? h / 2 : h * 0.36f, H;
        if (columns()) {
            float b = colW(), W = 4 * b + 3 * colGap() + 40;
            H = Math.min((style == HONOR ? 250 : 220) * k, h - 34);
            side(open, W, 14, cl(cy - H / 2, 16, h - H - 16), H);
        } else {
            float W = Math.min(w - 24, style == PULAU ? 300 : 310);
            H = 4 * rowH() + 30;
            float y = style == PIXEL ? h - H - (land ? 12 : 28) : style == PULAU ? top() : cl(cy - H / 2, 14, h - H - 14);
            if (style == ONEUI) side(open, W, 12, y, H); else open.set((w - W) / 2, y, (w + W) / 2, y + H);
        }
    }

    private boolean columns() { return style == IOS || style == HYPER || style == HONOR; }
    private float colW() { return (style == HYPER ? 58 : style == HONOR ? 40 : 54) * Math.min(k, 1.05f); }
    private float colGap() { return style == HONOR ? 22 : 14; }
    private float rowH() { return land ? 52 : 62; }

    /** Tetingkap dalam piksel: panel tertutup, atau gabungannya dengan panel terbuka. */
    RectF window(boolean expanded) {
        closedRect(1f);
        RectF o = new RectF(closed);
        if (expanded) o.union(open);
        o.inset(-MARGIN, -MARGIN);
        if (!o.intersect(0, 0, w, h)) o.set(0, 0, w, h);
        return new RectF(o.left * d, o.top * d, o.right * d, o.bottom * d);
    }

    // ------------------------------------------------------------------ lukisan
    @Override protected void onDraw(Canvas c) {
        float s = in.x;
        if (s < 0.004f) return;
        getLocationOnScreen(at);
        c.save();
        c.translate(-at[0], -at[1]);
        c.scale(d, d);
        hits.clear();
        float e = cl(exp.x, 0, 1.15f), E = Math.min(1f, e), st;
        closedRect(cl(wide.x, 0, 1.15f));
        if (style == PULAU) {   // tumbuh dari pulau
            float q = cl(s, 0, 1.12f), W = mix(92, closed.width(), q), H = mix(26, closed.height(), q), y = closed.top;
            closed.set(w / 2 - W / 2, y, w / 2 + W / 2, y + H);
        }
        cur.set(mix(closed.left, open.left, e), mix(closed.top, open.top, e), mix(closed.right, open.right, e), mix(closed.bottom, open.bottom, e));
        // regangan kekal dalam ruang MARGIN tetingkap, juga bagi panel tinggi atau saiz besar
        float most = (MARGIN - 4) / Math.max(1, style == PULAU ? cur.width() / 2 : cur.height());
        st = cl(stretch.x, -most, most);
        float away = (1 - s) * (right ? 1 : -1), px = right ? cur.right : cur.left, py = st > 0 ? cur.bottom : cur.top;
        float z = 1;
        if (style == IOS) c.translate(away * 80, 0);
        else if (style == HYPER) { c.translate(away * 70, 0); z = 0.6f + 0.4f * s; }
        else if (style == HONOR) c.translate(away * 60, 0);
        else if (style != PULAU) { c.translate(away * 40, 0); z = 0.86f + 0.14f * s; }
        if (style == PULAU) { px = w / 2; py = cur.top; }
        float a = Math.max(0.8f, 1 + Math.abs(st) * (1 - E)), b = Math.max(0.8f, 1 - Math.abs(st) * 0.6f * (1 - E));
        if (style == PULAU) c.scale(a, b, px, py); else c.scale(z * b, z * a, px, py);
        float alpha = style == PULAU ? cl(s * 3, 0, 1) : cl(s * 1.4f, 0, 1);
        int layer = alpha < 1 ? c.saveLayerAlpha(cur.left - 20, cur.top - 20, cur.right + 20, cur.bottom + 20, Math.round(alpha * 255)) : -1;

        boolean bare = style == IOS || style == HYPER;   // tertutup: bar itu sendiri ialah panel
        float rad = mix(radius(), 30, E);
        rad = Math.min(rad, Math.min(cur.width(), cur.height()) / 2);
        if (!bare || E > 0) {
            p.setColor(style == PULAU ? 0xFF08080A : cPanel);
            if (bare) p.setAlpha(Math.round(255 * Math.min(1f, E * 3)));
            c.drawRoundRect(cur, rad, rad, p);
        }
        float co = cl(1 - e * 2.2f, 0, 1), ex = cl(e * 1.8f - 0.6f, 0, 1);
        if (co > 0) {
            float q = style == PULAU ? co * cl(s * 2 - 1, 0, 1) : co;
            int l = q < 1 ? c.saveLayerAlpha(cur, Math.round(q * 255)) : -1;
            c.save();
            c.translate(cur.left, cur.top);
            closedBody(c, cur.left, cur.top, closed.width(), closed.height());
            c.restore();
            if (l >= 0) c.restoreToCount(l);
        }
        if (E > 0.4f) hits.clear();
        if (ex > 0) {
            int l = ex < 1 ? c.saveLayerAlpha(cur, Math.round(ex * 255)) : -1;
            c.save();
            c.translate(cur.left, cur.top);
            openBody(c, cur.left, cur.top);
            c.restore();
            if (l >= 0) c.restoreToCount(l);
        }
        if (layer >= 0) c.restoreToCount(layer);
        c.restore();
    }

    private float radius() {
        switch (style) {
            case PIXEL: return 28 * k;
            case HYPER: return 26 * k;
            case ONEUI: return 30 * k;
            default: return 99;
        }
    }

    private String percent(int j) { return Math.round(to[j] * 100) + "%"; }

    private void closedBody(Canvas c, float ox, float oy, float W, float H) {
        String label = pct ? percent(lead) : null;
        switch (style) {
            case IOS: case HYPER:
                bar(c, lead, ox, oy, 0, 0, W, H, false, style == IOS ? W / 2 : 26 * k, false);
                if (label != null && W > 40) {
                    boolean over = val[lead].x * H > H - 22;
                    text(c, label, W / 2, 24, 12, over ? cOnFill : cText, Paint.Align.CENTER);
                }
                break;
            case PIXEL: {
                boolean vib = am.getRingerMode() != AudioManager.RINGER_MODE_NORMAL;
                button(c, vib ? iVib : iBell, ox, oy, 8, 8, W - 16, vib, vib ? 99 : 15);
                bar(c, lead, ox, oy, 8, W, W - 16, H - W - 40, false, 16, true);
                dots(c, ox, oy, 0, H - 36, W, 32, cText);
                break;
            }
            case HONOR: {
                boolean off = to[lead] <= 0;
                button(c, off ? iOff : icons[lead], ox, oy, 4, 4, W - 8, off, 99);
                bar(c, lead, ox, oy, 8, W + 2, W - 16, H - W - 40, false, 99, false);
                dots(c, ox, oy, 0, H - 34, W, 28, cText);
                break;
            }
            case ONEUI:
                text(c, label != null ? label : getContext().getString(NAME[lead]), W / 2, 28, 13, cText, Paint.Align.CENTER);
                bar(c, lead, ox, oy, W * 0.19f, 42, W * 0.62f, H - 80, false, W * 0.31f, false);
                dots(c, ox, oy, 0, H - 34, W, 28, cText);
                break;
            default: {
                icon(c, to[lead] <= 0 ? iOff : icons[lead], 16, H / 2 - 11, 22, 0xFFFFFFFF, 1);
                float len = W - (label != null ? 112 : 72);
                if (len > 20) islandBar(c, lead, ox, oy, 50, H / 2 - 7, len, 14);
                if (label != null) text(c, label, W - 16, H / 2 + 5, 14, 0xFFFFFFFF, Paint.Align.RIGHT);
            }
        }
    }

    private void openBody(Canvas c, float ox, float oy) {
        int n = 0;
        for (int q = -1; q < 4; q++) {
            int j = q < 0 ? lead : q;
            if (q == lead) continue;   // strim aktif dahulu
            if (columns()) {
                float b = colW(), x = 20 + n * (b + colGap()), H = open.height();
                bar(c, j, ox, oy, x, 18, b, H - 62, false, style == HYPER ? 22 : b / 2, false);
                text(c, pct ? percent(j) : getContext().getString(NAME[j]), x + b / 2, H - 22, 11, cText, Paint.Align.CENTER);
            } else {
                float y = 12 + n * rowH(), W = open.width();
                int t = style == PULAU ? 0xFFFFFFFF : cText;
                text(c, getContext().getString(NAME[j]), 20, y + 14, 12, t, Paint.Align.LEFT);
                if (pct) text(c, percent(j), W - 20, y + 14, 12, t, Paint.Align.RIGHT);
                float hh = rowH() - 32;
                if (style == PULAU) islandBar(c, j, ox, oy, 20, y + 20 + (hh - 14) / 2, W - 40, 14);
                else bar(c, j, ox, oy, 20, y + 20, W - 40, hh, true, style == PIXEL ? 12 : 99, style == PIXEL);
            }
            n++;
        }
    }

    private void islandBar(Canvas c, int j, float ox, float oy, float x, float y, float W, float H) {
        round(c, x, y, W, H, 99, 0xFF3A3A42);
        fill(c, x, y, W, H, 99, true, val[j].x, 0xFFFFFFFF);
        hits.add(new Hit(new RectF(ox + x - 6, oy + y - 14, ox + x + W + 6, oy + y + H + 14), j, true));
    }

    /** Satu bar; split = gaya Android dengan pemegang dan celah. */
    private void bar(Canvas c, int j, float ox, float oy, float x, float y, float W, float H, boolean horiz, float rad, boolean split) {
        float v = cl(val[j].x, 0, 1), side = horiz ? H : W, len = horiz ? W : H;
        rad = Math.min(rad, side / 2);
        if (split) {
            float a = v * (len - 16), t = mix(5, 3, cl(press.x, 0, 1));
            c.save();
            c.translate(x, y);
            if (!horiz) { c.translate(0, H); c.rotate(-90); }
            piece(c, 0, a, side, rad, 5, cFill);
            piece(c, a + 13, len, side, 5, rad, cTrack);
            round(c, a + 4.5f, -1, t, side + 2, 3, cFill);
            c.restore();
        } else {
            round(c, x, y, W, H, rad, cTrack);
            fill(c, x, y, W, H, rad, horiz, v, cFill);
        }
        if (side > 24) {
            float z = Math.min(26, side * 0.5f), q = (side - z) / 2;
            boolean over = v * len > z + 8;
            icon(c, to[j] <= 0 && j == 0 ? iOff : icons[j], horiz ? x + 14 : x + q, horiz ? y + q : y + H - z - q, z, over ? cOnFill : cText, 0.86f + v * 0.24f);
        }
        hits.add(new Hit(new RectF(ox + x - (side < 24 ? 14 : 0), oy + y, ox + x + W + (side < 24 ? 14 : 0), oy + y + H), j, horiz));
    }

    private void piece(Canvas c, float a, float b, float side, float ra, float rb, int color) {
        if (b - a < 1) return;
        ra = Math.min(ra, (b - a) / 2);
        rb = Math.min(rb, (b - a) / 2);
        r.set(a, 0, b, side);
        clip.reset();
        clip.addRoundRect(r, new float[]{ra, ra, rb, rb, rb, rb, ra, ra}, Path.Direction.CW);
        p.setColor(color);
        c.drawPath(clip, p);
    }

    private void round(Canvas c, float x, float y, float W, float H, float rad, int color) {
        rad = Math.min(rad, Math.min(W, H) / 2);
        r.set(x, y, x + W, y + H);
        p.setColor(color);
        c.drawRoundRect(r, rad, rad, p);
    }

    private void fill(Canvas c, float x, float y, float W, float H, float rad, boolean horiz, float v, int color) {
        v = cl(v, 0, 1);
        if (v <= 0) return;
        rad = Math.min(rad, Math.min(W, H) / 2);
        r.set(x, y, x + W, y + H);
        clip.reset();
        clip.addRoundRect(r, rad, rad, Path.Direction.CW);
        c.save();
        c.clipPath(clip);
        p.setColor(color);
        if (horiz) c.drawRect(x, y, x + W * v, y + H, p); else c.drawRect(x, y + H * (1 - v), x + W, y + H, p);
        c.restore();
    }

    private void icon(Canvas c, Drawable i, float x, float y, float s, int color, float z) {
        i.setTint(color);
        i.setBounds(0, 0, 96, 96);
        c.save();
        c.translate(x + s / 2, y + s / 2);
        c.scale(s / 96 * z, s / 96 * z);
        c.translate(-48, -48);
        i.draw(c);
        c.restore();
    }

    private void text(Canvas c, String s, float x, float y, float size, int color, Paint.Align a) {
        tp.setTextSize(size);
        tp.setTextAlign(a);
        tp.setColor(color);
        c.drawText(s, x, y, tp);
    }

    private void button(Canvas c, Drawable i, float ox, float oy, float x, float y, float s, boolean on, float rad) {
        round(c, x, y, s, s, rad, on ? cFill : cTrack);
        icon(c, i, x + s * 0.24f, y + s * 0.24f, s * 0.52f, on ? cOnFill : cText, 1);
        hits.add(new Hit(new RectF(ox + x, oy + y, ox + x + s, oy + y + s), -2, false));
    }

    private void dots(Canvas c, float ox, float oy, float x, float y, float W, float H, int color) {
        p.setColor(color);
        for (int i = -1; i <= 1; i++) c.drawCircle(x + W / 2 + i * 9, y + H / 2, 2.5f, p);
        hits.add(new Hit(new RectF(ox + x, oy + y - 4, ox + x + W, oy + y + H + 4), -1, false));
    }

    // ------------------------------------------------------------------ sentuhan
    private Hit grab;
    private float gx, gy, gv;
    private boolean moved;
    private int sent = -1;

    private void held() {
        if (grab == null || moved) return;
        grab = null;
        press.t = 0;
        performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
        expand(exp.t == 0);
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        float x = e.getRawX() / d, y = e.getRawY() / d;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_OUTSIDE:
                press.t = 0;
                removeCallbacks(leave);
                out();
                return false;
            case MotionEvent.ACTION_DOWN: {
                Hit f = null;
                for (Hit q : hits) if (q.r.contains(x, y)) f = q;   // butang dilukis selepas bar
                if (f == null && style == IOS && wide.x < 0.9f) f = hits.isEmpty() ? null : hits.get(0);   // garis nipis: boleh terus diseret
                if (f == null) {
                    if (!cur.contains(x, y)) {
                        removeCallbacks(leave);
                        out();
                    } else alive();
                    return true;
                }
                if (f.a == -1) { expand(true); return true; }
                if (f.a == -2) { quiet(); return true; }
                grab = f;
                gx = x;
                gy = y;
                gv = val[f.a].t;
                sent = -1;
                moved = false;
                press.t = 1;
                alive();
                postDelayed(hold, 380);
                return true;
            }
            case MotionEvent.ACTION_MOVE: {
                if (grab == null) return true;
                float m = grab.horiz ? x - gx : gy - y;
                if (!moved && Math.abs(m) < 5) return true;
                if (!moved) { moved = true; removeCallbacks(hold); }
                put(grab.a, gv + m / Math.max(60, grab.horiz ? grab.r.width() : grab.r.height()));
                alive();
                return true;
            }
            default:
                removeCallbacks(hold);
                grab = null;
                press.t = 0;
                stretch.t = 0;
                alive();
                return true;
        }
    }

    private void put(int j, float v) {
        stretch.t = exp.t > 0 ? 0 : v > 1 ? Math.min(0.09f, (v - 1) * 0.5f) : v < 0 ? -Math.min(0.09f, -v * 0.5f) : 0;
        v = cl(v, 0, 1);
        val[j].t = to[j] = v;
        int s = STREAM[j], lo = am.getStreamMinVolume(s), hi = am.getStreamMaxVolume(s), n = lo + Math.round(v * (hi - lo));
        if (n == sent) return;
        sent = n;
        // FLAG_SHOW_UI_WARNINGS: amaran volume selamat Android tetap muncul bila perlu
        try { am.setStreamVolume(s, n, 1 << 10); } catch (SecurityException x) { Log.w(Vol.TAG, "strim " + s, x); read(); }
    }

    /** Pixel: dering atau getar; Honor: senyapkan strim aktif. */
    private void quiet() {
        try {
            if (style == PIXEL) am.setRingerMode(am.getRingerMode() == AudioManager.RINGER_MODE_NORMAL ? AudioManager.RINGER_MODE_VIBRATE : AudioManager.RINGER_MODE_NORMAL);
            else am.adjustStreamVolume(STREAM[lead], AudioManager.ADJUST_TOGGLE_MUTE, 0);
        } catch (SecurityException x) { Log.w(Vol.TAG, "senyap", x); }
        press.v += 6;
        alive();
        postDelayed(() -> { read(); run(); }, 120);
    }
}
