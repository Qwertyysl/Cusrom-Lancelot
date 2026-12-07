package my.cusrom.assistant.sound;

import android.app.Activity;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import java.util.Locale;
import my.cusrom.assistant.R;
import my.cusrom.assistant.ui.Ui;

/**
 * Bunyi › CusRom Sound. Gelangsar menunjukkan nilai SEBENAR (dB) = nilai pratetap + laras pengguna,
 * jadi ia bergerak bila pratetap ditukar. Graf & enjin guna SoundEngine.curve() yang sama.
 */
public class SoundActivity extends Activity {
    /** Julat gelangsar (langkah 0.5 dB): bass/kejelasan -12..+12 dB; kekuatan -6..+4 dB (limiter RMS). */
    private static final float STEP = 0.5f;
    private static final float[] MIN_DB = {-12f, -12f, -6f}, MAX_DB = {12f, 12f, 4f};
    private static final String[] KEYS = {"bass_db", "clarity_db", "loud_db"};

    private SoundEngine eng;
    private SharedPreferences p;
    private TextView heroTitle, heroSub;
    private EqGraph graph;
    private final SeekBar[][] bars = new SeekBar[2][3];   // [fon kepala?][bass, kejelasan, kekuatan]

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
        graph = new EqGraph(this, pal.onPrimaryC, Ui.alpha(pal.onPrimaryC, 0.55f));
        LinearLayout.LayoutParams gl = new LinearLayout.LayoutParams(-1, Ui.dp(this, 120));
        gl.topMargin = Ui.dp(this, 14);
        hero.addView(graph, gl);

        LinearLayout g0 = Ui.group(root);
        ((LinearLayout.LayoutParams) g0.getLayoutParams()).topMargin = Ui.dp(this, 12);
        Ui.toggle(g0, R.drawable.ic_m_sound, getString(R.string.sound_brand), getString(R.string.sound_toggle_sub),
                p.getBoolean("enabled", true), on -> { p.edit().putBoolean("enabled", on).apply(); eng.apply(); refresh(); });

        Ui.section(root, getString(R.string.sound_sec_speaker));
        LinearLayout sp = Ui.group(root);
        Ui.chips(sp, getString(R.string.sound_presets), names(SoundEngine.SPEAKER_NAMES), p.getInt("sp_preset", 0), i -> choose(false, i));
        bars[0][0] = slider(sp, getString(R.string.sound_bass), false, 0);
        bars[0][1] = slider(sp, getString(R.string.sound_clarity_voice), false, 1);
        bars[0][2] = slider(sp, getString(R.string.sound_loudness), false, 2);

        Ui.section(root, getString(R.string.sound_sec_head));
        LinearLayout hp = Ui.group(root);
        Ui.chips(hp, getString(R.string.sound_presets), names(SoundEngine.HEADPHONE_NAMES), p.getInt("hp_preset", 0), i -> choose(true, i));
        bars[1][0] = slider(hp, getString(R.string.sound_bass), true, 0);
        bars[1][1] = slider(hp, getString(R.string.sound_clarity), true, 1);
        bars[1][2] = slider(hp, getString(R.string.sound_loudness), true, 2);

        Ui.note(root, getString(R.string.sound_note));
        refresh();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    private String[] names(int[] ids) {
        String[] n = new String[ids.length];
        for (int i = 0; i < n.length; i++) n[i] = getString(ids[i]);
        return n;
    }

    private static String k(boolean hp) { return hp ? "hp_" : "sp_"; }

    private float base(boolean hp, int which) {
        return SoundEngine.presetLevels(hp, p.getInt(k(hp) + "preset", 0))[which];
    }

    private float valueDb(boolean hp, int which) {
        return base(hp, which) + p.getFloat(k(hp) + KEYS[which], 0f);
    }

    private static int max(int w) { return Math.round((MAX_DB[w] - MIN_DB[w]) / STEP); }
    private static int toPos(int w, float db) { return Math.max(0, Math.min(max(w), Math.round((db - MIN_DB[w]) / STEP))); }
    private static float toDb(int w, int pos) { return MIN_DB[w] + pos * STEP; }

    /** Pratetap baharu: laras pengguna dikosongkan, gelangsar bergerak ke nilai pratetap. */
    private void choose(boolean hp, int i) {
        SharedPreferences.Editor e = p.edit().putInt(k(hp) + "preset", i);
        for (String key : KEYS) e.remove(k(hp) + key);
        e.apply();
        for (int w = 0; w < 3; w++) bars[hp ? 1 : 0][w].setProgress(toPos(w, valueDb(hp, w)));
        eng.apply();
        refresh();
    }

    private SeekBar slider(LinearLayout g, String label, boolean hp, int which) {
        return Ui.slider(g, label, max(which), toPos(which, valueDb(hp, which)),
                v -> {
                    float db = toDb(which, v);
                    String s = String.format(Locale.US, "%+.1f dB", db);
                    return Math.abs(db - base(hp, which)) < 0.01f ? s + " · " + getString(R.string.sound_default) : s;
                },
                (v, done) -> {
                    p.edit().putFloat(k(hp) + KEYS[which], toDb(which, v) - base(hp, which)).apply();
                    if (hp == eng.isHeadphone()) graph.set(SoundEngine.curve(p, hp, eng.currentGame(), null));
                    if (done) { eng.apply(); refresh(); }
                });
    }

    private void refresh() {
        boolean en = p.getBoolean("enabled", true);
        boolean head = eng.isHeadphone();
        int[] set = head ? SoundEngine.HEADPHONE_NAMES : SoundEngine.SPEAKER_NAMES;
        int idx = p.getInt(head ? "hp_preset" : "sp_preset", 0);
        heroTitle.setText(!en ? R.string.state_off : set[Math.max(0, Math.min(idx, set.length - 1))]);
        String err = eng.lastError;
        heroSub.setText(!en ? getString(R.string.sound_off_sub)
                : eng.active() ? getString(R.string.sound_active,
                        getString(head ? R.string.sound_out_head : R.string.sound_out_speaker))
                : err != null ? getString(R.string.sound_unavailable) + "\n" + err
                : getString(R.string.sound_unavailable));
        graph.set(SoundEngine.curve(p, head, eng.currentGame(), null));
        graph.setAlpha(en && eng.active() ? 1f : 0.4f);
    }
}
