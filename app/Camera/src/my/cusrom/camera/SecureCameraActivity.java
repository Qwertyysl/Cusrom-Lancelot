package my.cusrom.camera;

import android.os.Bundle;

/** Kamera atas skrin kunci: galeri hanya dibuka selepas buka kunci, tiada tetapan. */
public class SecureCameraActivity extends CameraActivity {
    @Override protected void onCreate(Bundle b) {
        secure = true;
        super.onCreate(b);
    }
}
