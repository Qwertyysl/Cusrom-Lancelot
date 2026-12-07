package my.cusrom.assistant.dns;

import android.graphics.drawable.Icon;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;
import my.cusrom.assistant.R;

/** Jubin Quick Settings: ketik = hidup/mati DNS pilihan terakhir; tekan lama = halaman DNS. */
public class DnsTile extends TileService {
    @Override
    public void onStartListening() { update(); }

    @Override
    public void onClick() {
        // skrin kunci: minta buka kunci dahulu (DNS tak boleh ditukar oleh orang yang tak buka phone)
        if (isLocked()) { unlockAndRun(this::toggle); return; }
        toggle();
    }

    private void toggle() {
        if ("hostname".equals(Dns.mode(this))) Dns.setMode(this, "opportunistic");
        else Dns.setHost(this, Dns.last(this));
        update();
    }

    private void update() {
        Tile t = getQsTile();
        if (t == null) return;
        boolean on = "hostname".equals(Dns.mode(this));
        t.setState(on ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        t.setLabel("DNS");
        t.setSubtitle(Dns.label(this));
        t.setIcon(Icon.createWithResource(this, R.drawable.ic_dns));
        t.updateTile();
    }
}
