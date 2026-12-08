package my.cusrom.assistant.pc.shell;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Gaya Mod PC: warna tema sistem (Monet), terang/gelap ikut sistem. Dimuat semula setiap kali bar dibina. */
final class Look {
    static int BAR = 0xF2121620, FLY = 0xFA1C212A, BORDER = 0xFF39424F, CARD = 0xFF232933,
            TILE = 0xFF2A313C, TILE_ON = 0xFF2E5E58, ON_TILE_ON = 0xFFB9F2EA,
            TEXT = 0xFFE8ECF1, TEXT2 = 0xFFC3CBD6, TEXT3 = 0xFF9AA4B2,
            ACCENT = 0xFF3DD6C4, ON_ACCENT = 0xFF062421, HOVER = 0xFF2A313C;

    private Look() { }

    static void load(Context c) {
        boolean dark = (c.getResources().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        int n1 = dark ? android.R.color.system_neutral1_900 : android.R.color.system_neutral1_50;
        BAR = (0xF2 << 24) | (c.getColor(n1) & 0xFFFFFF);
        FLY = (0xFA << 24) | (c.getColor(dark ? android.R.color.system_neutral1_800 : android.R.color.system_neutral1_10) & 0xFFFFFF);
        BORDER = c.getColor(dark ? android.R.color.system_neutral2_700 : android.R.color.system_neutral2_200);
        CARD = c.getColor(dark ? android.R.color.system_neutral2_800 : android.R.color.system_neutral2_50);
        TILE = c.getColor(dark ? android.R.color.system_neutral2_700 : android.R.color.system_neutral2_100);
        HOVER = TILE;
        TILE_ON = c.getColor(dark ? android.R.color.system_accent1_700 : android.R.color.system_accent1_100);
        ON_TILE_ON = c.getColor(dark ? android.R.color.system_accent1_100 : android.R.color.system_accent1_900);
        TEXT = c.getColor(dark ? android.R.color.system_neutral1_50 : android.R.color.system_neutral1_900);
        TEXT2 = c.getColor(dark ? android.R.color.system_neutral2_200 : android.R.color.system_neutral2_700);
        TEXT3 = c.getColor(dark ? android.R.color.system_neutral2_400 : android.R.color.system_neutral2_500);
        ACCENT = c.getColor(dark ? android.R.color.system_accent1_200 : android.R.color.system_accent1_600);
        ON_ACCENT = c.getColor(dark ? android.R.color.system_accent1_800 : android.R.color.system_accent1_0);
    }

    static int dp(Context c, float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, c.getResources().getDisplayMetrics()));
    }

    static GradientDrawable round(Context c, int color, float rDp, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(c, rDp));
        if (stroke != 0) g.setStroke(Math.max(1, dp(c, 1)), stroke);
        return g;
    }

    /** Latar boleh-tekan: warna asas + riak. */
    static Drawable press(Context c, int color, float rDp) {
        GradientDrawable mask = round(c, 0xFFFFFFFF, rDp, 0);
        return new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), round(c, color, rDp, 0), mask);
    }

    static ImageView icon(Context c, int res, int tint, int sizeDp) {
        ImageView v = new ImageView(c);
        v.setImageResource(res);
        if (tint != 0) v.setImageTintList(ColorStateList.valueOf(tint));
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(c, sizeDp), dp(c, sizeDp)));
        return v;
    }

    static TextView text(Context c, CharSequence s, float sp, int color, boolean medium) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setIncludeFontPadding(false);
        if (medium) t.setTypeface(Typeface.create(Typeface.DEFAULT, 500, false));
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        return t;
    }

    static LinearLayout row(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    static LinearLayout col(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    /** Ikon bateri kecil: bingkai + isi ikut peratus (hijau-teal bila mengecas). */
    static final class Battery extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int pct = 100;
        private boolean charging;

        Battery(Context c) { super(c); }

        void set(int pct, boolean charging) {
            this.pct = Math.max(0, Math.min(100, pct));
            this.charging = charging;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas cv) {
            float d = getResources().getDisplayMetrics().density;
            float w = getWidth() - 2.5f * d, h = getHeight();
            float sw = 1.3f * d;
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(sw);
            p.setColor(TEXT);
            RectF r = new RectF(sw / 2, sw / 2, w - sw / 2, h - sw / 2);
            cv.drawRoundRect(r, 2.5f * d, 2.5f * d, p);
            p.setStyle(Paint.Style.FILL);
            cv.drawRoundRect(new RectF(w + 0.5f * d, h * 0.3f, w + 2.2f * d, h * 0.7f), d, d, p);
            float in = sw + 0.9f * d;
            float fw = (w - 2 * in) * pct / 100f;
            p.setColor(charging ? ACCENT : pct <= 15 ? 0xFFFF6B5B : TEXT);
            cv.drawRoundRect(new RectF(in, in, in + fw, h - in), d, d, p);
        }
    }
}
