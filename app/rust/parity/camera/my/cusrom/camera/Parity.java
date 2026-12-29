package my.cusrom.camera;

import android.graphics.Bitmap;
import android.media.Image;
import java.io.DataOutputStream;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Random;

/**
 * Kamera: "Parity tulis <fail>" menulis piksel hasil HDR+, malam dan gaya untuk adegan sintetik;
 * "Parity banding <a> <b>" gagal jika mana-mana saluran berbeza lebih dari 1 tahap.
 */
public final class Parity {
    private static final int W = 1000, H = 750;

    /** Adegan: cerun, matahari, tepi tajam dan tekstur; dianjak (dx, dy) dengan hingar. */
    private static int scene(int x, int y, Random r, int noise) {
        double t = 40 + 60 * Math.sin(x * 0.013) * Math.cos(y * 0.017) + 0.08 * y + ((x / 37 + y / 29) % 3) * 22;
        if ((x - 700) * (x - 700) + (y - 160) * (y - 160) < 4900) t = 262;
        if (y > 480) t *= 0.28;
        double n = noise == 0 ? 0 : r.nextGaussian() * noise;
        int a = c(t + n), b = c(t * 0.9 + n + 6), d = c(t * 0.75 + n + (x % 200) * 0.2);
        return 0xff000000 | a << 16 | b << 8 | d;
    }

    private static int c(double v) { return (int) Math.max(0, Math.min(255, v)); }

    private static Image image(int frame, int dx, int dy, int ps) {
        Random r = new Random(frame);
        int crs = W / 2 * ps + 24, yrs = W + 40;
        ByteBuffer y = ByteBuffer.allocateDirect(yrs * (H - 1) + W);
        ByteBuffer u = ByteBuffer.allocateDirect(crs * (H / 2 - 1) + (W / 2 - 1) * ps + 1), v = ByteBuffer.allocateDirect(u.capacity());
        for (int j = 0; j < H; j++) for (int i = 0; i < W; i++) {
            int p = scene(i - dx, j - dy, r, 6);
            y.put(j * yrs + i, (byte) (((p >> 8) & 255) / 3));
            if ((i & 1) == 0 && (j & 1) == 0) {
                u.put(j / 2 * crs + i / 2 * ps, (byte) (110 + (p & 31)));
                v.put(j / 2 * crs + i / 2 * ps, (byte) (120 + ((p >> 16) & 31)));
            }
        }
        return new Image() {
            @Override public Plane[] getPlanes() { return new Plane[]{plane(y, yrs, 1), plane(u, crs, ps), plane(v, crs, ps)}; }
        };
    }

    private static Image.Plane plane(ByteBuffer b, int rs, int ps) {
        return new Image.Plane() {
            @Override public int getRowStride() { return rs; }
            @Override public int getPixelStride() { return ps; }
            @Override public ByteBuffer getBuffer() { return b; }
        };
    }

    private static void put(DataOutputStream o, int[] px) throws Exception {
        ByteBuffer b = ByteBuffer.allocate(px.length * 4);
        b.asIntBuffer().put(px);
        o.write(b.array());
    }

    public static void main(String[] a) throws Exception {
        if (a[0].equals("banding")) { compare(a[1], a[2]); return; }
        System.err.println("enjin: " + (Rs.OK ? "rust" : "java"));
        int[][] shift = {{0, 0}, {3, -2}, {-11, 6}, {17, 9}, {1, 1}};
        try (DataOutputStream o = new DataOutputStream(new java.io.BufferedOutputStream(new FileOutputStream(a[1])))) {
            for (double ev : new double[]{1, 1.7}) {
                long t0 = System.nanoTime();
                int[] out = new int[W * H];
                try (HdrPlus hp = new HdrPlus(W, H)) {
                    for (int f = 0; f < shift.length; f++) {
                        Random r = new Random(100 + f);
                        int[] px = new int[W * H];
                        for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) px[y * W + x] = scene(x - shift[f][0], y - shift[f][1], r, f == 0 ? 0 : 3);
                        hp.argb(0, H, px);
                        hp.commit();
                    }
                    hp.finish(ev, (y, n, px) -> System.arraycopy(px, 0, out, y * W, n * W));
                    System.out.println("hdr" + hp.note);
                }
                System.err.println("  hdr " + (System.nanoTime() - t0) / 1000000 + " ms");
                put(o, out);
            }
            for (int ps = 1; ps <= 2; ps++) {
                Night n = new Night(W, H);
                for (int f = 0; f < shift.length; f++) n.add(image(f, shift[f][0], shift[f][1], ps));
                put(o, n.finish(ps == 1 ? 1f : 0.3f).px);
            }
            sun.misc.Unsafe un = unsafe();
            java.lang.reflect.Method m = Saver.class.getDeclaredMethod("grade", Bitmap.class, Saver.Job.class);
            m.setAccessible(true);
            Saver sv = (Saver) un.allocateInstance(Saver.class);
            // hanya rujukan Java yang berbilang thread
            if (!Rs.OK) un.putObject(sv, un.objectFieldOffset(Saver.class.getDeclaredField("pool")), java.util.concurrent.Executors.newFixedThreadPool(4, r -> { Thread t = new Thread(r); t.setDaemon(true); return t; }));
            for (Looks.Look k : Looks.ALL_LOOKS) for (float hal : new float[]{0, 0.6f}) {
                Bitmap b = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
                Random r = new Random(7);
                for (int i = 0; i < b.px.length; i++) b.px[i] = scene(i % W, i / W, r, 5);
                Saver.Job j = new Saver.Job();
                j.look = k; j.lut = Looks.lut(k); j.mix = hal > 0 ? 0.7f : 1f; j.grain = k.grain; j.hal = hal;
                m.invoke(sv, b, j);
                put(o, b.px);
            }
        }
    }

    private static sun.misc.Unsafe unsafe() throws Exception {
        java.lang.reflect.Field f = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        f.setAccessible(true);
        return (sun.misc.Unsafe) f.get(null);
    }

    private static void compare(String fa, String fb) throws Exception {
        byte[] a = Files.readAllBytes(Paths.get(fa)), b = Files.readAllBytes(Paths.get(fb));
        if (a.length != b.length) throw new AssertionError("panjang berbeza");
        int frame = W * H * 4;
        boolean bad = false;
        for (int f = 0; f * frame < a.length; f++) {
            int max = 0; long diff = 0;
            for (int i = f * frame; i < (f + 1) * frame; i++) {
                int d = Math.abs((a[i] & 255) - (b[i] & 255));
                if (d > 0) diff++;
                max = Math.max(max, d);
            }
            if (diff > 0) System.out.printf("imej %d: %d bait berbeza (%.5f%%), maksimum %d%n", f, diff, diff * 100.0 / frame, max);
            bad |= max > 1;
        }
        System.out.println(a.length / frame + " imej dibanding: " + (bad ? "GAGAL" : "OK"));
        if (bad) System.exit(1);
    }
}
