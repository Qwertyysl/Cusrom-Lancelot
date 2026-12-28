package my.cusrom.gallery;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import android.provider.MediaStore.Files.FileColumns;
import android.provider.MediaStore.MediaColumns;
import android.util.Log;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Foto dan video dari MediaStore. */
final class Media {
    static final String TAG = "CusRomGal";

    static final class Item {
        long id, bucketId, date, size, dur, expires, edited;
        Uri uri;
        String mime = "", name = "", bucket = "", path = "";
        boolean video, fav, trashed;
        /** Saiz selepas orientasi. */
        int w, h;

        boolean gif() { return mime.endsWith("gif"); }
        String key() { return id + ":" + edited; }
    }

    static final class Album {
        String name;
        long id;
        final List<Item> items = new ArrayList<>();
    }

    /** Senarai yang sedang dipapar oleh ViewerActivity (terlalu besar untuk Intent). */
    static volatile List<Item> shown;

    private static final String[] COLS = {MediaColumns._ID, FileColumns.MEDIA_TYPE, MediaColumns.MIME_TYPE, MediaColumns.DISPLAY_NAME,
            MediaColumns.BUCKET_ID, MediaColumns.BUCKET_DISPLAY_NAME, MediaColumns.DATE_TAKEN, MediaColumns.DATE_ADDED,
            MediaColumns.SIZE, MediaColumns.DURATION, MediaColumns.WIDTH, MediaColumns.HEIGHT, MediaColumns.ORIENTATION,
            MediaColumns.IS_FAVORITE, MediaColumns.IS_TRASHED, MediaColumns.DATE_EXPIRES, MediaColumns.RELATIVE_PATH, MediaColumns.DATE_MODIFIED};

    private Media() { }

    static List<Item> load(Context c, boolean trash) { return query(c, trash, null, null); }

    private static List<Item> query(Context c, boolean trash, String extra, String[] args) {
        List<Item> out = new ArrayList<>();
        Bundle q = new Bundle();
        String sel = FileColumns.MEDIA_TYPE + " IN (" + FileColumns.MEDIA_TYPE_IMAGE + "," + FileColumns.MEDIA_TYPE_VIDEO + ")";
        q.putString(ContentResolver.QUERY_ARG_SQL_SELECTION, extra == null ? sel : sel + " AND " + extra);
        if (args != null) q.putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, args);
        q.putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, trash ? MediaStore.MATCH_ONLY : MediaStore.MATCH_EXCLUDE);
        try (Cursor k = c.getContentResolver().query(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL), COLS, q, null)) {
            if (k == null) return out;
            while (k.moveToNext()) {
                Item i = new Item();
                i.id = k.getLong(0);
                i.video = k.getInt(1) == FileColumns.MEDIA_TYPE_VIDEO;
                i.mime = str(k, 2);
                i.name = str(k, 3);
                i.bucketId = k.getLong(4);
                i.bucket = str(k, 5);
                i.edited = k.getLong(17);
                long taken = k.getLong(6);
                i.date = taken > 0 ? taken : (i.edited > 0 ? i.edited : k.getLong(7)) * 1000;
                i.size = k.getLong(8);
                i.dur = k.getLong(9);
                boolean side = k.getInt(12) % 180 != 0;
                i.w = k.getInt(side ? 11 : 10);
                i.h = k.getInt(side ? 10 : 11);
                i.fav = k.getInt(13) == 1;
                i.trashed = k.getInt(14) == 1;
                i.expires = k.getLong(15) * 1000;
                i.path = str(k, 16);
                i.uri = ContentUris.withAppendedId(i.video ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                        : MediaStore.Images.Media.EXTERNAL_CONTENT_URI, i.id);
                out.add(i);
            }
        } catch (Exception e) {
            Log.w(TAG, "baca media", e);
        }
        out.sort((a, b) -> a.date != b.date ? Long.compare(b.date, a.date) : Long.compare(b.id, a.id));
        return out;
    }

    private static String str(Cursor k, int i) { String s = k.getString(i); return s == null ? "" : s; }

    /** Semua item dalam album yang sama dengan `u` (untuk leret selepas dibuka dari kamera); null jika bukan MediaStore. */
    static List<Item> around(Context c, Uri u) {
        if (!MediaStore.AUTHORITY.equals(u.getAuthority())) return null;
        try {
            long id = ContentUris.parseId(u);
            List<Item> one = query(c, false, MediaColumns._ID + "=?", new String[] {String.valueOf(id)});
            if (one.isEmpty()) return null;
            List<Item> all = query(c, false, MediaColumns.BUCKET_ID + "=?", new String[] {String.valueOf(one.get(0).bucketId)});
            return all.isEmpty() ? one : all;
        } catch (Exception e) {
            return null;
        }
    }

    /** Fail dari app lain. */
    static Item foreign(Context c, Uri u, String type) {
        Item i = new Item();
        i.id = -1;
        i.uri = u;
        String m = type != null && !type.endsWith("/*") ? type : c.getContentResolver().getType(u);
        i.mime = m == null ? type == null ? "image/*" : type : m;
        i.video = i.mime.startsWith("video/");
        try (Cursor k = c.getContentResolver().query(u, new String[] {MediaColumns.DISPLAY_NAME, MediaColumns.SIZE}, null, null, null)) {
            if (k != null && k.moveToFirst()) { i.name = str(k, 0); i.size = k.getLong(1); }
        } catch (Exception ignored) { }
        if (i.name.isEmpty() && u.getLastPathSegment() != null) i.name = u.getLastPathSegment();
        return i;
    }

    static List<Album> albums(List<Item> all) {
        Map<Long, Album> m = new LinkedHashMap<>();
        for (Item i : all) {
            Album a = m.computeIfAbsent(i.bucketId, k -> { Album n = new Album(); n.id = k; n.name = i.bucket.isEmpty() ? "/" : i.bucket; return n; });
            a.items.add(i);
        }
        List<Album> out = new ArrayList<>(m.values());
        // Kamera dahulu, kemudian yang paling baharu dikemas kini
        out.sort((a, b) -> {
            boolean x = "Camera".equalsIgnoreCase(a.name), y = "Camera".equalsIgnoreCase(b.name);
            return x != y ? x ? -1 : 1 : Long.compare(b.items.get(0).date, a.items.get(0).date);
        });
        return out;
    }

    static String time(long ms) {
        long s = Math.max(0, ms / 1000);
        return s >= 3600 ? String.format(java.util.Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
                : String.format(java.util.Locale.ROOT, "%d:%02d", s / 60, s % 60);
    }
}
