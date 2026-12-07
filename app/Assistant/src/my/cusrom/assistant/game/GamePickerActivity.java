package my.cusrom.assistant.game;

import android.app.Activity;
import android.os.Bundle;
import android.widget.LinearLayout;
import java.util.Set;
import my.cusrom.assistant.R;
import my.cusrom.assistant.helper.Features;
import my.cusrom.assistant.ui.AppPicker;
import my.cusrom.assistant.ui.Ui;

/** Game Space › Tambah: senarai semua app dengan suis "ini game". */
public class GamePickerActivity extends Activity {
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = Ui.page(this, getString(R.string.game_add_title), getString(R.string.game_note));
        AppPicker.build(root, pkg -> GameSpace.isGame(this, pkg), (pkg, on) -> {
            Set<String> gs = Features.set(this, "games"), n = Features.set(this, "not_games");
            if (on) { gs.add(pkg); n.remove(pkg); } else { gs.remove(pkg); n.add(pkg); }
            Features.putSet(this, "games", gs);
            Features.putSet(this, "not_games", n);
        });
    }
}
