package my.cusrom.files;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;

/** Fail sebagai content:// untuk app lain. Baca sahaja, storan kongsi sahaja, dan hanya dengan kebenaran per-URI. */
public final class Kongsi extends ContentProvider {
    static Uri uri(F f) { return new Uri.Builder().scheme("content").authority("my.cusrom.files.fail").appendPath("f").appendPath(f.path).build(); }

    private static File file(Uri u) throws FileNotFoundException {
        String p = u.getPathSegments().size() == 2 ? u.getPathSegments().get(1) : null;
        try {
            File f = p == null ? null : new File(p).getCanonicalFile();
            if (f != null && f.getPath().startsWith("/storage/") && f.isFile()) return f;
        } catch (IOException ignored) { }
        throw new FileNotFoundException();
    }

    @Override public boolean onCreate() { return true; }

    @Override public ParcelFileDescriptor openFile(Uri u, String mode) throws FileNotFoundException {
        if (!"r".equals(mode)) throw new FileNotFoundException("baca sahaja");
        return ParcelFileDescriptor.open(file(u), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public String getType(Uri u) { return F.mime(String.valueOf(u.getLastPathSegment())); }

    @Override public Cursor query(Uri u, String[] want, String s, String[] a, String o) {
        File f;
        try { f = file(u); } catch (FileNotFoundException e) { return null; }
        String[] col = want != null ? want : new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
        MatrixCursor c = new MatrixCursor(col, 1);
        Object[] r = new Object[col.length];
        for (int i = 0; i < col.length; i++) r[i] = OpenableColumns.DISPLAY_NAME.equals(col[i]) ? f.getName() : OpenableColumns.SIZE.equals(col[i]) ? (Object) f.length() : null;
        c.addRow(r);
        return c;
    }

    @Override public Uri insert(Uri u, ContentValues v) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri u, String s, String[] a) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { throw new UnsupportedOperationException(); }
}
