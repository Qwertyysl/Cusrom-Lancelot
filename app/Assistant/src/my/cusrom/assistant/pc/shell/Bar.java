package my.cusrom.assistant.pc.shell;

import android.content.Context;
import android.text.format.DateFormat;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.Date;
import java.util.List;
import my.cusrom.assistant.R;

/**
 * Bar tugas gaya Windows 11: [nav 3-butang] · [Mula, Cari | app] · [dulang: Wi-Fi bunyi bateri% | jam | loceng].
 * Mod "kiri": Mula & app rapat ke kiri (menu Mula naik dari kiri).
 */
final class Bar extends FrameLayout {
    interface Host {
        void onStart(View anchor);
        void onSearch(View anchor);
        void onApp(Apps.Entry e);
        void onAppLong(Apps.Entry e);
        void onQuick(View anchor);
        void onNotifs(View anchor);
        void onNav(int globalAction);
    }

    private final Host host;
    private final LinearLayout apps, tray, sysGroup, clockGroup;
    private final ImageView wifi, vol, bell;
    private final Look.Battery bat;
    private final TextView pct, time, date, badge;
    private final View startBtn;
    private final CapScroll hs;
    final boolean left;
    private final boolean nav;

    Bar(Context c, Host h, boolean left, boolean navButtons) {
        super(c);
        host = h;
        this.left = left;
        this.nav = navButtons;
        setBackgroundColor(Look.BAR);
        View line = new View(c);
        line.setBackgroundColor(Look.BORDER);
        addView(line, new LayoutParams(-1, Math.max(1, Look.dp(c, 1)), Gravity.TOP));

        LinearLayout leftBox = Look.row(c);
        leftBox.setPadding(Look.dp(c, 6), 0, 0, 0);
        if (navButtons) {
            leftBox.addView(btn(R.drawable.ic_m_nav_back, v -> host.onNav(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)));
            leftBox.addView(btn(R.drawable.ic_m_nav_home, v -> host.onNav(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME)));
            leftBox.addView(btn(R.drawable.ic_m_nav_recents, v -> host.onNav(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_RECENTS)));
            View s = sep(c);
            leftBox.addView(s);
        }

        LinearLayout main = Look.row(c);
        startBtn = btn(R.drawable.ic_m_start, v -> host.onStart(v));
        ((ImageView) ((FrameLayout) startBtn).getChildAt(0)).setImageTintList(android.content.res.ColorStateList.valueOf(Look.ACCENT));
        startBtn.setContentDescription(c.getString(R.string.pcs_start));
        main.addView(startBtn);
        View search = btn(R.drawable.ic_m_search, v -> host.onSearch(v));
        search.setContentDescription(c.getString(R.string.pcs_search));
        main.addView(search);
        main.addView(sep(c));
        apps = Look.row(c);
        hs = new CapScroll(c);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setOverScrollMode(OVER_SCROLL_NEVER);
        hs.addView(apps);
        main.addView(hs, new LinearLayout.LayoutParams(-2, -1));

        if (left) {
            leftBox.addView(main, new LinearLayout.LayoutParams(-2, -1));
            addView(leftBox, new LayoutParams(-2, -1, Gravity.START | Gravity.CENTER_VERTICAL));
        } else {
            if (navButtons) addView(leftBox, new LayoutParams(-2, -1, Gravity.START | Gravity.CENTER_VERTICAL));
            addView(main, new LayoutParams(-2, -1, Gravity.CENTER));
        }

        tray = Look.row(c);
        tray.setPadding(0, 0, Look.dp(c, 6), 0);
        sysGroup = Look.row(c);
        sysGroup.setPadding(Look.dp(c, 8), 0, Look.dp(c, 8), 0);
        sysGroup.setBackground(Look.press(c, 0, 8));
        wifi = Look.icon(c, R.drawable.ic_m_wifi, Look.TEXT, 15);
        vol = Look.icon(c, R.drawable.ic_m_volume, Look.TEXT, 15);
        bat = new Look.Battery(c);
        pct = Look.text(c, "", 12, Look.TEXT, true);
        sysGroup.addView(wifi);
        sysGroup.addView(vol, gap(c, wifi.getLayoutParams()));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(Look.dp(c, 21), Look.dp(c, 10));
        blp.leftMargin = Look.dp(c, 7);
        sysGroup.addView(bat, blp);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(-2, -2);
        plp.leftMargin = Look.dp(c, 5);
        sysGroup.addView(pct, plp);
        sysGroup.setOnClickListener(v -> host.onQuick(v));
        sysGroup.setContentDescription(c.getString(R.string.pcs_quick));
        tray.addView(sysGroup, new LinearLayout.LayoutParams(-2, Look.dp(c, 36)));

        clockGroup = Look.row(c);
        clockGroup.setPadding(Look.dp(c, 8), 0, Look.dp(c, 8), 0);
        clockGroup.setBackground(Look.press(c, 0, 8));
        LinearLayout tcol = Look.col(c);
        tcol.setGravity(Gravity.END);
        time = Look.text(c, "", 12, Look.TEXT, true);
        date = Look.text(c, "", 10, Look.TEXT2, false);
        tcol.addView(time);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(-2, -2);
        dlp.topMargin = Look.dp(c, 2);
        tcol.addView(date, dlp);
        clockGroup.addView(tcol);
        FrameLayout bellBox = new FrameLayout(c);
        bell = new ImageView(c);
        bell.setImageResource(R.drawable.ic_m_bell);
        bell.setImageTintList(android.content.res.ColorStateList.valueOf(Look.TEXT));
        bellBox.addView(bell, new FrameLayout.LayoutParams(Look.dp(c, 16), Look.dp(c, 16), Gravity.CENTER));
        badge = Look.text(c, "", 8, Look.ON_ACCENT, true);
        badge.setGravity(Gravity.CENTER);
        badge.setMinWidth(Look.dp(c, 11));
        badge.setPadding(Look.dp(c, 2), 0, Look.dp(c, 2), 0);
        badge.setBackground(Look.round(c, Look.ACCENT, 99, 0));
        bellBox.addView(badge, new FrameLayout.LayoutParams(-2, Look.dp(c, 11), Gravity.TOP | Gravity.END));
        LinearLayout.LayoutParams bb = new LinearLayout.LayoutParams(Look.dp(c, 24), Look.dp(c, 26));
        bb.leftMargin = Look.dp(c, 8);
        clockGroup.addView(bellBox, bb);
        clockGroup.setOnClickListener(v -> host.onNotifs(v));
        tray.addView(clockGroup, new LinearLayout.LayoutParams(-2, Look.dp(c, 36)));
        addView(tray, new LayoutParams(-2, -1, Gravity.END | Gravity.CENTER_VERTICAL));
        tick();
    }

    /** Skrol mendatar dengan lebar maksimum (app tidak bertindih dengan dulang). */
    static final class CapScroll extends HorizontalScrollView {
        int max = Integer.MAX_VALUE;
        CapScroll(Context c) { super(c); }
        @Override protected void onMeasure(int w, int h) {
            int mode = MeasureSpec.getMode(w), size = MeasureSpec.getSize(w);
            int cap = mode == MeasureSpec.UNSPECIFIED ? max : Math.min(size, max);
            super.onMeasure(MeasureSpec.makeMeasureSpec(Math.max(0, cap), MeasureSpec.AT_MOST), h);
        }
    }

    @Override
    protected void onMeasure(int w, int h) {
        // lebar bebas untuk app = lebar bar - dulang - (tengah: simetri) - butang Mula/Cari/nav
        int W = MeasureSpec.getSize(w);
        tray.measure(MeasureSpec.makeMeasureSpec(W, MeasureSpec.AT_MOST), h);
        int trayW = tray.getMeasuredWidth() + Look.dp(getContext(), 8);
        int fixed = Look.dp(getContext(), 40 * 2 + 14);   // Mula + Cari + pemisah
        int navW = Look.dp(getContext(), 6) + (nav ? Look.dp(getContext(), 3 * 42 + 11) : 0);
        int avail = left ? W - trayW - navW - fixed : W - 2 * Math.max(trayW, navW) - fixed;
        hs.max = Math.max(Look.dp(getContext(), 44), avail);
        super.onMeasure(w, h);
    }

    private static LinearLayout.LayoutParams gap(Context c, android.view.ViewGroup.LayoutParams base) {
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(base.width, base.height);
        l.leftMargin = Look.dp(c, 7);
        return l;
    }

    private View sep(Context c) {
        View s = new View(c);
        s.setBackgroundColor(Look.BORDER);
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(Math.max(1, Look.dp(c, 1)), Look.dp(c, 20));
        l.leftMargin = l.rightMargin = Look.dp(c, 5);
        l.gravity = Gravity.CENTER_VERTICAL;
        s.setLayoutParams(l);
        return s;
    }

    /** Butang 40dp dengan ikon 22dp. */
    private View btn(int res, View.OnClickListener l) {
        Context c = getContext();
        FrameLayout f = new FrameLayout(c);
        ImageView i = new ImageView(c);
        i.setImageResource(res);
        i.setImageTintList(android.content.res.ColorStateList.valueOf(Look.TEXT2));
        f.addView(i, new FrameLayout.LayoutParams(Look.dp(c, 20), Look.dp(c, 20), Gravity.CENTER));
        f.setBackground(Look.press(c, 0, 8));
        f.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Look.dp(c, 40), Look.dp(c, 40));
        lp.gravity = Gravity.CENTER_VERTICAL;
        lp.leftMargin = lp.rightMargin = Look.dp(c, 1);
        f.setLayoutParams(lp);
        return f;
    }

    void setApps(List<Apps.Entry> list) {
        Context c = getContext();
        apps.removeAllViews();
        for (Apps.Entry e : list) {
            FrameLayout f = new FrameLayout(c);
            f.setBackground(Look.press(c, e.active ? Look.HOVER : 0, 8));
            ImageView i = new ImageView(c);
            i.setImageDrawable(e.icon);
            f.addView(i, new FrameLayout.LayoutParams(Look.dp(c, 26), Look.dp(c, 26), Gravity.CENTER));
            if (e.taskId >= 0) {
                View dot = new View(c);
                dot.setBackground(Look.round(c, e.active ? Look.ACCENT : Look.TEXT3, 2, 0));
                f.addView(dot, new FrameLayout.LayoutParams(Look.dp(c, e.active ? 14 : 6), Look.dp(c, 3),
                        Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL));
            }
            f.setContentDescription(e.label);
            f.setOnClickListener(v -> host.onApp(e));
            f.setOnLongClickListener(v -> { host.onAppLong(e); return true; });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Look.dp(c, 42), Look.dp(c, 40));
            lp.gravity = Gravity.CENTER_VERTICAL;
            lp.leftMargin = lp.rightMargin = Look.dp(c, 1);
            apps.addView(f, lp);
        }
    }

    void setBattery(int p, boolean charging) {
        bat.set(p, charging);
        pct.setText(p + "%");
    }

    void setWifi(boolean on) { wifi.setImageResource(on ? R.drawable.ic_m_wifi : R.drawable.ic_m_wifi_off); }

    void setMuted(boolean m) { vol.setImageResource(m ? R.drawable.ic_m_volume_off : R.drawable.ic_m_volume); }

    void setCount(int n) {
        badge.setVisibility(n > 0 ? VISIBLE : GONE);
        badge.setText(n > 9 ? "9+" : String.valueOf(n));
    }

    /** Sorot kawasan dulang yang panelnya terbuka: 0 tiada, 1 mula, 2 tetapan pantas, 3 pemberitahuan. */
    void highlight(int which) {
        Context c = getContext();
        startBtn.setBackground(Look.press(c, which == 1 ? Look.HOVER : 0, 8));
        sysGroup.setBackground(Look.press(c, which == 2 ? Look.HOVER : 0, 8));
        clockGroup.setBackground(Look.press(c, which == 3 ? Look.HOVER : 0, 8));
    }

    void tick() {
        Date d = new Date();
        time.setText(DateFormat.getTimeFormat(getContext()).format(d));
        date.setText(DateFormat.getDateFormat(getContext()).format(d));
    }
}
