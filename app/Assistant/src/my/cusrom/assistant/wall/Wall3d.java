package my.cusrom.assistant.wall;

import android.app.WallpaperManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Rect;
import android.util.Log;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;

/**
 * Kertas dinding 3D: foto dipecahkan kepada latar yang diisi semula, subjek dan peta kedalaman (Rust), kemudian
 * disimpan sebagai fail kecil yang dibaca oleh Wall3dService.
 */
public final class Wall3d {
    static final String TAG = "CusRom3D";
    /** Anjakan terbesar setiap lapisan, berbanding lebar skrin; juga lebihan gambar di setiap sisi. */
    static final float REACH = 0.07f;
    private static final int DEEP = 160;

    /** Satu pemandangan dalam memori, sedia untuk GPU. */
    static final class Layers {
        Bitmap back, front;
        /** Kedalaman subjek dw x dh, liputan sama dengan `front`. */
        byte[] depth;
        int dw, dh, w, h;
        /** Kotak subjek dalam pemandangan (0..1): kiri, atas, lebar, tinggi. */
        final float[] box = {0, 0, 1, 1};

        void recycle() { if (back != null) back.recycle(); if (front != null) front.recycle(); }
    }

    private Wall3d() { }

    private static native boolean layers(Bitmap photo, byte[] mask, Bitmap back, byte[] depth, int dw, int dh);

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("dinding_3d", 0); }
    private static File dir(Context c) { return new File(c.getFilesDir(), "dinding3d"); }

    /** Foto (salinan yang boleh diubah) + topeng sama saiz -> lapisan. Topeng null atau kosong = satu lapisan sahaja. */
    static Layers make(Bitmap photo, byte[] mask) {
        Layers l = new Layers();
        l.w = photo.getWidth();
        l.h = photo.getHeight();
        l.back = photo;
        Rect r = mask == null ? null : bounds(mask, l.w, l.h);
        if (r == null) return l;
        float k = DEEP / (float) Math.max(l.w, l.h);
        int dw = Math.max(8, Math.min(l.w, Math.round(l.w * k))), dh = Math.max(8, Math.min(l.h, Math.round(l.h * k)));
        Bitmap back = Bitmap.createBitmap(l.w, l.h, Bitmap.Config.ARGB_8888);
        byte[] d = new byte[dw * dh];
        long t = System.nanoTime();
        if (!layers(photo, mask, back, d, dw, dh)) { back.recycle(); throw new IllegalStateException("lapisan"); }
        photo.setHasAlpha(true);
        l.back = back;
        l.front = Bitmap.createBitmap(photo, r.left, r.top, r.width(), r.height());
        if (l.front != photo) photo.recycle();
        l.depth = d;
        l.dw = dw;
        l.dh = dh;
        l.box[0] = r.left / (float) l.w;
        l.box[1] = r.top / (float) l.h;
        l.box[2] = r.width() / (float) l.w;
        l.box[3] = r.height() / (float) l.h;
        Log.i(TAG, "lapisan " + l.w + "x" + l.h + " " + (System.nanoTime() - t) / 1_000_000 + " ms");
        return l;
    }

    /** Kotak subjek dengan pinggir lut sinar 2 piksel; null jika terlalu kecil. */
    private static Rect bounds(byte[] m, int w, int h) {
        int l = w, t = -1, r = -1, b = -1;
        for (int y = 0; y < h; y++) for (int x = 0, i = y * w; x < w; x++, i++) if ((m[i] & 255) > 8) {
            if (t < 0) t = y;
            b = y;
            if (x < l) l = x;
            if (x > r) r = x;
        }
        if (t < 0 || (r - l) * (long) (b - t) < w * (long) h / 400) return null;
        return new Rect(Math.max(0, l - 2), Math.max(0, t - 2), Math.min(w, r + 3), Math.min(h, b + 3));
    }

    /**
     * Simpan pemandangan yang dibingkai pengguna. `win`: bahagian foto yang kelihatan (kiri, atas, lebar, tinggi, 0..1);
     * lebihan REACH ditambah di setiap sisi supaya tepi gambar tidak muncul semasa condong.
     */
    static void save(Context c, Bitmap photo, Bitmap mask, float[] win, int[] screen, int strength, int blur) throws IOException {
        float mx = win[2] * REACH, my = mx * photo.getWidth() / photo.getHeight();
        float x = win[0] - mx, y = win[1] - my, ww = win[2] + 2 * mx, hh = win[3] + 2 * my;
        // tidak lebih tajam daripada skrin atau foto asal
        float k = Math.min(1, screen[0] * (1 + 2 * REACH) / (ww * photo.getWidth()));
        int w = Math.max(16, Math.round(ww * photo.getWidth() * k)), h = Math.max(16, Math.round(hh * photo.getHeight() * k));
        Bitmap p = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Matrix m = new Matrix();
        m.setTranslate(-x * photo.getWidth(), -y * photo.getHeight());
        m.postScale(k, k);
        Paint q = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
        new Canvas(p).drawBitmap(photo, m, q);
        Bitmap still = Bitmap.createScaledBitmap(p, 288, Math.max(1, 288 * h / w), true);
        byte[] a = null;
        if (mask != null) {
            Bitmap mk = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            m.preScale(photo.getWidth() / (float) mask.getWidth(), photo.getHeight() / (float) mask.getHeight());
            new Canvas(mk).drawBitmap(mask, m, q);
            a = alpha(mk);
            mk.recycle();
        }
        Layers l = make(p, a);
        File d = dir(c), n = new File(c.getFilesDir(), "dinding3d.baru");
        wipe(n);
        if (!n.mkdirs()) throw new IOException("folder");
        write(new File(n, "kecil.jpg"), still, Bitmap.CompressFormat.JPEG, 90);
        write(new File(n, "latar.jpg"), l.back, Bitmap.CompressFormat.JPEG, 95);
        if (l.front != null) {
            write(new File(n, "subjek.webp"), l.front, Bitmap.CompressFormat.WEBP_LOSSY, 95);
            Files.write(new File(n, "dalam.bin").toPath(), l.depth);
        }
        wipe(d);
        if (!n.renameTo(d)) throw new IOException("tukar folder");
        prefs(c).edit().putInt("w", l.w).putInt("h", l.h).putInt("dw", l.dw).putInt("dh", l.dh)
                .putString("box", l.box[0] + " " + l.box[1] + " " + l.box[2] + " " + l.box[3])
                .putInt("strength", strength).putInt("blur", blur).putLong("at", System.currentTimeMillis()).commit();
        l.recycle();
        still.recycle();
    }

    static byte[] alpha(Bitmap b) {
        int w = b.getWidth(), h = b.getHeight();
        int[] row = new int[w];
        byte[] o = new byte[w * h];
        for (int y = 0; y < h; y++) {
            b.getPixels(row, 0, w, 0, y, w, 1);
            for (int x = 0; x < w; x++) o[y * w + x] = (byte) (row[x] >>> 24);
        }
        return o;
    }

    private static void wipe(File d) {
        File[] l = d.listFiles();
        if (l != null) for (File f : l) f.delete();
        d.delete();
    }

    private static void write(File f, Bitmap b, Bitmap.CompressFormat k, int q) throws IOException {
        try (FileOutputStream o = new FileOutputStream(f)) { if (!b.compress(k, q, o)) throw new IOException(f.getName()); }
    }

    /** Pemandangan yang disimpan; null jika belum ada atau rosak. */
    static Layers load(Context c) {
        try {
            SharedPreferences p = prefs(c);
            Layers l = new Layers();
            l.back = BitmapFactory.decodeFile(new File(dir(c), "latar.jpg").getPath());
            if (l.back == null) return null;
            l.w = p.getInt("w", l.back.getWidth());
            l.h = p.getInt("h", l.back.getHeight());
            File s = new File(dir(c), "subjek.webp");
            if (!s.exists()) return l;
            l.dw = p.getInt("dw", 0);
            l.dh = p.getInt("dh", 0);
            l.depth = Files.readAllBytes(new File(dir(c), "dalam.bin").toPath());
            String[] b = p.getString("box", "").split(" ");
            for (int i = 0; i < 4; i++) l.box[i] = Float.parseFloat(b[i]);
            if (l.depth.length == l.dw * l.dh && l.dw > 0) l.front = BitmapFactory.decodeFile(s.getPath());
            return l;
        } catch (Exception | OutOfMemoryError e) {
            Log.w(TAG, "baca", e);
            return null;
        }
    }

    /** Gambar kecil tanpa kesan 3D, untuk latar kaca dan warna tema. */
    public static Bitmap still(Context c) { return BitmapFactory.decodeFile(new File(dir(c), "kecil.jpg").getPath()); }

    /** Pasang pada skrin utama, atau utama dan kunci. Pulang false jika sistem menolak. */
    static boolean set(Context c, boolean both) {
        WallpaperManager wm = WallpaperManager.getInstance(c);
        ComponentName n = new ComponentName(c, Wall3dService.class);
        int which = WallpaperManager.FLAG_SYSTEM | (both ? WallpaperManager.FLAG_LOCK : 0);
        try {   // @SystemApi, SET_WALLPAPER_COMPONENT
            Object r = WallpaperManager.class.getMethod("setWallpaperComponentWithFlags", ComponentName.class, int.class).invoke(wm, n, which);
            return !Boolean.FALSE.equals(r);
        } catch (ReflectiveOperationException e) { Log.w(TAG, "pasang", e.getCause() == null ? e : e.getCause()); }
        try {
            Object r = WallpaperManager.class.getMethod("setWallpaperComponent", ComponentName.class).invoke(wm, n);
            return !Boolean.FALSE.equals(r);
        } catch (ReflectiveOperationException e) { Log.w(TAG, "pasang", e.getCause() == null ? e : e.getCause()); return false; }
    }
}
