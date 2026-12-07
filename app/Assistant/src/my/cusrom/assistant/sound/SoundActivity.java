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
        LinearLayout root = Ui.page(this, getString(R.string.sound_title), getString(R.string.sound_sub));
        Ui.Pal pal = Ui.pal(this);

        LinearLayout hero = Ui.hero(root, Ui.TONE_PRIMARY);
        heroTitle = Ui.text(this, "", 24, pal.onPrimaryC, false);
        heroSub = Ui.text(this, "", 14, Ui.alpha(pal.onPrimaryC, 0.8f), false);
        hero.addView(heroTitle);
        hero.addView(heroSub);

        LinearLayout g0 = Ui.group(root);
        ((LinearLayout.LayoutParams) g0.getLayoutParams()).topMargin = Ui.dp(this, 12);
        Ui.toggle(g0, R.drawable.ic_m_sound, getString(R.string.sound_brand), getString(R.string.sound_toggle_sub),
                p.getBoolean("enabled", true), on -> { p.edit().putBoolean("enabled", on).apply(); eng.apply(); refresh(); });

        Ui.section(root, getString(R.string.sound_sec_speaker));
        LinearLayout sp = Ui.group(root);
        Ui.chips(sp, getString(R.string.sound_presets), names(SoundEngine.SPEAKER_NAMES), p.getInt("sp_preset", 0), i -> choose("sp_", i));
        slider(sp, getString(R.string.sound_bass), "sp_bass");
        slider(sp, getString(R.string.sound_clarity_voice), "sp_clarity");
        slider(sp, getString(R.string.sound_loudness), "sp_loud");

        Ui.section(root, getString(R.string.sound_sec_head));
        LinearLayout hp = Ui.group(root);
        Ui.chips(hp, getString(R.string.sound_presets), names(SoundEngine.HEADPHONE_NAMES), p.getInt("hp_preset", 0), i -> choose("hp_", i));
        slider(hp, getString(R.string.sound_bass), "hp_bass");
        slider(hp, getString(R.string.sound_clarity), "hp_clarity");
        slider(hp, getString(R.string.sound_loudness), "hp_loud");

        Ui.note(root, getString(R.string.sound_note));
        refresh();
    }

    private String[] names(int[] ids) {
        String[] n = new String[ids.length];
        for (int i = 0; i < n.length; i++) n[i] = getString(ids[i]);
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
                v -> v == 50 ? getString(R.string.sound_default) : String.format(Locale.US, "%+d", v - 50),
                (v, done) -> { p.edit().putFloat(key, v / 100f).apply(); if (done) { eng.apply(); refresh(); } });
    }

    private void refresh() {
        boolean en = p.getBoolean("enabled", true);
        boolean head = eng.isHeadphone();
        int[] set = head ? SoundEngine.HEADPHONE_NAMES : SoundEngine.SPEAKER_NAMES;
        int idx = p.getInt(head ? "hp_preset" : "sp_preset", 0);
        heroTitle.setText(!en ? R.string.state_off : set[Math.max(0, Math.min(idx, set.length - 1))]);
        heroSub.setText(!en ? getString(R.string.sound_off_sub)
                : eng.active() ? getString(R.string.sound_active,
                        getString(head ? R.string.sound_out_head : R.string.sound_out_speaker))
                : getString(R.string.sound_unavailable));
    }
}
