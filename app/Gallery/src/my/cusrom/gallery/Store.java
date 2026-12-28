package my.cusrom.gallery;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.ColorSpace;
import android.graphics.ImageDecoder;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.provider.MediaStore.MediaColumns;
import android.util.Log;
import java.io.BufferedOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

/** Baca gambar untuk diproses dan simpan hasil sebagai item baharu; fail asal tidak pernah diubah. */
final class Store {
    /** Had suntingan: 16 MP (64 MB setiap salinan). */
    static final int MAX = 16_000_000;

    private Store() { }

    static String base(String name) {
        int d = name.lastIndexOf('.');
        return d > 0 ? name.substring(0, d) : name.isEmpty() ? "IMG" : name;
    }

    /** Bitmap ARGB_8888 boleh diubah, orientasi sudah betul, tidak lebih `max` piksel. */
    static Bitmap decode(Context c, Uri u, long max) throws Exception { return decode(c, u, max, new int[2]); }

    /** `full` menerima saiz asal. */
    static Bitmap decode(Context c, Uri u, long max, int[] full) throws Exception {
        return ImageDecoder.decodeBitmap(ImageDecoder.createSource(c.getContentResolver(), u), (d, info, s) -> {
            int w = info.getSize().getWidth(), h = info.getSize().getHeight();
            full[0] = w;
            full[1] = h;
            double k = Math.sqrt((double) max / ((long) w * h));
            if (k < 1) d.setTargetSize(Math.max(1, (int) (w * k)), Math.max(1, (int) (h * k)));
            d.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
            d.setMutableRequired(true);
            d.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB));
        });
    }

    private static final String[] KEEP = {ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_OFFSET_TIME_ORIGINAL,
            ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL, ExifInterface.TAG_F_NUMBER, ExifInterface.TAG_EXPOSURE_TIME, ExifInterface.TAG_FOCAL_LENGTH,
            ExifInterface.TAG_ISO_SPEED_RATINGS, ExifInterface.TAG_FLASH, ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LATITUDE_REF,
            ExifInterface.TAG_GPS_LONGITUDE, ExifInterface.TAG_GPS_LONGITUDE_REF, ExifInterface.TAG_GPS_ALTITUDE, ExifInterface.TAG_GPS_ALTITUDE_REF};

    /** Baris MediaStore yang belum siap; `like` memberi folder dan tarikh asal. */
    static Uri begin(Context c, String name, String mime, Media.Item like) {
        boolean video = mime.startsWith("video/");
        ContentValues v = new ContentValues();
        v.put(MediaColumns.DISPLAY_NAME, name);
        v.put(MediaColumns.MIME_TYPE, mime);
        String dir = like == null ? "" : like.path;
        boolean ok = dir.startsWith(Environment.DIRECTORY_DCIM + "/") || dir.startsWith(Environment.DIRECTORY_PICTURES + "/") || video && dir.startsWith(Environment.DIRECTORY_MOVIES + "/");
        v.put(MediaColumns.RELATIVE_PATH, ok ? dir : (video ? Environment.DIRECTORY_MOVIES : Environment.DIRECTORY_PICTURES) + "/CusRom");
        if (like != null && like.date > 0) v.put(MediaColumns.DATE_TAKEN, like.date);
        v.put(MediaColumns.IS_PENDING, 1);
        return c.getContentResolver().insert(video ? MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                : MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), v);
    }

    static void done(Context c, Uri u) {
        ContentValues v = new ContentValues();
        v.put(MediaColumns.IS_PENDING, 0);
        c.getContentResolver().update(u, v, null, null);
    }

    static void drop(Context c, Uri u) {
        try { c.getContentResolver().delete(u, null, null); } catch (Exception ignored) { }
    }

    /** Simpan gambar; null = gagal (tiada fail separuh siap ditinggalkan). */
    static Uri image(Context c, Bitmap b, String name, boolean png, int q, Media.Item like) {
        ContentResolver r = c.getContentResolver();
        Uri u = null;
        try {
            u = begin(c, name + (png ? ".png" : ".jpg"), png ? "image/png" : "image/jpeg", like);
            if (u == null) return null;
            try (OutputStream o = new BufferedOutputStream(r.openOutputStream(u, "w"), 1 << 16)) {
                if (!b.compress(png ? Bitmap.CompressFormat.PNG : Bitmap.CompressFormat.JPEG, q, o)) throw new java.io.IOException("mampat");
            }
            if (!png && like != null) exif(c, like.uri, u);
            done(c, u);
            return u;
        } catch (Exception | OutOfMemoryError e) {
            Log.w(Media.TAG, "simpan", e);
            if (u != null) drop(c, u);
            return null;
        }
    }

    private static void exif(Context c, Uri from, Uri to) {
        try (InputStream in = c.getContentResolver().openInputStream(from); ParcelFileDescriptor fd = c.getContentResolver().openFileDescriptor(to, "rw")) {
            ExifInterface a = new ExifInterface(in), b = new ExifInterface(fd.getFileDescriptor());
            for (String k : KEEP) { String v = a.getAttribute(k); if (v != null) b.setAttribute(k, v); }
            b.saveAttributes();
        } catch (Exception e) { Log.w(Media.TAG, "exif", e); }   // gambar itu sendiri sudah selamat
    }

    static long size(Context c, Uri u) {
        try (android.content.res.AssetFileDescriptor f = c.getContentResolver().openAssetFileDescriptor(u, "r")) { return f.getLength(); } catch (Exception e) { return 0; }
    }
}
