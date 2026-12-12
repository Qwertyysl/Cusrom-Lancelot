package my.cusrom.browser;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.IBinder;
import android.util.Log;
import java.lang.ref.WeakReference;

/**
 * Main di latar: bila pengguna keluar dari browser semasa video/audio bermain, servis latar depan
 * (jenis mediaPlayback) memastikan proses tidak dihentikan. Ia juga menerbitkan MediaSession, jadi
 * kawalan muncul dalam pemberitahuan, skrin kunci, Pusat Kawalan dan pulau Live Activity.
 * Main/jeda dihantar ke tab melalui {@link BrowserActivity#mediaCommand}.
 */
public final class MediaBg extends Service {
    static final String TAG = "CusBrowserBg";
    private static final String CH = "bg_play";
    private static final int NID = 4201;
    private static final String A_UPDATE = "my.cusrom.browser.bg.UPDATE", A_TOGGLE = "my.cusrom.browser.bg.TOGGLE",
            A_STOP = "my.cusrom.browser.bg.STOP";

    static WeakReference<BrowserActivity> host = new WeakReference<>(null);
    private static volatile boolean running;

    private MediaSession session;

    /** Mula atau kemas kini (dipanggil dari aktiviti; ia masih di depan pada onPause). */
    static void update(Context c, String title, String site, boolean playing) {
        Intent i = new Intent(c, MediaBg.class).setAction(A_UPDATE)
                .putExtra("t", title).putExtra("s", site).putExtra("p", playing);
        try {
            if (running) c.startService(i);
            else c.startForegroundService(i);
            running = true;
        } catch (Exception e) {
            Log.w(TAG, "mula", e);
        }
    }

    static void stop(Context c) {
        if (!running) return;
        running = false;
        c.stopService(new Intent(c, MediaBg.class));
    }

    @Override
    public void onCreate() {
        super.onCreate();
        session = new MediaSession(this, "CusBrowser");
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { command("play"); }
            @Override public void onPause() { command("pause"); }
            @Override public void onStop() { command("pause"); }
        });
        Intent open = new Intent(this, BrowserActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        session.setSessionActivity(PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE));
        session.setActive(true);
    }

    private void command(String c) {
        BrowserActivity a = host.get();
        if (a != null) a.mediaCommand(c);
    }

    @Override
    public int onStartCommand(Intent i, int flags, int id) {
        String act = i == null ? null : i.getAction();
        if (A_TOGGLE.equals(act)) { command("toggle"); return START_NOT_STICKY; }
        if (A_STOP.equals(act)) { command("stop"); stopSelf(); running = false; return START_NOT_STICKY; }
        String title = i == null ? null : i.getStringExtra("t");
        String site = i == null ? null : i.getStringExtra("s");
        boolean playing = i != null && i.getBooleanExtra("p", true);
        if (title == null || title.isEmpty()) title = getString(R.string.app_name);
        session.setMetadata(new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, site == null ? "" : site)
                .putString(MediaMetadata.METADATA_KEY_ALBUM, getString(R.string.app_name))
                .build());
        session.setPlaybackState(new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE
                        | PlaybackState.ACTION_STOP)
                .setState(playing ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED,
                        PlaybackState.PLAYBACK_POSITION_UNKNOWN, playing ? 1f : 0f)
                .build());
        Notification n = build(title, site, playing);
        try {
            startForeground(NID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        } catch (Exception e) {
            Log.w(TAG, "latar depan", e);
            stopSelf();
            running = false;
        }
        return START_NOT_STICKY;
    }

    private Notification build(String title, String site, boolean playing) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm.getNotificationChannel(CH) == null) {
            nm.createNotificationChannel(new NotificationChannel(CH, getString(R.string.bg_channel),
                    NotificationManager.IMPORTANCE_LOW));
        }
        PendingIntent tog = PendingIntent.getService(this, 1, new Intent(this, MediaBg.class).setAction(A_TOGGLE),
                PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this, 2, new Intent(this, MediaBg.class).setAction(A_STOP),
                PendingIntent.FLAG_IMMUTABLE);
        Notification.Action play = new Notification.Action.Builder(
                Icon.createWithResource(this, playing ? R.drawable.ic_pause : R.drawable.ic_play),
                getString(playing ? R.string.bg_pause : R.string.bg_play), tog).build();
        Notification.Action close = new Notification.Action.Builder(
                Icon.createWithResource(this, R.drawable.ic_close), getString(R.string.bg_stop), stop).build();
        return new Notification.Builder(this, CH)
                .setSmallIcon(R.drawable.ic_video)
                .setContentTitle(title)
                .setContentText(site)
                .setContentIntent(session.getController().getSessionActivity())
                .setDeleteIntent(stop)
                .setOngoing(playing)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setCategory(Notification.CATEGORY_TRANSPORT)
                .addAction(play)
                .addAction(close)
                .setStyle(new Notification.MediaStyle().setMediaSession(session.getSessionToken())
                        .setShowActionsInCompactView(0, 1))
                .build();
    }

    @Override
    public void onDestroy() {
        running = false;
        if (session != null) { session.setActive(false); session.release(); session = null; }
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent i) { return null; }
}
