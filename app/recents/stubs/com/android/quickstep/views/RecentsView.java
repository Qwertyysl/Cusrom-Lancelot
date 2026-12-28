package com.android.quickstep.views;

import android.content.Context;
import android.util.AttributeSet;
import com.android.launcher3.PagedView;
import com.android.quickstep.TaskOverlayFactory;
import com.android.quickstep.orientation.RecentsPagedOrientationHandler;
import com.android.wm.shell.shared.GroupedTaskInfo;

public abstract class RecentsView extends PagedView {
    public RecentsView(Context c, AttributeSet a) { super(c, a); }
    public void setOverviewStateEnabled(boolean on) { }
    public void onGestureAnimationStart(GroupedTaskInfo i) { }
    public void onGestureAnimationEnd() { }
    public void reset() { }
    public void loadVisibleTaskData() { }
    public boolean isTaskViewVisible(TaskView v) { return false; }
    public boolean isSplitSelectionActive() { return false; }
    public boolean getEnableDrawingLiveTile() { return false; }
    public TaskView getRunningTaskView() { return null; }
    public boolean showAsGrid() { return false; }
    public void setDisallowScrollToClearAll(boolean no) { }
    public void switchToScreenshot(Runnable after) { }
    public void finishRecentsAnimation(boolean toHome, boolean pip, Runnable after) { }
    public void dismissTaskView(TaskView v, boolean remove) { }
    public OverviewActionsView getActionsView() { return null; }
    public ClearAllButton getClearAllButton() { return null; }
    public RecentsPagedOrientationHandler getPagedOrientationHandler() { return null; }
    public TaskOverlayFactory getTaskOverlayFactory() { return null; }
}
