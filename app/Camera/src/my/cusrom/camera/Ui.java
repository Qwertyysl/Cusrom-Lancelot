package my.cusrom.camera;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.TextView;
import my.cusrom.glass.GlassKit;

final class Ui {
    /** Aksen ikut tema sistem (nama lama dikekalkan): diisi oleh init() dari warna dinamik. */
    static int YELLOW = 0xFFFFD60A, INK = 0xFF1A1400;
    static final int GREY = 0xFF8E8E93, GLASS = 0xA0282830, TILE = 0x24FFFFFF;

    /** Tema kaca hidup (UI/UX); panel kamera berada atas pratonton langsung jadi tiada latar kabur. */
    static boolean glass;

    /** Panel atas pratonton: lebih lut cahaya dalam tema kaca. */
    static int panel(int solid) { return glass ? (solid & 0x00FFFFFF) | 0xC4000000 : solid; }

    static void init(Context c) {
        glass = GlassKit.on(c);
        try {
            YELLOW = c.getColor(android.R.color.system_accent1_200);
            INK = c.getColor(android.R.color.system_accent1_900);
        } catch (Exception ignored) { }
    }

    static int dp(Context c, float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, c.getResources().getDisplayMetrics()));
    }

    static GradientDrawable round(int color, float radiusPx) {
        int a = color >>> 24;
        GradientDrawable d = glass && a > 0 && a < 0xF0 ? new GlassKit.Pane(true) : new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(radiusPx);
        return d;
    }

    static TextView text(Context c, String s, float sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setTypeface(Typeface.create("sans-serif", bold ? Typeface.BOLD : Typeface.NORMAL));
        t.setGravity(Gravity.CENTER);
        t.setIncludeFontPadding(false);
        return t;
    }
}
