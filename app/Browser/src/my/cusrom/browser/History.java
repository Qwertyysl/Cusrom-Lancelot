package my.cusrom.browser;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

/** Sejarah pelayaran (SQLite, had 3000 entri). Tab penyamaran tidak pernah direkod. */
final class History extends SQLiteOpenHelper {
    private static final int MAX = 3000;
    static final Executor IO = Executors.newSingleThreadExecutor();
    private static History one;

    static final class Entry {
        final long id, time;
        final String url, title;
        Entry(long id, String url, String title, long time) { this.id = id; this.url = url; this.title = title; this.time = time; }
    }

    static synchronized History of(Context c) {
        if (one == null) one = new History(c.getApplicationContext());
        return one;
    }

    private History(Context c) { super(c, "history.db", null, 1); }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE h(id INTEGER PRIMARY KEY AUTOINCREMENT, url TEXT NOT NULL, title TEXT, t INTEGER NOT NULL)");
        db.execSQL("CREATE INDEX h_t ON h(t)");
    }

    @Override public void onUpgrade(SQLiteDatabase db, int a, int b) { }

    /** Rekod lawatan (di latar). Lawatan berturut-turut ke URL sama dikemas kini, bukan ditambah. */
    static void add(Context c, String url, String title) {
        if (url == null || !(url.startsWith("http://") || url.startsWith("https://"))) return;
        History h = of(c);
        IO.execute(() -> {
            try {
                SQLiteDatabase db = h.getWritableDatabase();
                long now = System.currentTimeMillis();
                long lastId = -1;
                String lastUrl = null;
                try (Cursor k = db.rawQuery("SELECT id, url FROM h ORDER BY id DESC LIMIT 1", null)) {
                    if (k.moveToFirst()) { lastId = k.getLong(0); lastUrl = k.getString(1); }
                }
                ContentValues v = new ContentValues();
                if (title != null && !title.isEmpty()) v.put("title", title);
                v.put("t", now);
                if (url.equals(lastUrl)) {
                    db.update("h", v, "id=?", new String[]{String.valueOf(lastId)});
                    return;
                }
                v.put("url", url);
                long id = db.insert("h", null, v);
                if (id % 100 == 0) db.execSQL("DELETE FROM h WHERE id <= ?", new Object[]{id - MAX});
            } catch (Exception ignored) { }
        });
    }

    /** Senarai terbaharu dahulu; q (boleh null) menapis tajuk/URL. */
    List<Entry> list(String q, int limit) {
        List<Entry> out = new ArrayList<>();
        try {
            SQLiteDatabase db = getReadableDatabase();
            String where = null;
            String[] args = null;
            if (q != null && !q.trim().isEmpty()) {
                String like = "%" + q.trim().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
                where = "url LIKE ? ESCAPE '\\' OR title LIKE ? ESCAPE '\\'";
                args = new String[]{like, like};
            }
            try (Cursor k = db.query("h", new String[]{"id", "url", "title", "t"}, where, args, null, null,
                    "t DESC", String.valueOf(limit))) {
                while (k.moveToNext()) out.add(new Entry(k.getLong(0), k.getString(1), k.getString(2), k.getLong(3)));
            }
        } catch (Exception ignored) { }
        return out;
    }

    void delete(long id) {
        try { getWritableDatabase().delete("h", "id=?", new String[]{String.valueOf(id)}); } catch (Exception ignored) { }
    }

    void clear() {
        try { getWritableDatabase().delete("h", null, null); } catch (Exception ignored) { }
    }
}
