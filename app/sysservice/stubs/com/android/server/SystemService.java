package com.android.server;

import android.content.Context;

/** Stub compile sahaja — kelas sebenar ada dalam services.jar. */
public abstract class SystemService {
    public static final int PHASE_SYSTEM_SERVICES_READY = 500;
    public static final int PHASE_ACTIVITY_MANAGER_READY = 550;
    public static final int PHASE_THIRD_PARTY_APPS_CAN_START = 600;
    public static final int PHASE_BOOT_COMPLETED = 1000;
    public SystemService(Context context) { }
    public abstract void onStart();
    public void onBootPhase(int phase) { }
    public final Context getContext() { return null; }
}
