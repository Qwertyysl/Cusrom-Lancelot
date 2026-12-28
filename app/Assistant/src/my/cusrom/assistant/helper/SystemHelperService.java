package my.cusrom.assistant.helper;

import android.accessibilityservice.AccessibilityService;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.view.accessibility.AccessibilityEvent;
import my.cusrom.assistant.game.GameSpace;
import my.cusrom.assistant.lock.AppLock;
import my.cusrom.assistant.pocket.Pocket;

/**
 * Pembantu sistem CusRom (servis kebolehcapaian, hanya membaca nama pakej tetingkap depan).
 * Tidak membaca kandungan skrin (canRetrieveWindowContent=false).
 *  - Game Space : kesan game di depan -> panel, mod prestasi, DND, FPS
 *  - Kunci app  : app terkunci di depan -> skrin pengesahan
 *  - Mod poket  : lapisan penghalang sentuhan bila sensor jarak tertutup selepas skrin hidup
 */
public class SystemHelperService extends AccessibilityService {
    private static SystemHelperService sInstance;
    private GameSpace game;
    private AppLock lock;
    private Pocket pocket;
    private String fg = "", fgClass = "";
    /**
     * Kunci app perlu disemak semula untuk app di depan walaupun nama pakejnya sama dengan 'fg'
     * (selepas skrin mati/hidup, atau skrin kunci app ditutup tanpa pengesahan). 'fg' sendiri
     * tidak dikosongkan kerana ia juga mengawal Game Space (elak mula semula sesi game).
     */
    private boolean recheckLock;
    private final BroadcastReceiver screen = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if (Intent.ACTION_SCREEN_OFF.equals(i.getAction())) {
                recheckLock = true;
                fgClass = "";   // skrin panggilan yang dijawab di skrin kunci tidak dianggap masih di depan
                my.cusrom.assistant.face.FaceLockUi.reset();
                lock.onScreenOff();
                pocket.onScreenOff();
                my.cusrom.assistant.notif.Pill.dropAll();   // tiada pil/kad di atas skrin kunci
                my.cusrom.assistant.vol.Vol.screen(false);
                try { my.cusrom.assistant.cc.Cc.screen(false); }   // Pusat Kawalan tidak kekal di atas skrin kunci
                catch (Throwable t) { android.util.Log.w("CusRomCC", "skrin mati", t); }
                my.cusrom.assistant.notif.CallUi.refresh();
                my.cusrom.assistant.notif.MediaPill.refresh();
            } else if (Intent.ACTION_SCREEN_ON.equals(i.getAction())) {
                try { my.cusrom.assistant.cc.Cc.screen(true); } catch (Throwable t) { android.util.Log.w("CusRomCC", "skrin hidup", t); }
                pocket.onScreenOn();
                my.cusrom.assistant.notif.CallUi.refresh();
                my.cusrom.assistant.notif.MediaPill.refresh();
            } else if (Intent.ACTION_USER_PRESENT.equals(i.getAction())) {
                my.cusrom.assistant.face.FaceLockUi.hide();
                try { my.cusrom.assistant.cc.Cc.unlocked(); } catch (Throwable t) { android.util.Log.w("CusRomCC", "buka kunci", t); }
                my.cusrom.assistant.notif.CallUi.refresh();   // panggilan berjalan: pil kembali
                my.cusrom.assistant.notif.MediaPill.refresh();
                // skrin kunci dibuka: app terakhir di depan muncul semula (mungkin tanpa peristiwa baharu)
                if (recheckLock && !fg.isEmpty()) {
                    recheckLock = false;
                    lock.onForeground(fg);
                }
                wh.postDelayed(topCheck, 400);
            }
        }
    };

    public static SystemHelperService get() { return sInstance; }

    @Override
    protected void onServiceConnected() {
        sInstance = this;
        game = new GameSpace(this);
        lock = new AppLock(this);
        pocket = new Pocket(this);
        // bar tugas CusRom (lama) telah dibuang: kosongkan pilihannya
        Features.prefs(this).edit().remove("pc_shell").remove("pc_shell_left").apply();
        my.cusrom.assistant.notif.Pill.attach(this);
        my.cusrom.assistant.notif.CallUi.attach(this);
        my.cusrom.assistant.notif.MediaPill.attach(this);
        try { my.cusrom.assistant.update.OtaProgressService.resumeIfActive(this); } catch (Throwable t) { android.util.Log.w("CusRomOta", "sambung", t); }
        try { my.cusrom.assistant.vol.Vol.attach(this); } catch (Throwable t) { android.util.Log.w("CusRomVol", "attach", t); }
        try { my.cusrom.assistant.cc.Cc.attach(this); } catch (Throwable t) { android.util.Log.w("CusRomCC", "attach", t); }
        my.cusrom.assistant.torch.Torch.ensureQsTile(this);
        my.cusrom.assistant.dns.DnsWidget.attach(this);
        if (my.cusrom.assistant.notif.HeadsUpGate.pillStyle(this)) my.cusrom.assistant.pc.shell.NotifListener.ensureAccess(this);
        my.cusrom.assistant.notif.HeadsUpGate.sync(this);
        IntentFilter f = new IntentFilter(Intent.ACTION_SCREEN_OFF);
        f.addAction(Intent.ACTION_SCREEN_ON);
        f.addAction(Intent.ACTION_USER_PRESENT);
        registerReceiver(screen, f);
        // proses dimulakan semula semasa app/game sudah di depan: tiada peristiwa baharu akan datang
        wh.postDelayed(topCheck, 400);
    }

    private final android.os.Handler wh = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable topCheck = this::checkTop;

    /**
     * Task paling atas: {pakej aktiviti teratas, pakej asas task}. Aktiviti teratas untuk kunci app
     * dan 'fg'; pakej asas untuk Game Space (dialog app lain di dalam task game, cth. log masuk GMS
     * atau kebenaran, tetap dikira sebagai game). Tetingkap sementara app lain (popup GMS/Play Games,
     * gelembung, tindanan) menghantar peristiwa dengan pakej mereka sendiri walaupun game masih di depan,
     * dan bila ia tutup Android selalunya tidak menghantar peristiwa baharu untuk game.
     */
    private String[] topTask() {
        try {
            java.util.List<android.app.ActivityManager.RunningTaskInfo> t =
                    getSystemService(android.app.ActivityManager.class).getRunningTasks(1);
            if (t.isEmpty() || t.get(0).topActivity == null) return null;
            String top = t.get(0).topActivity.getPackageName();
            String base = t.get(0).baseActivity != null ? t.get(0).baseActivity.getPackageName() : top;
            return new String[]{top, base};
        } catch (Throwable ignored) { }
        return null;
    }

    private boolean ignored(String pkg) {
        return pkg.equals("com.android.systemui") || pkg.equals(getPackageName());
    }

    /** Selepas tetingkap berubah: jika app sebenar di depan lain daripada 'fg', kemas kini. */
    private void checkTop() {
        String[] t = topTask();
        if (t == null || t[0].equals(fg) || ignored(t[0])) return;
        android.util.Log.i("CusRomGame", "app depan (task): " + fg + " -> " + t[0] + " (asas " + t[1] + ")");
        foregroundChanged(t[0], ignored(t[1]) ? t[0] : t[1]);
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent e) {
        if (e.getEventType() == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            // tetingkap ditambah/dibuang (panel sistem, skrin utama): kapsul bar status semak semula
            my.cusrom.assistant.notif.MediaPill.refresh();
            wh.removeCallbacks(topCheck);
            wh.postDelayed(topCheck, 400);
            return;
        }
        if (e.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED || e.getPackageName() == null) return;
        String pkg = e.getPackageName().toString();
        // abaikan tetingkap sistem sementara (panel QS, papan kekunci, pembantu kita sendiri)
        if (ignored(pkg) || (e.getClassName() != null && e.getClassName().toString().contains("InputMethod"))) return;
        // tetingkap bukan aktiviti (popup/tindanan app lain): app sebenar di depan ialah task paling atas
        String[] top = topTask();
        if (top != null && !ignored(top[0])) pkg = top[0];
        String gamePkg = top != null && top[0].equals(pkg) && !ignored(top[1]) ? top[1] : pkg;
        String cls = e.getClassName() == null ? "" : e.getClassName().toString();
        if (!cls.equals(fgClass) || !pkg.equals(fg)) {
            fgClass = cls;
            my.cusrom.assistant.notif.CallUi.refresh();   // skrin panggilan pendail dibuka/ditutup
        }
        if (pkg.equals(fg)) {
            // app yang sama kembali ke depan: hanya kunci app disemak semula (Game Space tidak diulang)
            if (recheckLock) {
                recheckLock = false;
                lock.onForeground(pkg);
            }
            return;
        }
        foregroundChanged(pkg, gamePkg);
    }

    private void foregroundChanged(String pkg, String gamePkg) {
        fg = pkg;
        my.cusrom.assistant.notif.MediaPill.refresh();   // app media ke depan/belakang
        recheckLock = false;
        lock.onForeground(pkg);
        game.onForeground(gamePkg);
    }

    public String foreground() { return fg; }

    /** Kelas tetingkap terakhir di depan (cth. InCallActivity pendail). */
    public String foregroundClass() { return fgClass; }

    /** Skrin kunci app ditutup tanpa pengesahan: semak semula bila app itu muncul lagi. */
    public void requestRecheck() { recheckLock = true; }

    @Override public void onInterrupt() { }

    @Override
    public void onDestroy() {
        wh.removeCallbacksAndMessages(null);
        try { unregisterReceiver(screen); } catch (Exception ignored) { }
        if (game != null) game.stop();
        if (pocket != null) pocket.onScreenOff();
        my.cusrom.assistant.face.FaceLockUi.hide();
        sInstance = null;
        my.cusrom.assistant.notif.Pill.detach();
        try { my.cusrom.assistant.vol.Vol.detach(); } catch (Throwable t) { android.util.Log.w("CusRomVol", "detach", t); }
        try { my.cusrom.assistant.cc.Cc.detach(); } catch (Throwable t) { android.util.Log.w("CusRomCC", "detach", t); }
        my.cusrom.assistant.notif.CallUi.detach();
        my.cusrom.assistant.notif.MediaPill.detach();
        my.cusrom.assistant.dns.DnsWidget.detach(this);
        my.cusrom.assistant.notif.HeadsUpGate.sync(this);   // tiada tetingkap pil: heads-up sistem kembali
        super.onDestroy();
    }
}
