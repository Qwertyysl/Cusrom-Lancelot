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
 * kosong pertama dari kiri atas (lebar 1-4, tinggi 1-2 sel). Mod suai: lencana tolak (buang) dan
 * pemegang bucu kanan bawah (tarik untuk ubah saiz) pada setiap jubin; tahan jubin lalu seret untuk
 * pindah. Di luar mod suai grid tidak menyentuh apa-apa (tekan lama jubin kekal milik jubin).
 */
final class CcGrid extends ViewGroup {
    static final int COLS = 4, MAX_H = 2;

    interface Listener {
        void onSelect(Tile t);
        void onRemove(Tile t);
        void onResize(Tile t, int w, int h);
        void onMove(Tile t, int to);
        void onDrop(Tile t);
    }

    final List<Tile> tiles = new ArrayList<>();
    private final int gap, pad, badgeR, handleR;
    private final Paint badge = new Paint(Paint.ANTI_ALIAS_FLAG), line = new Paint(Paint.ANTI_ALIAS_FLAG),
            ring = new Paint(Paint.ANTI_ALIAS_FLAG), handle = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Drawable resizeIcon;
    private final RectF tmp = new RectF();
    /** Lebar dan tinggi satu sel. Lebar sentiasa memenuhi panel; hanya tinggi mengecil bila jubin bertambah. */
    int cellW, cell;
    /** Tinggi yang ada untuk grid (0 = tiada had): baris dipendekkan sehingga had minimum, selepas itu panel diskrol. */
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
    private Tile downTile, dragTile, lastSwap, resizeTile;
    private boolean downBadge, resizing;
    private float sx, sy, lx, ly, grabX, grabY;
    private int sw, shh;
    private long swapAt;
    /** Kedudukan jari pada pertukaran terakhir: tiada pertukaran lagi sehingga jari bergerak ~separuh sel
     *  (susunan semula boleh meletak jubin ketiga di bawah jari yang diam -> berulang-alik). */
    private float swapX, swapY;
    private final int slop;
    private final Runnable lift = this::lift;

    CcGrid(Context c) {
        super(c);
        gap = Cc.dp(c, 12);
        pad = Cc.dp(c, 10);
        badgeR = Cc.dp(c, 11);
        handleR = Cc.dp(c, 13);
        slop = android.view.ViewConfiguration.get(c).getScaledTouchSlop();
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
        if (!on) drop();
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
            cellW = Math.max(1, (width - pad * 2 - gap * (COLS - 1) * 2 - blockGap) / (COLS * 2));
        } else {
            splitRow = rows;
            shown = rows;
            cellW = Math.max(1, (width - pad * 2 - gap * (COLS - 1)) / COLS);
        }
        cell = cellW;
        if (availH > 0 && shown > 0) {
            int byH = (availH - pad * 2 - gap * (shown - 1)) / shown;
            cell = Math.max(Math.min(cell, minCell), Math.min(cell, byH));
        }
        int blocks = splitRow < rows ? 2 : 1;
        offX = (width - pad * 2 - spanW(COLS) * blocks - (blocks - 1) * blockGap) / 2;
        for (Tile t : tiles) {
            t.measure(MeasureSpec.makeMeasureSpec(spanW(t.w), MeasureSpec.EXACTLY),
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
    int spanW(int n) { return n * cellW + (n - 1) * gap; }

    /** Baris jubin dalam bloknya (landskap: blok kanan bermula dari 0) dan bilangan baris blok itu. */
    int rowInBlock(Tile t) { return t.r >= splitRow ? t.r - splitRow : t.r; }

    int blockRows(Tile t) {
        int rows = 0;
        for (Tile x : tiles) rows = Math.max(rows, x.r + x.h);
        return Math.max(1, t.r >= splitRow ? rows - splitRow : Math.min(splitRow, rows));
    }

    /** Jarak tepi kiri/kanan ke jubin (landskap: pengepala diselaraskan dengan blok). */
    int inset() { return pad + Math.max(0, offX); }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        for (Tile x : tiles) {
            boolean right = x.r >= splitRow;
            int left = pad + offX + x.c * (cellW + gap) + (right ? spanW(COLS) + blockGap : 0);
            int top = pad + (right ? x.r - splitRow : x.r) * (cell + gap);
            x.layout(left, top, left + x.getMeasuredWidth(), top + x.getMeasuredHeight());
            if (x == dragTile) {   // jubin seretan kekal di bawah jari walau slotnya berubah
                x.setTranslationX(lx - grabX - left);
                x.setTranslationY(ly - grabY - top);
            }
        }
    }

    private float hx(Tile t) { return t.getRight() + t.getTranslationX() - handleR * 0.3f; }
    private float hy(Tile t) { return t.getBottom() + t.getTranslationY() - handleR * 0.3f; }
    private float bx(Tile t) { return t.getLeft() + t.getTranslationX() + badgeR * 0.4f; }
    private float by(Tile t) { return t.getTop() + t.getTranslationY() + badgeR * 0.4f; }

    @Override protected void dispatchDraw(Canvas cv) {
        super.dispatchDraw(cv);
        if (!edit) return;
        badge.setColor(Cc.FG);
        line.setColor(Cc.BG);
        ring.setColor(Cc.ACCENT);
        handle.setColor(Cc.ACCENT);
        resizeIcon.setTint(Cc.ON_ACCENT);
        int is = Cc.dp(getContext(), 14);
        Tile s = dragTile != null ? dragTile : resizeTile != null ? resizeTile : selected;
        if (s != null && s.getParent() == this) {
            float inset = Cc.dp(getContext(), 1), ox = s.getTranslationX(), oy = s.getTranslationY();
            tmp.set(s.getLeft() + ox - inset, s.getTop() + oy - inset, s.getRight() + ox + inset, s.getBottom() + oy + inset);
            float rad = s.radius() + inset;
            cv.drawRoundRect(tmp, rad, rad, ring);
        }
        for (Tile t : tiles) {
            if (t == dragTile) continue;
            float cx = bx(t), cy = by(t);
            cv.drawCircle(cx, cy, badgeR, badge);
            cv.drawLine(cx - badgeR * 0.45f, cy, cx + badgeR * 0.45f, cy, line);
            float x = hx(t), y = hy(t);
            cv.drawCircle(x, y, handleR, handle);
            resizeIcon.setBounds((int) x - is / 2, (int) y - is / 2, (int) x + is / 2, (int) y + is / 2);
            resizeIcon.draw(cv);
        }
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent e) { return edit; }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (!edit) return false;
        float x = e.getX(), y = e.getY();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                removeCallbacks(lift);
                downTile = null;
                downBadge = false;
                resizing = false;
                resizeTile = null;
                sx = x;
                sy = y;
                // sasaran terdekat: pemegang saiz atau lencana buang (bulatan jiran boleh bertindih)
                Tile best = null;
                boolean bestBadge = false;
                float bd = Float.MAX_VALUE;
                for (Tile t : tiles) {
                    float d = dist(x, y, hx(t), hy(t));
                    if (d <= handleR * 1.4f && d < bd) { bd = d; best = t; bestBadge = false; }
                    d = dist(x, y, bx(t), by(t));
                    if (d <= badgeR * 1.6f && d < bd) { bd = d; best = t; bestBadge = true; }
                }
                if (best != null && !bestBadge) {
                    resizing = true;
                    resizeTile = best;
                    getParent().requestDisallowInterceptTouchEvent(true);
                    sw = best.w;
                    shh = best.h;
                    if (listener != null) listener.onSelect(best);
                    return true;
                }
                if (best != null) {
                    downTile = best;
                    downBadge = true;
                    return true;
                }
                for (Tile t : tiles) {
                    if (x >= t.getLeft() && x < t.getRight() && y >= t.getTop() && y < t.getBottom()) {
                        downTile = t;
                        postDelayed(lift, 280);   // tahan -> angkat; gerak awal = skrol panel
                        return true;
                    }
                }
                return true;
            }
            case MotionEvent.ACTION_MOVE:
                if (resizing && resizeTile != null) {
                    int w = Math.max(1, Math.min(COLS, Math.round(sw + (x - sx) / (cellW + gap))));
                    int h = Math.max(1, Math.min(MAX_H, Math.round(shh + (y - sy) / (cell + gap))));
                    if ((w != resizeTile.w || h != resizeTile.h) && listener != null) listener.onResize(resizeTile, w, h);
                    return true;
                }
                if (dragTile != null) {
                    lx = x;
                    ly = y;
                    dragTile.setTranslationX(x - grabX - dragTile.getLeft());
                    dragTile.setTranslationY(y - grabY - dragTile.getTop());
                    swapUnder(x, y);
                    invalidate();
                    return true;
                }
                if (downTile != null && !downBadge && dist(x, y, sx, sy) > slop) {
                    removeCallbacks(lift);   // bukan tahan: biar panel skrol
                    downTile = null;
                }
                return true;
            case MotionEvent.ACTION_UP:
                removeCallbacks(lift);
                if (dragTile != null) drop();
                else if (!resizing && downTile != null && listener != null) {
                    if (downBadge) listener.onRemove(downTile);
                    else listener.onSelect(downTile);
                }
                resizing = false;
                resizeTile = null;
                downTile = null;
                invalidate();
                return true;
            case MotionEvent.ACTION_CANCEL:
                removeCallbacks(lift);
                if (dragTile != null) drop();
                resizing = false;
                resizeTile = null;
                downTile = null;
                invalidate();
                return true;
            default:
                return true;
        }
    }

    private void lift() {
        Tile t = downTile;
        if (t == null || !edit || downBadge) return;
        dragTile = t;
        lastSwap = null;
        swapAt = 0;
        lx = sx;
        ly = sy;
        grabX = sx - t.getLeft();
        grabY = sy - t.getTop();
        getParent().requestDisallowInterceptTouchEvent(true);
        performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
        t.setTranslationZ(Cc.dp(getContext(), 8));
        t.animate().scaleX(1.06f).scaleY(1.06f).alpha(0.92f).setDuration(120).start();
        if (listener != null) listener.onSelect(t);
        invalidate();
    }

    /** Jari di atas jubin lain: ambil tempatnya. Jubin yang baru ditukar diabaikan sehingga jari keluar darinya. */
    private void swapUnder(float x, float y) {
        Tile over = null;
        for (Tile t : tiles) {
            if (t == dragTile) continue;
            if (x >= t.getLeft() && x < t.getRight() && y >= t.getTop() && y < t.getBottom()) { over = t; break; }
        }
        if (over != lastSwap) lastSwap = null;
        long now = android.os.SystemClock.uptimeMillis();
        if (now - swapAt < 200 || listener == null) return;
        if (swapAt > 0 && dist(x, y, swapX, swapY) < (cell + gap) / 2f) return;
        int to = -1;
        if (over != null && over != lastSwap) to = tiles.indexOf(over);
        else if (over == null && y > getHeight() - pad) to = tiles.size() - 1;   // bawah sekali: ke hujung
        if (to < 0 || to == tiles.indexOf(dragTile)) return;
        swapAt = now;
        swapX = x;
        swapY = y;
        lastSwap = over;
        listener.onMove(dragTile, to);
    }

    private void drop() {
        Tile t = dragTile;
        if (t == null) return;
        dragTile = null;
        t.animate().translationX(0).translationY(0).scaleX(1f).scaleY(1f).alpha(1f).setDuration(180)
                .withEndAction(() -> { t.setTranslationZ(0); invalidate(); }).start();
        if (listener != null) listener.onDrop(t);
        invalidate();
    }

    private static float dist(float x, float y, float cx, float cy) {
        float dx = x - cx, dy = y - cy;
        return (float) Math.sqrt(dx * dx + dy * dy);
    }

    @Override public boolean hasOverlappingRendering() { return false; }

    View view() { return this; }
}
