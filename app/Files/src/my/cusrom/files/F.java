package my.cusrom.files;

import android.webkit.MimeTypeMap;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Satu fail atau folder. */
final class F {
    static final int FOLDER = 0, IMG = 1, VID = 2, AUD = 3, DOC = 4, APK = 5, ZIP = 6, OTHER = 7;
    static final int[] ICON = {R.drawable.ic_folder, R.drawable.ic_photo, R.drawable.ic_video, R.drawable.ic_music, R.drawable.ic_doc,
            R.drawable.ic_phone, R.drawable.ic_compress, R.drawable.ic_file};
    private static final int[] BG = {0xFFE2EBFF, 0xFFFFE3E0, 0xFFE6E0FF, 0xFFFFECCC, 0xFFDCEBFF, 0xFFDAF3E2, 0xFFE6E8EF, 0xFFE6E8EF};
    private static final int[] FG = {0xFF2F5BD7, 0xFFC4453C, 0xFF5B45C4, 0xFF8F5A00, 0xFF2F5BD7, 0xFF1D7A45, 0xFF4A4A55, 0xFF4A4A55};
    private static final int[] BG_D = {0xFF25345F, 0xFF4E2724, 0xFF352C63, 0xFF4A3514, 0xFF22375C, 0xFF1D4029, 0xFF33353E, 0xFF33353E};
    private static final int[] FG_D = {0xFFA9C0FF, 0xFFFFB8B0, 0xFFCABFFF, 0xFFFFD48A, 0xFFA9C8FF, 0xFFA4E3BA, 0xFFD0D2DC, 0xFFD0D2DC};

    final String path, name;
    final boolean dir;
    final long size, time;
    final int type;

    F(String path, boolean dir, long size, long time) {
        this.path = path;
        this.dir = dir;
        this.size = size;
        this.time = time;
        name = path.substring(path.lastIndexOf('/') + 1);
        type = dir ? FOLDER : type(name);
    }

    static int bg(int type, boolean dark) { return (dark ? BG_D : BG)[type]; }
    static int fg(int type, boolean dark) { return (dark ? FG_D : FG)[type]; }

    static String ext(String n) {
        int i = n.lastIndexOf('.');
        return i <= 0 ? "" : n.substring(i + 1).toLowerCase(Locale.ROOT);
    }

    static String mime(String n) {
        String e = ext(n), m = MimeTypeMap.getSingleton().getMimeTypeFromExtension(e);
        return m != null ? m : "apk".equals(e) ? "application/vnd.android.package-archive" : "application/octet-stream";
    }

    static int type(String n) {
        switch (ext(n)) {
            case "apk": case "apks": case "xapk": case "apkm": return APK;
            case "zip": case "rar": case "7z": case "tar": case "gz": case "xz": case "bz2": case "zst": return ZIP;
            case "pdf": case "doc": case "docx": case "xls": case "xlsx": case "ppt": case "pptx": case "odt": case "ods": case "odp":
            case "txt": case "md": case "csv": case "rtf": case "epub": case "json": case "xml": case "html": case "log": return DOC;
            default: break;
        }
        return LAIN.computeIfAbsent(ext(n), e -> jenis(mime(n)));
    }

    /** Sambungan -> jenis: jadual MIME sistem hanya ditanya sekali bagi setiap sambungan. */
    private static final java.util.concurrent.ConcurrentHashMap<String, Integer> LAIN = new java.util.concurrent.ConcurrentHashMap<>();

    private static int jenis(String m) {
        return m.startsWith("image/") ? IMG : m.startsWith("video/") ? VID : m.startsWith("audio/") ? AUD : m.startsWith("text/") ? DOC : OTHER;
    }

    /** Rekod enjin; folder null = nama dalam rekod ialah laluan penuh (carian). */
    static List<F> baca(byte[] v, String folder) {
        ByteBuffer b = ByteBuffer.wrap(v);
        List<F> o = new ArrayList<>();
        while (b.remaining() >= 19) {
            boolean d = b.get() == 1;
            long s = b.getLong(), t = b.getLong();
            int n = b.getShort() & 0xFFFF;
            String name = new String(v, b.position(), n, StandardCharsets.UTF_8);
            b.position(b.position() + n);
            o.add(new F(folder == null ? name : folder + "/" + name, d, s, t));
        }
        return o;
    }
}
