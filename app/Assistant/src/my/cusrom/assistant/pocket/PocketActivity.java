package my.cusrom.assistant.pocket;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import my.cusrom.assistant.gesture.GestureActivity;

/** Pintasan Settings › Paparan › Mod poket -> halaman Gerak isyarat. */
public class PocketActivity extends Activity {
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        startActivity(new Intent(this, GestureActivity.class));
        finish();
    }
}
