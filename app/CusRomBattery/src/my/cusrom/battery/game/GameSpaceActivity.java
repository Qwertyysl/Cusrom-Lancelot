package my.cusrom.battery.game;

import android.app.Activity;
import android.app.NotificationManager;
import android.content.Intent;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.Switch;
import java.util.Set;
import my.cusrom.battery.helper.Features;
import my.cusrom.battery.ui.AppPicker;
import my.cusrom.battery.ui.Ui;

/** Settings › Game Space */
public class GameSpaceActivity extends Activity {
    private Button dndBtn;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = Ui.page(this, "Game Space");
        toggle(root, "Game Space", "game_enabled", true);
        Ui.note(root, "Bila game dibuka: mod prestasi game, power HAL mod GAME, dan panel di tepi kiri "
                + "skrin (ketik garisan kecil) dengan FPS sebenar, suhu, screenshot & pilihan mod.");
        Ui.header(root, "Semasa bermain");
        toggle(root, "Panel terapung (FPS & butang pantas)", "game_panel", true);
        toggle(root, "Jangan Ganggu: sekat notifikasi timbul", "game_dnd", true);
        toggle(root, "Sekat panggilan masuk juga", "game_block_calls", false);
        toggle(root, "Kunci kecerahan (matikan auto-kecerahan)", "game_bright", false);
        dndBtn = new Button(this);
        dndBtn.setAllCaps(false);
        dndBtn.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)));
        root.addView(dndBtn);

        Ui.header(root, "Game");
        Ui.note(root, "Game dikesan automatik (kategori Game). Tanda/nyahtanda untuk ubah.");
        AppPicker.build(root, pkg -> GameSpace.isGame(this, pkg), (pkg, on) -> {
            Set<String> g = Features.set(this, "games"), n = Features.set(this, "not_games");
            if (on) { g.add(pkg); n.remove(pkg); } else { g.remove(pkg); n.add(pkg); }
            Features.putSet(this, "games", g);
            Features.putSet(this, "not_games", n);
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        boolean ok = getSystemService(NotificationManager.class).isNotificationPolicyAccessGranted();
        dndBtn.setText(ok ? "Akses Jangan Ganggu: dibenarkan ✓"
                : "Benarkan akses Jangan Ganggu untuk CusROM Services (sekali sahaja)");
        if (ok) {
            try { GameSpace.ruleId(this, getSystemService(NotificationManager.class)); } catch (Exception ignored) { }
        }
        Features.sync(this);
    }

    private void toggle(LinearLayout root, String label, String key, boolean def) {
        Switch s = new Switch(this);
        s.setText(label);
        s.setTextSize(16);
        s.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 10));
        s.setChecked(Features.on(this, key, def));
        s.setOnCheckedChangeListener((v, on) -> {
            Features.put(this, key, on);
            if (key.equals("game_block_calls")) {
                try { GameSpace.ruleId(this, getSystemService(NotificationManager.class)); } catch (Exception ignored) { }
            }
        });
        root.addView(s);
    }

    @Override public boolean onNavigateUp() { finish(); return true; }
}
