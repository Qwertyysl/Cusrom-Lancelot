package my.cusrom.assistant.torch;

import android.app.Activity;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import my.cusrom.assistant.R;
import my.cusrom.assistant.ui.Ui;

/**
 * Kawalan lampu suluh: seret ke atas dan pancaran mengembang mengikut kecerahan, ketik untuk hidup/mati,
 * sentuh luar untuk tutup. Dibuka dengan tekan lama jubin Lampu suluh.
 */
public class TorchActivity extends Activity {
    private Torch t;
    private Pancar bar;
    private TextView label;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        t = Torch.get(this);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0x99000000);
        root.setOnClickListener(v -> finish());
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        col.setClickable(true);
        bar = new Pancar(this, 0x33FFFFFF, 0xFFFFFFFF);
        bar.setContentDescription(getString(R.string.torch_title));
        bar.tahap(t.max());
        bar.dengar(new Pancar.Dengar() {
            @Override public void nilai(float v, boolean tamat) {
                int n = Math.round(v * t.max());
                if (n <= 0) { if (t.isOn()) t.set(false, t.level()); }
                else if (!t.isOn() || n != t.level()) t.set(true, n);
            }
            @Override public void ketik() { t.toggle(); }
        });
        col.addView(bar, new LinearLayout.LayoutParams(Ui.dp(this, 250),
                Math.min(Ui.dp(this, 380), getResources().getDisplayMetrics().heightPixels - Ui.dp(this, 120))));
        label = Ui.text(this, "", 15, 0xFFFFFFFF, true);
        label.setGravity(Gravity.CENTER);
        label.setPadding(Ui.dp(this, 24), Ui.dp(this, 20), Ui.dp(this, 24), 0);
        col.addView(label, new LinearLayout.LayoutParams(Ui.dp(this, 300), -2));
        root.addView(col, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        setContentView(root);
        refresh();
    }

    private final Runnable upd = this::refresh;

    @Override protected void onResume() { super.onResume(); t.addListener(upd); refresh(); }
    @Override protected void onPause() { t.removeListener(upd); super.onPause(); }

    private void refresh() {
        if (!t.available()) label.setText(R.string.torch_none);
        else if (!t.adjustable()) label.setText(t.isOn() ? R.string.torch_on_only : R.string.torch_off_only);
        else label.setText(t.isOn() ? getString(R.string.torch_level, t.level() * 100 / t.max()) : getString(R.string.torch_off));
        bar.nilai(!t.isOn() ? 0f : t.adjustable() ? t.level() / (float) t.max() : 1f, true);
    }
}
