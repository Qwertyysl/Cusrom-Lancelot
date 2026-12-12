package my.cusrom.browser;

import android.app.Dialog;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

/** Helaian Perisai dan helaian penjimat data (Material 3). */
final class ShieldPopup {
    private ShieldPopup() { }

    /** Helaian Perisai: togol laman ini, kiraan besar, bar iklan/penjejak, pilihan lain. */
    static void show(BrowserActivity a, Tab t) {
        Pal p = a.pal;
        Store st = a.store;
        Context c = a;
        boolean page = t != null && !t.home && t.pageHost != null;
        String host = page ? t.pageHost : null;
        boolean land = Pal.land(c);
        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        Dialog[] dlg = new Dialog[1];

        // kad hijau: perisai hidup/mati untuk laman ini (atau global di laman utama)
        boolean on = st.on(Store.SHIELD) && (t == null || !page || !t.siteOff());
        LinearLayout big = new LinearLayout(c);
        big.setGravity(Gravity.CENTER_VERTICAL);
        big.setPadding(Pal.dp(c, 16), Pal.dp(c, 14), Pal.dp(c, 12), Pal.dp(c, 14));
        big.setBackground(Pal.round(c, on ? p.greenC : p.sch, 24));
        ImageView ic = p.icon(c, on ? R.drawable.ic_shield_ok : R.drawable.ic_shield, on ? p.onGreenC : p.onv, 32);
        big.addView(ic);
        LinearLayout tx = new LinearLayout(c);
        tx.setOrientation(LinearLayout.VERTICAL);
        tx.setPadding(Pal.dp(c, 14), 0, Pal.dp(c, 8), 0);
        TextView head = p.text(c, c.getString(on ? R.string.shield_on : R.string.shield_off), 17, on ? p.onGreenC : p.on, false);
        tx.addView(head);
        TextView sub = p.text(c, host != null ? host.replaceFirst("^www\\.", "") : c.getString(R.string.shield_all_sites),
                13, on ? p.onGreenC : p.onv, false);
        sub.setSingleLine(true);
        sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        tx.addView(sub);
        big.addView(tx, new LinearLayout.LayoutParams(0, -2, 1));
        Switch site = p.sw(c, on);
        site.setOnCheckedChangeListener((v, x) -> {
            if (page && st.on(Store.SHIELD)) {
                if (t.incog) t.shieldOff = !x; else Shield.setSiteOff(st, host, !x);
            } else {
                st.set(Store.SHIELD, x);
                if (x && page) { if (t.incog) t.shieldOff = false; else Shield.setSiteOff(st, host, false); }
            }
            boolean now = x;
            big.setBackground(Pal.round(c, now ? p.greenC : p.sch, 24));
            ic.setImageResource(now ? R.drawable.ic_shield_ok : R.drawable.ic_shield);
            ic.setImageTintList(android.content.res.ColorStateList.valueOf(now ? p.onGreenC : p.onv));
            head.setText(now ? R.string.shield_on : R.string.shield_off);
            head.setTextColor(now ? p.onGreenC : p.on);
            sub.setTextColor(now ? p.onGreenC : p.onv);
            a.settingsChanged(true);
        });
        big.addView(site);
        col.addView(big, new LinearLayout.LayoutParams(-1, -2));

        // kiraan
        int n = page ? t.blocked.get() : 0;
        int tr = page ? t.trackers.get() : 0;
        if (page) {
            LinearLayout cnt = new LinearLayout(c);
            cnt.setGravity(Gravity.BOTTOM);
            cnt.setPadding(Pal.dp(c, 4), Pal.dp(c, 14), 0, Pal.dp(c, 8));
            cnt.addView(p.text(c, String.valueOf(n), land ? 36 : 44, p.on, false));
            TextView l = p.text(c, c.getString(R.string.shield_blocked_here), 14, p.onv, false);
            l.setPadding(Pal.dp(c, 12), 0, 0, Pal.dp(c, 8));
            cnt.addView(l);
            col.addView(cnt);
            // bar iklan / penjejak
            LinearLayout bar = new LinearLayout(c);
            bar.setBackground(Pal.round(c, p.sch, 4));
            bar.setClipToOutline(true);
            if (n > 0) {
                View ads = new View(c);
                ads.setBackgroundColor(p.pri);
                bar.addView(ads, new LinearLayout.LayoutParams(0, -1, Math.max(0, n - tr)));
                View trk = new View(c);
                trk.setBackgroundColor(p.ter);
                bar.addView(trk, new LinearLayout.LayoutParams(0, -1, tr));
            }
            LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-1, Pal.dp(c, 8));
            bl.leftMargin = bl.rightMargin = Pal.dp(c, 4);
            col.addView(bar, bl);
            LinearLayout leg = new LinearLayout(c);
            leg.setGravity(Gravity.CENTER_VERTICAL);
            leg.setPadding(Pal.dp(c, 4), Pal.dp(c, 8), Pal.dp(c, 4), Pal.dp(c, 14));
            leg.addView(legend(a, p.pri, c.getString(R.string.shield_ads_n, n - tr)));
            leg.addView(legend(a, p.ter, c.getString(R.string.shield_trackers_n, tr)));
            View sp = new View(c);
            leg.addView(sp, new LinearLayout.LayoutParams(0, 1, 1));
            leg.addView(p.text(c, c.getString(R.string.shield_saved_n, DlService.fmtSize(t.saved.get())), 12.5f, p.onv, false));
            col.addView(leg);
        } else {
            View gapv = new View(c);
            col.addView(gapv, new LinearLayout.LayoutParams(-1, Pal.dp(c, 12)));
        }

        // pilihan
        LinearLayout card = p.card(c, true);
        Switch yt = p.sw(c, st.on(Store.YT));
        yt.setOnCheckedChangeListener((v, x) -> { st.set(Store.YT, x); a.settingsChanged(true); });
        card.addView(p.row(c, R.drawable.ic_yt, c.getString(R.string.shield_yt),
                land ? null : c.getString(R.string.shield_yt_sub), yt));
        Switch ad = p.sw(c, st.on(Store.ADULT));
        ad.setOnCheckedChangeListener((v, x) -> a.setAdult(x));
        card.addView(p.row(c, R.drawable.ic_family, c.getString(R.string.shield_adult),
                land ? null : c.getString(R.string.shield_adult_sub), ad));
        LinearLayout dns = p.row(c, R.drawable.ic_dns, c.getString(R.string.private_dns), dnsLabel(c),
                p.icon(c, R.drawable.ic_chevron, p.onv, 24));
        dns.setBackground(p.press(c, 0, 12));
        dns.setOnClickListener(v -> { dlg[0].dismiss(); openDns(a); });
        card.addView(dns);
        LinearLayout lists = p.row(c, R.drawable.ic_filter, c.getString(R.string.filter_lists), listsLabel(c),
                p.icon(c, R.drawable.ic_chevron, p.onv, 24));
        lists.setBackground(p.press(c, 0, 12));
        lists.setOnClickListener(v -> { dlg[0].dismiss(); a.openSettings(); });
        card.addView(lists);
        col.addView(card, new LinearLayout.LayoutParams(-1, -2));
        dlg[0] = p.popover(c, col, a.shieldAnchor());
        dlg[0].show();
    }

    private static View legend(BrowserActivity a, int color, String s) {
        Pal p = a.pal;
        LinearLayout l = new LinearLayout(a);
        l.setGravity(Gravity.CENTER_VERTICAL);
        l.setPadding(0, 0, Pal.dp(a, 14), 0);
        View dot = new View(a);
        dot.setBackground(Pal.round(a, color, 4));
        l.addView(dot, new LinearLayout.LayoutParams(Pal.dp(a, 8), Pal.dp(a, 8)));
        TextView t = p.text(a, s, 12.5f, p.onv, false);
        t.setPadding(Pal.dp(a, 6), 0, 0, 0);
        l.addView(t);
        return l;
    }

    static String listsLabel(Context c) {
        long up = Shield.updated(c);
        String when = up == 0 ? c.getString(R.string.never)
                : android.text.format.DateUtils.getRelativeTimeSpanString(up, System.currentTimeMillis(),
                        android.text.format.DateUtils.MINUTE_IN_MILLIS).toString();
        return c.getString(R.string.lists_summary, Shield.ads.ruleCount, when);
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
        LinearLayout hd = new LinearLayout(c);
        hd.setGravity(Gravity.CENTER_VERTICAL);
        hd.addView(p.icon(c, R.drawable.ic_saver, p.pri, 28));
        TextView ttl = p.text(c, c.getString(R.string.saver_title), 22, p.on, false);
        ttl.setPadding(Pal.dp(c, 12), 0, 0, 0);
        hd.addView(ttl);
        col.addView(hd);
        TextView sub = p.text(c, c.getString(R.string.saver_sub), 12.5f, p.onv, false);
        sub.setPadding(0, Pal.dp(c, 6), 0, Pal.dp(c, 12));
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
            t.setSingleLine(true);
            t.setAutoSizeTextTypeUniformWithConfiguration(9, 13, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
            seg(a, t, i == cur);
            t.setOnClickListener(v -> {
                st.set(key, q);
                for (int k = 0; k < views.length; k++) seg(a, views[k], k == q);
                a.settingsChanged(true);
            });
            views[i] = t;
            seg.addView(t, new LinearLayout.LayoutParams(0, -1, 1));
        }
        return seg;
    }

    /** Segmen terpilih: latar tonal + ikon tanda (M3). */
    private static void seg(BrowserActivity a, TextView t, boolean sel) {
        Pal p = a.pal;
        t.setTextColor(sel ? p.onPc : p.on);
        t.setBackground(sel ? Pal.round(a, p.pc, 19) : null);
        CharSequence label = t.getTag() instanceof CharSequence ? (CharSequence) t.getTag() : t.getText();
        t.setTag(label);
        if (!sel) { t.setText(label); return; }
        android.graphics.drawable.Drawable d = a.getDrawable(R.drawable.ic_check).mutate();
        int s = Pal.dp(a, 16);
        d.setBounds(0, 0, s, s);
        d.setTint(p.onPc);
        android.text.SpannableStringBuilder sb = new android.text.SpannableStringBuilder("  ");
        sb.setSpan(new android.text.style.ImageSpan(d, android.text.style.DynamicDrawableSpan.ALIGN_CENTER), 0, 1, 0);
        sb.append(label);
        t.setText(sb);
    }
}
