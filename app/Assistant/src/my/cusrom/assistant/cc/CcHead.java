package my.cusrom.assistant.cc;

import android.app.AlarmManager;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.BatteryManager;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import my.cusrom.assistant.R;

/**
 * Kepala Pusat Kawalan gaya iOS: pil privasi (app yang guna kamera / mikrofon / lokasi; dalam potret ia
 * mengambil tempat nama operator selagi app itu aktif), baris
 * status (isyarat dan operator setiap SIM, VPN, ikon lokasi / penggera / kunci putaran / Jangan
 * Ganggu, bateri) dan toast ringkas yang menggantikan baris status sekejap bila jubin ditukar.
 * Data SIM dan privasi datang dari servis sistem (Cc.onStatus); selebihnya dibaca di sini.
 */
final class CcHead {
    private static final int C_CAM = 0xFF34C759, C_MIC = 0xFFFF9F0A, C_LOC = 0xFF0A84FF;

    private final Cc cc;
    private final Context ctx;
    final LinearLayout pill;
    final FrameLayout status;
    private final LinearLayout row, icons, simCol;
    private final FrameLayout slot;
    private final TextView sim1, sim2, vpn, batTxt, toast, pillTxt;
    private final LinearLayout pillDots;
    private final Bars bars;
    private final Battery bat;
    private final ImageView icLoc, icAlarm, icRot, icDnd;
    private String pillPkg, lastLog = "";
    private String[] shownPriv;
    private final boolean land;
    private boolean toasting;
    private final Runnable untoast = this::endToast;

    // dari servis sistem (null = belum ada jawapan)
    String[] simName, simNet, priv;
    int[] simLvl;
    boolean[] simSvc;

    CcHead(Cc cc, boolean land) {
        this.cc = cc;
        this.land = land;
        ctx = cc.ctx;

        pill = new LinearLayout(ctx);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(dp(9), 0, dp(11), 0);
        GradientDrawable pg = new GradientDrawable();
        pg.setColor(Cc.OFF);
        pg.setCornerRadius(dp(13));
        pill.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(Cc.RIPPLE), pg, null));
        pillDots = new LinearLayout(ctx);
        pill.addView(pillDots);
        pillTxt = Tile.text(ctx, "", 12, Cc.FG, true);
        pillTxt.setSingleLine(true);
        pillTxt.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams ptl = new LinearLayout.LayoutParams(-2, -2);
        ptl.leftMargin = dp(6);
        pill.addView(pillTxt, ptl);
        pill.setClickable(true);
        pill.setOnClickListener(v -> openPill());
        pill.setVisibility(View.GONE);

        status = new FrameLayout(ctx);
        row = new LinearLayout(ctx);
        row.setGravity(Gravity.CENTER_VERTICAL);

        simCol = new LinearLayout(ctx);
        simCol.setOrientation(LinearLayout.VERTICAL);
        LinearLayout l1 = new LinearLayout(ctx);
        l1.setGravity(Gravity.CENTER_VERTICAL);
        bars = new Bars(ctx);
        l1.addView(bars, new LinearLayout.LayoutParams(dp(16), dp(11)));
        sim1 = Tile.text(ctx, "", 13, Cc.FG, true);
        sim1.setSingleLine(true);
        sim1.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams s1 = new LinearLayout.LayoutParams(-2, -2);
        s1.leftMargin = dp(5);
        l1.addView(sim1, s1);
        vpn = Tile.text(ctx, "VPN", 9, Cc.FG, true);
        vpn.setPadding(dp(3), 0, dp(3), 0);
        GradientDrawable vg = new GradientDrawable();
        vg.setStroke(Math.max(1, dp(1)), Cc.FG);
        vg.setCornerRadius(dp(4));
        vpn.setBackground(vg);
        LinearLayout.LayoutParams vl = new LinearLayout.LayoutParams(-2, -2);
        vl.leftMargin = dp(5);
        l1.addView(vpn, vl);
        simCol.addView(l1);
        sim2 = Tile.text(ctx, "", 11, Cc.DIM, false);
        sim2.setSingleLine(true);
        sim2.setEllipsize(TextUtils.TruncateAt.END);
        simCol.addView(sim2);
        row.addView(simCol, new LinearLayout.LayoutParams(0, -2, 1));
        slot = new FrameLayout(ctx);
        slot.setVisibility(View.GONE);
        if (!land) {
            slot.addView(pill, new FrameLayout.LayoutParams(-2, dp(26), Gravity.CENTER_VERTICAL | Gravity.START));
            row.addView(slot, new LinearLayout.LayoutParams(0, -2, 1));
        }

        icons = new LinearLayout(ctx);
        icons.setGravity(Gravity.CENTER_VERTICAL);
        icLoc = icon(R.drawable.ic_m_location);
        icAlarm = icon(R.drawable.ic_m_alarm);
        icRot = icon(R.drawable.ic_m_rotate_lock);
        icDnd = icon(R.drawable.ic_m_moon);
        // Peratus dilukis di dalam ikon (gaya Android 17); teks berasingan tidak dipaparkan.
        batTxt = Tile.text(ctx, "", 13, Cc.FG, true);
        bat = new Battery(ctx);
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(Battery.widthFor(dp(13)), dp(13));
        bl.leftMargin = dp(6);
        icons.addView(bat, bl);
        row.addView(icons);
        status.addView(row, new FrameLayout.LayoutParams(-1, -1));

        toast = Tile.text(ctx, "", 14, Cc.FG, true);
        toast.setGravity(Gravity.CENTER);
        toast.setSingleLine(true);
        toast.setEllipsize(TextUtils.TruncateAt.END);
        toast.setAlpha(0f);
        status.addView(toast, new FrameLayout.LayoutParams(-1, -1));
        status.setPadding(land ? dp(10) : dp(6), 0, land ? dp(6) : dp(6), 0);
    }

    private int dp(float v) { return Cc.dp(ctx, v); }

    private ImageView icon(int res) {
        ImageView iv = Tile.icon(ctx, res, Cc.FG, dp(14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(14), dp(14));
        lp.leftMargin = dp(6);
        icons.addView(iv, lp);
        iv.setVisibility(View.GONE);
        return iv;
    }

    void clear() {
        shownPriv = new String[0];   // paksa bina semula selepas jawapan seterusnya
        simName = simNet = priv = null;
        simLvl = null;
        simSvc = null;
    }

    /** Toast di tempat baris status: "Wi-Fi: Hidup" selama 1.5 s. */
    void toast(String s) {
        toast.setText(s);
        cc.h.removeCallbacks(untoast);
        if (!toasting) {
            toasting = true;
            row.animate().cancel();
            toast.animate().cancel();
            row.animate().alpha(0f).translationY(-dp(6)).setDuration(160).start();
            toast.setTranslationY(dp(6));
            toast.animate().alpha(1f).translationY(0f).setDuration(200).start();
        }
        cc.h.postDelayed(untoast, 1500);
    }

    private void endToast() {
        toasting = false;
        toast.animate().alpha(0f).translationY(-dp(6)).setDuration(160).start();
        row.setTranslationY(dp(6));
        row.animate().alpha(1f).translationY(0f).setDuration(220).start();
    }

    void stop() { cc.h.removeCallbacks(untoast); }

    /** Segar semula setiap saat (dan bila status servis tiba). */
    void update() {
        try { updateSim(); } catch (Throwable t) { Log.w(Cc.TAG, "kepala sim", t); }
        try { updateIcons(); } catch (Throwable t) { Log.w(Cc.TAG, "kepala ikon", t); }
        try { updatePill(); } catch (Throwable t) { Log.w(Cc.TAG, "kepala privasi", t); }
    }

    private void updateSim() {
        boolean air = Settings.Global.getInt(ctx.getContentResolver(), Settings.Global.AIRPLANE_MODE_ON, 0) == 1;
        String l1, l2 = null;
        int lvl = 0;
        boolean barsOn = false;
        if (air) {
            l1 = ctx.getString(R.string.cc_airplane_on);
        } else if (simName == null) {
            l1 = "";   // belum ada jawapan servis: kosong, bukan "Tiada SIM"
        } else if (simName.length == 0) {
            l1 = ctx.getString(R.string.cc_no_sim);
        } else {
            l1 = simLine(0);
            lvl = simLvl != null && simLvl.length > 0 ? simLvl[0] : 0;
            barsOn = true;
            if (simName.length > 1) l2 = ctx.getString(R.string.cc_sim2, simLine(1));
        }
        sim1.setText(l1);
        bars.setVisibility(barsOn ? View.VISIBLE : View.GONE);
        bars.set(lvl);
        sim2.setText(l2 == null ? "" : l2);
        sim2.setVisibility(l2 == null ? View.GONE : View.VISIBLE);
        vpn.setVisibility(vpnOn() ? View.VISIBLE : View.GONE);
        String log = l1 + "|" + l2;
        if (!log.equals(lastLog)) { lastLog = log; Log.i(Cc.TAG, "kepala: " + log.replace('\n', ' ')); }
    }

    private String simLine(int i) {
        String n = simName[i] == null || simName[i].isEmpty() ? "SIM " + (i + 1) : simName[i];
        boolean svc = simSvc == null || simSvc.length <= i || simSvc[i];
        if (!svc) return n + " · " + ctx.getString(R.string.cc_no_service);
        String net = simNet != null && simNet.length > i ? simNet[i] : "";
        return net == null || net.isEmpty() ? n : n + " " + net;
    }

    private boolean vpnOn() {
        try {
            ConnectivityManager cm = ctx.getSystemService(ConnectivityManager.class);
            Network n = cm.getActiveNetwork();
            NetworkCapabilities c = n == null ? null : cm.getNetworkCapabilities(n);
            return c != null && c.hasTransport(NetworkCapabilities.TRANSPORT_VPN);
        } catch (Throwable t) { return false; }
    }

    private void updateIcons() {
        icLoc.setVisibility(uses('l') ? View.VISIBLE : View.GONE);
        AlarmManager am = ctx.getSystemService(AlarmManager.class);
        icAlarm.setVisibility(am != null && am.getNextAlarmClock() != null ? View.VISIBLE : View.GONE);
        boolean auto = Settings.System.getInt(ctx.getContentResolver(), Settings.System.ACCELEROMETER_ROTATION, 0) == 1;
        icRot.setVisibility(auto ? View.GONE : View.VISIBLE);
        NotificationManager nm = ctx.getSystemService(NotificationManager.class);
        icDnd.setVisibility(nm != null && nm.getCurrentInterruptionFilter() > NotificationManager.INTERRUPTION_FILTER_ALL
                ? View.VISIBLE : View.GONE);
        Intent b = ctx.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (b != null) {
            int lv = b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1), sc = b.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
            int pct = lv < 0 ? -1 : Math.round(lv * 100f / Math.max(1, sc));
            int st = b.getIntExtra(BatteryManager.EXTRA_STATUS, 0);
            boolean chg = st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL;
            batTxt.setText(pct < 0 ? "" : pct + "%");
            android.os.PowerManager pm = ctx.getSystemService(android.os.PowerManager.class);
            bat.set(pct, chg, pm != null && pm.isPowerSaveMode());
        }
    }

    private boolean uses(char k) {
        if (priv == null) return false;
        for (String p : priv) {
            int i = p.lastIndexOf('|');
            if (i >= 0 && p.indexOf(k, i) > 0) return true;
        }
        return false;
    }

    private void updatePill() {
        if (java.util.Arrays.equals(priv, shownPriv)) return;   // label & titik hanya dibina bila berubah
        shownPriv = priv == null ? null : priv.clone();
        if (priv == null || priv.length == 0) {
            if (pillPkg != null) Log.i(Cc.TAG, "privasi: tiada");
            pil(false);
            pillPkg = null;
            return;
        }
        String first = priv[0];
        int bar = first.lastIndexOf('|');
        String pkg = bar > 0 ? first.substring(0, bar) : first;
        String kinds = bar > 0 ? first.substring(bar + 1) : "";
        CharSequence name = pkg;
        try {
            android.content.pm.PackageManager pm = ctx.getPackageManager();
            name = pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0));
        } catch (Exception ignored) { }
        StringBuilder s = new StringBuilder(name);
        StringBuilder what = new StringBuilder();
        pillDots.removeAllViews();
        for (char k : new char[]{'c', 'm', 'l'}) {
            if (kinds.indexOf(k) < 0) continue;
            if (what.length() > 0) what.append(", ");
            what.append(ctx.getString(k == 'c' ? R.string.cc_s_cam : k == 'm' ? R.string.cc_s_mic : R.string.cc_s_loc));
            View d = new View(ctx);
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            g.setColor(k == 'c' ? C_CAM : k == 'm' ? C_MIC : C_LOC);
            d.setBackground(g);
            LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(dp(7), dp(7));
            if (pillDots.getChildCount() > 0) dl.leftMargin = dp(3);
            pillDots.addView(d, dl);
        }
        if (what.length() > 0) s.append(" · ").append(what);
        if (priv.length > 1) s.append("  +").append(priv.length - 1);
        s.append("  ›");
        pillTxt.setText(s);
        if (!pkg.equals(pillPkg)) Log.i(Cc.TAG, "privasi: " + pkg + " " + kinds + (priv.length > 1 ? " +" + (priv.length - 1) : ""));
        pillPkg = pkg;
        pil(true);
    }

    private void pil(boolean on) {
        pill.setVisibility(on ? View.VISIBLE : View.GONE);
        slot.setVisibility(on ? View.VISIBLE : View.GONE);
        simCol.setVisibility(on && !land ? View.GONE : View.VISIBLE);
    }

    private void openPill() {
        if (pillPkg == null || cc.panelEditing()) return;
        cc.launch(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                .setData(android.net.Uri.fromParts("package", pillPkg, null)));
    }

    /** Bar isyarat 4 batang. */
    static final class Bars extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private int level;

        Bars(Context c) { super(c); }

        void set(int l) {
            if (l != level) { level = l; invalidate(); }
        }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), gap = w * 0.08f, bw = (w - gap * 3) / 4f, rad = bw * 0.3f;
            for (int i = 0; i < 4; i++) {
                float bh = h * (0.4f + 0.2f * i);
                p.setColor(i < level ? Cc.FG : (Cc.FG & 0x00FFFFFF) | 0x50000000);
                r.set(i * (bw + gap), h - bh, i * (bw + gap) + bw, h);
                c.drawRoundRect(r, rad, rad, p);
            }
        }
    }

    /**
     * Ikon bateri Android 16 QPR2 / 17 (SystemUI UnifiedBattery): badan melintang 24x13 bucu 4,
     * isi ikut paras, peratus di dalam guna glif rasmi, atribusi (kilat bila mengecas, + bila jimat
     * bateri) di kanan bertindih 20% dengan potongan; tanpa atribusi, terminal kecil. Warna ikut
     * BatteryColors: hijau mengecas, merah <= 20%, kuning jimat bateri.
     */
    static final class Battery extends View {
        private static final float BODY_W = 24f, BODY_H = 13f, GLYPH_GAP = 0.8f;
        private static final android.graphics.Path CAP = BatteryGlyphs.parse(
                "M0.3333,-0.0037L0,-0.0037L0,6.0234L0.3333,6.0234C0.9777,6.0234 1.5,5.5011 1.5,4.8567L1.5,1.163C1.5,0.5187 0.9777,-0.0037 0.3333,-0.0037Z");
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint clear = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private int pct = -1;
        private boolean chg, saver;

        Battery(Context c) {
            super(c);
            clear.setStyle(Paint.Style.STROKE);
            clear.setStrokeWidth(2f);
            clear.setStrokeJoin(Paint.Join.ROUND);
            clear.setXfermode(new android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.CLEAR));
        }

        void set(int pc, boolean ch, boolean sv) {
            if (pc != pct || ch != chg || sv != saver) { pct = pc; chg = ch; saver = sv; invalidate(); }
        }

        /** Lebar keseluruhan (badan + atribusi/terminal) bagi tinggi h piksel. */
        static int widthFor(int h) {
            float s = h / BODY_H;
            return (int) Math.ceil((BODY_W + BatteryGlyphs.width(BatteryGlyphs.BOLT) * 0.8f) * s);
        }

        private static int alpha(int c, float a) { return (c & 0x00FFFFFF) | (Math.round(a * 255) << 24); }

        @Override protected void onDraw(Canvas c) {
            float s = getHeight() / BODY_H;
            // Tema: FG cerah = latar gelap (DarkTheme), FG gelap = LightTheme
            int fg = Cc.FG;
            boolean darkTheme = (0.299 * ((fg >> 16) & 0xFF) + 0.587 * ((fg >> 8) & 0xFF) + 0.114 * (fg & 0xFF)) > 128;
            int base = darkTheme ? 0xFFFFFFFF : 0xFF000000;
            boolean special = chg || saver || (pct >= 0 && pct <= 20);
            int fill = chg ? 0xFF18CC47 : saver ? 0xFFFFC917 : special ? 0xFFFF0E01 : base;
            boolean full = pct >= 100;
            boolean glyphs = pct >= 0;
            int bg;
            if (darkTheme) bg = alpha(0xFFFFFFFF, glyphs ? 0.55f : 0.45f);
            else bg = alpha(0xFF000000, !special && glyphs ? 0.55f : 0.20f);
            int glyph = !darkTheme && !special ? alpha(0xFFFFFFFF, 0.9f) : alpha(0xFF000000, 0.75f);
            int attr = chg ? BatteryGlyphs.BOLT : saver ? BatteryGlyphs.PLUS : -1;

            int layer = c.saveLayer(0, 0, getWidth(), getHeight(), null);
            c.scale(s, s);
            // badan
            p.setStyle(Paint.Style.FILL);
            r.set(0, 0, BODY_W, BODY_H);
            p.setColor(full ? fill : bg);
            c.drawRoundRect(r, 4f, 4f, p);
            if (!full && pct > 0) {
                c.save();
                c.clipRect(0, 0, (float) Math.ceil(pct / 100f * BODY_W), BODY_H);
                p.setColor(fill);
                c.drawRoundRect(r, 2f, 2f, p);
                c.restore();
            }
            // peratus di dalam
            if (glyphs) {
                String t = String.valueOf(Math.min(100, pct));
                float total = 0;
                for (int k = 0; k < t.length(); k++) total += BatteryGlyphs.width(t.charAt(k) - '0') + (k > 0 ? GLYPH_GAP : 0);
                float x = (BODY_W - total) / 2f;
                p.setColor(glyph);
                for (int k = 0; k < t.length(); k++) {
                    int g = t.charAt(k) - '0';
                    c.save();
                    c.translate(x, (BODY_H - BatteryGlyphs.height(g)) / 2f);
                    c.drawPath(BatteryGlyphs.path(g), p);
                    c.restore();
                    x += BatteryGlyphs.width(g) + GLYPH_GAP;
                }
            }
            if (attr >= 0) {
                // atribusi bertindih 20%, dengan potongan sekeliling (BlendMode.Clear)
                c.save();
                c.translate(BODY_W - 0.2f * BatteryGlyphs.width(attr), (BODY_H - BatteryGlyphs.height(attr)) / 2f);
                c.drawPath(BatteryGlyphs.path(attr), clear);
                p.setColor(base);
                c.drawPath(BatteryGlyphs.path(attr), p);
                c.restore();
            } else {
                // terminal: 1 unit selepas badan, tengah menegak
                c.save();
                c.translate(BODY_W + 1f, (BODY_H - 6.03f) / 2f);
                p.setColor(full ? fill : bg);
                c.drawPath(CAP, p);
                c.restore();
            }
            c.restoreToCount(layer);
        }
    }
}
