package my.cusrom.assistant.torch;

import android.graphics.drawable.Icon;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;
import my.cusrom.assistant.R;

/** Jubin Quick Settings: ketik = hidup/mati; tekan lama = kawalan kecerahan (TorchActivity). */
public class TorchTile extends TileService {
    private final Runnable upd = this::update;

    @Override public void onStartListening() {
        Torch.get(this).addListener(upd);
        update();
    }

    @Override public void onStopListening() { Torch.get(this).removeListener(upd); }

    @Override public void onClick() { Torch.get(this).toggle(); }

    private void update() {
        Tile t = getQsTile();
        if (t == null) return;
        Torch tr = Torch.get(this);
        t.setState(!tr.available() ? Tile.STATE_UNAVAILABLE : tr.isOn() ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        t.setLabel(getString(R.string.torch_title));
        // boleh laras: tunjuk tahap walaupun mati (tekan lama untuk ubah)
        t.setSubtitle(tr.adjustable() ? (tr.level() * 100 / tr.max()) + "%" : null);
        t.setIcon(Icon.createWithResource(this, R.drawable.ic_m_flashlight));
        t.updateTile();
    }
}
