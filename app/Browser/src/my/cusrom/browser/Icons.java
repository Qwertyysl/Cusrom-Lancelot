package my.cusrom.browser;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import java.io.File;
import java.io.FileOutputStream;

/** Favicon laman disimpan setempat (untuk dail laju). Tiada perkhidmatan favicon luar (privasi). */
final class Icons {
    private Icons() { }

    private static File file(Context c, String url) {
        if (url == null) return null;
        String h = Uri.parse(url).getHost();
        if (h == null) return null;
        File d = new File(c.getFilesDir(), "icons");
        d.mkdirs();
        return new File(d, Filters.site(h.toLowerCase()) + ".png");
    }

    static void save(Context c, String url, Bitmap b) {
        File f = file(c, url);
        if (f == null || b == null || b.getWidth() < 16) return;
        if (f.isFile() && f.length() > 0 && System.currentTimeMillis() - f.lastModified() < 7L * 86400000) return;
        Bitmap copy = b;
        new Thread(() -> {
            try (FileOutputStream o = new FileOutputStream(f)) {
                Bitmap s = copy.getWidth() > 96 ? Bitmap.createScaledBitmap(copy, 96, 96, true) : copy;
                s.compress(Bitmap.CompressFormat.PNG, 100, o);
            } catch (Exception ignored) { }
        }, "favicon").start();
    }

    static Bitmap load(Context c, String url) {
        File f = file(c, url);
        if (f == null || !f.isFile()) return null;
        return BitmapFactory.decodeFile(f.getPath());
    }
}
