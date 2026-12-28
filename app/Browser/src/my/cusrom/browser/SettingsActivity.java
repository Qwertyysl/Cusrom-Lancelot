package my.cusrom.browser;

import android.app.Activity;
import android.app.Dialog;
import android.app.role.RoleManager;
import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.WebStorage;
import android.webkit.WebView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import java.util.ArrayList;
import java.util.List;

/** Tetapan: enjin carian, privasi, penapis, data, muat turun, browser lalai. */
public final class SettingsActivity extends Activity {
    private Pal p;
    private Store st;

    /** Halaman semasa: null = utama (senarai kategori), atau salah satu P_*. */
    private String page;
    private static final String P_GENERAL = "general", P_PRIVACY = "privacy", P_DATA = "data";
    /** Arah animasi masuk kandungan: 1 = ke subhalaman, -1 = kembali, 0 = tiada. */
    private int dir;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        st = new Store(this);
        if (b != null) page = b.getString("page");
        build();
        // targetSdk 36: onBackPressed tidak dipanggil lagi; gerak isyarat kembali melalui panggilan balik ini
        getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::onBackPressed);
    }

    @Override protected void onSaveInstanceState(Bundle o) { super.onSaveInstanceState(o); o.putString("page", page); }

    @Override public void onConfigurationChanged(android.content.res.Configuration c) {
        super.onConfigurationChanged(c);
        Pal.reflow(this);
        build();
    }

    @Override protected void onResume() { super.onResume(); if (p != null) build(); }

    @Override
    public void onBackPressed() {
        if (page != null) { go(null); return; }
        finish();
    }

    private void go(String to) {
        dir = to == null ? -1 : 1;
        page = to;
        build();
    }

    private void build() {
        p = Pal.of(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(p.bg);
        root.setFitsSystemWindows(true);
        getWindow().setStatusBarColor(p.bg);
        getWindow().setNavigationBarColor(p.bg);
        getWindow().getDecorView().setSystemUiVisibility(p.dark ? 0
                : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        LinearLayout head = p.pageHeader(this, getString(page == null ? R.string.settings
                : P_GENERAL.equals(page) ? R.string.tabs_startup : P_PRIVACY.equals(page) ? R.string.privacy : R.string.data));
        View back = ((LinearLayout) head.getChildAt(0)).getChildAt(0);
        back.setOnClickListener(v -> onBackPressed());
        root.addView(head);
        ScrollView sv = new ScrollView(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        int pad = Pal.dp(this, 16);
        int side = Pal.land(this) ? Math.max(0, (getResources().getDisplayMetrics().widthPixels - Pal.dp(this, 640)) / 2) : 0;
        col.setPadding(pad + side, 0, pad + side, Pal.dp(this, 24));
        sv.addView(col);
        root.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1));

        if (page == null) buildMain(col);
        else if (P_GENERAL.equals(page)) buildGeneral(col);
        else if (P_PRIVACY.equals(page)) buildPrivacy(col);
        else buildData(col);
        setContentView(root);

        if (dir != 0) {
            // subhalaman masuk dari kanan, kembali masuk dari kiri
            col.setTranslationX(dir * Pal.dp(this, 48));
            col.setAlpha(0f);
            col.animate().translationX(0).alpha(1f).setDuration(260)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator(2f)).start();
            dir = 0;
        }
    }

    // ------------------------------------------------------------------ utama

    private void buildMain(LinearLayout col) {
        // kad wira: jenama + statistik perisai/penjimat + browser lalai
        LinearLayout hero = new LinearLayout(this);
        hero.setOrientation(LinearLayout.VERTICAL);
        hero.setBackground(Pal.round(this, p.pc, 28));
        hero.setPadding(Pal.dp(this, 20), Pal.dp(this, 20), Pal.dp(this, 20), Pal.dp(this, 18));
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        ImageView brand = new ImageView(this);
        brand.setImageResource(R.drawable.ic_brand);
        top.addView(brand, new LinearLayout.LayoutParams(Pal.dp(this, 44), Pal.dp(this, 44)));
        LinearLayout tt = new LinearLayout(this);
        tt.setOrientation(LinearLayout.VERTICAL);
        tt.setPadding(Pal.dp(this, 14), 0, 0, 0);
        tt.addView(p.text(this, getString(R.string.app_name), 20, p.onPc, true));
        tt.addView(p.text(this, getString(isDefault() ? R.string.set_is_default : R.string.default_browser_sub), 13,
                (p.onPc & 0x00FFFFFF) | 0xC0000000, false));
        top.addView(tt, new LinearLayout.LayoutParams(0, -2, 1));
        hero.addView(top);
        LinearLayout stats = new LinearLayout(this);
        LinearLayout.LayoutParams stl = new LinearLayout.LayoutParams(-1, -2);
        stl.topMargin = Pal.dp(this, 16);
        stats.addView(heroStat(HomeView.fmtCount(st.blockedWeek()), getString(R.string.stat_blocked)), new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout.LayoutParams s2 = new LinearLayout.LayoutParams(0, -2, 1);
        s2.leftMargin = Pal.dp(this, 10);
        stats.addView(heroStat(DlService.fmtSize(st.savedMonth()), getString(R.string.stat_saved)), s2);
        hero.addView(stats, stl);
        if (!isDefault()) {
            TextView set = p.button(this, getString(R.string.set_default), true);
            set.setOnClickListener(v -> askDefault());
            LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-1, -2);
            bl.topMargin = Pal.dp(this, 14);
            hero.addView(set, bl);
        }
        LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(-1, -2);
        hl.topMargin = Pal.dp(this, 4);
        col.addView(hero, hl);

        // kategori
        String hp = st.homepage();
        String genSub = (hp == null ? getString(R.string.home_cusrom) : hostOf(hp)) + " · "
                + getString(START_LABELS[Math.max(0, Math.min(2, st.num(Store.ON_START, 0)))]);
        String[] keys = {Store.SHIELD, Store.COSMETIC, Store.YT, Store.ADULT, Store.COOKIES3P, Store.GPC, Store.JS};
        int on = 0;
        for (String k : keys) if (st.on(k)) on++;
        String engine = Store.ENGINES[Math.min(Store.ENGINES.length - 1, st.num(Store.ENGINE, 0))][0];

        List<View> rows = new ArrayList<>();
        rows.add(nav(R.drawable.ic_home, p.pc, p.onPc, getString(R.string.tabs_startup), genSub, () -> go(P_GENERAL)));
        View se = nav(R.drawable.ic_search, p.sch, p.on, getString(R.string.search_engine), engine, this::engines);
        rows.add(se);
        rows.add(nav(R.drawable.ic_shield, p.greenC, p.onGreenC, getString(R.string.privacy),
                getResources().getQuantityString(R.plurals.set_prot_on, on, on, keys.length), () -> go(P_PRIVACY)));
        rows.add(nav(R.drawable.ic_saver, p.sch, p.on, getString(R.string.data), ShieldPopup.saverLabel(this, st), () -> go(P_DATA)));
        seg(col, null, rows);

        String wv = "";
        try { wv = WebView.getCurrentWebViewPackage().versionName; } catch (Exception ignored) { }
        List<View> ab = new ArrayList<>();
        ab.add(tile(R.drawable.ic_info, 0, 0, getString(R.string.app_name) + " 1.0", "WebView " + wv, (View) null));
        seg(col, getString(R.string.about), ab);
    }

    private View heroStat(String big, String label) {
        LinearLayout s = new LinearLayout(this);
        s.setOrientation(LinearLayout.VERTICAL);
        s.setBackground(Pal.round(this, (p.bg & 0x00FFFFFF) | (p.dark ? 0x40000000 : 0x99000000), 18));
        s.setPadding(Pal.dp(this, 14), Pal.dp(this, 10), Pal.dp(this, 14), Pal.dp(this, 12));
        s.addView(p.text(this, big, 22, p.on, true));
        TextView l = p.text(this, label, 12, p.onv, false);
        l.setMaxLines(2);
        s.addView(l);
        return s;
    }

    // ------------------------------------------------------------------ subhalaman

    private void buildGeneral(LinearLayout col) {
        String hp = st.homepage();
        List<View> r = new ArrayList<>();
        r.add(tile(R.drawable.ic_home, 0, 0, getString(R.string.home_page),
                hp == null ? getString(R.string.home_cusrom) : hostOf(hp), this::homepage));
        r.add(tile(R.drawable.ic_tab_count, 0, 0, getString(R.string.on_start),
                getString(START_LABELS[Math.max(0, Math.min(2, st.num(Store.ON_START, 0)))]), this::startMode));
        seg(col, null, r);
        List<View> m = new ArrayList<>();
        m.add(toggle(R.drawable.ic_video, Store.BG_PLAY, R.string.bg_play_title, R.string.bg_play_sub));
        m.add(toggle(R.drawable.ic_desktop, Store.VID_FS, R.string.vid_fs_title, R.string.vid_fs_sub));
        m.add(toggle(R.drawable.ic_bolt, Store.VID_BOOST, R.string.vid_boost_title, R.string.vid_boost_sub));
        seg(col, getString(R.string.set_media), m);
    }

    private void buildPrivacy(LinearLayout col) {
        List<View> sh = new ArrayList<>();
        sh.add(toggle(R.drawable.ic_shield, Store.SHIELD, R.string.shield_title, R.string.set_shield_sub));
        sh.add(toggle(R.drawable.ic_filter, Store.COSMETIC, R.string.set_cosmetic, R.string.set_cosmetic_sub));
        sh.add(toggle(R.drawable.ic_yt, Store.YT, R.string.shield_yt, R.string.shield_yt_sub));
        Switch ad = p.sw(this, st.on(Store.ADULT));
        ad.setOnCheckedChangeListener((v, on) -> {
            st.set(Store.ADULT, on);
            SafeSearch.youtube(on);
            if (on && !Shield.adultLoaded) Shield.IO.execute(() -> Shield.loadAdult(getApplicationContext(), true));
        });
        sh.add(tile(R.drawable.ic_family, 0, 0, getString(R.string.shield_adult), getString(R.string.set_adult_sub), ad));
        seg(col, getString(R.string.shield_title), sh);

        List<View> lists = new ArrayList<>();
        lists.add(tile(R.drawable.ic_reload, 0, 0, getString(R.string.shield_lists), ShieldPopup.listsLabel(this), () -> {
            Shield.refresh(this);
            Toast.makeText(this, R.string.updating, Toast.LENGTH_SHORT).show();
        }));
        seg(col, getString(R.string.filter_lists), lists);

        List<View> pv = new ArrayList<>();
        pv.add(toggle(R.drawable.ic_cookie, Store.COOKIES3P, R.string.set_3p, R.string.set_3p_sub));
        pv.add(toggle(R.drawable.ic_lock, Store.GPC, R.string.set_gpc, R.string.set_gpc_sub));
        pv.add(toggle(R.drawable.ic_js, Store.JS, R.string.set_js, R.string.set_js_sub));
        pv.add(tile(R.drawable.ic_dns, 0, 0, getString(R.string.private_dns), ShieldPopup.dnsLabel(this),
                () -> ShieldPopup.openDns(this)));
        seg(col, getString(R.string.privacy), pv);
    }

    private void buildData(LinearLayout col) {
        List<View> r = new ArrayList<>();
        r.add(tile(R.drawable.ic_saver, 0, 0, getString(R.string.saver_title), ShieldPopup.saverLabel(this, st),
                () -> startActivity(new Intent(this, BrowserActivity.class).setAction("cusrom.SAVER"))));
        r.add(tile(R.drawable.ic_download, 0, 0, getString(R.string.booster), getString(R.string.booster_sub),
                () -> startActivity(new Intent(this, DownloadsActivity.class))));
        r.add(tile(R.drawable.ic_history, 0, 0, getString(R.string.history), null,
                () -> startActivity(new Intent(this, HistoryActivity.class))));
        seg(col, null, r);
        List<View> c = new ArrayList<>();
        c.add(tile(R.drawable.ic_delete, 0, 0, getString(R.string.clear_data), getString(R.string.clear_data_sub), this::confirmClear));
        seg(col, null, c);
    }

    // ------------------------------------------------------------------ binaan baris

    /**
     * Kumpulan bersegmen (gaya Android 16): setiap baris jubin sendiri dengan jarak 2 dp, bucu luar
     * besar dan bucu dalam kecil. title = tajuk kecil di atas kumpulan (boleh null).
     */
    private void seg(LinearLayout col, String title, List<View> rows) {
        if (title != null) {
            TextView h = p.text(this, title, 14, p.pri, true);
            h.setPadding(Pal.dp(this, 16), Pal.dp(this, 22), 0, Pal.dp(this, 8));
            col.addView(h);
        }
        float big = Pal.dp(this, 24), small = Pal.dp(this, 6);
        for (int i = 0; i < rows.size(); i++) {
            View v = rows.get(i);
            float t = i == 0 ? big : small, b = i == rows.size() - 1 ? big : small;
            GradientDrawable g = new GradientDrawable();
            g.setColor(p.sc);
            g.setCornerRadii(new float[]{t, t, t, t, b, b, b, b});
            GradientDrawable mask = new GradientDrawable();
            mask.setColor(0xFFFFFFFF);
            mask.setCornerRadii(new float[]{t, t, t, t, b, b, b, b});
            v.setBackground(new RippleDrawable(ColorStateList.valueOf((p.on & 0x00FFFFFF) | 0x22000000), g, mask));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.topMargin = i == 0 ? (title == null ? Pal.dp(this, 14) : 0) : Pal.dp(this, 2);
            col.addView(v, lp);
        }
    }

    /** Baris kategori: ikon dalam bulatan tonal, tajuk, ringkasan, anak panah. */
    private View nav(int icon, int bg, int fg, String title, String sub, Runnable go) {
        ImageView ch = p.icon(this, R.drawable.ic_chevron, p.onv, 20);
        return tile(icon, bg, fg, title, sub, ch, go);
    }

    private View tile(int icon, int bg, int fg, String title, String sub, Runnable click) {
        return tile(icon, bg, fg, title, sub, null, click);
    }

    private View tile(int icon, int bg, int fg, String title, String sub, View end) {
        return tile(icon, bg, fg, title, sub, end, null);
    }

    private View tile(int icon, int bg, int fg, String title, String sub, View end, Runnable click) {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setMinimumHeight(Pal.dp(this, 72));
        r.setPadding(Pal.dp(this, 16), Pal.dp(this, 12), Pal.dp(this, 16), Pal.dp(this, 12));
        ImageView ic = p.icon(this, icon, bg != 0 ? fg : p.onv, 40);
        ic.setPadding(Pal.dp(this, 9), Pal.dp(this, 9), Pal.dp(this, 9), Pal.dp(this, 9));
        ic.setScaleType(ImageView.ScaleType.FIT_CENTER);
        if (bg != 0) ic.setBackground(Pal.round(this, bg, 20));
        r.addView(ic, new LinearLayout.LayoutParams(Pal.dp(this, 40), Pal.dp(this, 40)));
        LinearLayout tx = new LinearLayout(this);
        tx.setOrientation(LinearLayout.VERTICAL);
        tx.setPadding(Pal.dp(this, 16), 0, Pal.dp(this, 8), 0);
        tx.addView(p.text(this, title, 16, p.on, false));
        if (sub != null && !sub.isEmpty()) {
            TextView s = p.text(this, sub, 13, p.onv, false);
            s.setMaxLines(3);
            tx.addView(s);
        }
        r.addView(tx, new LinearLayout.LayoutParams(0, -2, 1));
        if (end != null) {
            if (end.getParent() != null) ((android.view.ViewGroup) end.getParent()).removeView(end);
            r.addView(end);
        }
        if (click != null) r.setOnClickListener(v -> click.run());
        else if (end instanceof Switch) {
            Switch sw = (Switch) end;
            r.setOnClickListener(v -> sw.toggle());
        }
        return r;
    }

    private View toggle(int icon, String key, int title, int sub) {
        Switch s = p.sw(this, st.on(key));
        s.setOnCheckedChangeListener((v, on) -> st.set(key, on));
        return tile(icon, 0, 0, getString(title), getString(sub), s);
    }

    private void confirmClear() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(p.text(this, getString(R.string.clear_data), 18, p.on, true));
        TextView m = p.text(this, getString(R.string.clear_data_sub), 14, p.onv, false);
        m.setPadding(0, Pal.dp(this, 8), 0, 0);
        col.addView(m);
        LinearLayout btns = new LinearLayout(this);
        btns.setGravity(Gravity.END);
        btns.setPadding(0, Pal.dp(this, 16), 0, 0);
        Dialog[] d = new Dialog[1];
        TextView no = p.button(this, getString(android.R.string.cancel), false);
        no.setOnClickListener(v -> d[0].dismiss());
        TextView yes = p.button(this, getString(R.string.clear), true);
        yes.setOnClickListener(v -> { d[0].dismiss(); clearData(); });
        btns.addView(no);
        LinearLayout.LayoutParams yl = new LinearLayout.LayoutParams(-2, -2);
        yl.leftMargin = Pal.dp(this, 8);
        btns.addView(yes, yl);
        col.addView(btns);
        d[0] = p.sheet(this, col);
        d[0].show();
    }

    private static final int[] START_LABELS = {R.string.start_continue, R.string.start_new, R.string.start_ask};

    private static String hostOf(String u) {
        String h = android.net.Uri.parse(u).getHost();
        return h == null ? u : h.replaceFirst("^www\\.", "");
    }

    /** Laman utama tab baharu: laman utama CusRom atau alamat sendiri. */
    private void homepage() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(p.text(this, getString(R.string.home_page), 18, p.on, true));
        Dialog[] d = new Dialog[1];
        String now = st.homepage();
        TextView home = option(col, getString(R.string.home_cusrom), now == null);
        home.setOnClickListener(v -> { st.set(Store.HOMEPAGE, ""); d[0].dismiss(); build(); });
        TextView own = option(col, getString(R.string.home_custom), now != null);
        android.widget.EditText url = new android.widget.EditText(this);
        url.setHint(getString(R.string.address));
        url.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        url.setSingleLine(true);
        url.setTextColor(p.on);
        url.setHintTextColor(p.onv);
        url.setBackground(Pal.round(this, p.bg, 14));
        url.setPadding(Pal.dp(this, 16), Pal.dp(this, 14), Pal.dp(this, 16), Pal.dp(this, 14));
        if (now != null) url.setText(now);
        LinearLayout.LayoutParams ul = new LinearLayout.LayoutParams(-1, -2);
        ul.topMargin = Pal.dp(this, 10);
        col.addView(url, ul);
        TextView save = p.button(this, getString(R.string.save), true);
        Runnable apply = () -> {
            String u = Store.toHomeUrl(url.getText().toString());
            if (u == null) { url.setError(getString(R.string.home_bad)); return; }
            st.set(Store.HOMEPAGE, u);
            d[0].dismiss();
            build();
        };
        save.setOnClickListener(v -> apply.run());
        own.setOnClickListener(v -> { url.requestFocus(); if (!url.getText().toString().trim().isEmpty()) apply.run(); });
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-2, -2);
        sl.gravity = Gravity.END;
        sl.topMargin = Pal.dp(this, 14);
        col.addView(save, sl);
        d[0] = p.sheet(this, col);
        d[0].show();
    }

    /** Bila apl dibuka semula: sambung, mula baharu atau tanya. */
    private void startMode() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(p.text(this, getString(R.string.on_start), 18, p.on, true));
        Dialog[] d = new Dialog[1];
        int now = st.num(Store.ON_START, 0);
        for (int i = 0; i < START_LABELS.length; i++) {
            final int k = i;
            option(col, getString(START_LABELS[i]), i == now)
                    .setOnClickListener(v -> { st.set(Store.ON_START, k); d[0].dismiss(); build(); });
        }
        d[0] = p.sheet(this, col);
        d[0].show();
    }

    private TextView option(LinearLayout col, String s, boolean sel) {
        TextView t = p.text(this, s, 15, sel ? p.onPc : p.on, sel);
        t.setPadding(Pal.dp(this, 16), Pal.dp(this, 14), Pal.dp(this, 16), Pal.dp(this, 14));
        t.setBackground(p.press(this, sel ? p.pc : 0, 16));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = Pal.dp(this, 6);
        col.addView(t, lp);
        return t;
    }

    private void engines() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(p.text(this, getString(R.string.search_engine), 18, p.on, true));
        Dialog[] d = new Dialog[1];
        int cur = st.num(Store.ENGINE, 0);
        for (int i = 0; i < Store.ENGINES.length; i++) {
            final int k = i;
            TextView t = p.text(this, Store.ENGINES[i][0], 15, i == cur ? p.onPc : p.on, i == cur);
            t.setPadding(Pal.dp(this, 16), Pal.dp(this, 14), Pal.dp(this, 16), Pal.dp(this, 14));
            t.setBackground(p.press(this, i == cur ? p.pc : 0, 16));
            t.setOnClickListener(v -> { st.set(Store.ENGINE, k); d[0].dismiss(); build(); });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.topMargin = Pal.dp(this, 6);
            col.addView(t, lp);
        }
        d[0] = p.sheet(this, col);
        d[0].show();
    }

    private void clearData() {
        CookieManager.getInstance().removeAllCookies(ok -> SafeSearch.youtube(st.on(Store.ADULT)));
        WebStorage.getInstance().deleteAllData();
        new WebView(this).clearCache(true);
        Shield.IO.execute(() -> {
            try {
                android.net.http.HttpResponseCache hc = android.net.http.HttpResponseCache.getInstalled();
                if (hc != null) hc.delete();
                android.net.http.HttpResponseCache.install(new java.io.File(getCacheDir(), "saver-http"), 16L * 1024 * 1024);
            } catch (Exception ignored) { }
        });
        st.p.edit().remove("session").apply();
        History.IO.execute(() -> History.of(this).clear());
        Toast.makeText(this, R.string.cleared, Toast.LENGTH_SHORT).show();
    }

    private boolean isDefault() {
        RoleManager rm = getSystemService(RoleManager.class);
        return rm == null || !rm.isRoleAvailable(RoleManager.ROLE_BROWSER) || rm.isRoleHeld(RoleManager.ROLE_BROWSER);
    }

    private void askDefault() {
        RoleManager rm = getSystemService(RoleManager.class);
        try {
            startActivityForResult(rm.createRequestRoleIntent(RoleManager.ROLE_BROWSER), 5);
        } catch (Exception e) {
            startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS));
        }
    }
}
