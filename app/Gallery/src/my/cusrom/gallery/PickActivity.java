package my.cusrom.gallery;

import android.content.ClipData;
import android.content.Intent;
import android.view.View;
import java.util.function.Predicate;

/** GET_CONTENT dan PICK: satu foto atau video dipulangkan kepada app yang meminta. */
public class PickActivity extends MainActivity {
    @Override protected boolean pick() { return true; }

    @Override protected Predicate<Media.Item> accept() {
        String t = String.valueOf(getIntent().getType());
        String[] many = getIntent().getStringArrayExtra(Intent.EXTRA_MIME_TYPES);
        boolean img = t.contains("image"), vid = t.contains("video");
        if (many != null) for (String m : many) { img |= m.startsWith("image"); vid |= m.startsWith("video"); }
        final boolean i = img || !vid, v = vid || !img;
        return x -> x.video ? v : i;
    }

    @Override public void open(int index, View cell) {
        Media.Item i = items().get(index);
        Intent r = new Intent().setDataAndType(i.uri, i.mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        r.setClipData(ClipData.newRawUri(null, i.uri));
        setResult(RESULT_OK, r);
        finish();
    }
}
