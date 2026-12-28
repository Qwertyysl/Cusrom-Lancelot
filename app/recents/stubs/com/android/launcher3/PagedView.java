package com.android.launcher3;

import android.content.Context;
import android.util.AttributeSet;
import android.view.ViewGroup;

/** Semua fail dalam stubs/ untuk kompil sahaja; kelas sebenar berada dalam Launcher3QuickStep. */
public abstract class PagedView extends ViewGroup {
    public PagedView(Context c, AttributeSet a) { super(c, a); }
    @Override protected void onLayout(boolean c, int l, int t, int r, int b) { }
    public int getCurrentPage() { return 0; }
    public void setCurrentPage(int page) { }
    public boolean snapToPage(int page) { return false; }
    public void onPageEndTransition() { }
}
