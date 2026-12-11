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
    static final int[][] UPSTREAM = {   // {nama, keterangan} (R.string)
        {R.string.up_aosp, R.string.up_aosp_desc},
        {R.string.up_lineage, R.string.up_lineage_desc},
        {R.string.up_maint, R.string.up_maint_desc},
        {R.string.up_cip, R.string.up_cip_desc},
        {R.string.up_mtg, R.string.up_mtg_desc},
        {R.string.up_fonts, R.string.up_fonts_license},
        {R.string.up_iconpacks, R.string.up_iconpacks_desc},
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = Ui.page(this, getString(R.string.contributors_page), romName());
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
        names.addView(Ui.text(this, getString(R.string.contrib_builder_role), 14, Ui.alpha(p.onPrimaryC, 0.8f), false));
        row.addView(names, new LinearLayout.LayoutParams(0, -2, 1));
        hero.addView(row);
        // 7 ketukan pantas pada kad pembina -> easter egg
        hero.setOnClickListener(v -> tap());

        Ui.section(root, getString(R.string.contrib_built_on));
        LinearLayout g = Ui.group(root);
        for (int[] u : UPSTREAM) Ui.row(g, 0, getString(u[0]), getString(u[1]), null);

        Ui.section(root, getString(R.string.contrib_features));
        LinearLayout f = Ui.group(root);
        Ui.row(f, R.drawable.ic_m_sound, "CusRom Sound, Game Space, Assistant", getString(R.string.contrib_written), null);
        Ui.row(f, R.drawable.ic_m_battery, getString(R.string.contrib_kernel),
                getString(R.string.kernel_fmt, System.getProperty("os.version", "")), null);
        Ui.nav(Ui.group(root), R.drawable.ic_m_info, getString(R.string.log_share), getString(R.string.log_share_sub),
                () -> LogShare.share(this));
        Ui.note(root, getString(R.string.contrib_note));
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

    /** Nama build: "CusRom 20261211 R1" (build lama tanpa ro.cusrom.build: versi Lineage). */
    public static String romName() {
        String b = prop("ro.cusrom.build");
        if (!b.isEmpty()) return "CusRom " + b;
        String v = prop("ro.lineage.version");
        return v.startsWith("CusRom") ? v : "CusRom " + v;
    }

    public static String prop(String k) {
        try {
            return (String) Class.forName("android.os.SystemProperties").getMethod("get", String.class, String.class).invoke(null, k, "");
        } catch (Throwable t) { return ""; }
    }
}
