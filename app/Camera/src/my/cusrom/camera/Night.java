package my.cusrom.camera;

import android.graphics.Bitmap;
import android.media.Image;
import android.util.Log;

/**
 * Mod malam gaya "Night Sight": beberapa bingkai YUV resolusi penuh dijajarkan dan dipuratakan (piksel yang bergerak diganti
 * nilai rujukan supaya tiada bayang berganda), kemudian dicerahkan dengan lengkung filmik. Dikira oleh Rust
 * (Rs, app/rust/core/src/night.rs).
 */
final class Night {
    private static final String TAG = "CusRomCam";
    private final int w, h;
    private final Rs.Handle nat;

    Night(int w, int h) {
        this.w = w; this.h = h;
        nat = new Rs.Handle(Rs.OK ? Rs.nightNew(w, h) : 0, Rs::nightFree);
    }

    static long bytesNeeded(int w, int h) { return (long) w * h * 4; }

    void add(Image img) {
        Image.Plane[] p = img.getPlanes();
        Rs.check(Rs.nightAdd(nat.h, p[0].getBuffer(), p[0].getRowStride(), p[0].getPixelStride(),
                p[1].getBuffer(), p[1].getRowStride(), p[1].getPixelStride(),
                p[2].getBuffer(), p[2].getRowStride(), p[2].getPixelStride()));
    }

    /** lift (0..1) = betapa gelap adegan: menentukan sasaran kecerahan. */
    Bitmap finish(float lift) {
        try (Rs.Handle k = nat) {
            Rs.check(Rs.nightFinish(k.h, lift));
            Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            int[] px = new int[w * 128];
            for (int y = 0; y < h; y += 128) {
                int rows = Math.min(128, h - y);
                Rs.check(Rs.nightRender(k.h, y, px, rows * w));
                out.setPixels(px, 0, w, 0, y, w, rows);
            }
            Log.i(TAG, "malam (rust):" + Rs.nightNote(k.h));
            return out;
        }
    }
}
