package my.cusrom.uji.wijet;

import android.app.Activity;
import android.appwidget.AppWidgetManager;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Button;

public class Tetapkan extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        int id = getIntent().getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 0);
        setResult(RESULT_CANCELED);
        Button t = new Button(this);
        t.setText("Simpan " + (id != 0));
        t.setAllCaps(false);
        t.setOnClickListener(v -> {
            Biasa.tulis(this, id, "Sudah ditetapkan");
            setResult(RESULT_OK, new Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id));
            finish();
        });
        android.widget.FrameLayout f = new android.widget.FrameLayout(this);
        f.addView(t, new android.widget.FrameLayout.LayoutParams(-2, -2, android.view.Gravity.CENTER));
        setContentView(f);
    }
}
