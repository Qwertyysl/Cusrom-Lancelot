package my.cusrom.gallery;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import my.cusrom.glass.GlassKit;

/** Warna ikut tema sistem (gelap/cerah dan warna dinamik) serta bahagian UI kecil yang dikongsi. */
final class U {
    final Context c;
    final boolean dark, glass;
    final int bg, text, sub, card, accent, ink;

    /** forceDark: pemapar dan editor sentiasa gelap supaya warna foto tidak terganggu. */
    U(Context c, boolean forceDark) {
        this.c = c;
        dark = forceDark || (c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        glass = GlassKit.on(c);
        bg = forceDark ? 0xFF000000 : c.getColor(dark ? android.R.color.system_neutral1_900 : android.R.color.system_neutral1_10);
        text = dark ? 0xFFFFFFFF : 0xFF1B1B1F;
        sub = dark ? 0xFFC4C4CC : 0xFF50505A;
        card = glass ? GlassKit.card(dark) : dark ? 0xFF26262B : 0xFFECECF2;
        accent = c.getColor(dark ? android.R.color.system_accent1_200 : android.R.color.system_accent1_600);
        ink = c.getColor(dark ? android.R.color.system_accent1_800 : android.R.color.system_accent1_0);
    }

    int dp(float v) { return dp(c, v); }

    static int dp(Context c, float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, c.getResources().getDisplayMetrics()));
    }

    /** Lukis hingga ke tepi skrin dengan ikon bar sistem yang boleh dibaca. */
    static void edge(Activity a, boolean lightBars) {
        Window w = a.getWindow();
        w.getDecorView();   // dibina sekarang: getInsetsController() ranap jika kandungan belum dipasang
        w.setDecorFitsSystemWindows(false);
        w.setStatusBarColor(0);
        w.setNavigationBarColor(0);
        w.setNavigationBarContrastEnforced(false);
        int m = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
        WindowInsetsController k = w.getInsetsController();
        if (k != null) k.setSystemBarsAppearance(lightBars ? m : 0, m);
    }

    static android.graphics.Insets bars(WindowInsets i) {
        return i.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
    }

    GradientDrawable pane(int color, float radius) {
        int a = color >>> 24;
        GradientDrawable d = glass && a > 0 && a < 0xF0 ? new GlassKit.Pane(dark) : new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(radius);
        return d;
    }

    /** Bar terapung atas foto: cukup pekat untuk dibaca atas gambar terang. */
    GradientDrawable bar(float radius) {
        return pane(dark ? glass ? 0xB01C1C22 : 0xFF222227 : glass ? 0xC8FFFFFF : 0xFFF6F6FA, radius);
    }

    Drawable press(Drawable d, float radius) {
        Drawable m = GlassKit.mask(d);
        if (m == null) {
            GradientDrawable g = new GradientDrawable();
            g.setColor(0xFFFFFFFF);
            g.setCornerRadius(radius);
            m = g;
        }
        return new RippleDrawable(ColorStateList.valueOf(dark ? 0x33FFFFFF : 0x22000000), d, m);
    }

    TextView label(CharSequence s, float sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setTypeface(Typeface.create("sans-serif", bold ? Typeface.BOLD : Typeface.NORMAL));
        t.setEllipsize(TextUtils.TruncateAt.END);
        return t;
    }

    /** Butang ikon bulat 48 dp. */
    ImageView icon(int res, int desc, View.OnClickListener l) {
        ImageView v = new ImageView(c);
        v.setImageResource(res);
        v.setImageTintList(ColorStateList.valueOf(text));
        v.setScaleType(ImageView.ScaleType.CENTER);
        v.setContentDescription(c.getString(desc));
        v.setTooltipText(c.getString(desc));
        v.setBackground(press(null, dp(24)));
        v.setOnClickListener(l);
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(48), dp(48)));
        return v;
    }

    /** Ikon dengan nama di bawah (bar tindakan). */
    LinearLayout tool(int res, int name, View.OnClickListener l) {
        LinearLayout b = new LinearLayout(c);
        b.setOrientation(LinearLayout.VERTICAL);
        b.setGravity(Gravity.CENTER);
        ImageView i = new ImageView(c);
        i.setImageResource(res);
        i.setImageTintList(ColorStateList.valueOf(text));
        TextView t = label(c.getString(name), 11, text, false);
        t.setMaxLines(1);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, dp(3), 0, 0);
        b.addView(i, new LinearLayout.LayoutParams(dp(24), dp(24)));
        b.addView(t);
        b.setPadding(dp(4), dp(7), dp(4), dp(7));
        b.setMinimumWidth(dp(60));
        b.setBackground(press(null, dp(18)));
        b.setOnClickListener(l);
        b.setContentDescription(c.getString(name));
        return b;
    }

    void tint(LinearLayout tool, int color) {
        ((ImageView) tool.getChildAt(0)).setImageTintList(ColorStateList.valueOf(color));
        ((TextView) tool.getChildAt(1)).setTextColor(color);
    }

    TextView pill(CharSequence s, boolean on, View.OnClickListener l) {
        TextView t = label(s, 14, on ? ink : text, on);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(16), 0, dp(16), 0);
        t.setMinHeight(dp(40));
        t.setBackground(press(pane(on ? accent : card, dp(20)), dp(20)));
        t.setSelected(on);
        t.setOnClickListener(l);
        return t;
    }

    void toast(int s) { Toast.makeText(c, s, Toast.LENGTH_SHORT).show(); }

    // ------------------------------------------------------------------ helaian bawah
    final class Sheet {
        final Dialog d = new Dialog(c, android.R.style.Theme_DeviceDefault_Dialog_NoActionBar);
        final LinearLayout list = new LinearLayout(c);

        Sheet(CharSequence title) {
            list.setOrientation(LinearLayout.VERTICAL);
            list.setPadding(dp(16), dp(18), dp(16), dp(12));
            if (title != null) {
                TextView t = label(title, 19, text, true);
                t.setMaxLines(2);
                t.setPadding(dp(8), 0, dp(8), dp(10));
                list.addView(t);
            }
        }

        Sheet row(int icon, CharSequence name, CharSequence note, Runnable go) {
            LinearLayout r = new LinearLayout(c);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setMinimumHeight(dp(56));
            r.setPadding(dp(12), dp(8), dp(12), dp(8));
            if (icon != 0) {
                ImageView i = new ImageView(c);
                i.setImageResource(icon);
                i.setImageTintList(ColorStateList.valueOf(text));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(24), dp(24));
                lp.setMarginEnd(dp(16));
                r.addView(i, lp);
            }
            LinearLayout col = new LinearLayout(c);
            col.setOrientation(LinearLayout.VERTICAL);
            col.addView(label(name, 16, text, false));
            if (note != null) {
                TextView n = label(note, 13, sub, false);
                n.setPadding(0, dp(2), 0, 0);
                col.addView(n);
            }
            r.addView(col, new LinearLayout.LayoutParams(0, -2, 1));
            if (go != null) {
                r.setBackground(press(null, dp(16)));
                r.setOnClickListener(v -> { d.dismiss(); go.run(); });
            }
            list.addView(r);
            return this;
        }

        Sheet view(View v) { list.addView(v); return this; }

        void show() {
            ScrollView sv = new ScrollView(c);
            sv.setVerticalScrollBarEnabled(false);
            sv.addView(list);
            Bitmap w = glass && c instanceof Activity ? GlassKit.wall(c, dark && bg == 0xFF000000 ? 0xFF121214 : bg, dark) : null;
            float r = dp(28);
            sv.setBackground(w != null ? GlassKit.sheet(w, dark, r, r) : pane(dark ? 0xFF1D1D22 : 0xFFF7F7FB, r));
            sv.setClipToOutline(true);
            FrameLayout f = new FrameLayout(c);
            int m = dp(10);
            f.setPadding(m, m, m, m);
            f.addView(sv, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
            f.setOnClickListener(v -> d.dismiss());
            sv.setOnClickListener(v -> { });
            d.setContentView(f);
            Window win = d.getWindow();
            win.setBackgroundDrawable(new ColorDrawable(0));
            win.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            android.util.DisplayMetrics dm = c.getResources().getDisplayMetrics();
            win.setLayout(Math.min(dm.widthPixels, dp(520)), ViewGroup.LayoutParams.WRAP_CONTENT);
            win.setWindowAnimations(android.R.style.Animation_InputMethod);
            win.setDimAmount(0.4f);
            d.show();
        }
    }

    Sheet sheet(CharSequence title) { return new Sheet(title); }

    /** Soalan dengan satu tindakan. */
    void ask(CharSequence title, CharSequence body, int yes, Runnable go) {
        Sheet s = sheet(title);
        if (body != null) {
            TextView t = label(body, 14, sub, false);
            t.setMaxLines(6);
            t.setPadding(dp(8), 0, dp(8), dp(14));
            s.view(t);
        }
        TextView b = pill(c.getString(yes), true, v -> { s.d.dismiss(); go.run(); });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(48));
        lp.bottomMargin = dp(8);
        b.setLayoutParams(lp);
        s.view(b);
        s.show();
    }
}
