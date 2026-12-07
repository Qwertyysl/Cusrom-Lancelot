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
        LinearLayout root = Ui.page(this, getString(R.string.game_space), getString(R.string.game_sub));
        LinearLayout g0 = Ui.group(root);
        ((LinearLayout.LayoutParams) g0.getLayoutParams()).topMargin = Ui.dp(this, 12);
        toggle(g0, R.drawable.ic_m_game, R.string.game_space, R.string.game_auto_sub, "game_enabled", true);

        Ui.section(root, getString(R.string.game_sec_playing));
        LinearLayout g = Ui.group(root);
        toggle(g, 0, R.string.game_panel, R.string.game_panel_sub, "game_panel", true);
        toggle(g, 0, R.string.game_dnd, R.string.game_dnd_sub, "game_dnd", true);
        toggle(g, 0, R.string.game_block_calls, 0, "game_block_calls", false);
        toggle(g, 0, R.string.game_bright, R.string.game_bright_sub, "game_bright", false);
        dndRow = Ui.nav(g, 0, getString(R.string.game_dnd_access), null,
                () -> startActivity(new Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)));

        Ui.section(root, getString(R.string.game_sec_games));
        AppPicker.build(root, pkg -> GameSpace.isGame(this, pkg), (pkg, on) -> {
            Set<String> gs = Features.set(this, "games"), n = Features.set(this, "not_games");
            if (on) { gs.add(pkg); n.remove(pkg); } else { gs.remove(pkg); n.add(pkg); }
            Features.putSet(this, "games", gs);
            Features.putSet(this, "not_games", n);
        });
        Ui.note(root, getString(R.string.game_note));
    }

    @Override
    protected void onResume() {
        super.onResume();
        boolean ok = getSystemService(NotificationManager.class).isNotificationPolicyAccessGranted();
        dndRow.setSub(getString(ok ? R.string.game_dnd_granted : R.string.game_dnd_needed));
        if (ok) {
            try { GameSpace.ruleId(this, getSystemService(NotificationManager.class)); } catch (Exception ignored) { }
        }
        Features.sync(this);
    }

    /** label/sub = R.string (sub 0 = tiada ringkasan). */
    private void toggle(LinearLayout g, int icon, int label, int sub, String key, boolean def) {
        Ui.toggle(g, icon, getString(label), sub == 0 ? null : getString(sub), Features.on(this, key, def), on -> {
            Features.put(this, key, on);
            if (key.equals("game_block_calls")) {
                try { GameSpace.ruleId(this, getSystemService(NotificationManager.class)); } catch (Exception ignored) { }
            }
            Features.sync(this);
        });
    }
}
