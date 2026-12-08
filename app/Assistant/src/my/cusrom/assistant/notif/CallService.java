package my.cusrom.assistant.notif;

import android.content.Intent;
import android.os.IBinder;
import android.telecom.Call;
import android.telecom.CallAudioState;
import android.telecom.CallEndpoint;
import android.telecom.InCallService;
import android.util.Log;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * InCallService tanpa UI (Telecom mengikatnya kerana app ini memegang CONTROL_INCALL_EXPERIENCE).
 * Tidak memaparkan apa-apa sendiri: senarai panggilan & keadaan audio diserahkan kepada CallUi
 * (tetingkap berdering / pil / kad kawalan). App pendail kekal sebagai UI panggilan sebenar.
 */
public final class CallService extends InCallService {
    static final String TAG = CallUi.TAG;
    private static CallService sInst;

    static boolean muted, speaker;
    private static CallEndpoint current, beforeSpeaker;
    private static List<CallEndpoint> endpoints = Collections.emptyList();

    private final Call.Callback cb = new Call.Callback() {
        @Override public void onStateChanged(Call c, int state) {
            Log.i(TAG, "keadaan panggilan: " + CallUi.stateName(state));
            CallUi.refresh();
        }
        @Override public void onDetailsChanged(Call c, Call.Details d) { CallUi.refresh(); }
    };

    static CallService get() { return sInst; }

    /** Panggilan yang Telecom serahkan kepada kita (kosong jika tidak terikat). */
    static List<Call> calls() {
        CallService s = sInst;
        return s == null ? Collections.emptyList() : new ArrayList<>(s.getCalls());
    }

    @Override public IBinder onBind(Intent i) {
        Log.i(TAG, "diikat oleh Telecom");
        sInst = this;
        return super.onBind(i);
    }

    @Override public boolean onUnbind(Intent i) {
        Log.i(TAG, "dilepas oleh Telecom");
        if (sInst == this) sInst = null;
        CallUi.refresh();
        return super.onUnbind(i);
    }

    @Override public void onCallAdded(Call c) {
        sInst = this;
        c.registerCallback(cb);
        Log.i(TAG, "panggilan ditambah: " + CallUi.stateName(c.getDetails().getState()));
        CallUi.refresh();
    }

    @Override public void onCallRemoved(Call c) {
        c.unregisterCallback(cb);
        Log.i(TAG, "panggilan dibuang");
        if (getCalls().isEmpty()) { muted = false; speaker = false; beforeSpeaker = null; }
        CallUi.refresh();
    }

    // ---------------------------------------------------------------- audio

    @Override public void onMuteStateChanged(boolean m) { muted = m; CallUi.refresh(); }

    @Override public void onCallEndpointChanged(CallEndpoint e) {
        current = e;
        speaker = e != null && e.getEndpointType() == CallEndpoint.TYPE_SPEAKER;
        CallUi.refresh();
    }

    @Override public void onAvailableCallEndpointsChanged(List<CallEndpoint> list) {
        endpoints = list == null ? Collections.emptyList() : new ArrayList<>(list);
    }

    @SuppressWarnings("deprecation")
    @Override public void onCallAudioStateChanged(CallAudioState s) {
        // laluan lama: kekal tepat jika Telecom hanya menghantar panggilan balik ini
        if (s == null) return;
        muted = s.isMuted();
        speaker = s.getRoute() == CallAudioState.ROUTE_SPEAKER;
        CallUi.refresh();
    }

    static void toggleMute() {
        CallService s = sInst;
        if (s != null) s.setMuted(!muted);
    }

    /** Pembesar suara hidup/mati; bila dimatikan, kembali ke laluan sebelumnya (BT/fon kepala/telinga). */
    @SuppressWarnings("deprecation")
    static void toggleSpeaker() {
        CallService s = sInst;
        if (s == null) return;
        CallEndpoint target = null;
        if (!speaker) {
            beforeSpeaker = current;
            for (CallEndpoint e : endpoints) if (e.getEndpointType() == CallEndpoint.TYPE_SPEAKER) target = e;
        } else {
            if (beforeSpeaker != null && endpoints.contains(beforeSpeaker)) target = beforeSpeaker;
            else for (int t : new int[]{CallEndpoint.TYPE_BLUETOOTH, CallEndpoint.TYPE_WIRED_HEADSET, CallEndpoint.TYPE_EARPIECE}) {
                for (CallEndpoint e : endpoints) if (target == null && e.getEndpointType() == t) target = e;
            }
        }
        if (target != null) {
            s.requestCallEndpointChange(target, s.getMainExecutor(), new android.os.OutcomeReceiver<Void, android.telecom.CallEndpointException>() {
                @Override public void onResult(Void r) { }
                @Override public void onError(android.telecom.CallEndpointException e) { Log.w(TAG, "tukar laluan audio gagal: " + e.getCode()); }
            });
        } else {
            // tiada senarai titik akhir: guna API lama
            s.setAudioRoute(speaker ? CallAudioState.ROUTE_WIRED_OR_EARPIECE : CallAudioState.ROUTE_SPEAKER);
        }
    }
}
