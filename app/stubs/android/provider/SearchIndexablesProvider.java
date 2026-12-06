package android.provider;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;

/** Stub compile sahaja (@SystemApi). Kelas sebenar disediakan framework pada runtime. */
public abstract class SearchIndexablesProvider extends ContentProvider {
    public abstract Cursor queryXmlResources(String[] projection);
    public abstract Cursor queryRawData(String[] projection);
    public abstract Cursor queryNonIndexableKeys(String[] projection);
    public Cursor queryDynamicRawData(String[] projection) { return null; }
    public Cursor querySiteMapPairs() { return null; }
    @Override public final Cursor query(Uri u, String[] p, String s, String[] a, String o) { return null; }
    @Override public final String getType(Uri u) { return null; }
    @Override public final Uri insert(Uri u, ContentValues v) { return null; }
    @Override public final int delete(Uri u, String s, String[] a) { return 0; }
    @Override public final int update(Uri u, ContentValues v, String s, String[] a) { return 0; }
}
