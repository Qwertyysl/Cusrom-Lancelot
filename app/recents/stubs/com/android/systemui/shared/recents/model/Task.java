package com.android.systemui.shared.recents.model;

public class Task {
    public TaskKey key;
    public android.graphics.drawable.Drawable icon;
    public String title;
    public static class TaskKey { public final int id = Integer.parseInt("0"); }
}
