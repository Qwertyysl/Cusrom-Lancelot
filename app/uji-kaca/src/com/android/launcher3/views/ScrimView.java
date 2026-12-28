package com.android.launcher3.views;

import android.content.Context;
import android.graphics.Canvas;
import android.util.AttributeSet;
import android.view.View;

/** Tiruan ScrimView Launcher3 untuk ujian emulator: urutan lukisan dan API sama dengan yang asal. */
public class ScrimView extends View {
    public interface ScrimDrawingController {
        default void drawOnScrimWithScale(Canvas c, float s) { drawOnScrimWithScaleAndBottomOffset(c, s, 0); }
        void drawOnScrimWithScaleAndBottomOffset(Canvas c, float s, int bottom);
    }

    private ScrimDrawingController ctl;
    private int bg;

    public ScrimView(Context c, AttributeSet a) { super(c, a); setFocusable(false); }
    @Override public boolean hasOverlappingRendering() { return false; }
    @Override public void setBackgroundColor(int c) { bg = c; super.setBackgroundColor(c); }
    public int getBackgroundColor() { return bg; }
    @Override public void onVisibilityAggregated(boolean v) { super.onVisibilityAggregated(v); }
    @Override public void onDraw(Canvas c) { super.onDraw(c); if (ctl != null) ctl.drawOnScrimWithScale(c, 1f); }
    public void setDrawingController(ScrimDrawingController c) { ctl = c; invalidate(); }
}
