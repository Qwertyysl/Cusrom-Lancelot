package ujian.kaca;

import android.app.Activity;
import android.graphics.Paint;
import android.graphics.Path;
import android.os.Bundle;
import com.android.launcher3.views.ScrimView;

/** Launcher tiruan: kelas kaca dibina daripada layout XML, kemudian laci app dan Recents dilukis. */
public class LaciView extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        boolean dark = Uji.dark(this), want = getIntent().getBooleanExtra("kaca", true);
        Uji.seed(this, getColor(dark ? android.R.color.system_neutral1_900 : android.R.color.system_neutral1_10), dark);
        setContentView(R.layout.launcher);
        ScrimView v = findViewById(R.id.scrim_view);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        Path path = new Path();
        p.setColor(0xFFEEEEEE);
        v.setDrawingController((c, s, off) -> {
            path.reset();
            path.addRoundRect(0, v.getHeight() * 0.3f, v.getWidth(), v.getHeight(), 60, 60, Path.Direction.CW);
            c.drawPath(path, p);
        });
        Uji.main.postDelayed(() -> Uji.check(this, "laci", .5f, .6f, want, () -> Uji.check(this, "atas-laci", .5f, .2f, false, () -> {
            p.setAlpha(0);
            v.setBackgroundColor(getColor(R.color.recents));
            Uji.main.postDelayed(() -> Uji.check(this, "recents", .5f, .2f, want, () -> { }), 700);
        })), 2500);
    }
}
