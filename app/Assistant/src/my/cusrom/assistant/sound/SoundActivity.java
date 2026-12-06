package my.cusrom.assistant.sound;

import android.app.Activity;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.Locale;
import my.cusrom.assistant.R;
import my.cusrom.assistant.ui.Ui;

/** Bunyi › CusRom Sound */
public class SoundActivity extends Activity {
    private SoundEngine eng;
    private SharedPreferences p;
    private TextView heroTitle, heroSub;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        eng = SoundEngine.get(this);
        p = SoundEngine.prefs(this);
        LinearLayout root = Ui.page(this, "Sound", "Penala bunyi CusRom");
        Ui.Pal pal = Ui.pal(this);

        LinearLayout hero = Ui.hero(root, Ui.TONE_PRIMARY);
        heroTitle = Ui.text(this, "", 24, pal.onPrimaryC, false);
        heroSub = Ui.text(this, "", 14, Ui.alpha(pal.onPrimaryC, 0.8f), false);
        hero.addView(heroTitle);
        hero.addView(heroSub);

        LinearLayout g0 = Ui.group(root);
        ((LinearLayout.LayoutParams) g0.getLayoutParams()).topMargin = Ui.dp(this, 12);
        Ui.toggle(g0, R.drawable.ic_m_sound, "CusRom Sound", "EQ, pemampat & limiter untuk semua app",
                p.getBoolean("enabled", true), on -> { p.edit().putBoolean("enabled", on).apply(); eng.apply(); refresh(); });

        Ui.section(root, "Speaker phone");
        LinearLayout sp = Ui.group(root);
        Ui.chips(sp, "Pratetap", names(SoundEngine.SPEAKER), p.getInt("sp_preset", 0), i -> choose("sp_", i));
        slider(sp, "Bass", "sp_bass");
        slider(sp, "Kejelasan suara", "sp_clarity");
        slider(sp, "Kekuatan", "sp_loud");

        Ui.section(root, "Fon kepala & Bluetooth");
        LinearLayout hp = Ui.group(root);
        Ui.chips(hp, "Pratetap", names(SoundEngine.HEADPHONE), p.getInt("hp_preset", 0), i -> choose("hp_", i));
        slider(hp, "Bass", "hp_bass");
        slider(hp, "Kejelasan", "hp_clarity");
        slider(hp, "Kekuatan", "hp_loud");

        Ui.note(root, "Diproses oleh DynamicsProcessing asli Android: EQ 10 jalur, pemampat 3 jalur dan "
                + "limiter supaya bunyi lebih kuat & penuh tanpa pecah. Profil bertukar sendiri bila fon "
                + "kepala/Bluetooth disambung. App yang memainkan audio 'offload' mungkin tidak terkesan.");
        refresh();
    }

    private static String[] names(Object[][] presets) {
        String[] n = new String[presets.length];
        for (int i = 0; i < n.length; i++) n[i] = (String) presets[i][0];
        return n;
    }

    private void choose(String k, int i) {
        p.edit().putInt(k + "preset", i).apply();
        eng.apply();
        refresh();
    }

    /** 0..100 dipaparkan sebagai -50..+50 (tengah = asal pratetap). */
    private void slider(LinearLayout g, String label, String key) {
        Ui.slider(g, label, 100, Math.round(p.getFloat(key, 0.5f) * 100),
                v -> v == 50 ? "Asal" : String.format(Locale.US, "%+d", v - 50),
                (v, done) -> { p.edit().putFloat(key, v / 100f).apply(); if (done) { eng.apply(); refresh(); } });
    }

    private void refresh() {
        boolean en = p.getBoolean("enabled", true);
        boolean head = eng.isHeadphone();
        Object[][] set = head ? SoundEngine.HEADPHONE : SoundEngine.SPEAKER;
        int idx = p.getInt(head ? "hp_preset" : "sp_preset", 0);
        heroTitle.setText(!en ? "Mati" : (String) set[Math.min(idx, set.length - 1)][0]);
        heroSub.setText(!en ? "Bunyi asal tanpa pemprosesan"
                : eng.active() ? "Aktif · " + (head ? "fon kepala / Bluetooth" : "speaker phone")
                : "Tak dapat diaktifkan pada output semasa");
    }
}
