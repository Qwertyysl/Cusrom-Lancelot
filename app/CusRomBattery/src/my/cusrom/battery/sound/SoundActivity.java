package my.cusrom.battery.sound;

import android.app.Activity;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import my.cusrom.battery.ui.Ui;

/** Bunyi › CusRom Sound */
public class SoundActivity extends Activity {
    private SoundEngine eng;
    private SharedPreferences p;
    private TextView status;
    private final List<RadioButton> sp = new ArrayList<>(), hp = new ArrayList<>();

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        eng = SoundEngine.get(this);
        p = SoundEngine.prefs(this);
        LinearLayout root = Ui.page(this, "CusRom Sound");
        Switch on = new Switch(this);
        on.setText("CusRom Sound");
        on.setTextSize(18);
        on.setChecked(p.getBoolean("enabled", true));
        on.setOnCheckedChangeListener((v, c) -> { p.edit().putBoolean("enabled", c).apply(); eng.apply(); refresh(); });
        root.addView(on);
        status = Ui.note(root, "");

        Ui.header(root, "Speaker phone");
        for (int i = 0; i < SoundEngine.SPEAKER.length; i++) {
            final int n = i;
            sp.add(Ui.radio(root, (String) SoundEngine.SPEAKER[i][0], null, v -> choose("sp_", n)));
        }
        slider(root, "Bass (speaker)", "sp_bass");
        slider(root, "Kejelasan suara (speaker)", "sp_clarity");
        slider(root, "Kekuatan (speaker)", "sp_loud");

        Ui.header(root, "Fon kepala & Bluetooth");
        for (int i = 0; i < SoundEngine.HEADPHONE.length; i++) {
            final int n = i;
            hp.add(Ui.radio(root, (String) SoundEngine.HEADPHONE[i][0], null, v -> choose("hp_", n)));
        }
        slider(root, "Bass (fon kepala)", "hp_bass");
        slider(root, "Kejelasan (fon kepala)", "hp_clarity");
        slider(root, "Kekuatan (fon kepala)", "hp_loud");

        Ui.note(root, "Diproses oleh kesan DynamicsProcessing asli Android: EQ 10 jalur, pemampat 3 jalur "
                + "dan limiter supaya bunyi lebih kuat & penuh tanpa pecah. Profil bertukar sendiri bila "
                + "fon kepala/Bluetooth disambung. Sesetengah app yang memainkan audio 'offload' mungkin "
                + "tidak terkesan.");
        refresh();
    }

    private void choose(String k, int i) {
        p.edit().putInt(k + "preset", i).apply();
        eng.apply();
        refresh();
    }

    private void slider(LinearLayout root, String label, String key) {
        TextView t = new TextView(this);
        t.setText(label);
        t.setPadding(0, Ui.dp(this, 10), 0, 0);
        root.addView(t);
        SeekBar s = new SeekBar(this);
        s.setMax(100);
        s.setProgress(Math.round(p.getFloat(key, 0.5f) * 100));
        s.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int v, boolean u) { if (u) p.edit().putFloat(key, v / 100f).apply(); }
            @Override public void onStartTrackingTouch(SeekBar sb) { }
            @Override public void onStopTrackingTouch(SeekBar sb) { eng.apply(); refresh(); }
        });
        root.addView(s);
    }

    private void refresh() {
        int a = p.getInt("sp_preset", 0), h = p.getInt("hp_preset", 0);
        for (int i = 0; i < sp.size(); i++) sp.get(i).setChecked(i == a);
        for (int i = 0; i < hp.size(); i++) hp.get(i).setChecked(i == h);
        boolean en = p.getBoolean("enabled", true);
        status.setText(!en ? "Mati — bunyi asal tanpa pemprosesan."
                : eng.active() ? "Aktif · sedang guna profil " + (eng.isHeadphone() ? "fon kepala" : "speaker")
                : "Tidak dapat diaktifkan pada output semasa (lihat log CusRomSound).");
    }

    @Override public boolean onNavigateUp() { finish(); return true; }
}
