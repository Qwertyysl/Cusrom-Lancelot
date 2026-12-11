package my.cusrom.camera;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.location.Location;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.util.Log;
import java.io.ByteArrayInputStream;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** Pemprosesan & simpanan foto: orientasi, potong nisbah, potret, gaya (LUT sama dengan pratonton). */
final class Saver {
    private static final String TAG = "CusRomCam";

    interface Done { void saved(Uri uri, Bitmap thumb); void failed(); }

    static final class Job {
        byte[] jpeg;          // atau
        Bitmap bitmap;        // (malam: orientasi sensor; panorama: sudah tegak, raw)
        boolean raw;          // panorama: tiada orientasi/gaya
        Cam.Shot shot;
        Looks.Look look; byte[] lut; float mix, grain, hal;
        boolean square, mirror, portrait;
        Uri output;           // EXTRA_OUTPUT (app lain), null = galeri
        Location location;
        Slot slot;            // entri galeri awal (pratonton) yang diganti dengan foto penuh
    }

    /** Entri galeri yang dicipta sebaik shutter; uri diisi bila tulisan pratonton selesai. */
    static final class Slot {
        volatile Uri uri;
        /** Foto penuh sudah mula disimpan (atau tangkapan gagal): pratonton tidak lagi ditulis. */
        volatile boolean closed;
    }

    interface Placed { void placed(Uri uri); }

    /**
     * Foto masuk galeri serta-merta: pratonton skrin ditulis sebagai JPEG biasa (tidak pending),
     * kemudian foto penuh (HDR/malam/gaya) menulis ganti fail yang sama bila pemprosesan selesai.
     */
    void placeholder(Slot sl, Bitmap preview, Cam.Shot shot, Placed cb) {
        synchronized (this) { busy++; }
        one.execute(() -> {
            try {
                if (sl.closed) return;   // foto penuh sudah siap dahulu: tiada pratonton diperlukan
                ContentResolver cr = c.getContentResolver();
                Job j = new Job();
                j.shot = shot;
                Uri u = insert(cr, j);
                try (ParcelFileDescriptor pfd = cr.openFileDescriptor(u, "rwt");
                     FileOutputStream os = new FileOutputStream(pfd.getFileDescriptor())) {
                    preview.compress(Bitmap.CompressFormat.JPEG, 90, os);
                    os.flush();
                }
                ContentValues v = new ContentValues();
                v.put(MediaStore.Images.Media.IS_PENDING, 0);
                cr.update(u, v, null, null);
                sl.uri = u;
                Log.i(TAG, "pratonton dalam galeri " + u);
                main.post(() -> cb.placed(u));
            } catch (Throwable e) {
                Log.w(TAG, "pratonton galeri", e);
            } finally {
                preview.recycle();
                synchronized (this) { busy--; }
            }
        });
    }

    /** Tangkapan gagal: buang entri pratonton (dijalankan selepas tulisan pratonton). */
    void discard(Slot sl) {
        if (sl == null) return;
        one.execute(() -> {
            sl.closed = true;
            Uri u = sl.uri;
            if (u == null) return;
            try { c.getContentResolver().delete(u, null, null); Log.i(TAG, "pratonton dibuang " + u); }
            catch (Exception e) { Log.w(TAG, "buang pratonton", e); }
            sl.uri = null;   // JPEG yang tiba lewat dimasukkan sebagai entri baharu
        });
    }

    /** Uri sasaran: entri pratonton jika ada, jika tidak entri baharu (pending). */
    private static Uri target(ContentResolver cr, Job j) {
        Uri u = j.slot != null ? j.slot.uri : null;
        return u != null ? u : insert(cr, j);
    }

    private final Context c;
    private final Handler main;
    private final ExecutorService one = Executors.newSingleThreadExecutor();
    private final ExecutorService pool = Executors.newFixedThreadPool(4);
    private int busy;

    Saver(Context c, Handler main) { this.c = c.getApplicationContext(); this.main = main; }

    synchronized boolean busy() { return busy > 0; }

    void submit(Job j, Done d) {
        synchronized (this) { busy++; }
        one.execute(() -> {
            if (j.slot != null) j.slot.closed = true;
            Uri u = null; Bitmap thumb = null;
            long t0 = System.currentTimeMillis();
            try {
                if (plain(j)) {
                    // Foto biasa: simpan JPEG HAL apa adanya (tiada nyahkod + mampat semula = kualiti penuh),
                    // putaran dalam tag EXIF orientasi
                    u = writeRaw(j);
                    try { thumb = thumb(j); } catch (Throwable t) { Log.w(TAG, "gambar kecil", t); }
                    Log.i(TAG, "disimpan terus (HAL) " + u + " " + j.jpeg.length / 1024 + " KB dalam " + (System.currentTimeMillis() - t0) + " ms");
                    final Uri fu = u; final Bitmap ft = thumb;
                    synchronized (this) { busy--; }
                    main.post(() -> { if (fu != null) d.saved(fu, ft); else d.failed(); });
                    return;
                }
            } catch (Throwable e) {
                Log.w(TAG, "simpan terus gagal, guna laluan biasa", e);
                u = null;
            }
            try {
                Bitmap b = j.raw ? j.bitmap : prepare(j);
                if (!j.raw) {
                    if (j.portrait) portrait(b, j.shot == null ? null : facesIn(j), j);
                    grade(b, j);
                }
                u = write(b, j);
                int tw = 240, th = Math.max(1, b.getHeight() * tw / b.getWidth());
                thumb = Bitmap.createScaledBitmap(b, tw, th, true);
                b.recycle();
                Log.i(TAG, "disimpan " + u + " dalam " + (System.currentTimeMillis() - t0) + " ms");
            } catch (Throwable e) {
                Log.e(TAG, "simpan foto", e);
            }
            if (u == null && j.slot != null && j.slot.uri != null) {
                try { c.getContentResolver().delete(j.slot.uri, null, null); } catch (Exception e) { Log.w(TAG, "buang pratonton", e); }
            }
            final Uri fu = u; final Bitmap ft = thumb;
            synchronized (this) { busy--; }
            main.post(() -> { if (fu != null) d.saved(fu, ft); else d.failed(); });
        });
    }

    // ------------------------------------------------------------------ simpan terus (tanpa mampat semula)

    /** Tiada kesan yang perlu piksel diubah: boleh tulis bait JPEG HAL terus. */
    private static boolean plain(Job j) {
        if (j.jpeg == null || j.output != null || j.raw || j.shot == null || j.portrait || j.square) return false;
        if (j.shot.front && j.mirror) return false;
        boolean anyLook = j.lut != null && j.mix > 0.001f && j.look != null && !"none".equals(j.look.id);
        return !anyLook && j.grain <= 0 && j.hal <= 0;
    }

    private static int rotation(Cam.Shot s) {
        int d = s.deviceOrient;
        return s.front ? (s.sensorOrient - d + 360) % 360 : (s.sensorOrient + d) % 360;
    }

    private static int exifOrient(int rot) {
        switch (rot) {
            case 90: return ExifInterface.ORIENTATION_ROTATE_90;
            case 180: return ExifInterface.ORIENTATION_ROTATE_180;
            case 270: return ExifInterface.ORIENTATION_ROTATE_270;
            default: return ExifInterface.ORIENTATION_NORMAL;
        }
    }

    private Uri writeRaw(Job j) throws Exception {
        ContentResolver cr = c.getContentResolver();
        int orient = exifOrient(rotation(j.shot));
        if (j.output != null) {
            try (OutputStream os = cr.openOutputStream(j.output, "wt")) { os.write(j.jpeg); }
            try (ParcelFileDescriptor pfd = cr.openFileDescriptor(j.output, "rw")) {
                exif(new ExifInterface(pfd.getFileDescriptor()), j, orient, false);
            } catch (Exception e) { Log.w(TAG, "exif", e); }
            return j.output;
        }
        Uri u = target(cr, j);
        try (ParcelFileDescriptor pfd = cr.openFileDescriptor(u, "rwt");
             FileOutputStream os = new FileOutputStream(pfd.getFileDescriptor())) {
            os.write(j.jpeg);
            os.flush();
        }
        try (ParcelFileDescriptor pfd = cr.openFileDescriptor(u, "rw")) {
            exif(new ExifInterface(pfd.getFileDescriptor()), j, orient, false);
        } catch (Exception e) { Log.w(TAG, "exif", e); }
        ContentValues v = new ContentValues();
        v.put(MediaStore.Images.Media.IS_PENDING, 0);
        cr.update(u, v, null, null);
        return u;
    }

    /** Gambar kecil dari JPEG (dinyahkod kecil) diputar tegak. */
    private static Bitmap thumb(Job j) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(j.jpeg, 0, j.jpeg.length, o);
        int sample = 1;
        while (Math.max(o.outWidth, o.outHeight) / (sample * 2) >= 480) sample *= 2;
        o = new BitmapFactory.Options();
        o.inSampleSize = sample;
        Bitmap b = BitmapFactory.decodeByteArray(j.jpeg, 0, j.jpeg.length, o);
        if (b == null) return null;
        Matrix m = new Matrix();
        m.postRotate(rotation(j.shot));
        Bitmap r = Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true);
        if (r != b) b.recycle();
        int tw = 240, th = Math.max(1, r.getHeight() * tw / r.getWidth());
        Bitmap t = Bitmap.createScaledBitmap(r, tw, th, true);
        if (t != r) r.recycle();
        return t;
    }

    // ------------------------------------------------------------------ orientasi & potong

    private Matrix orient; private int srcW, srcH;

    private Bitmap prepare(Job j) {
        Bitmap src;
        if (j.jpeg != null) {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inPreferredConfig = Bitmap.Config.ARGB_8888;
            src = BitmapFactory.decodeByteArray(j.jpeg, 0, j.jpeg.length, o);
        } else src = j.bitmap;
        srcW = src.getWidth(); srcH = src.getHeight();
        Cam.Shot s = j.shot;
        int d = s.deviceOrient;
        int rot = s.front ? (s.sensorOrient - d + 360) % 360 : (s.sensorOrient + d) % 360;
        Rect crop = new Rect(0, 0, srcW, srcH);
        if (j.square) {
            int side = Math.min(srcW, srcH);
            crop.set((srcW - side) / 2, (srcH - side) / 2, (srcW - side) / 2 + side, (srcH - side) / 2 + side);
        }
        Matrix m = new Matrix();
        m.postTranslate(-crop.left, -crop.top);
        m.postRotate(rot);
        if (s.front && j.mirror) m.postScale(-1, 1);
        RectF bounds = new RectF(0, 0, crop.width(), crop.height());
        Matrix probe = new Matrix(m);
        probe.preTranslate(crop.left, crop.top);
        probe.mapRect(bounds);
        m.postTranslate(-bounds.left, -bounds.top);
        int ow = Math.round(bounds.width()), oh = Math.round(bounds.height());
        Bitmap out = Bitmap.createBitmap(ow, oh, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(out);
        cv.drawBitmap(src, m, new Paint(Paint.FILTER_BITMAP_FLAG));
        src.recycle();
        orient = m;
        return out;
    }

    /** Muka (koordinat sensor) dipetakan ke foto tegak. */
    private RectF[] facesIn(Job j) {
        Cam.Shot s = j.shot;
        if (s.faces == null || s.faces.length == 0 || s.faceSpace == null || orient == null) return new RectF[0];
        Rect fs = s.faceSpace;
        // JPEG meliputi faceSpace pada nisbahnya sendiri (potong tengah)
        float fa = fs.width() / (float) fs.height(), ia = srcW / (float) srcH;
        RectF cover = new RectF(fs);
        if (ia > fa) { float hh = fs.width() / ia; cover.top = fs.centerY() - hh / 2; cover.bottom = fs.centerY() + hh / 2; }
        else { float ww = fs.height() * ia; cover.left = fs.centerX() - ww / 2; cover.right = fs.centerX() + ww / 2; }
        Matrix m = new Matrix();
        m.setRectToRect(cover, new RectF(0, 0, srcW, srcH), Matrix.ScaleToFit.FILL);
        m.postConcat(orient);
        List<RectF> out = new ArrayList<>();
        for (Rect r : s.faces) {
            RectF f = new RectF(r);
            m.mapRect(f);
            if (f.width() > 4) out.add(f);
        }
        return out.toArray(new RectF[0]);
    }

    // ------------------------------------------------------------------ potret

    private static void boxBlur(int[] px, int w, int h, int r) {
        int[] tmp = new int[px.length];
        for (int pass = 0; pass < 3; pass++) {
            for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
                int rs = 0, gs = 0, bs = 0, n = 0;
                for (int k = -r; k <= r; k++) {
                    int xx = Math.min(w - 1, Math.max(0, x + k)); int p = px[y * w + xx];
                    rs += (p >> 16) & 255; gs += (p >> 8) & 255; bs += p & 255; n++;
                }
                tmp[y * w + x] = 0xff000000 | (rs / n << 16) | (gs / n << 8) | bs / n;
            }
            for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
                int rs = 0, gs = 0, bs = 0, n = 0;
                for (int k = -r; k <= r; k++) {
                    int yy = Math.min(h - 1, Math.max(0, y + k)); int p = tmp[yy * w + x];
                    rs += (p >> 16) & 255; gs += (p >> 8) & 255; bs += p & 255; n++;
                }
                px[y * w + x] = 0xff000000 | (rs / n << 16) | (gs / n << 8) | bs / n;
            }
        }
    }

    /** Kabur latar: subjek = kepala (muka) + badan di bawahnya; tanpa muka, elips tengah. */
    private void portrait(Bitmap b, RectF[] faces, Job j) throws Exception {
        int w = b.getWidth(), h = b.getHeight();
        int sw = Math.max(1, w / 8), sh = Math.max(1, h / 8);
        Bitmap small = Bitmap.createScaledBitmap(b, sw, sh, true);
        int[] px = new int[sw * sh];
        small.getPixels(px, 0, sw, 0, 0, sw, sh);
        boxBlur(px, sw, sh, 3);
        small.setPixels(px, 0, sw, 0, 0, sw, sh);
        Bitmap blur = Bitmap.createScaledBitmap(small, w, h, true);
        small.recycle();
        final RectF[] fs = faces == null ? new RectF[0] : faces;
        final float feather = w * 0.05f;
        List<Future<?>> fut = new ArrayList<>();
        int bands = 8;
        for (int band = 0; band < bands; band++) {
            final int y0 = h * band / bands, y1 = h * (band + 1) / bands;
            fut.add(pool.submit(() -> {
                int[] a = new int[w], bl = new int[w];
                for (int y = y0; y < y1; y++) {
                    b.getPixels(a, 0, w, 0, y, w, 1);
                    blur.getPixels(bl, 0, w, 0, y, w, 1);
                    for (int x = 0; x < w; x++) {
                        float keep = subject(x, y, w, h, fs, feather);
                        if (keep >= 1) continue;
                        a[x] = lerp(bl[x], a[x], keep);
                    }
                    b.setPixels(a, 0, w, 0, y, w, 1);
                }
            }));
        }
        for (Future<?> f : fut) f.get();
        blur.recycle();
    }

    private static float subject(float x, float y, int w, int h, RectF[] fs, float feather) {
        float best = 0;
        if (fs.length == 0) {
            float dx = (x - w / 2f) / (w * 0.34f), dy = (y - h * 0.52f) / (h * 0.40f);
            return edge(1 - (float) Math.sqrt(dx * dx + dy * dy), feather / (w * 0.34f));
        }
        for (RectF f : fs) {
            float cx = f.centerX(), cy = f.centerY(), fw = f.width(), fh = f.height();
            float dx = (x - cx) / (fw * 0.8f), dy = (y - cy) / (fh * 0.95f);
            float head = edge(1 - (float) Math.sqrt(dx * dx + dy * dy), feather / fw);
            float body = 0;
            float top = f.bottom - fh * 0.1f;
            if (y > top) {
                float half = fw * (1.0f + Math.min(1.2f, (y - top) / (fh * 1.2f)));
                body = edge((half - Math.abs(x - cx)) / half, feather / half);
            }
            best = Math.max(best, Math.max(head, body));
        }
        return best;
    }

    private static float edge(float v, float soft) {
        if (soft <= 0) return v > 0 ? 1 : 0;
        float t = v / soft;
        return t <= 0 ? 0 : (t >= 1 ? 1 : t * t * (3 - 2 * t));
    }

    private static int lerp(int a, int b, float t) {
        int r = (int) (((a >> 16) & 255) + ((((b >> 16) & 255) - ((a >> 16) & 255)) * t));
        int g = (int) (((a >> 8) & 255) + ((((b >> 8) & 255) - ((a >> 8) & 255)) * t));
        int bl = (int) ((a & 255) + (((b & 255) - (a & 255)) * t));
        return 0xff000000 | (r << 16) | (g << 8) | bl;
    }

    // ------------------------------------------------------------------ gaya (sama dengan shader)

    private void grade(Bitmap b, Job j) throws Exception {
        boolean anyLook = j.lut != null && j.mix > 0.001f && j.look != null && !"none".equals(j.look.id);
        if (!anyLook && j.grain <= 0 && j.hal <= 0) return;
        final int w = b.getWidth(), h = b.getHeight();
        // halasi: topeng highlight kabur pada 1/8 resolusi
        final int sw = Math.max(1, w / 8), sh = Math.max(1, h / 8);
        final float[] halo;
        if (j.hal > 0) {
            Bitmap small = Bitmap.createScaledBitmap(b, sw, sh, true);
            int[] px = new int[sw * sh];
            small.getPixels(px, 0, sw, 0, 0, sw, sh);
            small.recycle();
            for (int i = 0; i < px.length; i++) {
                int p = px[i];
                int m = Math.max((p >> 16) & 255, Math.max((p >> 8) & 255, p & 255));
                float t = Math.max(0, Math.min(1, (m / 255f - 0.78f) / 0.22f));
                int v = Math.round(t * t * (3 - 2 * t) * 255);
                px[i] = 0xff000000 | (v << 16) | (v << 8) | v;
            }
            boxBlur(px, sw, sh, 3);
            halo = new float[sw * sh];
            for (int i = 0; i < px.length; i++) halo[i] = (px[i] & 255) / 255f;
        } else halo = null;
        final byte[] lut = anyLook ? j.lut : null;
        final float mix = j.mix, grain = j.grain, hal = j.hal;
        List<Future<?>> fut = new ArrayList<>();
        int bands = 8;
        for (int band = 0; band < bands; band++) {
            final int y0 = h * band / bands, y1 = h * (band + 1) / bands;
            fut.add(pool.submit(() -> {
                int[] a = new int[w];
                for (int y = y0; y < y1; y++) {
                    b.getPixels(a, 0, w, 0, y, w, 1);
                    float hy = Math.min(sh - 1.001f, y / 8f);
                    int hy0 = (int) hy; float fy = hy - hy0;
                    for (int x = 0; x < w; x++) {
                        int p = a[x];
                        if (halo != null) {
                            float hx = Math.min(sw - 1.001f, x / 8f);
                            int hx0 = (int) hx; float fx = hx - hx0;
                            int i0 = hy0 * sw + hx0;
                            float v = (halo[i0] * (1 - fx) + halo[i0 + 1] * fx) * (1 - fy)
                                    + (halo[i0 + sw] * (1 - fx) + halo[i0 + sw + 1] * fx) * fy;
                            float k = v * hal * 0.45f * 255;
                            int r = Math.min(255, ((p >> 16) & 255) + Math.round(k));
                            int g = Math.min(255, ((p >> 8) & 255) + Math.round(k * 0.28f));
                            int bb = Math.min(255, (p & 255) + Math.round(k * 0.12f));
                            p = 0xff000000 | (r << 16) | (g << 8) | bb;
                        }
                        if (lut != null) p = Looks.sample(lut, p, mix);
                        if (grain > 0) {
                            int hsh = ((x >> 1) * 73856093) ^ ((y >> 1) * 19349663);
                            hsh ^= hsh >>> 13; hsh *= 0x5bd1e995; hsh ^= hsh >>> 15;
                            float n = ((hsh & 1023) / 1023f) - 0.5f;
                            int r = (p >> 16) & 255, g = (p >> 8) & 255, bb = p & 255;
                            float l = (0.299f * r + 0.587f * g + 0.114f * bb) / 255f;
                            int d = Math.round(n * grain * 0.16f * 255 * (1 - Math.abs(l - 0.5f) * 1.2f));
                            r = Math.max(0, Math.min(255, r + d)); g = Math.max(0, Math.min(255, g + d)); bb = Math.max(0, Math.min(255, bb + d));
                            p = 0xff000000 | (r << 16) | (g << 8) | bb;
                        }
                        a[x] = p;
                    }
                    b.setPixels(a, 0, w, 0, y, w, 1);
                }
            }));
        }
        for (Future<?> f : fut) f.get();
    }

    // ------------------------------------------------------------------ tulis

    private Uri write(Bitmap b, Job j) throws Exception {
        ContentResolver cr = c.getContentResolver();
        if (j.output != null) {
            try (OutputStream os = cr.openOutputStream(j.output, "wt")) {
                b.compress(Bitmap.CompressFormat.JPEG, 97, os);
            }
            return j.output;
        }
        Uri u = target(cr, j);
        ContentValues v = new ContentValues();
        try (ParcelFileDescriptor pfd = cr.openFileDescriptor(u, "rwt");
             FileOutputStream os = new FileOutputStream(pfd.getFileDescriptor())) {
            b.compress(Bitmap.CompressFormat.JPEG, 97, os);
            os.flush();
        }
        try (ParcelFileDescriptor pfd = cr.openFileDescriptor(u, "rw")) {
            exif(new ExifInterface(pfd.getFileDescriptor()), j, ExifInterface.ORIENTATION_NORMAL, true);
        } catch (Exception e) { Log.w(TAG, "exif", e); }
        v.clear();
        v.put(MediaStore.Images.Media.IS_PENDING, 0);
        cr.update(u, v, null, null);
        return u;
    }

    private static Uri insert(ContentResolver cr, Job j) {
        String stamp = new SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(new Date(j.shot != null ? j.shot.time : System.currentTimeMillis()));
        ContentValues v = new ContentValues();
        v.put(MediaStore.Images.Media.DISPLAY_NAME, (j.raw ? "PANO_" : "IMG_") + stamp + ".jpg");
        v.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
        v.put(MediaStore.Images.Media.RELATIVE_PATH, "DCIM/Camera");
        v.put(MediaStore.Images.Media.DATE_TAKEN, j.shot != null ? j.shot.time : System.currentTimeMillis());
        v.put(MediaStore.Images.Media.IS_PENDING, 1);
        Uri u = cr.insert(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), v);
        if (u == null) throw new IllegalStateException("MediaStore insert");
        return u;
    }

    private static final String[] COPY = {
        ExifInterface.TAG_EXPOSURE_TIME, ExifInterface.TAG_F_NUMBER, ExifInterface.TAG_ISO_SPEED_RATINGS,
        ExifInterface.TAG_FOCAL_LENGTH, ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, ExifInterface.TAG_FLASH,
        ExifInterface.TAG_WHITE_BALANCE, ExifInterface.TAG_APERTURE_VALUE, ExifInterface.TAG_EXPOSURE_BIAS_VALUE,
        ExifInterface.TAG_METERING_MODE, ExifInterface.TAG_SHUTTER_SPEED_VALUE,
    };

    /** copy = salin tag dari JPEG HAL (laluan bitmap); laluan terus sudah ada tag HAL dalam fail. */
    private void exif(ExifInterface out, Job j, int orientation, boolean copy) throws Exception {
        if (copy && j.jpeg != null) {
            ExifInterface in = new ExifInterface(new ByteArrayInputStream(j.jpeg));
            for (String t : COPY) { String v = in.getAttribute(t); if (v != null) out.setAttribute(t, v); }
        }
        // Isi yang masih tiada dari keputusan tangkapan (malam, atau HAL tanpa EXIF dedahan)
        Cam.Shot s = j.shot;
        if (s != null) {
            if (out.getAttribute(ExifInterface.TAG_EXPOSURE_TIME) == null && s.exposureNs != null && s.exposureNs > 0)
                out.setAttribute(ExifInterface.TAG_EXPOSURE_TIME, (s.exposureNs / 1000) + "/1000000");
            if (out.getAttribute(ExifInterface.TAG_ISO_SPEED_RATINGS) == null && s.iso != null)
                out.setAttribute(ExifInterface.TAG_ISO_SPEED_RATINGS, String.valueOf(s.iso));
            if (out.getAttribute(ExifInterface.TAG_FOCAL_LENGTH) == null && s.focal != null)
                out.setAttribute(ExifInterface.TAG_FOCAL_LENGTH, Math.round(s.focal * 1000) + "/1000");
            if (out.getAttribute(ExifInterface.TAG_F_NUMBER) == null && s.aperture != null)
                out.setAttribute(ExifInterface.TAG_F_NUMBER, Math.round(s.aperture * 100) + "/100");
        }
        String now = new SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).format(new Date(j.shot != null ? j.shot.time : System.currentTimeMillis()));
        out.setAttribute(ExifInterface.TAG_DATETIME, now);
        out.setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, now);
        out.setAttribute(ExifInterface.TAG_MAKE, Build.MANUFACTURER);
        out.setAttribute(ExifInterface.TAG_MODEL, Build.MODEL);
        out.setAttribute(ExifInterface.TAG_SOFTWARE, "CusRom Camera");
        out.setAttribute(ExifInterface.TAG_ORIENTATION, String.valueOf(orientation));
        if (j.location != null) {
            double la = j.location.getLatitude(), lo = j.location.getLongitude();
            out.setAttribute(ExifInterface.TAG_GPS_LATITUDE, dms(la));
            out.setAttribute(ExifInterface.TAG_GPS_LATITUDE_REF, la >= 0 ? "N" : "S");
            out.setAttribute(ExifInterface.TAG_GPS_LONGITUDE, dms(lo));
            out.setAttribute(ExifInterface.TAG_GPS_LONGITUDE_REF, lo >= 0 ? "E" : "W");
        }
        out.saveAttributes();
    }

    private static String dms(double v) {
        v = Math.abs(v);
        int d = (int) v; v = (v - d) * 60;
        int m = (int) v; v = (v - m) * 60;
        return d + "/1," + m + "/1," + Math.round(v * 1000) + "/1000";
    }

    void shutdown() { one.shutdown(); pool.shutdown(); }
}
