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
import java.text.DateFormat;
import java.util.Date;

/** Tetapan: enjin carian, privasi, penapis, data, muat turun, browser lalai. */
public final class SettingsActivity extends Activity {
    private Pal p;
    private Store st;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        st = new Store(this);
        build();
    }

    @Override public void onConfigurationChanged(android.content.res.Configuration c) {
        super.onConfigurationChanged(c);
        build();
    }

    @Override protected void onResume() { super.onResume(); if (p != null) build(); }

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
        root.addView(p.pageHeader(this, getString(R.string.settings)));
        ScrollView sv = new ScrollView(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        int pad = Pal.dp(this, 16);
        int side = Pal.land(this) ? Math.max(0, (getResources().getDisplayMetrics().widthPixels - Pal.dp(this, 640)) / 2) : 0;
        col.setPadding(pad + side, 0, pad + side, pad);
        sv.addView(col);
        root.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1));

        // ---- lalai
        if (!isDefault()) {
            LinearLayout c0 = card(col, null);
            TextView set = p.button(this, getString(R.string.set_default), true);
            set.setOnClickListener(v -> askDefault());
            c0.addView(p.row(this, R.drawable.ic_globe, getString(R.string.default_browser), getString(R.string.default_browser_sub), set));
        }

        // ---- tab & permulaan
        LinearLayout ct = card(col, getString(R.string.tabs_startup));
        String hp = st.homepage();
        TextView hpc = p.chip(this, hp == null ? getString(R.string.home_cusrom) : hostOf(hp));
        hpc.setOnClickListener(v -> homepage());
        ct.addView(p.row(this, R.drawable.ic_home, getString(R.string.home_page), getString(R.string.home_page_sub), hpc));
        TextView sc = p.chip(this, getString(START_LABELS[Math.max(0, Math.min(2, st.num(Store.ON_START, 0)))]));
        sc.setOnClickListener(v -> startMode());
        ct.addView(p.row(this, R.drawable.ic_tab_count, getString(R.string.on_start), getString(R.string.on_start_sub), sc));
        toggle(ct, R.drawable.ic_video, Store.BG_PLAY, R.string.bg_play_title, R.string.bg_play_sub);

        // ---- carian
        LinearLayout c1 = card(col, getString(R.string.search));
        TextView eng = p.chip(this, Store.ENGINES[Math.min(Store.ENGINES.length - 1, st.num(Store.ENGINE, 0))][0]);
        eng.setOnClickListener(v -> engines());
        c1.addView(p.row(this, R.drawable.ic_search, getString(R.string.search_engine), null, eng));

        // ---- privasi
        LinearLayout c2 = card(col, getString(R.string.privacy));
        toggle(c2, R.drawable.ic_shield, Store.SHIELD, R.string.shield_title, R.string.set_shield_sub);
        toggle(c2, R.drawable.ic_filter, Store.COSMETIC, R.string.set_cosmetic, R.string.set_cosmetic_sub);
        toggle(c2, R.drawable.ic_yt, Store.YT, R.string.shield_yt, R.string.shield_yt_sub);
        Switch ad = p.sw(this, st.on(Store.ADULT));
        ad.setOnCheckedChangeListener((v, on) -> {
            st.set(Store.ADULT, on);
            SafeSearch.youtube(on);
            if (on && !Shield.adultLoaded) Shield.IO.execute(() -> Shield.loadAdult(getApplicationContext(), true));
        });
        c2.addView(p.row(this, R.drawable.ic_family, getString(R.string.shield_adult), getString(R.string.set_adult_sub), ad));
        toggle(c2, R.drawable.ic_cookie, Store.COOKIES3P, R.string.set_3p, R.string.set_3p_sub);
        toggle(c2, R.drawable.ic_lock, Store.GPC, R.string.set_gpc, R.string.set_gpc_sub);
        toggle(c2, R.drawable.ic_js, Store.JS, R.string.set_js, R.string.set_js_sub);
        TextView dns = p.chip(this, getString(R.string.change));
        dns.setOnClickListener(v -> ShieldPopup.openDns(this));
        c2.addView(p.row(this, R.drawable.ic_dns, getString(R.string.private_dns), ShieldPopup.dnsLabel(this), dns));

        // ---- penapis
        LinearLayout c3 = card(col, getString(R.string.filter_lists));
        TextView upd = p.chip(this, getString(R.string.update_now));
        upd.setOnClickListener(v -> {
            Shield.refresh(this);
            Toast.makeText(this, R.string.updating, Toast.LENGTH_SHORT).show();
        });
        c3.addView(p.row(this, R.drawable.ic_filter, getString(R.string.shield_lists), ShieldPopup.listsLabel(this), upd));

        // ---- data & muat turun
        LinearLayout c4 = card(col, getString(R.string.data));
        TextView sv2 = p.chip(this, getString(R.string.open));
        sv2.setOnClickListener(v -> startActivity(new Intent(this, BrowserActivity.class).setAction("cusrom.SAVER")));
        c4.addView(p.row(this, R.drawable.ic_saver, getString(R.string.saver_title), ShieldPopup.saverLabel(this, st), sv2));
        TextView dl = p.chip(this, getString(R.string.open));
        dl.setOnClickListener(v -> startActivity(new Intent(this, DownloadsActivity.class)));
        c4.addView(p.row(this, R.drawable.ic_bolt, getString(R.string.booster), getString(R.string.booster_sub), dl));
        TextView hs = p.chip(this, getString(R.string.open));
        hs.setOnClickListener(v -> startActivity(new Intent(this, HistoryActivity.class)));
        c4.addView(p.row(this, R.drawable.ic_history, getString(R.string.history), null, hs));
        TextView clr = p.chip(this, getString(R.string.clear));
        clr.setOnClickListener(v -> clearData());
        c4.addView(p.row(this, R.drawable.ic_delete, getString(R.string.clear_data), getString(R.string.clear_data_sub), clr));

        // ---- tentang
        LinearLayout c5 = card(col, getString(R.string.about));
        String wv = "";
        try { wv = WebView.getCurrentWebViewPackage().versionName; } catch (Exception ignored) { }
        c5.addView(p.row(this, R.drawable.ic_info, getString(R.string.app_name) + " 1.0", "WebView " + wv, null));
        setContentView(root);
    }

    private LinearLayout card(LinearLayout col, String title) {
        if (title != null) {
            TextView h = p.text(this, title, 14, p.pri, true);
            h.setPadding(Pal.dp(this, 4), Pal.dp(this, 18), 0, Pal.dp(this, 8));
            col.addView(h);
        }
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(Pal.dp(this, 14), Pal.dp(this, 4), Pal.dp(this, 14), Pal.dp(this, 4));
        c.setBackground(Pal.round(this, p.sc, 22));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        if (title == null) lp.topMargin = Pal.dp(this, 8);
        col.addView(c, lp);
        return c;
    }

    private void toggle(LinearLayout c, int icon, String key, int title, int sub) {
        Switch s = p.sw(this, st.on(key));
        s.setOnCheckedChangeListener((v, on) -> st.set(key, on));
        c.addView(p.row(this, icon, getString(title), getString(sub), s));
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
