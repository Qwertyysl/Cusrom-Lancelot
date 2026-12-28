package my.cusrom.browser;

import android.app.Dialog;
import android.content.Context;
import android.content.res.Configuration;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import my.cusrom.glass.GlassKit;

/** Palet Material 3 dari warna dinamik sistem (ikut wallpaper + terang/gelap) dan pembantu UI. */
final class Pal {
    boolean dark;
    int bg, sc, sch, schh, on, onv, outline, pri, onPri, pc, onPc, orange;
    /** Hijau perisai (bekas + teks) dan tertiari (penjejak). */
    int green, greenC, onGreenC, ter;
    /** Kertas dinding kabur (tema kaca); null = tema legap. sc, sch dan schh lut cahaya bila ada. */
    android.graphics.Bitmap wall;

    static Pal of(Context c) {
        Pal p = new Pal();
        p.dark = (c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        if (!p.dark) {
            p.bg = col(c, android.R.color.system_neutral1_10);
            p.sc = col(c, android.R.color.system_neutral2_50);
            p.sch = col(c, android.R.color.system_neutral2_100);
            p.schh = col(c, android.R.color.system_neutral2_200);
            p.on = col(c, android.R.color.system_neutral1_900);
            p.onv = col(c, android.R.color.system_neutral2_700);
            p.outline = col(c, android.R.color.system_neutral2_400);
            p.pri = col(c, android.R.color.system_accent1_600);
            p.onPri = col(c, android.R.color.system_accent1_0);
            p.pc = col(c, android.R.color.system_accent1_100);
            p.onPc = col(c, android.R.color.system_accent1_900);
            p.orange = 0xFFC25E00;
            p.green = 0xFF2A6A2B;
            p.greenC = 0xFFB7F0B1;
            p.onGreenC = 0xFF002204;
            p.ter = col(c, android.R.color.system_accent3_600);
        } else {
            p.bg = col(c, android.R.color.system_neutral1_900);
            p.sc = col(c, android.R.color.system_neutral1_800);
            p.sch = col(c, android.R.color.system_neutral2_800);
            p.schh = col(c, android.R.color.system_neutral2_700);
            p.on = col(c, android.R.color.system_neutral1_100);
            p.onv = col(c, android.R.color.system_neutral2_200);
            p.outline = col(c, android.R.color.system_neutral2_500);
            p.pri = col(c, android.R.color.system_accent1_200);
            p.onPri = col(c, android.R.color.system_accent1_800);
            p.pc = col(c, android.R.color.system_accent1_700);
            p.onPc = col(c, android.R.color.system_accent1_100);
            p.orange = 0xFFFFA54A;
            p.green = 0xFF9DD49A;
            p.greenC = 0xFF1F4D22;
            p.onGreenC = 0xFFB7F0B1;
            p.ter = col(c, android.R.color.system_accent3_200);
        }
        p.wall = GlassKit.wall(c, p.bg, p.dark);
        if (p.wall != null) {
            p.sc = GlassKit.card(p.dark);
            p.sch = GlassKit.cardHi(p.dark);
            p.schh = p.dark ? 0x38FFFFFF : 0xA6FFFFFF;
        }
        return p;
    }

    private static int col(Context c, int id) { return c.getColor(id); }

    static int dp(Context c, float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, c.getResources().getDisplayMetrics());
    }

    static boolean land(Context c) {
        return c.getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
    }

    static Typeface medium() { return Typeface.create(Typeface.DEFAULT, 500, false); }

    /** Latar halaman atau lapisan penuh. */
    void fill(View v) { if (wall != null) v.setBackground(new GlassKit.Backdrop(wall)); else v.setBackgroundColor(bg); }

    /** Latar popup dan helaian: kaca di atas lapisan malap, atau warna `solid`. */
    private Drawable surface(int solid, float top, float bottom) {
        if (wall != null) return GlassKit.sheet(wall, dark, top, bottom);
        GradientDrawable g = new GradientDrawable();
        g.setColor(solid);
        g.setCornerRadii(new float[]{top, top, top, top, bottom, bottom, bottom, bottom});
        return g;
    }

    /** Bentuk berwarna; warna lut cahaya mendapat tepi kaca. */
    static GradientDrawable shape(Context c, int color) {
        int a = color >>> 24;
        GradientDrawable g = a > 0 && a < 0xF0 ? new GlassKit.Pane((c.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES) : new GradientDrawable();
        g.setColor(color);
        return g;
    }

    static GradientDrawable round(Context c, int color, float r) {
        GradientDrawable g = shape(c, color);
        g.setCornerRadius(dp(c, r));
        return g;
    }

    static GradientDrawable stroke(Context c, int color, int line, float r) {
        GradientDrawable g = round(c, color, r);
        g.setStroke(dp(c, 1), line);
        return g;
    }

    /** Latar dengan riak tekan. */
    Drawable press(Context c, int color, float r) {
        GradientDrawable mask = round(c, Color.WHITE, r);
        return new RippleDrawable(ColorStateList.valueOf((on & 0x00FFFFFF) | 0x22000000),
                color == 0 ? null : round(c, color, r), mask);
    }

    TextView text(Context c, CharSequence s, float sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(medium());
        return t;
    }

    ImageView icon(Context c, int res, int tint, int sizeDp) {
        ImageView v = new ImageView(c);
        v.setImageResource(res);
        v.setImageTintList(ColorStateList.valueOf(tint));
        // CENTER_INSIDE: ikon 24 dp dalam kotak lebih kecil dikecilkan, bukan melimpah keluar kotak
        v.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(c, sizeDp), dp(c, sizeDp)));
        return v;
    }

    /** Suis M3 (Switch sistem diwarnakan). */
    Switch sw(Context c, boolean on) {
        Switch s = new Switch(c);
        s.setChecked(on);
        int[][] st = {{android.R.attr.state_checked}, {}};
        s.setThumbTintList(new ColorStateList(st, new int[]{onPri, outline}));
        s.setTrackTintList(new ColorStateList(st, new int[]{pri, schh}));
        return s;
    }

    /** Baris senarai: tajuk + keterangan + kawalan di kanan. */
    LinearLayout row(Context c, String title, String sub, View end) {
        LinearLayout r = new LinearLayout(c);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(c, 2), dp(c, 9), dp(c, 2), dp(c, 9));
        r.setMinimumHeight(dp(c, 52));
        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(text(c, title, 15, on, false));
        if (sub != null) {
            TextView s = text(c, sub, 12.5f, onv, false);
            s.setTag("sub");
            col.addView(s);
        }
        r.addView(col, new LinearLayout.LayoutParams(0, -2, 1));
        if (end != null) r.addView(end);
        return r;
    }

    /** Baris senarai dengan ikon di kiri. */
    LinearLayout row(Context c, int icon, String title, String sub, View end) {
        LinearLayout r = row(c, title, sub, end);
        ImageView i = icon(c, icon, onv, 24);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(c, 24), dp(c, 24));
        lp.rightMargin = dp(c, 16);
        r.addView(i, 0, lp);
        return r;
    }

    /** Butang ikon bulat (tonal jika bg != 0). */
    ImageView iconBtn(Context c, int res, String desc, int bg, int tint, int sizeDp) {
        ImageView v = icon(c, res, tint, sizeDp);
        v.setBackground(press(c, bg, sizeDp / 2f));
        v.setContentDescription(desc);
        return v;
    }

    /** Tajuk besar halaman penuh (M3 large top app bar). */
    TextView largeTitle(Context c, String s) {
        TextView t = text(c, s, land(c) ? 24 : 28, on, false);
        t.setPadding(dp(c, 20), dp(c, land(c) ? 0 : 8), dp(c, 20), dp(c, land(c) ? 6 : 14));
        return t;
    }

    /** Bar atas halaman: kembali + tindakan di kanan, kemudian tajuk besar. */
    LinearLayout pageHeader(android.app.Activity a, String title, View... actions) {
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        LinearLayout bar = new LinearLayout(a);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(a, 4), 0, dp(a, 4), 0);
        bar.addView(iconBtn(a, R.drawable.ic_back, a.getString(R.string.back), 0, on, 48));
        bar.getChildAt(0).setOnClickListener(v -> a.finish());
        View sp = new View(a);
        bar.addView(sp, new LinearLayout.LayoutParams(0, 1, 1));
        for (View x : actions) if (x != null) bar.addView(x);
        col.addView(bar, new LinearLayout.LayoutParams(-1, dp(a, 56)));
        col.addView(largeTitle(a, title));
        return col;
    }

    /**
     * Dialog M3: ikon, tajuk di tengah, mesej, butang teks. Tepat satu panggilan balik dipanggil
     * (batal/luar = negatif).
     */
    android.app.Dialog dialog(Context c, int icon, String title, String msg, String neg, String pos,
            Runnable onNeg, Runnable onPos) {
        android.app.Dialog d = new android.app.Dialog(c);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(c, 24), dp(c, 24), dp(c, 24), dp(c, 18));
        box.setBackground(surface(sch, dp(c, 28), dp(c, 28)));
        if (icon != 0) {
            ImageView i = icon(c, icon, pri, 24);
            LinearLayout.LayoutParams il = new LinearLayout.LayoutParams(dp(c, 24), dp(c, 24));
            il.gravity = Gravity.CENTER_HORIZONTAL;
            il.bottomMargin = dp(c, 16);
            box.addView(i, il);
        }
        TextView t = text(c, title, 22, on, false);
        t.setGravity(icon != 0 ? Gravity.CENTER : Gravity.START);
        box.addView(t, new LinearLayout.LayoutParams(-1, -2));
        if (msg != null) {
            TextView m = text(c, msg, 14, onv, false);
            m.setGravity(icon != 0 ? Gravity.CENTER : Gravity.START);
            m.setPadding(0, dp(c, 14), 0, 0);
            box.addView(m, new LinearLayout.LayoutParams(-1, -2));
        }
        LinearLayout btns = new LinearLayout(c);
        btns.setGravity(Gravity.END);
        btns.setPadding(0, dp(c, 22), 0, 0);
        boolean[] done = new boolean[1];
        if (neg != null) {
            TextView n = button(c, neg, false);
            n.setOnClickListener(v -> { if (!done[0]) { done[0] = true; if (onNeg != null) onNeg.run(); } d.dismiss(); });
            btns.addView(n);
        }
        TextView p = button(c, pos, false);
        p.setOnClickListener(v -> { if (!done[0]) { done[0] = true; if (onPos != null) onPos.run(); } d.dismiss(); });
        btns.addView(p);
        box.addView(btns);
        d.setOnDismissListener(x -> { if (!done[0]) { done[0] = true; if (onNeg != null) onNeg.run(); } });
        d.setContentView(box);
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            int width = Math.min(dp(c, 340), c.getResources().getDisplayMetrics().widthPixels - dp(c, 48));
            w.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            w.setDimAmount(0.32f);
        }
        return d;
    }

    // ------------------------------------------------------------------ jubin berkumpulan & fail

    /** Warna jenis fail: {latar, teks}. */
    int[] fileColors(String name) {
        String e = fileExt(name).toLowerCase(java.util.Locale.ROOT);
        int c;
        if (e.matches("mp4|mkv|webm|mov|avi|3gp|m4v|ts")) c = pri;
        else if (e.matches("mp3|m4a|aac|flac|wav|ogg|opus|amr")) c = ter;
        else if (e.matches("jpg|jpeg|png|gif|webp|heic|bmp|svg")) c = green;
        else if (e.matches("apk|apks|xapk")) c = orange;
        else if (e.matches("zip|rar|7z|tar|gz|xz|bz2|zst")) c = onv;
        else c = pri;
        return new int[]{(c & 0x00FFFFFF) | (dark ? 0x38000000 : 0x24000000), c};
    }

    static String fileExt(String n) {
        int d = n == null ? -1 : n.lastIndexOf('.');
        String e = d > 0 && n.length() - d <= 6 ? n.substring(d + 1) : "";
        return e.isEmpty() ? "FILE" : e.toUpperCase(java.util.Locale.ROOT);
    }

    /** Petak jenis fail: sambungan dalam segi empat bulat berwarna ikut jenis. */
    TextView fileTile(Context c, String name, int sizeDp) {
        int[] col = fileColors(name);
        String e = fileExt(name);
        TextView t = text(c, e.length() > 4 ? e.substring(0, 4) : e, sizeDp >= 48 ? 13 : 11, col[1], true);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(true);
        t.setBackground(round(c, col[0], sizeDp * 0.32f));
        t.setLayoutParams(new LinearLayout.LayoutParams(dp(c, sizeDp), dp(c, sizeDp)));
        return t;
    }

    /**
     * Kumpulan bersegmen: setiap baris jubin sendiri dengan jarak 2 dp, bucu luar besar dan bucu
     * dalam kecil. title = tajuk kecil di atas kumpulan (boleh null).
     */
    void seg(Context c, LinearLayout col, String title, java.util.List<View> rows) {
        if (title != null) {
            TextView h = text(c, title, 14, pri, true);
            h.setPadding(dp(c, 16), dp(c, 22), 0, dp(c, 8));
            col.addView(h);
        }
        float big = dp(c, 24), small = dp(c, 6);
        for (int i = 0; i < rows.size(); i++) {
            View v = rows.get(i);
            float t = i == 0 ? big : small, b = i == rows.size() - 1 ? big : small;
            float[] radii = {t, t, t, t, b, b, b, b};
            GradientDrawable g = shape(c, sc);
            g.setCornerRadii(radii);
            GradientDrawable mask = new GradientDrawable();
            mask.setColor(Color.WHITE);
            mask.setCornerRadii(radii);
            v.setBackground(new RippleDrawable(ColorStateList.valueOf((on & 0x00FFFFFF) | 0x22000000), g, mask));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.topMargin = i == 0 ? (title == null ? dp(c, 14) : 0) : dp(c, 2);
            col.addView(v, lp);
        }
    }

    /** Jubin: paparan kiri (ikon/petak fail), tajuk, keterangan, paparan kanan. */
    LinearLayout tile(Context c, View lead, CharSequence title, CharSequence sub, View end, Runnable click) {
        LinearLayout r = new LinearLayout(c);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setMinimumHeight(dp(c, 68));
        r.setPadding(dp(c, 16), dp(c, 12), dp(c, 12), dp(c, 12));
        if (lead != null) r.addView(lead);
        LinearLayout tx = new LinearLayout(c);
        tx.setOrientation(LinearLayout.VERTICAL);
        tx.setPadding(lead != null ? dp(c, 14) : 0, 0, dp(c, 8), 0);
        TextView tt = text(c, title, 15.5f, on, false);
        tt.setSingleLine(true);
        tt.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        tx.addView(tt);
        if (sub != null && sub.length() > 0) {
            TextView s = text(c, sub, 13, onv, false);
            s.setMaxLines(3);
            tx.addView(s);
        }
        r.addView(tx, new LinearLayout.LayoutParams(0, -2, 1));
        if (end != null) r.addView(end);
        if (click != null) r.setOnClickListener(v -> click.run());
        return r;
    }

    /** Ikon dalam bulatan tonal (untuk jubin). */
    ImageView leadIcon(Context c, int res, int bg, int fg) {
        ImageView ic = icon(c, res, fg, 40);
        ic.setPadding(dp(c, 9), dp(c, 9), dp(c, 9), dp(c, 9));
        ic.setScaleType(ImageView.ScaleType.FIT_CENTER);
        if (bg != 0) ic.setBackground(round(c, bg, 20));
        ic.setLayoutParams(new LinearLayout.LayoutParams(dp(c, 40), dp(c, 40)));
        return ic;
    }

    /** Dua butang lebar sama di bawah helaian: [neg] [pos]. posColor 0 = warna utama. */
    LinearLayout sheetButtons(Context c, String neg, String pos, int posColor, int posIcon, Runnable onNeg, Runnable onPos) {
        LinearLayout row = new LinearLayout(c);
        row.setPadding(0, dp(c, 20), 0, 0);
        TextView n = text(c, neg, 15, pri, true);
        n.setGravity(Gravity.CENTER);
        n.setBackground(new RippleDrawable(ColorStateList.valueOf((on & 0x00FFFFFF) | 0x22000000),
                stroke(c, 0, outline, 24), round(c, Color.WHITE, 24)));
        n.setContentDescription(neg);
        n.setOnClickListener(v -> onNeg.run());
        row.addView(n, new LinearLayout.LayoutParams(0, dp(c, 52), 1));
        LinearLayout p = new LinearLayout(c);
        p.setGravity(Gravity.CENTER);
        int bg = posColor == 0 ? pri : posColor;
        int fg = posColor == 0 ? onPri : Color.WHITE;
        p.setBackground(press(c, bg, 24));
        if (posIcon != 0) {
            ImageView i = icon(c, posIcon, fg, 20);
            LinearLayout.LayoutParams il = new LinearLayout.LayoutParams(dp(c, 20), dp(c, 20));
            il.rightMargin = dp(c, 8);
            p.addView(i, il);
        }
        p.addView(text(c, pos, 15, fg, true));
        p.setContentDescription(pos);
        p.setOnClickListener(v -> onPos.run());
        LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(0, dp(c, 52), 1);
        pl.leftMargin = dp(c, 10);
        row.addView(p, pl);
        return row;
    }

    /** Warna bahaya (padam). */
    int danger() { return dark ? 0xFF93000A : 0xFFB3261E; }

    /** Kad kumpulan (sudut 20dp, permukaan bekas). */
    LinearLayout card(Context c, boolean inSheet) {
        LinearLayout k = new LinearLayout(c);
        k.setOrientation(LinearLayout.VERTICAL);
        k.setPadding(dp(c, 16), dp(c, 4), dp(c, 16), dp(c, 4));
        k.setBackground(round(c, inSheet ? sch : sc, 20));
        return k;
    }

    TextView chip(Context c, String s) {
        TextView t = text(c, s, 13, on, true);
        t.setPadding(dp(c, 14), dp(c, 7), dp(c, 14), dp(c, 7));
        t.setBackground(stroke(c, 0, outline, 10));
        return t;
    }

    TextView button(Context c, String s, boolean filled) {
        TextView t = text(c, s, 14, filled ? onPri : pri, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(c, 22), dp(c, 10), dp(c, 22), dp(c, 10));
        t.setBackground(filled ? press(c, pri, 22) : press(c, 0, 22));
        return t;
    }

    // helaian & popover yang sedang dibuka: disusun semula / ditutup bila skrin berputar
    private static final java.util.List<java.lang.ref.WeakReference<Dialog>> openSheets = new java.util.ArrayList<>();
    private static final java.util.List<java.lang.ref.WeakReference<Dialog>> openPops = new java.util.ArrayList<>();

    private static void track(java.util.List<java.lang.ref.WeakReference<Dialog>> l, Dialog d) {
        for (int i = l.size() - 1; i >= 0; i--) {
            Dialog x = l.get(i).get();
            if (x == null || (!x.isShowing() && x != d)) l.remove(i);
        }
        l.add(new java.lang.ref.WeakReference<>(d));
    }

    private static int sheetWidth(Context c) {
        return land(c) ? Math.min(dp(c, 560), c.getResources().getDisplayMetrics().widthPixels)
                : ViewGroup.LayoutParams.MATCH_PARENT;
    }

    /**
     * Panggil dari onConfigurationChanged: helaian bawah dilebarkan/disempitkan ikut orientasi baharu;
     * popover ditutup kerana butang sauhnya berpindah tempat.
     */
    static void reflow(Context c) {
        for (java.lang.ref.WeakReference<Dialog> r : new java.util.ArrayList<>(openSheets)) {
            Dialog d = r.get();
            if (d == null || !d.isShowing() || d.getContext() == null) continue;
            if (unwrap(d.getContext()) != unwrap(c)) continue;
            Window w = d.getWindow();
            if (w != null) w.setLayout(sheetWidth(c), ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        for (java.lang.ref.WeakReference<Dialog> r : new java.util.ArrayList<>(openPops)) {
            Dialog d = r.get();
            if (d != null && d.isShowing() && unwrap(d.getContext()) == unwrap(c)) d.dismiss();
        }
    }

    private static Context unwrap(Context c) {
        while (c instanceof android.content.ContextWrapper && !(c instanceof android.app.Activity)) {
            Context b = ((android.content.ContextWrapper) c).getBaseContext();
            if (b == null || b == c) break;
            c = b;
        }
        return c;
    }

    /** Helaian bawah M3: Dialog legap ikut tema, sudut atas bulat, pemegang seret. */
    Dialog sheet(Context c, View content) {
        Dialog d = new Dialog(c);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(surface(sc, dp(c, 28), 0));
        box.setPadding(dp(c, 20), dp(c, 10), dp(c, 20), dp(c, 18));
        View grab = new View(c);
        grab.setBackground(round(c, outline, 2));
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(dp(c, 32), dp(c, 4));
        glp.gravity = Gravity.CENTER_HORIZONTAL;
        glp.bottomMargin = dp(c, 14);
        box.addView(grab, glp);
        ScrollView sv = new ScrollView(c);
        sv.addView(content);
        box.addView(sv);
        d.setContentView(box);
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setGravity(Gravity.BOTTOM);
            w.setLayout(sheetWidth(c), ViewGroup.LayoutParams.WRAP_CONTENT);
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            w.setDimAmount(0.32f);
        }
        track(openSheets, d);
        return d;
    }

    /**
     * Popover M3 yang keluar betul-betul di bawah (atau di atas, jika dekat bawah skrin) butang
     * sauh, dengan animasi berkembang dari butang. Tiada sauh: helaian bawah biasa.
     */
    Dialog popover(Context c, View content, View anchor) {
        if (anchor == null || !anchor.isAttachedToWindow() || anchor.getWidth() == 0) return sheet(c, content);
        Dialog d = new Dialog(c);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(surface(sc, dp(c, 28), dp(c, 28)));
        box.setPadding(dp(c, 18), dp(c, 18), dp(c, 18), dp(c, 16));
        box.setElevation(dp(c, 6));
        ScrollView sv = new ScrollView(c);
        sv.addView(content);
        box.addView(sv);
        FrameLayout holder = new FrameLayout(c);   // ruang untuk bayang
        int sh = dp(c, 8);
        holder.setPadding(sh, sh, sh, sh);
        holder.setClipToPadding(false);
        holder.addView(box, new FrameLayout.LayoutParams(-1, -2));
        d.setContentView(holder);

        android.util.DisplayMetrics dm = c.getResources().getDisplayMetrics();
        int sw = dm.widthPixels, shH = dm.heightPixels, m = dp(c, 12);
        int w = Math.min(sw - 2 * m, dp(c, 420)) + 2 * sh;
        int[] at = new int[2];
        anchor.getLocationOnScreen(at);
        int ax = at[0] + anchor.getWidth() / 2, top = at[1], bottom = at[1] + anchor.getHeight();
        boolean below = top < shH / 2;
        holder.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(shH, View.MeasureSpec.AT_MOST));
        int avail = below ? shH - bottom - dp(c, 16) : top - dp(c, 16);
        int h = Math.min(holder.getMeasuredHeight(), Math.max(dp(c, 200), avail));
        if (h < holder.getMeasuredHeight()) {
            // tidak muat: kad mengisi ketinggian tetingkap dan kandungan boleh ditatal
            box.setLayoutParams(new FrameLayout.LayoutParams(-1, -1));
            sv.setLayoutParams(new LinearLayout.LayoutParams(-1, 0, 1));
        }
        // tengahkan pada butang, kekal dalam skrin
        int x = Math.max(m - sh, Math.min(sw - w - (m - sh), ax - w / 2));
        int y = below ? bottom + dp(c, 6) - sh : top - dp(c, 6) - h + sh;

        Window win = d.getWindow();
        if (win != null) {
            win.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            win.setWindowAnimations(0);
            win.addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                    | WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            win.setDimAmount(0.18f);
            WindowManager.LayoutParams lp = win.getAttributes();
            lp.gravity = Gravity.TOP | Gravity.START;
            lp.x = x;
            lp.y = y;
            lp.width = w;
            lp.height = h;
            lp.setFitInsetsTypes(0);
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
            win.setAttributes(lp);
        }
        // berkembang dari butang
        box.setPivotX(Math.max(0, ax - x - sh));
        box.setPivotY(below ? 0 : h - 2 * sh);
        box.setScaleX(0.6f);
        box.setScaleY(0.4f);
        box.setAlpha(0f);
        d.setOnShowListener(x2 -> box.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(240)
                .setInterpolator(new android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f)).start());
        holder.setOnClickListener(v -> d.dismiss());
        track(openPops, d);
        box.setClickable(true);
        return d;
    }

    static FrameLayout.LayoutParams fl(int w, int h, int gravity) {
        return new FrameLayout.LayoutParams(w, h, gravity);
    }
}
