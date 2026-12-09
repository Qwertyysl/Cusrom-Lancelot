package my.cusrom.assistant.cc;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import my.cusrom.assistant.R;

/**
 * Grid 4 lajur Pusat Kawalan. Jubin disusun ikut urutan senarai, setiap satu diletak di ruang
 * kosong pertama dari kiri atas (lebar 1-4, tinggi 1-2 sel). Mod suai: lencana tolak (buang),
 * gelang pilihan dan pemegang bucu kanan bawah (tarik untuk ubah saiz) dilukis di sini.
 */
final class CcGrid extends ViewGroup {
    static final int COLS = 4, MAX_H = 2;

    interface Listener {
        void onSelect(Tile t);
        void onRemove(Tile t);
        void onResize(Tile t, int w, int h);
    }

    final List<Tile> tiles = new ArrayList<>();
    private final int gap, pad, badgeR, handleR;
    private final Paint badge = new Paint(Paint.ANTI_ALIAS_FLAG), line = new Paint(Paint.ANTI_ALIAS_FLAG),
            ring = new Paint(Paint.ANTI_ALIAS_FLAG), handle = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Drawable resizeIcon;
    private final RectF tmp = new RectF();
    int cell;
    /** Tinggi yang ada untuk grid (0 = tiada had): sel dikecilkan supaya susunan lalai muat tanpa skrol. */
    int availH;
    private final int minCell;
    private int offX;
    /** Landskap: susunan 4 lajur dibahagi dua blok sebelah-menyebelah (baris atas kiri, bawah kanan). */
    boolean split;
    private int splitRow, blockGap;
    private boolean edit;
    Tile selected;
    private Listener listener;

    // sentuhan mod suai
    private Tile downTile;
    private boolean downBadge, resizing;
    private float sx, sy;
    private int sw, shh;

    CcGrid(Context c) {
        super(c);
        gap = Cc.dp(c, 12);
        pad = Cc.dp(c, 10);
        badgeR = Cc.dp(c, 11);
        handleR = Cc.dp(c, 15);
        minCell = Cc.dp(c, 58);
        blockGap = Cc.dp(c, 28);
        line.setStrokeWidth(Cc.dp(c, 2.5f));
        line.setStrokeCap(Paint.Cap.ROUND);
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeWidth(Cc.dp(c, 2.5f));
        resizeIcon = c.getDrawable(R.drawable.ic_m_resize).mutate();
        setWillNotDraw(false);
        setClipChildren(false);
        setClipToPadding(false);
    }

    void setListener(Listener l) { listener = l; }

    void setEdit(boolean on) {
        edit = on;
        if (!on) selected = null;
        invalidate();
    }

    boolean editing() { return edit; }

    void setTiles(List<Tile> list) {
        removeAllViews();
        tiles.clear();
        for (Tile t : list) add(t);
    }

    void add(Tile t) {
        tiles.add(t);
        addView(t);
    }

    void remove(Tile t) {
        tiles.remove(t);
        removeView(t);
        if (selected == t) selected = null;
    }

    /** Letak setiap jubin di ruang kosong pertama (baris demi baris). */
    void pack() {
        Map<Long, Boolean> occ = new HashMap<>();
        for (Tile t : tiles) {
            int w = Math.min(COLS, t.w), h = t.h;
            boolean placed = false;
            for (int r = 0; r < 200 && !placed; r++) {
                for (int c = 0; c + w <= COLS && !placed; c++) {
                    boolean ok = true;
                    for (int i = 0; i < h && ok; i++)
                        for (int j = 0; j < w; j++)
                            if (occ.containsKey(key(r + i, c + j))) { ok = false; break; }
                    if (ok) {
                        for (int i = 0; i < h; i++) for (int j = 0; j < w; j++) occ.put(key(r + i, c + j), true);
                        t.r = r;
                        t.c = c;
                        placed = true;
                    }
                }
            }
        }
    }

    private static long key(int r, int c) { return ((long) r << 8) | c; }

    /** Jubin yang meliputi sel (r, c), atau null. */
    Tile at(int r, int c) {
        for (Tile t : tiles) if (r >= t.r && r < t.r + t.h && c >= t.c && c < t.c + t.w) return t;
        return null;
    }

    @Override protected void onMeasure(int ws, int hs) {
        int width = MeasureSpec.getSize(ws);
        pack();
        int rows = 0;
        for (Tile t : tiles) rows = Math.max(rows, t.r + t.h);
        splitRow = split ? splitAt(rows) : rows;
        int shown = Math.max(splitRow, rows - splitRow);   // baris blok paling tinggi
        if (split && splitRow < rows) {
            cell = Math.max(1, (width - pad * 2 - gap * (COLS - 1) * 2 - blockGap) / (COLS * 2));
        } else {
            splitRow = rows;
            shown = rows;
            cell = Math.max(1, (width - pad * 2 - gap * (COLS - 1)) / COLS);
        }
        if (availH > 0 && shown > 0) {
            int byH = (availH - pad * 2 - gap * (shown - 1)) / shown;
            cell = Math.max(Math.min(cell, minCell), Math.min(cell, byH));
        }
        int blocks = splitRow < rows ? 2 : 1;
        offX = (width - pad * 2 - span(COLS) * blocks - (blocks - 1) * blockGap) / 2;
        for (Tile t : tiles) {
            t.measure(MeasureSpec.makeMeasureSpec(span(t.w), MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(span(t.h), MeasureSpec.EXACTLY));
        }
        int height = pad * 2 + (shown == 0 ? 0 : shown * cell + (shown - 1) * gap);
        setMeasuredDimension(width, height);
    }

    /** Baris pemisah paling hampir ke tengah yang tidak memotong jubin setinggi 2 sel. */
    private int splitAt(int rows) {
        int best = rows;
        for (int s = 1; s < rows; s++) {
            boolean ok = true;
            for (Tile t : tiles) if (t.r < s && t.r + t.h > s) { ok = false; break; }
            if (ok && (best == rows || Math.abs(rows - 2 * s) < Math.abs(rows - 2 * best))) best = s;
        }
        return best;
    }

    int span(int n) { return n * cell + (n - 1) * gap; }

    /** Jarak tepi kiri/kanan ke jubin (landskap: pengepala diselaraskan dengan blok). */
    int inset() { return pad + Math.max(0, offX); }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        for (Tile x : tiles) {
            boolean right = x.r >= splitRow;
            int left = pad + offX + x.c * (cell + gap) + (right ? span(COLS) + blockGap : 0);
            int top = pad + (right ? x.r - splitRow : x.r) * (cell + gap);
            x.layout(left, top, left + x.getMeasuredWidth(), top + x.getMeasuredHeight());
        }
    }

    @Override protected void dispatchDraw(Canvas cv) {
        super.dispatchDraw(cv);
        if (!edit) return;
        badge.setColor(Cc.FG);
        line.setColor(Cc.BG);
        ring.setColor(Cc.ACCENT);
        handle.setColor(Cc.ACCENT);
        resizeIcon.setTint(Cc.ON_ACCENT);
        for (Tile t : tiles) {
            float cx = t.getLeft() + t.getTranslationX() + badgeR * 0.4f, cy = t.getTop() + t.getTranslationY() + badgeR * 0.4f;
            cv.drawCircle(cx, cy, badgeR, badge);
            cv.drawLine(cx - badgeR * 0.45f, cy, cx + badgeR * 0.45f, cy, line);
        }
        Tile s = selected;
        if (s != null && s.getParent() == this) {
            float inset = Cc.dp(getContext(), 1);
            tmp.set(s.getLeft() - inset, s.getTop() - inset, s.getRight() + inset, s.getBottom() + inset);
            float rad = s.radius() + inset;
            cv.drawRoundRect(tmp, rad, rad, ring);
            float hx = s.getRight() - handleR * 0.3f, hy = s.getBottom() - handleR * 0.3f;
            cv.drawCircle(hx, hy, handleR, handle);
            int is = Cc.dp(getContext(), 16);
            resizeIcon.setBounds((int) hx - is / 2, (int) hy - is / 2, (int) hx + is / 2, (int) hy + is / 2);
            resizeIcon.draw(cv);
        }
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent e) { return edit; }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (!edit) return false;
        float x = e.getX(), y = e.getY();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                downTile = null;
                downBadge = false;
                resizing = false;
                Tile s = selected;
                if (s != null && near(x, y, s.getRight() - handleR * 0.3f, s.getBottom() - handleR * 0.3f, handleR * 1.6f)) {
                    resizing = true;
                    getParent().requestDisallowInterceptTouchEvent(true);   // hanya ubah saiz; selain itu panel boleh skrol
                    sx = x;
                    sy = y;
                    sw = s.w;
                    shh = s.h;
                    return true;
                }
                for (Tile t : tiles) {
                    if (near(x, y, t.getLeft() + badgeR * 0.4f, t.getTop() + badgeR * 0.4f, badgeR * 1.8f)) {
                        downTile = t;
                        downBadge = true;
                        return true;
                    }
                }
                for (Tile t : tiles) {
                    if (x >= t.getLeft() && x < t.getRight() && y >= t.getTop() && y < t.getBottom()) {
                        downTile = t;
                        return true;
                    }
                }
                return true;
            }
            case MotionEvent.ACTION_MOVE:
                if (resizing && selected != null) {
                    int step = cell + gap;
                    int w = Math.max(1, Math.min(COLS, Math.round(sw + (x - sx) / step)));
                    int h = Math.max(1, Math.min(MAX_H, Math.round(shh + (y - sy) / step)));
                    if ((w != selected.w || h != selected.h) && listener != null) listener.onResize(selected, w, h);
                }
                return true;
            case MotionEvent.ACTION_UP:
                if (!resizing && downTile != null && listener != null) {
                    if (downBadge) listener.onRemove(downTile);
                    else listener.onSelect(downTile);
                }
                resizing = false;
                downTile = null;
                return true;
            case MotionEvent.ACTION_CANCEL:
                resizing = false;
                downTile = null;
                return true;
            default:
                return true;
        }
    }

    private static boolean near(float x, float y, float cx, float cy, float r) {
        float dx = x - cx, dy = y - cy;
        return dx * dx + dy * dy <= r * r;
    }

    @Override public boolean hasOverlappingRendering() { return false; }

    View view() { return this; }
}
