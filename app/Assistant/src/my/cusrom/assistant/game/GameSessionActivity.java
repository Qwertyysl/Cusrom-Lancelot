package my.cusrom.assistant.game;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.format.DateFormat;
import android.text.format.DateUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.Date;
import java.util.Locale;
import my.cusrom.assistant.R;
import my.cusrom.assistant.ui.Ui;

/** Butiran satu sesi game: statistik, graf FPS berwarna mod, mod & peristiwa, tetapan. */
public class GameSessionActivity extends Activity {
    public static final String EXTRA_START = "start";
    private static final int TARGET = 60;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        long start = getIntent().getLongExtra(EXTRA_START, -1);
        GameStats.Session s = GameStats.find(this, start);
        if (s == null) {
            LinearLayout root = Ui.page(this, getString(R.string.game_space), null);
            Ui.note(root, getString(R.string.gs_not_found));
            return;
        }
        Ui.Pal p = Ui.pal(this);
        LinearLayout root = Ui.page(this, s.label, when(this, s.start) + " · "
                + getString(R.string.gs_range, clock(this, s.start), clock(this, s.end)));

        // 2 x 2 statistik
        int avg = s.avgFps();
        LinearLayout r1 = row(root);
        stat(r1, GameStats.dur(this, s.playMs), getString(R.string.gs_play), p.secondaryC, p.onSecondaryC, true);
        stat(r1, avg > 0 ? avg + " FPS" : "--", getString(R.string.gs_avg), p.secondaryC, p.onSecondaryC, true);
        LinearLayout r2 = row(root);
        stat(r2, s.low1 > 0 ? s.low1 + " FPS" : "--", getString(R.string.gs_low), p.surfaceHi, p.onSurface, false);
        stat(r2, s.tempMax > 0 ? String.format(Locale.US, "%.0f°C", s.tempMax) : "--",
                getString(R.string.gs_temp), p.surfaceHi, p.onSurface, false);

        // Graf FPS + jalur mod
        LinearLayout chart = card(root);
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(Ui.text(this, getString(R.string.gs_chart), 15, p.onSurface, true), new LinearLayout.LayoutParams(0, -2, 1));
        head.addView(Ui.text(this, getString(R.string.gs_target, TARGET), 12, p.onSurfaceVar, false));
        chart.addView(head);
        if (s.tl.length > 0 && s.fpsN > 0) {
            chart.addView(new FpsChart(this, s, p.outline), new LinearLayout.LayoutParams(-1, Ui.dp(this, 120)) {{ topMargin = Ui.dp(GameSessionActivity.this, 12); }});
        } else {
            TextView none = Ui.text(this, getString(R.string.gs_no_fps), 13, p.onSurfaceVar, false);
            none.setPadding(0, Ui.dp(this, 12), 0, 0);
            chart.addView(none);
        }
        View mb = modeBar(this, s.modeMs, 10);
        chart.addView(mb, new LinearLayout.LayoutParams(-1, Ui.dp(this, 10)) {{ topMargin = Ui.dp(GameSessionActivity.this, 10); }});
        LinearLayout times = new LinearLayout(this);
        times.setPadding(0, Ui.dp(this, 6), 0, 0);
        times.addView(Ui.text(this, clock(this, s.start), 11, p.onSurfaceVar, false), new LinearLayout.LayoutParams(0, -2, 1));
        times.addView(Ui.text(this, clock(this, s.end), 11, p.onSurfaceVar, false));
        chart.addView(times);
        chart.addView(legend(this, s.modeMs, p.onSurfaceVar), new LinearLayout.LayoutParams(-1, -2) {{ topMargin = Ui.dp(GameSessionActivity.this, 8); }});

        // Mod & peristiwa (masa = minit main sejak mula)
        if (!s.events.isEmpty()) {
            LinearLayout ev = card(root);
            ev.addView(Ui.text(this, getString(R.string.gs_events), 15, p.onSurface, true));
            int total = (int) (s.playMs / 1000);
            for (int i = 0; i < s.events.size(); i++) {
                int[] e = s.events.get(i);
                int color; String label; String dur = "";
                switch (e[1]) {
                    case GameStats.E_MODE:
                        color = GameStats.MODE_COLOR[Math.max(0, Math.min(3, e[2]))];
                        label = getString(GameStats.MODE_NAME[Math.max(0, Math.min(3, e[2]))]);
                        int next = total;
                        for (int j = i + 1; j < s.events.size(); j++)
                            if (s.events.get(j)[1] == GameStats.E_MODE) { next = s.events.get(j)[0]; break; }
                        dur = GameStats.dur(this, (next - e[0]) * 1000L);
                        break;
                    case GameStats.E_DND: color = p.outline; label = getString(e[2] == 1 ? R.string.gs_ev_dnd_on : R.string.gs_ev_dnd_off); break;
                    case GameStats.E_BRIGHT: color = p.outline; label = getString(e[2] == 1 ? R.string.gs_ev_bright_on : R.string.gs_ev_bright_off); break;
                    case GameStats.E_BYPASS: color = p.outline; label = getString(e[2] == 1 ? R.string.gs_ev_bp_on : R.string.gs_ev_bp_off); break;
                    default: color = 0xFFE5484D; label = getString(e[2] == 1 ? R.string.gs_ev_rec_on : R.string.gs_ev_rec_off); break;
                }
                LinearLayout l = new LinearLayout(this);
                l.setGravity(Gravity.CENTER_VERTICAL);
                l.setPadding(0, Ui.dp(this, 12), 0, 0);
                TextView t = Ui.text(this, offset(e[0]), 12, p.onSurfaceVar, false);
                l.addView(t, new LinearLayout.LayoutParams(Ui.dp(this, 52), -2));
                View dot = new View(this);
                dot.setBackground(oval(color));
                LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(Ui.dp(this, 10), Ui.dp(this, 10));
                dl.rightMargin = Ui.dp(this, 12);
                l.addView(dot, dl);
                l.addView(Ui.text(this, label, 14, p.onSurface, false), new LinearLayout.LayoutParams(0, -2, 1));
                if (!dur.isEmpty()) l.addView(Ui.text(this, dur, 12, p.onSurfaceVar, false));
                ev.addView(l);
            }
        }

        // Tetapan sepanjang sesi
        LinearLayout st = card(root);
        st.addView(Ui.text(this, getString(R.string.gs_settings), 15, p.onSurface, true));
        int[] snd = {R.string.game_snd_short_normal, R.string.game_snd_short_steps,
                R.string.game_snd_short_immersive, R.string.game_snd_short_off};
        String[][] kv = {
                {getString(R.string.game_dnd), getString(s.dnd ? R.string.game_val_on : R.string.game_val_off)},
                {getString(R.string.gs_calls), getString(s.calls ? R.string.game_val_blocked : R.string.game_val_allowed)},
                {getString(R.string.gs_bright), getString(s.bright ? R.string.game_val_locked : R.string.game_val_auto)},
                {getString(R.string.gs_sound), getString(snd[Math.max(0, Math.min(3, s.sound))])},
                {getString(R.string.gs_bypass), s.bypassMs >= 60_000
                        ? getString(R.string.gs_bypass_v, GameStats.dur(this, s.bypassMs)) : getString(R.string.game_val_off)},
                {getString(R.string.gs_res), s.scale + "%"},
                {getString(R.string.gs_batt), s.battStart >= 0 && s.battEnd >= 0
                        ? getString(R.string.gs_batt_v, s.battStart, s.battEnd) : "--"},
                {getString(R.string.gs_rec), s.recCount > 0 ? getString(R.string.gs_rec_n, s.recCount) : getString(R.string.gs_rec_none)},
        };
        for (int i = 0; i < kv.length; i += 2) {
            LinearLayout l = new LinearLayout(this);
            l.setPadding(0, Ui.dp(this, 12), 0, 0);
            for (int j = i; j < i + 2 && j < kv.length; j++) {
                LinearLayout c = new LinearLayout(this);
                c.setOrientation(LinearLayout.VERTICAL);
                c.addView(Ui.text(this, kv[j][0], 12, p.onSurfaceVar, false));
                c.addView(Ui.text(this, kv[j][1], 14, p.onSurface, false));
                l.addView(c, new LinearLayout.LayoutParams(0, -2, 1));
            }
            st.addView(l);
        }
    }

    // ------------------------------------------------------------------ pembantu (dikongsi dengan GameSpaceActivity)
    static String offset(int sec) {
        int h = sec / 3600, m = sec / 60 % 60, x = sec % 60;
        return h > 0 ? String.format(Locale.US, "%d:%02d:%02d", h, m, x) : String.format(Locale.US, "%d:%02d", m, x);
    }

    static String clock(Context c, long t) { return DateFormat.getTimeFormat(c).format(new Date(t)); }

    /** "Hari ini", "Semalam" atau tarikh ringkas. */
    static String when(Context c, long t) {
        if (DateUtils.isToday(t)) return c.getString(R.string.gs_today);
        if (DateUtils.isToday(t + DateUtils.DAY_IN_MILLIS)) return c.getString(R.string.gs_yesterday);
        return DateUtils.formatDateTime(c, t, DateUtils.FORMAT_SHOW_WEEKDAY | DateUtils.FORMAT_ABBREV_WEEKDAY
                | DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_ABBREV_MONTH | DateUtils.FORMAT_NO_YEAR);
    }

    static GradientDrawable box(Context c, int color, float rDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(Ui.dp(c, rDp));
        return g;
    }

    private static GradientDrawable oval(int color) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(color);
        return g;
    }

    private LinearLayout row(LinearLayout root) {
        LinearLayout l = new LinearLayout(this);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = Ui.dp(this, 8);
        root.addView(l, lp);
        return l;
    }

    private void stat(LinearLayout row, String val, String label, int bg, int fg, boolean big) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(Ui.dp(this, 16), Ui.dp(this, 14), Ui.dp(this, 16), Ui.dp(this, 14));
        c.setBackground(box(this, bg, 20));
        c.addView(Ui.text(this, val, big ? 24 : 20, fg, true));
        c.addView(Ui.text(this, label, 12, Ui.alpha(fg, 0.75f), false));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
        if (row.getChildCount() > 0) lp.leftMargin = Ui.dp(this, 8);
        row.addView(c, lp);
    }

    private LinearLayout card(LinearLayout root) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(Ui.dp(this, 16), Ui.dp(this, 16), Ui.dp(this, 16), Ui.dp(this, 16));
        c.setBackground(box(this, Ui.pal(this).surfaceHi, 24));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = Ui.dp(this, 12);
        root.addView(c, lp);
        return c;
    }

    /** Jalur berkadar masa setiap mod. */
    static View modeBar(Context c, long[] ms, int hDp) {
        LinearLayout bar = new LinearLayout(c);
        bar.setClipToOutline(true);
        bar.setBackground(box(c, 0, hDp / 2f));
        long tot = 0;
        for (long v : ms) tot += v;
        for (int i = 0; i < 4; i++) {
            if (ms[i] <= 0 || tot <= 0) continue;
            View v = new View(c);
            v.setBackgroundColor(GameStats.MODE_COLOR[i]);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -1, ms[i] / (float) tot);
            if (bar.getChildCount() > 0) lp.leftMargin = Ui.dp(c, 2);
            bar.addView(v, lp);
        }
        return bar;
    }

    /** Petunjuk: titik warna + nama mod + peratus. */
    static View legend(Context c, long[] ms, int fg) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        long tot = 0;
        for (long v : ms) tot += v;
        for (int i = 0; i < 4; i++) {
            if (ms[i] <= 0 || tot <= 0) continue;
            int pct = Math.round(ms[i] * 100f / tot);
            if (pct == 0) continue;
            LinearLayout it = new LinearLayout(c);
            it.setGravity(Gravity.CENTER_VERTICAL);
            View dot = new View(c);
            dot.setBackground(oval(GameStats.MODE_COLOR[i]));
            LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(Ui.dp(c, 8), Ui.dp(c, 8));
            dl.rightMargin = Ui.dp(c, 6);
            it.addView(dot, dl);
            it.addView(Ui.text(c, c.getString(GameStats.MODE_NAME[i]) + " " + pct + "%", 12, fg, false));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.rightMargin = Ui.dp(c, 14);
            l.addView(it, lp);
        }
        return l;
    }

    /** Baris sesi untuk senarai "Sesi terkini". */
    static View sessionRow(Context c, GameStats.Session s, Drawable icon) {
        Ui.Pal p = Ui.pal(c);
        LinearLayout r = new LinearLayout(c);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(Ui.dp(c, 16), Ui.dp(c, 14), Ui.dp(c, 16), Ui.dp(c, 14));
        ImageView iv = new ImageView(c);
        if (icon != null) iv.setImageDrawable(icon); else iv.setImageResource(R.drawable.ic_m_game);
        LinearLayout.LayoutParams il = new LinearLayout.LayoutParams(Ui.dp(c, 40), Ui.dp(c, 40));
        il.rightMargin = Ui.dp(c, 12);
        r.addView(iv, il);
        LinearLayout mid = new LinearLayout(c);
        mid.setOrientation(LinearLayout.VERTICAL);
        TextView name = Ui.text(c, s.label, 15, p.onSurface, true);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        mid.addView(name);
        mid.addView(Ui.text(c, when(c, s.start) + ", " + clock(c, s.start), 12, p.onSurfaceVar, false));
        // Cip: mod yang digunakan (berwarna, ikut masa), kemudian tetapan yang hidup
        LinearLayout chips = new LinearLayout(c);
        Integer[] order = {0, 1, 2, 3};
        java.util.Arrays.sort(order, (x, y) -> Long.compare(s.modeMs[y], s.modeMs[x]));
        int shown = 0;
        for (int i : order) {
            if (s.modeMs[i] < 60_000 && !(shown == 0 && s.modeMs[i] > 0)) continue;
            chip(chips, c.getString(GameStats.MODE_NAME[i]), GameStats.MODE_COLOR[i], 0xFF15171C);
            if (++shown == 2) break;
        }
        if (s.dnd) chip(chips, c.getString(R.string.gs_chip_dnd), p.surfaceHi, p.onSurface);
        if (s.bypassMs >= 60_000) chip(chips, c.getString(R.string.gs_chip_bypass), p.surfaceHi, p.onSurface);
        if (s.scale > 0 && s.scale < 100) chip(chips, s.scale + "%", p.surfaceHi, p.onSurface);
        LinearLayout.LayoutParams ml = new LinearLayout.LayoutParams(-2, -2);
        ml.topMargin = Ui.dp(c, 8);
        mid.addView(chips, ml);
        r.addView(mid, new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout end = new LinearLayout(c);
        end.setOrientation(LinearLayout.VERTICAL);
        end.setGravity(Gravity.END);
        end.addView(Ui.text(c, GameStats.dur(c, s.playMs), 15, p.onSurface, true));
        int avg = s.avgFps();
        end.addView(Ui.text(c, c.getString(R.string.gs_fps_avg, avg > 0 ? String.valueOf(avg) : "--"), 12, p.onSurfaceVar, false));
        LinearLayout.LayoutParams el = new LinearLayout.LayoutParams(-2, -2);
        el.leftMargin = Ui.dp(c, 12);
        r.addView(end, el);
        return r;
    }

    private static void chip(LinearLayout row, String label, int bg, int fg) {
        if (row.getChildCount() >= 4) return;
        Context c = row.getContext();
        TextView t = Ui.text(c, label, 11, fg, true);
        t.setSingleLine(true);
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setPadding(Ui.dp(c, 10), 0, Ui.dp(c, 10), 0);
        t.setBackground(box(c, bg, 12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, Ui.dp(c, 24));
        if (row.getChildCount() > 0) lp.leftMargin = Ui.dp(c, 6);
        row.addView(t, lp);
    }

    /** Bar FPS mengikut masa, diwarnakan mengikut mod semasa bar itu. Garis putus = sasaran 60. */
    static final class FpsChart extends View {
        private final GameStats.Session s;
        private final Paint bar = new Paint(Paint.ANTI_ALIAS_FLAG), line = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.RectF rf = new android.graphics.RectF();

        FpsChart(Context c, GameStats.Session s, int lineColor) {
            super(c);
            this.s = s;
            line.setColor(lineColor);
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeWidth(Ui.dp(c, 1));
            line.setPathEffect(new DashPathEffect(new float[]{Ui.dp(c, 4), Ui.dp(c, 4)}, 0));
            int max = TARGET;
            for (int v : s.tl) max = Math.max(max, v);
            this.max = max;
            setContentDescription(c.getString(R.string.gs_chart));
        }

        private final int max;

        @Override protected void onDraw(Canvas cv) {
            int n = s.tl.length;
            if (n == 0) return;
            float w = getWidth(), h = getHeight(), gap = n > 60 ? 1 : Ui.dp(getContext(), 2);
            float bw = Math.max(1, (w - gap * (n - 1)) / n), r = Math.min(bw / 2, Ui.dp(getContext(), 2));
            float y60 = h - h * TARGET / max;
            cv.drawLine(0, y60, w, y60, line);
            for (int i = 0; i < n; i++) {
                if (s.tl[i] <= 0) continue;
                bar.setColor(GameStats.MODE_COLOR[Math.max(0, Math.min(3, s.tlMode[i]))]);
                float x = i * (bw + gap), top = h - h * s.tl[i] / max;
                rf.set(x, top, x + bw, h);
                cv.drawRoundRect(rf, r, r, bar);
            }
        }
    }
}
