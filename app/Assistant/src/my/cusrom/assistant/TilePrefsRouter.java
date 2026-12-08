package my.cusrom.assistant;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.os.Bundle;

/**
 * Tekan lama jubin Quick Settings (QS_TILE_PREFERENCES) tanpa UI sendiri: lampu suluh ke panel
 * kecerahan, jubin lain ke halaman DNS. Tugas sendiri supaya halaman Assistant lain tidak ikut muncul.
 */
public class TilePrefsRouter extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        ComponentName tile = getIntent().getParcelableExtra(Intent.EXTRA_COMPONENT_NAME, ComponentName.class);
        Class<?> to = tile != null && tile.getClassName().endsWith(".torch.TorchTile")
                ? my.cusrom.assistant.torch.TorchActivity.class : my.cusrom.assistant.dns.DnsActivity.class;
        startActivity(new Intent(this, to).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        finish();
        overridePendingTransition(0, 0);
    }
}
