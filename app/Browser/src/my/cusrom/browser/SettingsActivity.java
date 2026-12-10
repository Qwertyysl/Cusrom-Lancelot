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
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(Pal.dp(this, 6), 0, 0, 0);
        ImageView back = p.icon(this, R.drawable.ic_back, p.on, 48);
        back.setBackground(p.press(this, 0, 24));
        back.setOnClickListener(v -> finish());
        bar.addView(back);
        TextView t = p.text(this, getString(R.string.settings), 22, p.on, false);
        t.setPadding(Pal.dp(this, 8), 0, 0, 0);
        bar.addView(t);
        root.addView(bar, new LinearLayout.LayoutParams(-1, Pal.dp(this, 64)));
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
            c0.addView(p.row(this, getString(R.string.default_browser), getString(R.string.default_browser_sub), set));
        }

        // ---- carian
        LinearLayout c1 = card(col, getString(R.string.search));
        TextView eng = p.chip(this, Store.ENGINES[Math.min(Store.ENGINES.length - 1, st.num(Store.ENGINE, 0))][0]);
        eng.setOnClickListener(v -> engines());
        c1.addView(p.row(this, getString(R.string.search_engine), null, eng));

        // ---- privasi
        LinearLayout c2 = card(col, getString(R.string.privacy));
        toggle(c2, Store.SHIELD, R.string.shield_title, R.string.set_shield_sub);
        toggle(c2, Store.COSMETIC, R.string.set_cosmetic, R.string.set_cosmetic_sub);
        toggle(c2, Store.YT, R.string.shield_yt, R.string.shield_yt_sub);
        Switch ad = p.sw(this, st.on(Store.ADULT));
        ad.setOnCheckedChangeListener((v, on) -> {
            st.set(Store.ADULT, on);
            SafeSearch.youtube(on);
            if (on && !Shield.adultLoaded) Shield.IO.execute(() -> Shield.loadAdult(getApplicationContext(), true));
        });
        c2.addView(p.row(this, getString(R.string.shield_adult), getString(R.string.set_adult_sub), ad));
        toggle(c2, Store.COOKIES3P, R.string.set_3p, R.string.set_3p_sub);
        toggle(c2, Store.GPC, R.string.set_gpc, R.string.set_gpc_sub);
        toggle(c2, Store.JS, R.string.set_js, R.string.set_js_sub);
        TextView dns = p.chip(this, getString(R.string.change));
        dns.setOnClickListener(v -> ShieldPopup.openDns(this));
        c2.addView(p.row(this, getString(R.string.private_dns), ShieldPopup.dnsLabel(this), dns));

        // ---- penapis
        LinearLayout c3 = card(col, getString(R.string.filter_lists));
        long up = Shield.updated(this);
        String when = up == 0 ? getString(R.string.never) : DateFormat.getDateInstance(DateFormat.MEDIUM).format(new Date(up));
        TextView upd = p.chip(this, getString(R.string.update_now));
        upd.setOnClickListener(v -> {
            Shield.refresh(this);
            Toast.makeText(this, R.string.updating, Toast.LENGTH_SHORT).show();
        });
        c3.addView(p.row(this, "EasyList + EasyPrivacy", getString(R.string.updated_on, when)
                + " · " + getString(R.string.rules_count, Shield.ads.ruleCount), upd));

        // ---- data & muat turun
        LinearLayout c4 = card(col, getString(R.string.data));
        TextView sv2 = p.chip(this, getString(R.string.open));
        sv2.setOnClickListener(v -> startActivity(new Intent(this, BrowserActivity.class).setAction("cusrom.SAVER")));
        c4.addView(p.row(this, getString(R.string.saver_title), ShieldPopup.saverLabel(this, st), sv2));
        TextView dl = p.chip(this, getString(R.string.open));
        dl.setOnClickListener(v -> startActivity(new Intent(this, DownloadsActivity.class)));
        c4.addView(p.row(this, getString(R.string.booster), getString(R.string.booster_sub), dl));
        TextView clr = p.chip(this, getString(R.string.clear));
        clr.setOnClickListener(v -> clearData());
        c4.addView(p.row(this, getString(R.string.clear_data), getString(R.string.clear_data_sub), clr));

        // ---- tentang
        LinearLayout c5 = card(col, getString(R.string.about));
        String wv = "";
        try { wv = WebView.getCurrentWebViewPackage().versionName; } catch (Exception ignored) { }
        c5.addView(p.row(this, getString(R.string.app_name) + " 1.0", "WebView " + wv, null));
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

    private void toggle(LinearLayout c, String key, int title, int sub) {
        Switch s = p.sw(this, st.on(key));
        s.setOnCheckedChangeListener((v, on) -> st.set(key, on));
        c.addView(p.row(this, getString(title), getString(sub), s));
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
