package my.cusrom.gallery;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.provider.MediaStore;
import android.util.Log;
import java.util.ArrayList;
import java.util.List;

/** Tindakan MediaStore dan app lain, sama untuk grid dan pemapar. */
final class Actions {
    static final int REQ = 71;

    private Actions() { }

    private static List<Uri> uris(List<Media.Item> l) {
        List<Uri> u = new ArrayList<>();
        for (Media.Item i : l) if (i.id >= 0) u.add(i.uri);
        return u;
    }

    private static void ask(Activity a, PendingIntent p) {
        try {
            a.startIntentSenderForResult(p.getIntentSender(), REQ, null, 0, 0, 0);
            a.overrideActivityTransition(Activity.OVERRIDE_TRANSITION_OPEN, 0, 0);
        } catch (Exception e) { Log.w(Media.TAG, "tindakan", e); }
    }

    static void trash(Activity a, List<Media.Item> l, boolean in) {
        if (!uris(l).isEmpty()) ask(a, MediaStore.createTrashRequest(a.getContentResolver(), uris(l), in));
    }

    static void favourite(Activity a, List<Media.Item> l, boolean on) {
        if (!uris(l).isEmpty()) ask(a, MediaStore.createFavoriteRequest(a.getContentResolver(), uris(l), on));
    }

    static void delete(Activity a, List<Media.Item> l) {
        if (!uris(l).isEmpty()) ask(a, MediaStore.createDeleteRequest(a.getContentResolver(), uris(l)));
    }

    static void share(Activity a, List<Media.Item> l) {
        if (l.isEmpty()) return;
        boolean img = false, vid = false;
        ArrayList<Uri> u = new ArrayList<>();
        for (Media.Item i : l) { u.add(i.uri); if (i.video) vid = true; else img = true; }
        Intent s = new Intent(u.size() == 1 ? Intent.ACTION_SEND : Intent.ACTION_SEND_MULTIPLE);
        s.setType(u.size() == 1 ? l.get(0).mime : img && vid ? "*/*" : vid ? "video/*" : "image/*");
        if (u.size() == 1) s.putExtra(Intent.EXTRA_STREAM, u.get(0)); else s.putParcelableArrayListExtra(Intent.EXTRA_STREAM, u);
        ClipData c = ClipData.newRawUri(null, u.get(0));
        for (int i = 1; i < u.size(); i++) c.addItem(new ClipData.Item(u.get(i)));
        s.setClipData(c);
        s.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        go(a, Intent.createChooser(s, null));
    }

    static void send(Activity a, Media.Item i, String action, int title) {
        go(a, Intent.createChooser(new Intent(action).setDataAndType(i.uri, i.mime).putExtra("mimeType", i.mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), a.getString(title)));
    }

    static void go(Activity a, Intent i) {
        try { a.startActivity(i); } catch (Exception e) {
            Log.w(Media.TAG, "buka", e);
            android.widget.Toast.makeText(a, R.string.no_app, android.widget.Toast.LENGTH_SHORT).show();
        }
    }
}
