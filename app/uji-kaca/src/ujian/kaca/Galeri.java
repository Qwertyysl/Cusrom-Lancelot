package ujian.kaca;

import android.app.Activity;
import android.content.res.TypedArray;
import android.os.Bundle;

/** App tiruan yang dibuka melalui GlassComponentFact: latar tetingkapnya mesti menjadi kaca. */
public class Galeri extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        TypedArray t = obtainStyledAttributes(new int[] {android.R.attr.colorBackground, android.R.attr.isLightTheme});
        Uji.seed(this, t.getColor(0, 0), !t.getBoolean(1, true));
        t.recycle();
        setContentView(new android.widget.FrameLayout(this));
        Uji.main.postDelayed(() -> Uji.check(this, "galeri", .5f, .6f, true, () -> { }), 2500);
    }
}
