package my.cusrom.assistant.game;

import android.app.Activity;
import android.app.NotificationManager;
import android.content.Intent;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.LinearLayout;
import java.util.Set;
import my.cusrom.assistant.R;
import my.cusrom.assistant.helper.Features;
import my.cusrom.assistant.ui.AppPicker;
import my.cusrom.assistant.ui.Ui;

/** Settings › Game Space */
public class GameSpaceActivity extends Activity {
    private Ui.Row dndRow;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = Ui.page(this, "Game Space", "Mod prestasi, FPS & fokus semasa bermain");
        LinearLayout g0 = Ui.group(root);
        ((LinearLayout.LayoutParams) g0.getLayoutParams()).topMargin = Ui.dp(this, 12);
        toggle(g0, R.drawable.ic_m_game, "Game Space", "Aktif sendiri bila game dibuka", "game_enabled", true);

        Ui.section(root, "Semasa bermain");
        LinearLayout g = Ui.group(root);
        toggle(g, 0, "Panel terapung", "Ketik garisan di tepi kiri: FPS, suhu, screenshot, mod", "game_panel", true);
        toggle(g, 0, "Jangan Ganggu", "Sekat notifikasi timbul", "game_dnd", true);
        toggle(g, 0, "Sekat panggilan masuk", null, "game_block_calls", false);
        toggle(g, 0, "Kunci kecerahan", "Matikan auto-kecerahan semasa bermain", "game_bright", false);
        dndRow = Ui.nav(g, 0, "Akses Jangan Ganggu", null,
                () -> startActivity(new Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)));

        Ui.section(root, "Game");
        AppPicker.build(root, pkg -> GameSpace.isGame(this, pkg), (pkg, on) -> {
            Set<String> gs = Features.set(this, "games"), n = Features.set(this, "not_games");
            if (on) { gs.add(pkg); n.remove(pkg); } else { gs.remove(pkg); n.add(pkg); }
            Features.putSet(this, "games", gs);
            Features.putSet(this, "not_games", n);
        });
        Ui.note(root, "Game dikesan automatik (kategori Game). Hidupkan/matikan untuk ubah.");
    }

    @Override
    protected void onResume() {
        super.onResume();
        boolean ok = getSystemService(NotificationManager.class).isNotificationPolicyAccessGranted();
        dndRow.setSub(ok ? "Dibenarkan" : "Perlu dibenarkan sekali untuk Assistant");
        if (ok) {
            try { GameSpace.ruleId(this, getSystemService(NotificationManager.class)); } catch (Exception ignored) { }
        }
        Features.sync(this);
    }

    private void toggle(LinearLayout g, int icon, String label, String sub, String key, boolean def) {
        Ui.toggle(g, icon, label, sub, Features.on(this, key, def), on -> {
            Features.put(this, key, on);
            if (key.equals("game_block_calls")) {
                try { GameSpace.ruleId(this, getSystemService(NotificationManager.class)); } catch (Exception ignored) { }
            }
            Features.sync(this);
        });
    }
}
