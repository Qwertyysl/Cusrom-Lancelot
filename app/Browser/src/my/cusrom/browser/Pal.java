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
        v.setScaleType(ImageView.ScaleType.CENTER);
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

    static FrameLayout.LayoutParams fl(int w, int h, int gravity) {
        return new FrameLayout.LayoutParams(w, h, gravity);
    }
}
