package my.cusrom.battery.ui;

import android.app.Activity;
import android.content.Context;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.ScrollView;
import android.widget.TextView;

/** Pembantu UI ringkas supaya halaman CusROM nampak seperti halaman Settings biasa. */
public final class Ui {
    public static int dp(Context c, float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, c.getResources().getDisplayMetrics());
    }

    public static LinearLayout page(Activity a, String title) {
        a.setTitle(title);
        if (a.getActionBar() != null) a.getActionBar().setDisplayHomeAsUpEnabled(true);
        ScrollView sv = new ScrollView(a);
        LinearLayout root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(a, 16), dp(a, 8), dp(a, 16), dp(a, 24));
        sv.addView(root);
        a.setContentView(sv);
        return root;
    }

    public static TextView header(LinearLayout root, String text) {
        TextView t = new TextView(root.getContext());
        t.setText(text);
        t.setTextSize(14);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(accent(root.getContext()));
        t.setPadding(0, dp(root.getContext(), 20), 0, dp(root.getContext(), 6));
        root.addView(t);
        return t;
    }

    public static TextView note(LinearLayout root, String text) {
        TextView t = new TextView(root.getContext());
        t.setText(text);
        t.setTextSize(13);
        t.setPadding(0, dp(root.getContext(), 8), 0, dp(root.getContext(), 8));
        root.addView(t);
        return t;
    }

    /** Baris dua-lajur: label kiri, nilai kanan. Pulangkan TextView nilai. */
    public static TextView row(LinearLayout root, String label, String value) {
        Context c = root.getContext();
        LinearLayout l = new LinearLayout(c);
        l.setPadding(0, dp(c, 12), 0, dp(c, 12));
        TextView a = new TextView(c);
        a.setText(label);
        a.setTextSize(16);
        TextView b = new TextView(c);
        b.setText(value);
        b.setTextSize(16);
        b.setGravity(Gravity.END);
        l.addView(a, new LinearLayout.LayoutParams(0, -2, 1));
        l.addView(b, new LinearLayout.LayoutParams(-2, -2));
        root.addView(l);
        return b;
    }

    public static RadioButton radio(LinearLayout root, String title, String sub, View.OnClickListener l) {
        Context c = root.getContext();
        RadioButton r = new RadioButton(c);
        r.setText(sub == null ? title : title + "\n" + sub);
        r.setTextSize(16);
        r.setPadding(dp(c, 8), dp(c, 12), 0, dp(c, 12));
        r.setOnClickListener(l);
        root.addView(r);
        return r;
    }

    public static int accent(Context c) {
        TypedValue tv = new TypedValue();
        c.getTheme().resolveAttribute(android.R.attr.colorAccent, tv, true);
        return tv.data;
    }
}
