package my.cusrom.assistant.ui;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;
import my.cusrom.assistant.R;
import my.cusrom.glass.GlassKit;

/**
 * Kit UI "Material 3 Expressive" tanpa AndroidX: warna dinamik dari wallpaper (system_accent*),
 * mod gelap, paparan penuh skrin (edge-to-edge) dengan inset yang betul, kumpulan bersegmen
 * seperti Settings Android 16/17, jubin besar, cip dan slider.
 */
public final class Ui {
    private Ui() { }

    // ------------------------------------------------------------------ warna
    public static final int TONE_PRIMARY = 0, TONE_SECONDARY = 1, TONE_TERTIARY = 2, TONE_SURFACE = 3;

    /** Palet peranan M3 dari palet tonal sistem (Monet). */
    public static final class Pal {
        public int bg, surface, surfaceHi, onSurface, onSurfaceVar, outline;
        public int primary, onPrimary, primaryC, onPrimaryC, secondaryC, onSecondaryC, tertiaryC, onTertiaryC;
        public int error;
        public boolean dark;
        /** Halaman ini memakai latar kaca: surface dan surfaceHi lut cahaya. */
        public boolean glass;

        public int container(int tone) {
            switch (tone) {
                case TONE_PRIMARY: return primaryC;
                case TONE_SECONDARY: return secondaryC;
                case TONE_TERTIARY: return tertiaryC;
                default: return surfaceHi;
            }
        }

        public int onContainer(int tone) {
            switch (tone) {
                case TONE_PRIMARY: return onPrimaryC;
                case TONE_SECONDARY: return onSecondaryC;
                case TONE_TERTIARY: return onTertiaryC;
                default: return onSurface;
            }
        }
    }

    public static boolean isDark(Context c) {
        return (c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
    }

    public static Pal pal(Context c) {
        Pal p = new Pal();
        p.dark = isDark(c);
        if (!p.dark) {
            p.bg = col(c, android.R.color.system_neutral1_10);
            p.surface = col(c, android.R.color.system_neutral2_50);
            p.surfaceHi = col(c, android.R.color.system_neutral2_100);
            p.onSurface = col(c, android.R.color.system_neutral1_900);
            p.onSurfaceVar = col(c, android.R.color.system_neutral2_700);
            p.outline = col(c, android.R.color.system_neutral2_400);
            p.primary = col(c, android.R.color.system_accent1_600);
            p.onPrimary = col(c, android.R.color.system_accent1_0);
            p.primaryC = col(c, android.R.color.system_accent1_100);
            p.onPrimaryC = col(c, android.R.color.system_accent1_900);
            p.secondaryC = col(c, android.R.color.system_accent2_100);
            p.onSecondaryC = col(c, android.R.color.system_accent2_900);
            p.tertiaryC = col(c, android.R.color.system_accent3_100);
            p.onTertiaryC = col(c, android.R.color.system_accent3_900);
            p.error = 0xFFBA1A1A;
        } else {
            p.bg = col(c, android.R.color.system_neutral1_900);
            p.surface = col(c, android.R.color.system_neutral1_800);
            p.surfaceHi = col(c, android.R.color.system_neutral2_800);
            p.onSurface = col(c, android.R.color.system_neutral1_100);
            p.onSurfaceVar = col(c, android.R.color.system_neutral2_200);
            p.outline = col(c, android.R.color.system_neutral2_500);
            p.primary = col(c, android.R.color.system_accent1_200);
            p.onPrimary = col(c, android.R.color.system_accent1_800);
            p.primaryC = col(c, android.R.color.system_accent1_700);
            p.onPrimaryC = col(c, android.R.color.system_accent1_100);
            p.secondaryC = col(c, android.R.color.system_accent2_700);
            p.onSecondaryC = col(c, android.R.color.system_accent2_100);
            p.tertiaryC = col(c, android.R.color.system_accent3_700);
            p.onTertiaryC = col(c, android.R.color.system_accent3_100);
            p.error = 0xFFFFB4AB;
        }
        p.glass = c instanceof Activity && glass((Activity) c, p);
        if (p.glass) {
            p.surface = GlassKit.card(p.dark);
            p.surfaceHi = GlassKit.cardHi(p.dark);
        }
        return p;
    }

    /** Pasang latar kaca pada halaman penuh (sekali bagi setiap aktiviti); dialog dan tetingkap lut cahaya kekal. */
    private static boolean glass(Activity a, Pal p) {
        View decor = a.getWindow().getDecorView();
        Object done = decor.getTag(R.id.glass_page);
        if (done == null) {
            android.content.res.TypedArray t = a.obtainStyledAttributes(new int[] {
                    android.R.attr.windowIsTranslucent, android.R.attr.windowIsFloating});
            boolean plain = !t.getBoolean(0, false) && !t.getBoolean(1, false);
            t.recycle();
            done = plain && GlassKit.page(a, p.bg, p.dark);
            decor.setTag(R.id.glass_page, done);
        }
        return (Boolean) done;
    }

    private static int col(Context c, int id) { return c.getColor(id); }

    public static int alpha(int color, float a) {
        return (Math.round(a * 255) << 24) | (color & 0x00FFFFFF);
    }

    // ------------------------------------------------------------------ asas
    public static int dp(Context c, float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, c.getResources().getDisplayMetrics());
    }

    public static Typeface medium() { return Typeface.create(Typeface.DEFAULT, 500, false); }

    /** Warna lut cahaya dalam halaman kaca mendapat tepi bercahaya. */
    static GradientDrawable shape(Context c) {
        return c instanceof Activity && Boolean.TRUE.equals(((Activity) c).getWindow().getDecorView().getTag(R.id.glass_page))
                ? new GlassKit.Pane(isDark(c)) : new GradientDrawable();
    }

    static GradientDrawable rounded(Context c, int color, float r) {
        GradientDrawable g = shape(c);
        g.setColor(color);
        g.setCornerRadius(dp(c, r));
        return g;
    }

    static GradientDrawable corners(Context c, int color, float top, float bottom) {
        GradientDrawable g = shape(c);
        g.setColor(color);
        float t = dp(c, top), b = dp(c, bottom);
        g.setCornerRadii(new float[]{t, t, t, t, b, b, b, b});
        return g;
    }

    /** Latar dengan riak sentuhan. */
    public static Drawable ripple(Context c, Drawable content, int onColor) {
        Drawable mask = GlassKit.mask(content);
        return new RippleDrawable(ColorStateList.valueOf(alpha(onColor, 0.12f)), content, mask != null ? mask : content);
    }

    public static TextView text(Context c, String s, float sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(medium());
        return t;
    }

    public static ImageView icon(Context c, int res, int tint, int sizeDp) {
        ImageView v = new ImageView(c);
        v.setImageResource(res);
        v.setImageTintList(ColorStateList.valueOf(tint));
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(c, sizeDp), dp(c, sizeDp)));
        return v;
    }

    // ------------------------------------------------------------------ halaman
    /**
     * Halaman penuh skrin: butang kembali bulat, tajuk besar & subtajuk. Kandungan ditambah pada
     * LinearLayout yang dipulangkan. Inset bar status/navigasi dikendalikan (Android 15+ edge-to-edge).
     */
    public static LinearLayout page(Activity a, String title, String subtitle) {
        Pal p = pal(a);
        a.getWindow().setDecorFitsSystemWindows(false);
        if (!p.glass) a.getWindow().getDecorView().setBackgroundColor(p.bg);
        a.setTitle(title);

        ScrollView sv = new ScrollView(a);
        sv.setFillViewport(true);
        sv.setClipToPadding(false);
        if (!p.glass) sv.setBackgroundColor(p.bg);
        LinearLayout root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        int side = dp(a, 16);
        root.setPadding(side, 0, side, 0);
        sv.addView(root);

        // butang kembali
        FrameLayout back = new FrameLayout(a);
        back.setBackground(ripple(a, rounded(a, p.surfaceHi, 24), p.onSurface));
        back.setContentDescription(a.getString(R.string.back));
        ImageView arrow = icon(a, R.drawable.ic_m_back, p.onSurface, 24);
        back.addView(arrow, new FrameLayout.LayoutParams(dp(a, 24), dp(a, 24), Gravity.CENTER));
        back.setOnClickListener(v -> a.onBackPressed());
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(a, 48), dp(a, 48));
        blp.topMargin = dp(a, 8);
        root.addView(back, blp);

        TextView t = text(a, title, 34, p.onSurface, false);
        t.setTypeface(Typeface.create(Typeface.DEFAULT, 400, false));
        t.setPadding(dp(a, 4), dp(a, 20), 0, 0);
        root.addView(t);
        if (subtitle != null) {
            TextView s = text(a, subtitle, 15, p.onSurfaceVar, false);
            s.setPadding(dp(a, 4), dp(a, 4), 0, dp(a, 8));
            root.addView(s);
        }

        sv.setOnApplyWindowInsetsListener((v, in) -> {
            android.graphics.Insets bars = in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom + dp(a, 24));
            return WindowInsets.CONSUMED;
        });
        a.setContentView(sv);
        return root;
    }

    /** Tajuk bahagian kecil berwarna utama. */
    public static TextView section(LinearLayout root, String text) {
        Context c = root.getContext();
        TextView t = text(c, text, 14, pal(c).primary, true);
        t.setPadding(dp(c, 12), dp(c, 24), 0, dp(c, 8));
        root.addView(t);
        return t;
    }

    public static TextView note(LinearLayout root, String text) {
        Context c = root.getContext();
        TextView t = text(c, text, 14, pal(c).onSurfaceVar, false);
        t.setLineSpacing(0, 1.15f);
        t.setPadding(dp(c, 12), dp(c, 12), dp(c, 12), dp(c, 4));
        // Nota dipapar penuh (tiada lipatan "..."): pengguna mahu baca semua penerangan
        root.addView(t);
        return t;
    }

    // ------------------------------------------------------------------ kumpulan bersegmen
    /**
     * Bekas baris bersegmen (gaya Settings Android 16+): setiap baris kad sendiri, sudut besar pada
     * hujung kumpulan, jurang 8 dp (kad jelas terpisah). Bentuk dikemas kini sendiri bila baris ditambah/dibuang.
     */
    private static final String GROUP_TAG = "cusrom_ui_group";

    public static LinearLayout group(LinearLayout root) {
        Context c = root.getContext();
        LinearLayout g = new LinearLayout(c);
        g.setOrientation(LinearLayout.VERTICAL);
        g.setOnHierarchyChangeListener(new ViewGroup.OnHierarchyChangeListener() {
            @Override public void onChildViewAdded(View parent, View child) { restyle(g); }
            @Override public void onChildViewRemoved(View parent, View child) { restyle(g); }
        });
        g.setTag(GROUP_TAG);
        // Kumpulan terus selepas kumpulan lain: beri jarak supaya kad tidak bertindih/bercantum.
        // Margin yang ditetapkan pemanggil selepas ini masih menang.
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        int n = root.getChildCount();
        if (n > 0 && GROUP_TAG.equals(root.getChildAt(n - 1).getTag())) lp.topMargin = dp(c, 8);
        root.addView(g, lp);
        return g;
    }

    static void restyle(LinearLayout g) {
        Context c = g.getContext();
        Pal p = pal(c);
        List<View> vis = new ArrayList<>();
        for (int i = 0; i < g.getChildCount(); i++) if (g.getChildAt(i).getVisibility() != View.GONE) vis.add(g.getChildAt(i));
        for (int i = 0; i < vis.size(); i++) {
            View v = vis.get(i);
            float top = i == 0 ? 24 : 12, bot = i == vis.size() - 1 ? 24 : 12;
            GradientDrawable bgd = corners(c, p.surface, top, bot);
            v.setBackground(v.isClickable() ? ripple(c, bgd, p.onSurface) : bgd);
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) v.getLayoutParams();
            if (lp == null) lp = new LinearLayout.LayoutParams(-1, -2);
            lp.topMargin = i == 0 ? 0 : dp(c, 8);
            v.setLayoutParams(lp);
        }
    }

    /** Baris dengan ikon, tajuk, ringkasan dan hujung pilihan (chevron/suis/nilai). */
    public static final class Row {
        public LinearLayout view;
        public TextView title, sub;
        public ImageView icon, check;
        Pal pal;

        /** Tanda pilihan (untuk senarai pilih-satu). */
        public void mark(boolean on) {
            if (check != null) check.setVisibility(on ? View.VISIBLE : View.INVISIBLE);
            title.setTextColor(on ? pal.primary : pal.onSurface);
            title.setTypeface(on ? medium() : Typeface.DEFAULT);
        }

        public ImageView info;
        String full;

        /**
         * Subtajuk panjang dipendekkan ke ayat pertama; teks penuh dalam butang (i) (helaian).
         * Satu tempat untuk semua halaman Assistant: kurang teks tanpa membuang maklumat.
         */
        public void setSub(String s) {
            full = s;
            // Penerangan dipapar penuh (tiada potongan "..."); butang (i) tidak diperlukan lagi
            sub.setText(s == null ? "" : s);
            sub.setVisibility(TextUtils.isEmpty(s) ? View.GONE : View.VISIBLE);
            if (info != null) info.setVisibility(View.GONE);
        }
    }

    static final int BRIEF = 64;

    /** Ayat/klausa pertama jika teks panjang; teks pendek dipulangkan tanpa diubah. */
    static String brief(String s) {
        if (s == null || s.length() <= BRIEF) return s;
        int cut = -1;
        for (String sep : new String[]{". ", " — ", "; ", ": ", "\n"}) {
            int i = s.indexOf(sep);
            if (i > 24 && i <= BRIEF && (cut < 0 || i < cut)) cut = i;
        }
        if (cut > 0) return s.substring(0, cut).trim() + (s.charAt(cut) == '.' ? "." : "");
        int sp = s.lastIndexOf(' ', BRIEF - 1);
        return s.substring(0, sp > 20 ? sp : BRIEF - 1).trim() + "…";
    }

    static void showInfo(Context c, String title, String body) {
        try {
            new android.app.AlertDialog.Builder(c).setTitle(title).setMessage(body)
                    .setPositiveButton(android.R.string.ok, null).show();
        } catch (Exception ignored) { }
    }

    public static Row row(LinearLayout group, int iconRes, String title, String sub, Runnable onClick) {
        Context c = group.getContext();
        Pal p = pal(c);
        Row r = new Row();
        r.pal = p;
        LinearLayout l = new LinearLayout(c);
        l.setGravity(Gravity.CENTER_VERTICAL);
        l.setMinimumHeight(dp(c, 72));
        l.setPadding(dp(c, 20), dp(c, 14), dp(c, 16), dp(c, 14));
        if (iconRes != 0) {
            r.icon = icon(c, iconRes, p.onSurfaceVar, 24);
            LinearLayout.LayoutParams ilp = (LinearLayout.LayoutParams) r.icon.getLayoutParams();
            ilp.rightMargin = dp(c, 20);
            l.addView(r.icon, ilp);
        }
        LinearLayout txt = new LinearLayout(c);
        txt.setOrientation(LinearLayout.VERTICAL);
        r.title = text(c, title, 17, p.onSurface, false);
        r.sub = text(c, "", 14, p.onSurfaceVar, false);
        txt.addView(r.title);
        txt.addView(r.sub);
        l.addView(txt, new LinearLayout.LayoutParams(0, -2, 1));
        r.info = icon(c, R.drawable.ic_m_info, p.outline, 20);
        r.info.setPadding(dp(c, 10), dp(c, 10), dp(c, 10), dp(c, 10));
        r.info.setContentDescription(c.getString(R.string.more_info));
        r.info.setOnClickListener(v -> showInfo(c, r.title.getText().toString(), r.full));
        l.addView(r.info, new LinearLayout.LayoutParams(dp(c, 40), dp(c, 40)));
        r.setSub(sub);
        if (onClick != null) {
            l.setClickable(true);
            l.setOnClickListener(v -> onClick.run());
        }
        r.view = l;
        group.addView(l, new LinearLayout.LayoutParams(-1, -2));
        return r;
    }

    /** Baris navigasi (chevron di hujung). */
    public static Row nav(LinearLayout group, int iconRes, String title, String sub, Runnable onClick) {
        Row r = row(group, iconRes, title, sub, onClick);
        ImageView ch = icon(group.getContext(), R.drawable.ic_m_chevron, pal(group.getContext()).onSurfaceVar, 24);
        r.view.addView(ch);
        return r;
    }

    /** Baris pilihan dengan tanda semak di hujung (gaya radio M3). */
    public static Row choice(LinearLayout group, String title, String sub, Runnable onClick) {
        Context c = group.getContext();
        Row r = row(group, 0, title, sub, onClick);
        r.check = icon(c, R.drawable.ic_m_check, r.pal.primary, 24);
        r.check.setVisibility(View.INVISIBLE);
        r.view.addView(r.check);
        return r;
    }

    public interface Toggle { void on(boolean checked); }

    public static Switch toggle(LinearLayout group, int iconRes, String title, String sub, boolean checked, Toggle t) {
        Context c = group.getContext();
        Switch sw = new Switch(c);
        Row r = row(group, iconRes, title, sub, () -> sw.toggle());
        sw.setChecked(checked);
        sw.setClickable(false);
        sw.setFocusable(false);
        sw.setOnCheckedChangeListener((v, on) -> t.on(on));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.leftMargin = dp(c, 12);
        r.view.addView(sw, lp);
        return sw;
    }

    /** Baris label + nilai di kanan. Pulangkan TextView nilai. */
    public static TextView value(LinearLayout group, String label, String val) {
        Context c = group.getContext();
        // Nilai panjang di bawah label: di sebelah kanan ia menghimpit label sehingga satu huruf sebaris
        if (val != null && val.length() > 16) {
            Row r = row(group, 0, label, val, null);
            // Nilai (status/diagnostik) dipaparkan penuh, tidak dipendekkan
            r.sub.setText(val);
            if (r.info != null) r.info.setVisibility(View.GONE);
            r.sub.setTextColor(pal(c).onSurface);
            return r.sub;
        }
        Row r = row(group, 0, label, null, null);
        r.view.setMinimumHeight(dp(c, 60));
        TextView v = text(c, val, 16, pal(c).onSurfaceVar, true);
        v.setGravity(Gravity.END);
        v.setMaxWidth(c.getResources().getDisplayMetrics().widthPixels * 2 / 5);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.leftMargin = dp(c, 12);
        r.view.addView(v, lp);
        return v;
    }

    // ------------------------------------------------------------------ slider
    public interface Slide { void moved(int value, boolean done); }

    /** Slider dalam segmen: tajuk & nilai di atas, bar di bawah. */
    public static SeekBar slider(LinearLayout group, String title, int max, int value,
                                 java.util.function.IntFunction<String> fmt, Slide s) {
        Context c = group.getContext();
        Pal p = pal(c);
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(c, 20), dp(c, 14), dp(c, 12), dp(c, 10));
        LinearLayout top = new LinearLayout(c);
        TextView t = text(c, title, 16, p.onSurface, false);
        TextView v = text(c, fmt.apply(value), 14, p.primary, true);
        top.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        top.addView(v);
        top.setPadding(0, 0, dp(c, 8), 0);
        box.addView(top);
        SeekBar sb = new SeekBar(c);
        sb.setMax(max);
        sb.setProgress(value);
        sb.setProgressTintList(ColorStateList.valueOf(p.primary));
        sb.setThumbTintList(ColorStateList.valueOf(p.primary));
        sb.setProgressBackgroundTintList(ColorStateList.valueOf(p.primaryC));
        sb.setPadding(dp(c, 4), dp(c, 12), dp(c, 4), dp(c, 8));
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar b, int x, boolean u) { v.setText(fmt.apply(x)); if (u) s.moved(x, false); }
            @Override public void onStartTrackingTouch(SeekBar b) { }
            @Override public void onStopTrackingTouch(SeekBar b) { s.moved(b.getProgress(), true); }
        });
        box.addView(sb);
        group.addView(box, new LinearLayout.LayoutParams(-1, -2));
        return sb;
    }

    // ------------------------------------------------------------------ cip
    public static final class Chips {
        final List<TextView> items = new ArrayList<>();
        public LinearLayout view;
        Pal p;

        public void select(int idx) {
            for (int i = 0; i < items.size(); i++) {
                TextView t = items.get(i);
                Context c = t.getContext();
                boolean on = i == idx;
                GradientDrawable g = rounded(c, on ? p.secondaryC : 0x00000000, 10);
                if (!on) g.setStroke(dp(c, 1), p.outline);
                t.setBackground(ripple(c, g, p.onSurface));
                t.setTextColor(on ? p.onSecondaryC : p.onSurfaceVar);
                t.setCompoundDrawablesRelativeWithIntrinsicBounds(on ? tinted(c, R.drawable.ic_m_check, p.onSecondaryC, 18) : null, null, null, null);
            }
        }
    }

    static Drawable tinted(Context c, int res, int color, int sizeDp) {
        Drawable d = c.getDrawable(res).mutate();
        d.setTint(color);
        d.setBounds(0, 0, dp(c, sizeDp), dp(c, sizeDp));
        return d;
    }

    /** Cip pilihan tunggal yang membalut ke baris baharu. Diletak dalam segmen kumpulan. */
    public static Chips chips(LinearLayout group, String title, String[] labels, int selected, IntConsumer pick) {
        Context c = group.getContext();
        Chips ch = new Chips();
        ch.p = pal(c);
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(c, 20), dp(c, 14), dp(c, 16), dp(c, 14));
        if (title != null) {
            TextView t = text(c, title, 16, ch.p.onSurface, false);
            t.setPadding(0, 0, 0, dp(c, 10));
            box.addView(t);
        }
        Flow flow = new Flow(c, dp(c, 8));
        for (int i = 0; i < labels.length; i++) {
            final int n = i;
            TextView t = text(c, labels[i], 14, ch.p.onSurfaceVar, true);
            t.setGravity(Gravity.CENTER_VERTICAL);
            t.setMinHeight(dp(c, 36));
            t.setCompoundDrawablePadding(dp(c, 6));
            t.setPadding(dp(c, 14), 0, dp(c, 14), 0);
            t.setOnClickListener(v -> { ch.select(n); pick.accept(n); });
            ch.items.add(t);
            flow.addView(t);
        }
        box.addView(flow);
        ch.view = box;
        ch.select(selected);
        group.addView(box, new LinearLayout.LayoutParams(-1, -2));
        return ch;
    }

    /** Susun atur aliran ringkas (anak membalut ke baris baharu). */
    static final class Flow extends ViewGroup {
        final int gap;
        Flow(Context c, int gap) { super(c); this.gap = gap; }

        @Override
        protected void onMeasure(int wSpec, int hSpec) {
            int maxW = MeasureSpec.getSize(wSpec);
            int x = 0, y = 0, rowH = 0;
            for (int i = 0; i < getChildCount(); i++) {
                View v = getChildAt(i);
                v.measure(MeasureSpec.makeMeasureSpec(maxW, MeasureSpec.AT_MOST), MeasureSpec.UNSPECIFIED);
                if (x > 0 && x + v.getMeasuredWidth() > maxW) { x = 0; y += rowH + gap; rowH = 0; }
                x += v.getMeasuredWidth() + gap;
                rowH = Math.max(rowH, v.getMeasuredHeight());
            }
            setMeasuredDimension(maxW, y + rowH);
        }

        @Override
        protected void onLayout(boolean ch, int l, int t, int r, int b) {
            int maxW = r - l, x = 0, y = 0, rowH = 0;
            for (int i = 0; i < getChildCount(); i++) {
                View v = getChildAt(i);
                if (x > 0 && x + v.getMeasuredWidth() > maxW) { x = 0; y += rowH + gap; rowH = 0; }
                v.layout(x, y, x + v.getMeasuredWidth(), y + v.getMeasuredHeight());
                x += v.getMeasuredWidth() + gap;
                rowH = Math.max(rowH, v.getMeasuredHeight());
            }
        }
    }

    // ------------------------------------------------------------------ jubin & hero
    /** Grid 2 lajur untuk jubin. */
    public static final class Grid {
        final LinearLayout root;
        LinearLayout cur;
        Grid(LinearLayout root) { this.root = root; }

        void add(View v) {
            Context c = root.getContext();
            if (cur == null || cur.getChildCount() == 2) {
                cur = new LinearLayout(c);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
                lp.topMargin = dp(c, 8);
                root.addView(cur, lp);
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -1, 1);
            if (cur.getChildCount() == 1) lp.leftMargin = dp(c, 8);
            cur.addView(v, lp);
        }
    }

    public static Grid grid(LinearLayout root) { return new Grid(root); }

    /** Jubin besar berwarna (tona M3). Pulangkan TextView ringkasan untuk dikemas kini. */
    public static TextView tile(Grid g, int iconRes, String title, String sub, int tone, Runnable onClick) {
        Context c = g.root.getContext();
        Pal p = pal(c);
        int bg = p.container(tone), fg = p.onContainer(tone);
        LinearLayout t = new LinearLayout(c);
        t.setOrientation(LinearLayout.VERTICAL);
        t.setMinimumHeight(dp(c, 132));
        t.setPadding(dp(c, 18), dp(c, 18), dp(c, 16), dp(c, 16));
        t.setBackground(ripple(c, rounded(c, bg, 28), fg));
        FrameLayout ib = new FrameLayout(c);
        ib.setBackground(rounded(c, alpha(fg, 0.10f), 16));
        ib.addView(icon(c, iconRes, fg, 24), new FrameLayout.LayoutParams(dp(c, 24), dp(c, 24), Gravity.CENTER));
        t.addView(ib, new LinearLayout.LayoutParams(dp(c, 48), dp(c, 48)));
        View spacer = new View(c);
        t.addView(spacer, new LinearLayout.LayoutParams(1, 0, 1));
        TextView tt = text(c, title, 17, fg, true);
        tt.setPadding(0, dp(c, 14), 0, 0);
        t.addView(tt);
        TextView st = text(c, sub == null ? "" : sub, 13, alpha(fg, 0.78f), false);
        t.addView(st);
        t.setOnClickListener(v -> onClick.run());
        g.add(t);
        return st;
    }

    /** Kad hero sudut besar (status utama halaman). */
    public static LinearLayout hero(LinearLayout root, int tone) {
        Context c = root.getContext();
        Pal p = pal(c);
        LinearLayout h = new LinearLayout(c);
        h.setOrientation(LinearLayout.VERTICAL);
        h.setPadding(dp(c, 22), dp(c, 22), dp(c, 22), dp(c, 22));
        h.setBackground(rounded(c, p.container(tone), 32));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(c, 12);
        root.addView(h, lp);
        return h;
    }

    /** Nombor besar + label (dalam hero atau grid). */
    public static TextView stat(LinearLayout parent, String label, String val, int fg) {
        Context c = parent.getContext();
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        TextView v = text(c, val, 30, fg, false);
        TextView t = text(c, label, 13, alpha(fg, 0.75f), false);
        l.addView(v);
        l.addView(t);
        parent.addView(l, new LinearLayout.LayoutParams(0, -2, 1));
        return v;
    }

    public static LinearLayout hrow(LinearLayout parent) {
        LinearLayout l = new LinearLayout(parent.getContext());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(parent.getContext(), 12);
        parent.addView(l, lp);
        return l;
    }

    // ------------------------------------------------------------------ butang
    public static final int BTN_FILLED = 0, BTN_TONAL = 1, BTN_TEXT = 2;

    public static TextView button(LinearLayout parent, String label, int style, Runnable onClick) {
        Context c = parent.getContext();
        Pal p = pal(c);
        int bg = style == BTN_FILLED ? p.primary : style == BTN_TONAL ? p.secondaryC : 0;
        int fg = style == BTN_FILLED ? p.onPrimary : style == BTN_TONAL ? p.onSecondaryC : p.primary;
        TextView b = text(c, label, 15, fg, true);
        b.setGravity(Gravity.CENTER);
        b.setMinHeight(dp(c, 48));
        b.setPadding(dp(c, 24), 0, dp(c, 24), 0);
        b.setBackground(ripple(c, rounded(c, bg, 24), fg));
        b.setOnClickListener(v -> onClick.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(c, 10);
        parent.addView(b, lp);
        return b;
    }
}
