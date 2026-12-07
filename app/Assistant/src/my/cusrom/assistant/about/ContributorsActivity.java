package my.cusrom.assistant.about;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.widget.LinearLayout;
import android.widget.TextView;
import my.cusrom.assistant.R;
import my.cusrom.assistant.ui.Ui;

/** Tentang phone › Penyumbang CusRom (ganti awan penyumbang LineageOS). */
public class ContributorsActivity extends Activity {
    public static final String BUILDER = "Muhammad Nazmi";
    private final long[] hits = new long[7];

    /** Projek sumber terbuka yang menjadi asas CusRom (atribusi dikehendaki lesen). */
    static final String[][] UPSTREAM = {
        {"Android Open Source Project", "Asas sistem Android · Apache 2.0"},
        {"LineageOS", "Asas ROM & sokongan peranti lancelot · Apache 2.0"},
        {"Penyelenggara peranti Redmi 9 (lancelot)", "Pokok peranti, vendor & kernel asas · GPL-2.0"},
        {"Civil Infrastructure Platform", "Patch keselamatan kernel 4.19 SLTS · GPL-2.0"},
        {"MindTheGapps", "Perkhidmatan Google minimum"},
        {"Fon Inter, Manrope, Lexend, Nunito, Outfit", "SIL Open Font License 1.1"},
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = Ui.page(this, "Penyumbang", "CusRom " + prop("ro.lineage.version"));
        Ui.Pal p = Ui.pal(this);

        LinearLayout hero = Ui.hero(root, Ui.TONE_PRIMARY);
        LinearLayout row = new LinearLayout(this);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        TextView av = Ui.text(this, initials(BUILDER), 22, p.onPrimary, false);
        av.setGravity(android.view.Gravity.CENTER);
        android.graphics.drawable.GradientDrawable circle = new android.graphics.drawable.GradientDrawable();
        circle.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        circle.setColor(p.primary);
        av.setBackground(circle);
        int s = Ui.dp(this, 60);
        row.addView(av, new LinearLayout.LayoutParams(s, s));
        LinearLayout names = new LinearLayout(this);
        names.setOrientation(LinearLayout.VERTICAL);
        names.setPadding(Ui.dp(this, 16), 0, 0, 0);
        names.addView(Ui.text(this, BUILDER, 20, p.onPrimaryC, true));
        names.addView(Ui.text(this, "Pembina CusRom & kernel ProjectSiKucing", 14, Ui.alpha(p.onPrimaryC, 0.8f), false));
        row.addView(names, new LinearLayout.LayoutParams(0, -2, 1));
        hero.addView(row);
        // 7 ketukan pantas pada kad pembina -> easter egg
        hero.setOnClickListener(v -> tap());

        Ui.section(root, "Dibina di atas");
        LinearLayout g = Ui.group(root);
        for (String[] u : UPSTREAM) Ui.row(g, 0, u[0], u[1], null);

        Ui.section(root, "Ciri CusRom");
        LinearLayout f = Ui.group(root);
        Ui.row(f, R.drawable.ic_m_sound, "CusRom Sound, Game Space, Assistant", "Ditulis khas untuk CusRom", null);
        Ui.row(f, R.drawable.ic_m_battery, "Kernel ProjectSiKucing", "Kernel " + System.getProperty("os.version", ""), null);
        Ui.note(root, "Notis lesen penuh: Tentang phone › Maklumat undang-undang. Sumber kernel tersedia "
                + "di repositori projek mengikut GPL-2.0.");
    }

    private void tap() {
        System.arraycopy(hits, 1, hits, 0, hits.length - 1);
        hits[hits.length - 1] = SystemClock.uptimeMillis();
        if (hits[0] >= SystemClock.uptimeMillis() - 2500) {
            startActivity(new Intent(this, ShapeGardenActivity.class));
            java.util.Arrays.fill(hits, 0);
        }
    }

    static String initials(String n) {
        StringBuilder sb = new StringBuilder();
        for (String w : n.trim().split("\\s+")) if (!w.isEmpty() && sb.length() < 2) sb.append(Character.toUpperCase(w.charAt(0)));
        return sb.toString();
    }

    public static String prop(String k) {
        try {
            return (String) Class.forName("android.os.SystemProperties").getMethod("get", String.class, String.class).invoke(null, k, "");
        } catch (Throwable t) { return ""; }
    }
}
