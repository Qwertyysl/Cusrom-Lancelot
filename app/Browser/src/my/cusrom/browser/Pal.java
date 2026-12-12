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

/** Palet Material 3 dari warna dinamik sistem (ikut wallpaper + terang/gelap) dan pembantu UI. */
final class Pal {
    boolean dark;
    int bg, sc, sch, schh, on, onv, outline, pri, onPri, pc, onPc, orange;
    /** Hijau perisai (bekas + teks) dan tertiari (penjejak). */
    int green, greenC, onGreenC, ter;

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

    static GradientDrawable round(Context c, int color, float r) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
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
        box.setBackground(round(c, sch, 28));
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

    /** Helaian bawah M3: Dialog legap ikut tema, sudut atas bulat, pemegang seret. */
    Dialog sheet(Context c, View content) {
        Dialog d = new Dialog(c);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable g = new GradientDrawable();
        g.setColor(sc);
        float r = dp(c, 28);
        g.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        box.setBackground(g);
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
            int width = land(c) ? Math.min(dp(c, 560), c.getResources().getDisplayMetrics().widthPixels)
                    : ViewGroup.LayoutParams.MATCH_PARENT;
            w.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            w.setDimAmount(0.32f);
        }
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
        box.setBackground(round(c, sc, 28));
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
        box.setClickable(true);
        return d;
    }

    static FrameLayout.LayoutParams fl(int w, int h, int gravity) {
        return new FrameLayout.LayoutParams(w, h, gravity);
    }
}
