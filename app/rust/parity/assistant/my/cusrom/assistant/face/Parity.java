package my.cusrom.assistant.face;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Random;

/** Cetak hasil FacePixels untuk input rawak tetap; keluaran Java dan Rust mesti sama (run.sh). */
public class Parity {
    public static void main(String[] a) {
        System.err.println("enjin: " + (Rs.OK ? "rust" : "java"));
        Random r = new Random(7);
        float[] prev = null;
        for (int n = 0; n < 400; n++) {
            int w = n < 40 ? 640 : 16 + r.nextInt(300), h = n < 40 ? 480 : 16 + r.nextInt(300);
            int step = n % 7 == 0 ? 2 : 1, stride = w * step + r.nextInt(40);
            // baris akhir boleh lebih pendek daripada stride, seperti penimbal kamera sebenar
            ByteBuffer b = ByteBuffer.allocateDirect((h - 1) * stride + (w - 1) * step + 1);
            double fx = r.nextDouble() / 9, fy = r.nextDouble() / 9;
            int flat = n % 50 == 49 ? 1 : 0;
            for (int i = 0; i < b.capacity(); i++)
                b.put(i, (byte) (flat == 1 ? 90 : 128 + 90 * Math.sin(i % stride * fx) * Math.cos(i / stride * fy) + r.nextInt(30)));
            int rot = 90 * r.nextInt(4);
            int[] px = FacePixels.upright(b, stride, step, w, h, rot);
            int pw = rot % 180 == 0 ? w : h, ph = rot % 180 == 0 ? h : w;
            float side = Math.min(pw, ph) * (0.2f + r.nextFloat());
            float left = r.nextFloat() * pw * 1.1f - side * 0.1f, top = r.nextFloat() * ph * 1.1f - side * 0.1f;
            float[] f = FacePixels.features(px, pw, ph, left, top, side);
            float d = prev == null ? 0 : FacePixels.distance(f, prev, Float.MAX_VALUE);
            System.out.println(n + " " + Arrays.hashCode(px) + " " + Arrays.hashCode(f) + " " + Float.floatToRawIntBits(d));
            prev = f;
        }
        ByteBuffer b = ByteBuffer.allocateDirect(640 * 480);
        long[] t = new long[3];
        int sink = 0;
        for (int i = 0; i < 1500; i++) {
            if (i == 1000) Arrays.fill(t, 0);
            long t0 = System.nanoTime();
            int[] px = FacePixels.upright(b, 640, 1, 640, 480, 270);
            long t1 = System.nanoTime();
            float[] f = FacePixels.features(px, 480, 640, 80, 120, 300);
            long t2 = System.nanoTime();
            for (int k = 0; k < 20; k++) sink += (int) FacePixels.distance(f, prev, Float.MAX_VALUE);
            long t3 = System.nanoTime();
            t[0] += t1 - t0; t[1] += t2 - t1; t[2] += t3 - t2;
        }
        System.err.printf("masa (us): putar %d, ciri %d, 20 templat %d (%d)%n", t[0] / 500000, t[1] / 500000, t[2] / 500000, sink & 1);
    }
}
