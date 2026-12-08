package my.cusrom.assistant.cc;

import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.provider.Settings;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import my.cusrom.assistant.R;

/**
 * Kad tekan lama Wi-Fi / Bluetooth (gaya iOS): senarai rangkaian tersimpan dalam julat atau peranti
 * berpasangan, ketik untuk sambung/putus, dan pautan ke Tetapan di bawah. Senarai disediakan oleh
 * servis sistem CusRom (Assistant tiada kebenaran lokasi/Bluetooth) dan dihantar balik melalui
 * siaran khusus kepada pakej ini.
 */
final class CcList {
    static final String ACTION = "my.cusrom.assistant.action.CC_LIST";

    final String kind;
    private final Cc cc;
    private final Context ctx;
    private final FrameLayout sheet;
    private final LinearLayout list;
    private final TextView state;
    private String nonce = "";
    private boolean got;
    private String busy;   // id/alamat yang sedang disambung

    CcList(Cc cc, FrameLayout sheet, String kind, View anchor) {
        this.cc = cc;
        this.ctx = cc.ctx;
        this.sheet = sheet;
        this.kind = kind;
        boolean wifi = "wifi".equals(kind);

        sheet.removeAllViews();
        sheet.setBackgroundColor((Cc.BG & 0x00FFFFFF) | 0x66000000);
        sheet.setClickable(true);
        sheet.setOnClickListener(v -> cc.closeSheet());

        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setClickable(true);
        GradientDrawable g = new GradientDrawable();
        g.setColor(Cc.SHEET);
        g.setCornerRadius(dp(30));
        card.setBackground(g);
        card.setClipToOutline(true);
        card.setElevation(dp(12));

        LinearLayout head = new LinearLayout(ctx);
        head.setOrientation(LinearLayout.VERTICAL);
        head.setPadding(dp(22), dp(18), dp(22), dp(8));
        head.addView(Tile.text(ctx, ctx.getString(wifi ? R.string.cc_t_wifi : R.string.cc_t_bt), 17, Cc.FG, true));
        state = Tile.text(ctx, ctx.getString(R.string.cc_list_loading), 13, Cc.DIM, false);
        state.setSingleLine(false);
        head.addView(state);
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
        TextView settings = Tile.text(ctx, ctx.getString(wifi ? R.string.cc_wifi_settings : R.string.cc_bt_settings), 15, Cc.FG, false);
        settings.setGravity(Gravity.CENTER_VERTICAL);
        settings.setPadding(dp(22), 0, dp(22), 0);
        settings.setClickable(true);
        settings.setBackground(new RippleDrawable(ColorStateList.valueOf(Cc.RIPPLE), null, null));
        settings.setOnClickListener(v -> openSettings());
        card.addView(settings, new LinearLayout.LayoutParams(-1, dp(56)));

        // letak kad pada jubin yang ditekan (atas kiri sejajar), dihadkan dalam skrin
        int sw = cc.rootWidth(), sh = cc.rootHeight();
        int w = Math.min(sw - dp(32), dp(320));
        int[] at = new int[2];
        int ax = dp(16), ay = sh / 4;
        if (anchor != null && anchor.isAttachedToWindow()) {
            anchor.getLocationInWindow(at);
            ax = at[0] + anchor.getWidth() / 2 < sw / 2 ? at[0] : at[0] + anchor.getWidth() - w;
            ay = at[1];
        }
        ax = Math.max(dp(16), Math.min(ax, sw - w - dp(16)));
        int maxH = Math.min(dp(440), sh - dp(48));
        ay = Math.max(dp(24), Math.min(ay, sh - maxH - dp(24)));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(w, -2, Gravity.TOP | Gravity.START);
        lp.leftMargin = ax;
        lp.topMargin = ay;
        sheet.addView(card, lp);
        card.post(() -> {
            if (card.getHeight() > maxH) {
                android.view.ViewGroup.LayoutParams p = card.getLayoutParams();
                p.height = maxH;
                card.setLayoutParams(p);
            }
        });
        sheet.setVisibility(View.VISIBLE);
        card.setPivotX(anchor != null && ax + w / 2 > sw / 2 ? w : 0);
        card.setPivotY(0);
        card.setScaleX(0.85f);
        card.setScaleY(0.85f);
        card.setAlpha(0f);
        card.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(220)
                .setInterpolator(new PathInterpolator(0.22f, 1f, 0.36f, 1f)).start();
        request();
        // servis sistem tidak menjawab (build lama / ralat): kembali ke Tetapan seperti dahulu
        sheet.postDelayed(() -> {
            if (!got && cc.listIs(this)) {
                Log.w(Cc.TAG, "senarai " + kind + " tiada jawapan, buka tetapan");
                openSettings();
            }
        }, 2000);
    }

    private int dp(float v) { return Cc.dp(ctx, v); }

    private void request() {
        nonce = Long.toString(android.os.SystemClock.uptimeMillis());
        cc.reqRaw("wifi".equals(kind) ? "wlist" : "blist", "1:" + nonce);
    }

    private void openSettings() {
        cc.launch(new Intent("wifi".equals(kind) ? Settings.ACTION_WIFI_SETTINGS : Settings.ACTION_BLUETOOTH_SETTINGS));
    }

    /** Jawapan servis sistem. */
    private boolean lastOk;

    void onList(Intent i) {
        got = true;
        lastOk = false;
        boolean on = i.getBooleanExtra("on", false);
        String[] names = i.getStringArrayExtra("name");
        boolean[] conn = i.getBooleanArrayExtra("connected");
        list.removeAllViews();
        boolean wifi = "wifi".equals(kind);
        if (!on) {
            state.setText(wifi ? R.string.cc_wifi_off : R.string.cc_bt_off);
            return;
        }
        int n = names == null ? 0 : names.length;
        if (n == 0) {
            state.setText(wifi ? R.string.cc_wifi_none : R.string.cc_bt_none);
            return;
        }
        state.setText(wifi ? R.string.cc_wifi_known : R.string.cc_bt_known);
        int[] ids = i.getIntArrayExtra("id");
        int[] lvl = i.getIntArrayExtra("level");
        boolean[] sec = i.getBooleanArrayExtra("secure");
        String[] addr = i.getStringArrayExtra("addr");
        for (int k = 0; k < n; k++) {
            boolean c = conn != null && k < conn.length && conn[k];
            String key = wifi ? (ids != null && k < ids.length ? Integer.toString(ids[k]) : null)
                    : (addr != null && k < addr.length ? addr[k] : null);
            if (key == null) continue;
            if (busy != null && busy.equals(key) && c) { busy = null; lastOk = true; }
            String sub;
            if (busy != null && busy.equals(key)) sub = ctx.getString(R.string.cc_connecting);
            else if (wifi) sub = c ? ctx.getString(R.string.cc_connected) : null;
            else sub = ctx.getString(c ? R.string.cc_connected : R.string.cc_not_connected);
            boolean weak = wifi && lvl != null && k < lvl.length && lvl[k] <= 1;
            boolean lock = wifi && sec != null && k < sec.length && sec[k];
            list.addView(row(wifi ? R.drawable.ic_m_wifi : R.drawable.ic_m_bluetooth, weak, names[k], sub, c, lock, key));
        }
    }

    private View row(int icon, boolean weak, String name, String sub, boolean connected, boolean lock, String key) {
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
        r.setContentDescription(name);
        r.setOnClickListener(v -> tap(key, connected));
        return r;
    }

    private void tap(String key, boolean connected) {
        boolean wifi = "wifi".equals(kind);
        if (wifi && connected) return;
        busy = connected ? null : key;
        cc.reqRaw(wifi ? "wconn" : (connected ? "bdisc" : "bconn"), key + ":" + android.os.SystemClock.uptimeMillis());
        Log.i(Cc.TAG, (wifi ? "wifi" : "bluetooth") + (connected ? " putus" : " sambung"));
        // segarkan senarai beberapa kali sementara sambungan berlaku
        for (int d : new int[]{1500, 4000, 8000}) sheet.postDelayed(() -> { if (cc.listIs(this)) request(); }, d);
        // masih belum bersambung selepas ~9 s: beritahu dan hentikan "Menyambung…"
        final String want = busy;
        if (want != null) sheet.postDelayed(() -> {
            if (cc.listIs(this) && want.equals(busy)) {
                busy = null;
                android.widget.Toast.makeText(ctx, R.string.cc_failed, android.widget.Toast.LENGTH_SHORT).show();
                request();
            }
        }, 9500);
    }
}
