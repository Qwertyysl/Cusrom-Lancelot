package my.cusrom.assistant.dns;

import android.app.Activity;
import android.content.pm.PackageManager;
import android.database.ContentObserver;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.text.NumberFormat;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;
import my.cusrom.assistant.R;
import my.cusrom.assistant.ui.Ui;

/**
 * Statistik DNS peribadi (draf A utama, B senarai app, C carta 7 hari) dari kiraan servis sistem
 * CusRom (Settings.Global cusrom_dns_stats). "Disekat" = jawapan 0.0.0.0 / ::. MB hanya anggaran.
 */
final class DnsStatsPanel {
    static final String KEY = "cusrom_dns_stats";
    private static final String TAG = "CusRomDns";
    /** Anggaran saiz purata satu permintaan iklan/penjejak yang tidak dimuat turun. */
    private static final int KB_PER_BLOCK = 30;
    private static final int[] PERIOD = {1, 7, 30};

    private final Activity a;
    private final Ui.Pal p;
    private final NumberFormat nf = NumberFormat.getIntegerInstance();
    private int period = 0;
    private TextView big, bigLabel, bigSub, saved, topName, topCount, weekTitle, avg, since;
    private LinearLayout apps, chart;
    private ContentObserver obs;

    /** hari yyyymmdd -> {jumlah, disekat}, dan hari -> uid -> disekat */
    private final Map<Integer, long[]> days = new HashMap<>();
    private final Map<Integer, Map<Integer, Integer>> uids = new HashMap<>();
    private long allBlocked;

    DnsStatsPanel(Activity a) { this.a = a; p = Ui.pal(a); }

    /** Nombor besar dalam hero (draf A). */
    void buildHero(LinearLayout hero) {
        big = Ui.text(a, "0", 48, p.onPrimaryC, true);
        big.setPadding(0, Ui.dp(a, 10), 0, 0);
        hero.addView(big);
        bigLabel = Ui.text(a, "", 15, p.onPrimaryC, false);
        hero.addView(bigLabel);
        bigSub = Ui.text(a, "", 13, Ui.alpha(p.onPrimaryC, 0.75f), false);
        bigSub.setPadding(0, Ui.dp(a, 4), 0, 0);
        hero.addView(bigSub);
    }

    /** Tempoh, kad MB & app teratas (A). */
    void buildTop(LinearLayout root) {
        LinearLayout cg = Ui.group(root);
        ((LinearLayout.LayoutParams) cg.getLayoutParams()).topMargin = Ui.dp(a, 12);
        Ui.chips(cg, null, new String[]{a.getString(R.string.dns_period_today), a.getString(R.string.dns_period_7),
                a.getString(R.string.dns_period_30)}, period, i -> { period = i; render(); });

        LinearLayout row = Ui.hrow(root);
        LinearLayout c1 = card(row, false);
        c1.addView(Ui.text(a, a.getString(R.string.dns_saved), 12, p.onSurfaceVar, false));
        saved = Ui.text(a, "-", 24, p.onSurface, true);
        c1.addView(saved);
        c1.addView(Ui.text(a, a.getString(R.string.dns_saved_basis, KB_PER_BLOCK), 12, p.onSurfaceVar, false));
        LinearLayout c2 = card(row, true);
        c2.addView(Ui.text(a, a.getString(R.string.dns_top), 12, p.onSurfaceVar, false));
        topName = Ui.text(a, "-", 20, p.onSurface, true);
        topName.setSingleLine(true);
        topName.setEllipsize(android.text.TextUtils.TruncateAt.END);
        c2.addView(topName);
        topCount = Ui.text(a, "", 12, p.onSurfaceVar, false);
        c2.addView(topCount);
    }

    /** Senarai app (B) & carta 7 hari (C), di bawah senarai pembekal. */
    void buildLists(LinearLayout root) {
        Ui.section(root, a.getString(R.string.dns_apps_title));
        apps = Ui.group(root);

        weekTitle = Ui.section(root, "");
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(a, 14), Ui.dp(a, 16), Ui.dp(a, 14), Ui.dp(a, 12));
        box.setBackground(round(p.surface, 24));
        chart = new LinearLayout(a);
        chart.setOrientation(LinearLayout.HORIZONTAL);
        box.addView(chart, new LinearLayout.LayoutParams(-1, Ui.dp(a, 160)));
        root.addView(box);
        LinearLayout row2 = Ui.hrow(root);
        LinearLayout c3 = card(row2, false);
        c3.addView(Ui.text(a, a.getString(R.string.dns_avg_day), 12, p.onSurfaceVar, false));
        avg = Ui.text(a, "-", 22, p.onSurface, true);
        c3.addView(avg);
        LinearLayout c4 = card(row2, true);
        c4.addView(Ui.text(a, a.getString(R.string.dns_since), 12, p.onSurfaceVar, false));
        since = Ui.text(a, "-", 22, p.onSurface, true);
        c4.addView(since);
    }

    void start() {
        obs = new ContentObserver(new Handler(Looper.getMainLooper())) {
            @Override public void onChange(boolean self) { load(); render(); }
        };
        a.getContentResolver().registerContentObserver(Settings.Global.getUriFor(KEY), false, obs);
        // minta servis sistem simpan kiraan terkini sekarang (biasanya setiap 10 minit)
        try { Settings.Global.putLong(a.getContentResolver(), "cusrom_dns_flush", System.currentTimeMillis()); }
        catch (Exception e) { Log.w(TAG, "flush", e); }
        load();
        render();
    }

    void stop() {
        if (obs != null) a.getContentResolver().unregisterContentObserver(obs);
        obs = null;
    }

    private GradientDrawable round(int color, int r) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(Ui.dp(a, r));
        return g;
    }

    private LinearLayout card(LinearLayout row, boolean right) {
        LinearLayout c = new LinearLayout(a);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(Ui.dp(a, 16), Ui.dp(a, 14), Ui.dp(a, 16), Ui.dp(a, 14));
        c.setBackground(round(p.surface, 20));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -1, 1);
        if (right) lp.leftMargin = Ui.dp(a, 8);
        row.addView(c, lp);
        return c;
    }

    private void load() {
        days.clear();
        uids.clear();
        allBlocked = 0;
        try {
            String s = Settings.Global.getString(a.getContentResolver(), KEY);
            if (s == null) return;
            JSONObject o = new JSONObject(s);
            allBlocked = o.optLong("all");
            JSONObject d = o.optJSONObject("d");
            if (d == null) return;
            for (Iterator<String> it = d.keys(); it.hasNext(); ) {
                String k = it.next();
                JSONArray v = d.getJSONArray(k);
                int day = Integer.parseInt(k);
                days.put(day, new long[]{v.optLong(0), v.optLong(1)});
                JSONObject u = v.optJSONObject(3);
                if (u == null) continue;
                Map<Integer, Integer> m = new HashMap<>();
                for (Iterator<String> j = u.keys(); j.hasNext(); ) {
                    String uk = j.next();
                    m.put(Integer.parseInt(uk), u.optInt(uk));
                }
                uids.put(day, m);
            }
        } catch (Exception e) { Log.w(TAG, "statistik DNS", e); }
    }

    private static int key(Calendar k) {
        return k.get(Calendar.YEAR) * 10000 + (k.get(Calendar.MONTH) + 1) * 100 + k.get(Calendar.DAY_OF_MONTH);
    }

    /** Hari-hari dalam tempoh (terkini dahulu). */
    private List<Integer> lastDays(int n) {
        List<Integer> out = new ArrayList<>();
        Calendar k = Calendar.getInstance();
        for (int i = 0; i < n; i++) { out.add(key(k)); k.add(Calendar.DAY_OF_MONTH, -1); }
        return out;
    }

    private String appName(int uid) {
        PackageManager pm = a.getPackageManager();
        if (uid == 1000) return a.getString(R.string.dns_app_system);
        try {
            String[] pk = pm.getPackagesForUid(uid);
            if (pk != null && pk.length == 1) return pm.getApplicationInfo(pk[0], 0).loadLabel(pm).toString();
            String n = pm.getNameForUid(uid);
            if (n != null) return n;
        } catch (Exception ignored) { }
        return a.getString(R.string.dns_app_system);
    }

    private void render() {
        if (big == null) return;
        long total = 0, blocked = 0;
        Map<Integer, Integer> per = new HashMap<>();
        for (int d : lastDays(PERIOD[period])) {
            long[] v = days.get(d);
            if (v != null) { total += v[0]; blocked += v[1]; }
            Map<Integer, Integer> m = uids.get(d);
            if (m != null) for (Map.Entry<Integer, Integer> e : m.entrySet()) per.merge(e.getKey(), e.getValue(), Integer::sum);
        }
        int[] lbl = {R.string.dns_blocked_today, R.string.dns_blocked_7, R.string.dns_blocked_30};
        big.setText(nf.format(blocked));
        bigLabel.setText(lbl[period]);
        bigSub.setText(total == 0 ? a.getString(R.string.dns_stat_nodata)
                : a.getString(R.string.dns_stat_of, nf.format(total), Math.round(blocked * 100.0 / total)));
        long kb = blocked * KB_PER_BLOCK;
        saved.setText(blocked == 0 ? "0 MB" : kb < 1024 ? "~" + kb + " KB" : "~" + nf.format(Math.round(kb / 1024.0)) + " MB");

        // ---- B: app teratas
        List<Map.Entry<Integer, Integer>> top = new ArrayList<>(per.entrySet());
        top.sort((x, y) -> Integer.compare(y.getValue(), x.getValue()));
        apps.removeAllViews();
        if (top.isEmpty()) {
            topName.setText("-");
            topCount.setText("");
            Ui.value(apps, a.getString(R.string.dns_apps_none), "");
        } else {
            topName.setText(appName(top.get(0).getKey()));
            topCount.setText(a.getString(R.string.dns_top_n, nf.format(top.get(0).getValue())));
            int max = top.get(0).getValue();
            for (int i = 0; i < Math.min(6, top.size()); i++) appRow(appName(top.get(i).getKey()), top.get(i).getValue(), max);
        }

        // ---- C: carta 7 hari (paling lama di kiri)
        List<Integer> w = lastDays(7);
        long wk = 0, mx = 1;
        for (int d : w) { long[] v = days.get(d); if (v != null) { wk += v[1]; mx = Math.max(mx, v[1]); } }
        weekTitle.setText(a.getString(R.string.dns_week_title, nf.format(wk)));
        chart.removeAllViews();
        SimpleDateFormat in = new SimpleDateFormat("yyyyMMdd", Locale.US);
        SimpleDateFormat out = new SimpleDateFormat("EEE", Locale.getDefault());
        for (int i = 6; i >= 0; i--) {
            int d = w.get(i);
            long[] v = days.get(d);
            long n = v == null ? 0 : v[1];
            LinearLayout col = new LinearLayout(a);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            View bar = new View(a);
            bar.setBackground(round(i == 0 ? p.primary : Ui.alpha(p.primary, 0.35f), 6));
            int hmax = Ui.dp(a, 126);
            col.addView(bar, new LinearLayout.LayoutParams(-1, Math.max(Ui.dp(a, 3), (int) (hmax * n / mx))));
            String day;
            try { day = out.format(in.parse(String.valueOf(d))); } catch (Exception e) { day = ""; }
            TextView t = Ui.text(a, day, 12, p.onSurfaceVar, false);
            t.setGravity(Gravity.CENTER);
            t.setPadding(0, Ui.dp(a, 6), 0, 0);
            col.addView(t, new LinearLayout.LayoutParams(-1, -2));
            col.setContentDescription(day + ": " + n);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -1, 1);
            if (i < 6) lp.leftMargin = Ui.dp(a, 8);
            chart.addView(col, lp);
        }
        int counted = 0;
        for (int d : w) if (days.containsKey(d)) counted++;
        avg.setText(counted == 0 ? "-" : nf.format(Math.round((double) wk / counted)));
        since.setText(nf.format(allBlocked));
    }

    private void appRow(String name, int n, int max) {
        LinearLayout r = new LinearLayout(a);
        r.setOrientation(LinearLayout.VERTICAL);
        r.setPadding(Ui.dp(a, 20), Ui.dp(a, 12), Ui.dp(a, 20), Ui.dp(a, 12));
        LinearLayout top = new LinearLayout(a);
        TextView t = Ui.text(a, name, 15, p.onSurface, false);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        top.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        top.addView(Ui.text(a, nf.format(n), 15, p.onSurface, true));
        r.addView(top);
        LinearLayout track = new LinearLayout(a);
        track.setBackground(round(Ui.alpha(p.onSurface, 0.10f), 3));
        View fill = new View(a);
        fill.setBackground(round(p.primary, 3));
        track.setWeightSum(max);
        track.addView(fill, new LinearLayout.LayoutParams(0, -1, n));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, Ui.dp(a, 6));
        lp.topMargin = Ui.dp(a, 8);
        r.addView(track, lp);
        apps.addView(r, new LinearLayout.LayoutParams(-1, -2));
    }
}
