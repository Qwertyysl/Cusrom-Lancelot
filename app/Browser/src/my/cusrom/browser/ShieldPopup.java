package my.cusrom.browser;

import android.app.Dialog;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.ColorDrawable;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.Switch;
import android.widget.TextView;

/** Popup perisai (gaya A, dari tepi bar alamat) dan helaian penjimat data. */
final class ShieldPopup {
    private ShieldPopup() { }

    static void show(BrowserActivity a, View anchor, Tab t) {
        Pal p = a.pal;
        Store st = a.store;
        Context c = a;
        String host = t == null ? null : t.pageHost;
        boolean land = Pal.land(c);
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = Pal.dp(c, 14);
        box.setPadding(pad, Pal.dp(c, land ? 10 : 14), pad, Pal.dp(c, 8));
        box.setBackground(Pal.round(c, p.sc, 24));
        box.setElevation(Pal.dp(c, 8));
        box.addView(p.text(c, c.getString(R.string.shield_title), 17, p.on, true));
        if (host != null && !land) {
            TextView h = p.text(c, host, 12.5f, p.onv, false);
            h.setPadding(0, 0, 0, Pal.dp(c, 10));
            box.addView(h);
        }
        PopupWindow[] pw = new PopupWindow[1];

        // kad besar: kiraan + suis perisai untuk laman ini
        LinearLayout big = new LinearLayout(c);
        big.setGravity(Gravity.CENTER_VERTICAL);
        big.setPadding(Pal.dp(c, 14), Pal.dp(c, land ? 8 : 12), Pal.dp(c, 10), Pal.dp(c, land ? 8 : 12));
        big.setBackground(Pal.round(c, p.pc, 18));
        int n = t == null ? 0 : t.blocked.get();
        int tr = t == null ? 0 : t.trackers.get();
        TextView num = p.text(c, String.valueOf(n), 26, p.onPc, true);
        big.addView(num);
        TextView lbl = p.text(c, c.getString(R.string.shield_blocked_here) + "\n"
                + c.getString(R.string.shield_split, n - tr, tr), 12.5f, p.onPc, false);
        lbl.setPadding(Pal.dp(c, 12), 0, 0, 0);
        big.addView(lbl, new LinearLayout.LayoutParams(0, -2, 1));
        boolean siteOn = st.on(Store.SHIELD) && (host == null || !Shield.siteOff(st, host));
        Switch site = p.sw(c, siteOn);
        site.setOnCheckedChangeListener((v, on) -> {
            if (host != null && st.on(Store.SHIELD)) Shield.setSiteOff(st, host, !on);
            else st.set(Store.SHIELD, on);
            a.settingsChanged(true);
        });
        big.addView(site);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, -2);
        blp.bottomMargin = Pal.dp(c, 6);
        box.addView(big, blp);

        if (!land) {
            TextView cnt = p.text(c, String.valueOf(n - tr), 13, p.onv, true);
            box.addView(p.row(c, c.getString(R.string.shield_ads), c.getString(R.string.shield_lists), cnt));
        }
        Switch yt = p.sw(c, st.on(Store.YT));
        yt.setOnCheckedChangeListener((v, on) -> { st.set(Store.YT, on); a.settingsChanged(true); });
        box.addView(p.row(c, c.getString(R.string.shield_yt) + "  ·  BETA",
                land ? null : c.getString(R.string.shield_yt_sub), yt));
        Switch ad = p.sw(c, st.on(Store.ADULT));
        ad.setOnCheckedChangeListener((v, on) -> { a.setAdult(on); });
        box.addView(p.row(c, c.getString(R.string.shield_adult), land ? null : c.getString(R.string.shield_adult_sub), ad));
        View hr = new View(c);
        hr.setBackgroundColor(p.sch);
        box.addView(hr, new LinearLayout.LayoutParams(-1, Pal.dp(c, 1)));
        TextView dns = p.chip(c, c.getString(R.string.change));
        dns.setOnClickListener(v -> { pw[0].dismiss(); openDns(a); });
        box.addView(p.row(c, c.getString(R.string.private_dns), dnsLabel(c), dns));
        if (!land) {
            TextView sv = p.chip(c, c.getString(R.string.open));
            sv.setOnClickListener(v -> { pw[0].dismiss(); saver(a); });
            box.addView(p.row(c, c.getString(R.string.saver_title), saverLabel(c, st), sv));
        }

        int w = Math.min(Pal.dp(c, land ? 340 : 330), c.getResources().getDisplayMetrics().widthPixels - Pal.dp(c, 20));
        PopupWindow win = new PopupWindow(box, w, -2, true);
        pw[0] = win;
        win.setBackgroundDrawable(new ColorDrawable(0));
        win.setOutsideTouchable(true);
        win.setElevation(Pal.dp(c, 8));
        win.showAsDropDown(anchor, -w + anchor.getWidth() + Pal.dp(c, 8), Pal.dp(c, 4));
    }

    /** Label Private DNS telefon (tetapan sama dengan jubin DNS dalam Pusat Kawalan). */
    static String dnsLabel(Context c) {
        try {
            String m = Settings.Global.getString(c.getContentResolver(), "private_dns_mode");
            String h = Settings.Global.getString(c.getContentResolver(), "private_dns_specifier");
            if ("off".equals(m)) return c.getString(R.string.dns_off) + " · " + c.getString(R.string.whole_phone);
            if ("hostname".equals(m) && h != null && !h.isEmpty()) {
                return dnsName(h) + " · " + c.getString(R.string.whole_phone);
            }
            return c.getString(R.string.dns_auto) + " · " + c.getString(R.string.whole_phone);
        } catch (Exception e) {
            return c.getString(R.string.whole_phone);
        }
    }

    private static String dnsName(String h) {
        if (h.contains("adguard")) return h.contains("family") ? "AdGuard Family" : "AdGuard";
        if (h.contains("one.one.one.one") || h.contains("cloudflare")) return "Cloudflare";
        if (h.contains("quad9")) return "Quad9";
        if (h.equals("dns.google")) return "Google";
        return h;
    }

    static void openDns(Context c) {
        Intent i = new Intent().setComponent(new ComponentName("my.cusrom.assistant",
                "my.cusrom.assistant.dns.DnsActivity"));
        try {
            c.startActivity(i);
        } catch (Exception e) {
            try { c.startActivity(new Intent("android.settings.NETWORK_AND_INTERNET_SETTINGS")); }
            catch (Exception ignored) { c.startActivity(new Intent(Settings.ACTION_WIRELESS_SETTINGS)); }
        }
    }

    static String saverLabel(Context c, Store st) {
        String[] img = c.getResources().getStringArray(R.array.img_q);
        String[] vid = c.getResources().getStringArray(R.array.vid_q);
        return c.getString(R.string.saver_summary, img[st.num(Store.IMG, Store.Q_HIGH)], vid[st.num(Store.VID, Store.Q_HIGH)]);
    }

    // ------------------------------------------------------------------ penjimat data
    static void saver(BrowserActivity a) {
        Pal p = a.pal;
        Store st = a.store;
        Context c = a;
        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(p.text(c, c.getString(R.string.saver_title), 18, p.on, true));
        TextView sub = p.text(c, c.getString(R.string.saver_sub), 12.5f, p.onv, false);
        sub.setPadding(0, 0, 0, Pal.dp(c, 12));
        col.addView(sub);
        col.addView(label(a, c.getString(R.string.images), c.getString(R.string.images_hint)));
        col.addView(segmented(a, R.array.img_q, Store.IMG));
        col.addView(label(a, c.getString(R.string.video), c.getString(R.string.video_hint)));
        col.addView(segmented(a, R.array.vid_q, Store.VID));
        Switch mob = p.sw(c, st.on(Store.SAVER_MOBILE));
        mob.setOnCheckedChangeListener((v, on) -> { st.set(Store.SAVER_MOBILE, on); a.settingsChanged(false); });
        col.addView(p.row(c, c.getString(R.string.saver_mobile), c.getString(R.string.saver_mobile_sub), mob));
        LinearLayout save = new LinearLayout(c);
        save.setGravity(Gravity.CENTER_VERTICAL);
        save.setPadding(Pal.dp(c, 14), Pal.dp(c, 12), Pal.dp(c, 14), Pal.dp(c, 12));
        save.setBackground(Pal.round(c, p.bg, 20));
        save.addView(p.text(c, DlService.fmtSize(st.savedMonth()), 22, p.pri, true));
        TextView sl = p.text(c, c.getString(R.string.saver_saved), 12, p.onv, false);
        sl.setPadding(Pal.dp(c, 14), 0, 0, 0);
        save.addView(sl, new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = Pal.dp(c, 6);
        col.addView(save, lp);
        Dialog d = p.sheet(c, col);
        d.show();
    }

    private static View label(BrowserActivity a, String t, String hint) {
        Pal p = a.pal;
        LinearLayout l = new LinearLayout(a);
        l.setPadding(0, Pal.dp(a, 4), 0, 0);
        l.addView(p.text(a, t, 14, p.on, true), new LinearLayout.LayoutParams(0, -2, 1));
        l.addView(p.text(a, hint, 12, p.onv, false));
        return l;
    }

    /** Butang bersegmen M3 (4 pilihan). */
    private static View segmented(BrowserActivity a, int arr, String key) {
        Pal p = a.pal;
        Store st = a.store;
        String[] opts = a.getResources().getStringArray(arr);
        LinearLayout seg = new LinearLayout(a);
        seg.setBackground(Pal.stroke(a, 0, p.outline, 20));
        seg.setPadding(Pal.dp(a, 1), Pal.dp(a, 1), Pal.dp(a, 1), Pal.dp(a, 1));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, Pal.dp(a, 42));
        lp.topMargin = Pal.dp(a, 6);
        lp.bottomMargin = Pal.dp(a, 12);
        seg.setLayoutParams(lp);
        int cur = st.num(key, Store.Q_HIGH);
        TextView[] views = new TextView[opts.length];
        for (int i = 0; i < opts.length; i++) {
            final int q = i;
            TextView t = p.text(a, opts[i], 13, i == cur ? p.onPc : p.on, true);
            t.setGravity(Gravity.CENTER);
            t.setBackground(i == cur ? Pal.round(a, p.pc, 19) : null);
            t.setOnClickListener(v -> {
                st.set(key, q);
                for (int k = 0; k < views.length; k++) {
                    views[k].setTextColor(k == q ? p.onPc : p.on);
                    views[k].setBackground(k == q ? Pal.round(a, p.pc, 19) : null);
                }
                a.settingsChanged(true);
            });
            views[i] = t;
            seg.addView(t, new LinearLayout.LayoutParams(0, -1, 1));
        }
        return seg;
    }
}
