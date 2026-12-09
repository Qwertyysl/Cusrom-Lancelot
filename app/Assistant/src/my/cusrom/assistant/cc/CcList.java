package my.cusrom.assistant.cc;

import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.InputType;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.animation.PathInterpolator;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import my.cusrom.assistant.R;
import my.cusrom.assistant.dns.Dns;

/**
 * Popup tekan lama Wi-Fi / Bluetooth: senarai LANGSUNG (imbasan berjalan selagi popup terbuka),
 * suis di atas, sambung terus dari sini. Rangkaian Wi-Fi baharu berkunci: kotak kata laluan muncul
 * dalam baris itu sendiri; kata laluan dihantar terus ke servis sistem CusRom melalui siaran yang
 * hanya boleh diterima oleh sistem (bukan Settings, bukan log). Bluetooth: peranti saya + peranti
 * berdekatan, ketik untuk pasangkan. Tetapan dibuka hanya bila pengguna menekan baris Tetapan.
 */
final class CcList {
    static final String ACTION = "my.cusrom.assistant.action.CC_LIST";
    private static final String JOIN = "my.cusrom.sys.WIFI_JOIN";
    private static final long POLL_MS = 6000;

    final String kind;
    private final boolean wifi, dns;
    private final Cc cc;
    private final Context ctx;
    private final FrameLayout sheet;
    private final LinearLayout card, list;
    private final TextView state;
    private final Tile.Ring spin;
    private final FrameLayout sw;
    private boolean got, on;
    /** Kunci baris yang sedang disambung / dipasangkan, dan baris kata laluan yang terbuka. */
    private String busy, askKey, error;
    private boolean busyWasPair;
    private long busySince;
    private EditText pass;
    private boolean showPass;
    private Intent last;

    CcList(Cc cc, FrameLayout sheet, String kind, View anchor) {
        this.cc = cc;
        this.ctx = cc.ctx;
        this.sheet = sheet;
        this.kind = kind;
        wifi = "wifi".equals(kind);
        dns = "dns".equals(kind);

        sheet.removeAllViews();
        sheet.setBackgroundColor((Cc.BG & 0x00FFFFFF) | 0x66000000);
        sheet.setClickable(true);
        sheet.setOnClickListener(v -> cc.closeSheet());

        card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setClickable(true);
        GradientDrawable g = new GradientDrawable();
        g.setColor(Cc.SHEET);
        g.setCornerRadius(dp(30));
        card.setBackground(g);
        card.setClipToOutline(true);
        card.setElevation(dp(12));

        // kepala: tajuk + suis, keadaan + gelang imbasan
        LinearLayout head = new LinearLayout(ctx);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(22), dp(16), dp(16), dp(8));
        LinearLayout tcol = new LinearLayout(ctx);
        tcol.setOrientation(LinearLayout.VERTICAL);
        tcol.addView(Tile.text(ctx, ctx.getString(dns ? R.string.dns_title : wifi ? R.string.cc_t_wifi : R.string.cc_t_bt), 17, Cc.FG, true));
        LinearLayout srow = new LinearLayout(ctx);
        srow.setGravity(Gravity.CENTER_VERTICAL);
        state = Tile.text(ctx, ctx.getString(R.string.cc_list_loading), 13, Cc.DIM, false);
        state.setSingleLine(false);
        srow.addView(state);
        spin = new Tile.Ring(ctx);
        LinearLayout.LayoutParams spl = new LinearLayout.LayoutParams(dp(14), dp(14));
        spl.leftMargin = dp(8);
        srow.addView(spin, spl);
        spin.set(true, Cc.DIM);
        tcol.addView(srow);
        head.addView(tcol, new LinearLayout.LayoutParams(0, -2, 1));
        sw = switchView();
        head.addView(sw, new LinearLayout.LayoutParams(dp(52), dp(30)));
        if (dns) sw.setVisibility(View.GONE);
        card.addView(head);

        list = new LinearLayout(ctx);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(8), 0, dp(8), dp(4));
        ScrollView sv = new ScrollView(ctx);
        sv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        sv.addView(list);
        card.addView(sv, new LinearLayout.LayoutParams(-1, -2, 1));

        View div = new View(ctx);
        div.setBackgroundColor((Cc.FG & 0x00FFFFFF) | 0x1F000000);
        card.addView(div, new LinearLayout.LayoutParams(-1, Math.max(1, dp(1))));
        TextView settings = Tile.text(ctx, ctx.getString(dns ? R.string.cc_dns_settings : wifi ? R.string.cc_wifi_settings : R.string.cc_bt_settings), 15, Cc.FG, false);
        settings.setGravity(Gravity.CENTER_VERTICAL);
        settings.setPadding(dp(22), 0, dp(22), 0);
        settings.setClickable(true);
        settings.setBackground(new RippleDrawable(ColorStateList.valueOf(Cc.RIPPLE), null, null));
        settings.setOnClickListener(v -> openSettings());
        card.addView(settings, new LinearLayout.LayoutParams(-1, dp(56)));

        // letak kad pada jubin yang ditekan, dihadkan dalam skrin
        int swd = cc.rootWidth(), sh = cc.rootHeight();
        int w = Math.min(swd - dp(32), dp(330));
        int[] at = new int[2];
        int ax = dp(16), ay = sh / 4;
        if (anchor != null && anchor.isAttachedToWindow()) {
            anchor.getLocationInWindow(at);
            ax = at[0] + anchor.getWidth() / 2 < swd / 2 ? at[0] : at[0] + anchor.getWidth() - w;
            ay = at[1];
        }
        ax = Math.max(dp(16), Math.min(ax, swd - w - dp(16)));
        final int maxH = Math.min(dp(470), sh - dp(48));
        ay = Math.max(dp(24), Math.min(ay, sh - maxH - dp(24)));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(w, -2, Gravity.TOP | Gravity.START);
        lp.leftMargin = ax;
        lp.topMargin = ay;
        sheet.addView(card, lp);
        card.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (b - t > maxH) {
                android.view.ViewGroup.LayoutParams p = card.getLayoutParams();
                p.height = maxH;
                card.setLayoutParams(p);
            }
        });
        sheet.setVisibility(View.VISIBLE);
        card.setPivotX(anchor != null && ax + w / 2 > swd / 2 ? w : 0);
        card.setPivotY(0);
        card.setScaleX(0.85f);
        card.setScaleY(0.85f);
        card.setAlpha(0f);
        card.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(220)
                .setInterpolator(new PathInterpolator(0.22f, 1f, 0.36f, 1f)).start();
        request();
        // servis sistem tidak menjawab: tunjuk mesej + cuba lagi (Tetapan tidak dibuka sendiri)
        sheet.postDelayed(this::noAnswer, 3000);
    }

    private int dp(float v) { return Cc.dp(ctx, v); }

    private void noAnswer() {
        if (got || !cc.listIs(this)) return;
        Log.w(Cc.TAG, "senarai " + kind + " tiada jawapan");
        spin.set(false, Cc.DIM);
        state.setText(R.string.cc_list_error);
        list.removeAllViews();
        list.addView(row(R.drawable.ic_m_refresh, false, ctx.getString(R.string.cc_retry), null, false, false, v -> {
            state.setText(R.string.cc_list_loading);
            spin.set(true, Cc.DIM);
            request();
            sheet.postDelayed(this::noAnswer, 3000);
        }));
    }

    /** Imbasan berterusan selagi popup terbuka (servis sistem berhenti sendiri jika tiada tinjauan). */
    private final Runnable poll = new Runnable() {
        @Override public void run() {
            if (cc.listIs(CcList.this)) request();
        }
    };

    private void request() {
        if (dns) { got = true; renderDns(); return; }
        cc.reqRaw(wifi ? "wlist" : "blist", "1:" + SystemClock.uptimeMillis());
        sheet.removeCallbacks(poll);
        sheet.postDelayed(poll, POLL_MS);
    }

    /** Popup ditutup: hentikan imbasan. */
    void stop() {
        sheet.removeCallbacks(poll);
        if (dns) { hideIme(); return; }
        cc.reqRaw("lstop", "0:" + SystemClock.uptimeMillis());
        hideIme();
    }

    private void openSettings() {
        if (dns) { cc.launch(new Intent(ctx, my.cusrom.assistant.dns.DnsActivity.class)); return; }
        cc.launch(new Intent(wifi ? Settings.ACTION_WIFI_SETTINGS : Settings.ACTION_BLUETOOTH_SETTINGS));
    }

    // ------------------------------------------------------------------ suis

    private FrameLayout switchView() {
        FrameLayout track = new FrameLayout(ctx);
        View knob = new View(ctx);
        track.addView(knob, new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER_VERTICAL | Gravity.START));
        track.setPadding(dp(4), 0, dp(4), 0);
        track.setClickable(true);
        track.setContentDescription(ctx.getString(wifi ? R.string.cc_t_wifi : R.string.cc_t_bt));
        track.setOnClickListener(v -> {
            on = !on;
            paintSwitch();
            cc.req(wifi ? "wifi" : "bt", on);
            spin.set(true, Cc.DIM);
            state.setText(on ? R.string.cc_turning_on : R.string.cc_turning_off);
            for (int d : new int[]{1500, 3500, 7000}) sheet.postDelayed(() -> { if (cc.listIs(this)) request(); }, d);
        });
        return track;
    }

    private void paintSwitch() {
        GradientDrawable tg = new GradientDrawable();
        tg.setCornerRadius(dp(15));
        tg.setColor(on ? Cc.ON : Cc.OFF);
        sw.setBackground(tg);
        View k = sw.getChildAt(0);
        GradientDrawable kg = new GradientDrawable();
        kg.setShape(GradientDrawable.OVAL);
        kg.setColor(on ? Cc.ON_FG : Cc.DIM);
        k.setBackground(kg);
        FrameLayout.LayoutParams p = (FrameLayout.LayoutParams) k.getLayoutParams();
        p.gravity = Gravity.CENTER_VERTICAL | (on ? Gravity.END : Gravity.START);
        k.setLayoutParams(p);
        sw.setStateDescription(ctx.getString(on ? R.string.state_on : R.string.state_off));
    }

    // ------------------------------------------------------------------ jawapan

    void onList(Intent i) {
        if (dns) return;
        if (i.hasExtra("result")) { onResult(i); return; }
        if (i.getBooleanExtra("pairing", false)) {
            // dialog kod pasangan Android: beri laluan supaya dialog tidak tertutup panel
            Log.i(Cc.TAG, "permintaan pasangan bluetooth: tutup panel");
            Cc.closeAll();
            return;
        }
        got = true;
        last = i;
        render();
    }

    private void onResult(Intent i) {
        String r = i.getStringExtra("result"), k = i.getStringExtra("rkey");
        if (k == null || !k.equals(busy)) return;
        busy = null;
        if ("wrong".equals(r)) { askKey = k; error = ctx.getString(R.string.cc_wrong_password); }
        else if (!"ok".equals(r)) error = ctx.getString(R.string.cc_failed);
        else { error = null; askKey = null; }
        render();
    }

    private void render() {
        Intent i = last;
        if (i == null) return;
        on = i.getBooleanExtra("on", false);
        paintSwitch();
        spin.set(on && (wifi || i.getBooleanExtra("scanning", false)), Cc.DIM);
        // jangan bina semula semasa menaip kata laluan (papan kekunci & teks kekal)
        if (pass != null && pass.hasFocus() && askKey != null) return;
        list.removeAllViews();
        pass = null;
        if (!on) {
            state.setText(wifi ? R.string.cc_wifi_off : R.string.cc_bt_off);
            return;
        }
        String[] names = i.getStringArrayExtra("name"), keys = i.getStringArrayExtra("key");
        boolean[] conn = i.getBooleanArrayExtra("connected");
        int n = names == null || keys == null ? 0 : Math.min(names.length, keys.length);
        if (busy != null && SystemClock.uptimeMillis() - busySince > 30000) busy = null;
        state.setText(n == 0 ? (wifi ? R.string.cc_wifi_none : R.string.cc_bt_none) : R.string.cc_scanning);
        if (wifi) renderWifi(i, names, keys, conn, n); else renderBt(i, names, keys, conn, n);
    }

    private void renderWifi(Intent i, String[] names, String[] keys, boolean[] conn, int n) {
        int[] lvl = i.getIntArrayExtra("level");
        String[] sec = i.getStringArrayExtra("sec");
        boolean[] saved = i.getBooleanArrayExtra("saved");
        boolean other = false;
        for (int k = 0; k < n; k++) {
            final boolean c = at(conn, k), sv = at(saved, k);
            final String s = sec != null && k < sec.length ? sec[k] : "psk";
            final String key = keys[k];
            if (c && key.equals(busy)) { busy = null; askKey = null; error = null; }
            if (!c && !sv && !other) {
                other = true;
                list.addView(section(R.string.cc_other_networks));
            }
            String sub;
            if (key.equals(busy)) sub = ctx.getString(R.string.cc_connecting);
            else if (c) sub = ctx.getString(R.string.cc_connected);
            else if (sv) sub = ctx.getString(R.string.cc_saved);
            else sub = null;
            boolean weak = lvl != null && k < lvl.length && lvl[k] <= 1;
            boolean lock = !"open".equals(s) && !"owe".equals(s);
            list.addView(row(R.drawable.ic_m_wifi, weak, names[k], sub, c, lock, v -> wifiTap(key, s, sv, c)));
            if (key.equals(askKey)) list.addView(passRow(key, s));
        }
    }

    private void wifiTap(String key, String sec, boolean saved, boolean connected) {
        if (connected || busy != null) return;
        error = null;
        if (saved || "open".equals(sec) || "owe".equals(sec)) {
            busy = key;
            busySince = SystemClock.uptimeMillis();
            cc.reqRaw("wconn", key + ":" + SystemClock.uptimeMillis());
            Log.i(Cc.TAG, "wifi sambung");
            render();
            timeout(key);
            return;
        }
        if ("eap".equals(sec)) { openSettings(); return; }   // borang Enterprise terlalu panjang untuk popup
        askKey = key.equals(askKey) ? null : key;
        if (askKey == null) hideIme();
        render();
    }

    /** Kotak kata laluan dalam baris (bukan Tetapan). */
    private View passRow(String key, String sec) {
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(14), 0, dp(14), dp(10));
        LinearLayout field = new LinearLayout(ctx);
        field.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable fg = new GradientDrawable();
        fg.setCornerRadius(dp(16));
        fg.setColor(Cc.OFF);
        if (error != null) fg.setStroke(dp(1.5f), 0xFFE5484D);
        field.setBackground(fg);
        field.setPadding(dp(14), 0, dp(6), 0);
        EditText e = new EditText(ctx);
        e.setBackground(null);
        e.setTextColor(Cc.FG);
        e.setHintTextColor(Cc.DIM);
        e.setTextSize(15);
        e.setHint(R.string.cc_password);
        e.setSingleLine(true);
        e.setImeOptions(EditorInfo.IME_ACTION_GO | EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        applyPassType(e);
        e.setOnEditorActionListener((v, a, ev) -> {
            if (a == EditorInfo.IME_ACTION_GO || (ev != null && ev.getKeyCode() == KeyEvent.KEYCODE_ENTER)) { join(key, sec); return true; }
            return false;
        });
        field.addView(e, new LinearLayout.LayoutParams(0, dp(48), 1));
        ImageView eye = Tile.icon(ctx, showPass ? R.drawable.ic_m_eye_off : R.drawable.ic_m_eye, Cc.DIM, dp(22));
        eye.setPadding(dp(8), dp(8), dp(8), dp(8));
        eye.setClickable(true);
        eye.setContentDescription(ctx.getString(R.string.cc_show_password));
        eye.setOnClickListener(v -> {
            showPass = !showPass;
            applyPassType(e);
            e.setSelection(e.length());
            eye.setImageResource(showPass ? R.drawable.ic_m_eye_off : R.drawable.ic_m_eye);
        });
        field.addView(eye, new LinearLayout.LayoutParams(dp(40), dp(40)));
        box.addView(field);
        if (error != null) {
            TextView er = Tile.text(ctx, error, 12, 0xFFE5484D, false);
            er.setPadding(dp(6), dp(6), 0, 0);
            box.addView(er);
        }
        TextView go = Tile.text(ctx, ctx.getString(R.string.cc_connect), 15, Cc.ON_FG, true);
        go.setGravity(Gravity.CENTER);
        GradientDrawable gg = new GradientDrawable();
        gg.setCornerRadius(dp(22));
        gg.setColor(Cc.ON);
        go.setBackground(new RippleDrawable(ColorStateList.valueOf(Cc.RIPPLE), gg, null));
        go.setClickable(true);
        go.setOnClickListener(v -> join(key, sec));
        LinearLayout.LayoutParams gl = new LinearLayout.LayoutParams(-1, dp(44));
        gl.topMargin = dp(8);
        box.addView(go, gl);
        pass = e;
        e.post(() -> {
            e.requestFocus();
            InputMethodManager im = ctx.getSystemService(InputMethodManager.class);
            if (im != null) im.showSoftInput(e, InputMethodManager.SHOW_IMPLICIT);
            liftCard();
        });
        return box;
    }

    private void applyPassType(EditText e) {
        e.setInputType(InputType.TYPE_CLASS_TEXT | (showPass ? InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                : InputType.TYPE_TEXT_VARIATION_PASSWORD));
    }

    /** Papan kekunci muncul: naikkan kad ke atas supaya kotak tidak tertutup. */
    private void liftCard() {
        int[] at = new int[2];
        card.getLocationInWindow(at);
        int target = dp(56);
        float base = at[1] - card.getTranslationY();
        if (base > target) card.animate().translationY(target - base).setDuration(200).start();
    }

    private void hideIme() {
        try {
            InputMethodManager im = ctx.getSystemService(InputMethodManager.class);
            if (im != null) im.hideSoftInputFromWindow(card.getWindowToken(), 0);
        } catch (Exception ignored) { }
        card.animate().translationY(0).setDuration(200).start();
    }

    private void join(String key, String sec) {
        EditText e = pass;
        if (e == null) return;
        String p = e.getText().toString();
        boolean bad = ("psk".equals(sec) || "sae".equals(sec)) ? p.length() < 8 || p.length() > 64 : p.isEmpty();
        if (bad) {
            error = ctx.getString(R.string.cc_password_short);
            e.clearFocus();
            render();
            return;
        }
        error = null;
        busy = key;
        busySince = SystemClock.uptimeMillis();
        // hanya servis sistem (pakej "android", pemegang NETWORK_SETTINGS) boleh menerima siaran ini
        Intent j = new Intent(JOIN).setPackage("android").putExtra("key", key).putExtra("pass", p);
        try {
            ctx.sendBroadcast(j, "android.permission.NETWORK_SETTINGS");
        } catch (Exception ex) {
            Log.w(Cc.TAG, "sertai wifi gagal dihantar");
            busy = null;
            error = ctx.getString(R.string.cc_failed);
        }
        Log.i(Cc.TAG, "wifi sertai rangkaian baharu");
        e.setText("");
        e.clearFocus();
        hideIme();
        askKey = null;
        render();
        timeout(key);
    }

    private void timeout(String key) {
        sheet.postDelayed(() -> {
            if (cc.listIs(this) && key.equals(busy)) {
                busy = null;
                error = ctx.getString(R.string.cc_failed);
                android.widget.Toast.makeText(ctx, R.string.cc_failed, android.widget.Toast.LENGTH_SHORT).show();
                render();
            }
        }, 30000);
    }

    // ------------------------------------------------------------------ Bluetooth

    private void renderBt(Intent i, String[] names, String[] keys, boolean[] conn, int n) {
        boolean[] bonded = i.getBooleanArrayExtra("bonded"), bonding = i.getBooleanArrayExtra("bonding");
        int[] bat = i.getIntArrayExtra("battery");
        String[] type = i.getStringArrayExtra("type");
        boolean mine = false, other = false;
        for (int k = 0; k < n; k++) {
            final boolean c = at(conn, k), b = at(bonded, k);
            boolean bg = at(bonding, k);
            final String key = keys[k];
            if (b && !mine) { mine = true; list.addView(section(R.string.cc_my_devices)); }
            if (!b && !other) { other = true; list.addView(section(R.string.cc_other_devices)); }
            if (key.equals(busy) && (c || (busyWasPair && b && !bg))) busy = null;
            String sub;
            if (bg || (key.equals(busy) && busyWasPair)) sub = ctx.getString(R.string.cc_pairing);
            else if (key.equals(busy)) sub = ctx.getString(R.string.cc_connecting);
            else if (c) {
                int bt = bat != null && k < bat.length ? bat[k] : -1;
                sub = bt >= 0 ? ctx.getString(R.string.cc_connected_battery, bt) : ctx.getString(R.string.cc_connected);
            } else sub = b ? ctx.getString(R.string.cc_not_connected) : null;
            String t = type != null && k < type.length ? type[k] : "other";
            list.addView(row(icon(t), false, names[k], sub, c, false, v -> btTap(key, b, c)));
        }
        if (!other && i.getBooleanExtra("scanning", false)) {
            list.addView(section(R.string.cc_other_devices));
            TextView s = Tile.text(ctx, ctx.getString(R.string.cc_searching), 13, Cc.DIM, false);
            s.setPadding(dp(14), dp(6), dp(14), dp(12));
            list.addView(s);
        }
    }

    private void btTap(String key, boolean bonded, boolean connected) {
        if (busy != null) return;
        String act = !bonded ? "bpair" : connected ? "bdisc" : "bconn";
        if (!connected) {
            busy = key;
            busySince = SystemClock.uptimeMillis();
            busyWasPair = !bonded;
        }
        cc.reqRaw(act, key + ":" + SystemClock.uptimeMillis());
        Log.i(Cc.TAG, "bluetooth " + act);
        render();
        if (busy != null) timeout(key);
    }

    private static int icon(String type) {
        switch (type) {
            case "audio": return R.drawable.ic_m_headphones;
            case "phone": return R.drawable.ic_m_phone;
            case "computer": return R.drawable.ic_m_laptop;
            case "input": return R.drawable.ic_m_keyboard;
            case "watch": return R.drawable.ic_m_watch;
            default: return R.drawable.ic_m_bluetooth;
        }
    }


    // ------------------------------------------------------------------ DNS

    private boolean askHost;

    /** Senarai mod: Mati, Automatik, pratetap, hostname tersuai. Ditulis terus ke Private DNS. */
    private void renderDns() {
        spin.set(false, Cc.DIM);
        long[][] d = Dns.days(ctx, 1);
        long blocked = d[0][1];
        state.setText(d[0][0] == 0 ? ctx.getString(R.string.dns_stat_nodata)
                : ctx.getString(R.string.cc_dns_today, blocked, android.text.format.Formatter.formatShortFileSize(ctx, blocked * Dns.KB_PER_BLOCK * 1024L)));
        if (pass != null && pass.hasFocus() && askHost) return;
        list.removeAllViews();
        pass = null;
        String mode = Dns.mode(ctx), host = Dns.host(ctx), custom = Dns.custom(ctx);
        boolean hn = "hostname".equals(mode);
        list.addView(row(R.drawable.ic_m_close, true, ctx.getString(R.string.state_off),
                ctx.getString(R.string.dns_off_sub), "off".equals(mode), false, v -> dnsSet("off", null)));
        list.addView(row(R.drawable.ic_m_refresh, true, ctx.getString(R.string.dns_auto),
                ctx.getString(R.string.dns_auto_sub), !hn && !"off".equals(mode), false, v -> dnsSet("opportunistic", null)));
        list.addView(section(R.string.dns_servers));
        for (int k = 0; k < Dns.HOSTS.length; k++) {
            String h = Dns.HOSTS[k];
            list.addView(row(R.drawable.ic_m_shield, false, ctx.getString(Dns.NAMES[k]), ctx.getString(Dns.DESCS[k]),
                    hn && h.equals(host), false, v -> dnsSet("hostname", h)));
        }
        list.addView(row(R.drawable.ic_m_edit, false, custom != null ? custom : ctx.getString(R.string.dns_custom),
                custom != null ? ctx.getString(R.string.dns_custom) : ctx.getString(R.string.dns_custom_sub),
                custom != null, false, v -> { askHost = !askHost; error = null; renderDns(); }));
        if (askHost) list.addView(hostRow(custom));
    }

    private void dnsSet(String mode, String host) {
        try {
            if (host != null) Dns.setHost(ctx, host); else Dns.setMode(ctx, mode);
            Log.i(Cc.TAG, "dns: " + mode + (host != null ? " " + host : ""));
        } catch (Exception e) {
            Log.w(Cc.TAG, "dns gagal ditukar", e);
            error = ctx.getString(R.string.cc_failed);
        }
        askHost = false;
        hideIme();
        renderDns();
        cc.refreshSoon();
    }

    /** Kotak hostname tersuai dalam baris. */
    private View hostRow(String cur) {
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(14), 0, dp(14), dp(10));
        GradientDrawable fg = new GradientDrawable();
        fg.setCornerRadius(dp(16));
        fg.setColor(Cc.OFF);
        if (error != null) fg.setStroke(dp(1.5f), 0xFFE5484D);
        EditText e = new EditText(ctx);
        e.setBackground(fg);
        e.setPadding(dp(14), 0, dp(14), 0);
        e.setTextColor(Cc.FG);
        e.setHintTextColor(Cc.DIM);
        e.setTextSize(15);
        e.setHint("dns.example.com");
        e.setSingleLine(true);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        e.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        if (cur != null) { e.setText(cur); e.setSelection(cur.length()); }
        e.setOnEditorActionListener((v, a, ev) -> {
            if (a == EditorInfo.IME_ACTION_DONE || (ev != null && ev.getKeyCode() == KeyEvent.KEYCODE_ENTER)) { saveHost(e); return true; }
            return false;
        });
        box.addView(e, new LinearLayout.LayoutParams(-1, dp(48)));
        if (error != null) {
            TextView er = Tile.text(ctx, error, 12, 0xFFE5484D, false);
            er.setPadding(dp(6), dp(6), 0, 0);
            box.addView(er);
        }
        TextView go = Tile.text(ctx, ctx.getString(R.string.cc_dns_use), 15, Cc.ON_FG, true);
        go.setGravity(Gravity.CENTER);
        GradientDrawable gg = new GradientDrawable();
        gg.setCornerRadius(dp(22));
        gg.setColor(Cc.ON);
        go.setBackground(new RippleDrawable(ColorStateList.valueOf(Cc.RIPPLE), gg, null));
        go.setClickable(true);
        go.setOnClickListener(v -> saveHost(e));
        LinearLayout.LayoutParams gl = new LinearLayout.LayoutParams(-1, dp(44));
        gl.topMargin = dp(8);
        box.addView(go, gl);
        pass = e;
        e.post(() -> {
            e.requestFocus();
            InputMethodManager im = ctx.getSystemService(InputMethodManager.class);
            if (im != null) im.showSoftInput(e, InputMethodManager.SHOW_IMPLICIT);
            liftCard();
        });
        return box;
    }

    private void saveHost(EditText e) {
        String h = e.getText().toString().trim().toLowerCase(java.util.Locale.ROOT);
        if (!Dns.validHost(h)) {
            error = ctx.getString(R.string.dns_invalid, h);
            e.clearFocus();
            renderDns();
            return;
        }
        error = null;
        dnsSet("hostname", h);
    }

    // ------------------------------------------------------------------ binaan baris

    private static boolean at(boolean[] a, int k) { return a != null && k < a.length && a[k]; }

    private View section(int label) {
        TextView t = Tile.text(ctx, ctx.getString(label).toUpperCase(java.util.Locale.ROOT), 11, Cc.DIM, true);
        t.setLetterSpacing(0.06f);
        t.setPadding(dp(14), dp(12), dp(14), dp(4));
        return t;
    }

    private View row(int icon, boolean weak, String name, String sub, boolean connected, boolean lock, View.OnClickListener tap) {
        LinearLayout r = new LinearLayout(ctx);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(14), dp(10), dp(14), dp(10));
        r.setMinimumHeight(dp(52));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0);
        bg.setCornerRadius(dp(18));
        r.setBackground(new RippleDrawable(ColorStateList.valueOf(Cc.RIPPLE), bg, bg));
        ImageView ck = Tile.icon(ctx, R.drawable.ic_m_check, Cc.ACCENT, dp(18));
        ck.setVisibility(connected ? View.VISIBLE : View.INVISIBLE);
        r.addView(ck);
        LinearLayout.LayoutParams il = new LinearLayout.LayoutParams(dp(22), dp(22));
        il.leftMargin = dp(10);
        r.addView(Tile.icon(ctx, icon, weak ? Cc.DIM : Cc.FG, dp(22)), il);
        LinearLayout col = new LinearLayout(ctx);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView t = Tile.text(ctx, name, 15, Cc.FG, false);
        t.setSingleLine(false);
        t.setMaxLines(2);
        col.addView(t);
        if (sub != null) col.addView(Tile.text(ctx, sub, 12, Cc.DIM, false));
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(0, -2, 1);
        cl.leftMargin = dp(12);
        r.addView(col, cl);
        if (lock) r.addView(Tile.icon(ctx, R.drawable.ic_m_lock, Cc.DIM, dp(16)));
        r.setClickable(true);
        r.setContentDescription(sub == null ? name : name + ", " + sub);
        r.setOnClickListener(tap);
        return r;
    }
}
