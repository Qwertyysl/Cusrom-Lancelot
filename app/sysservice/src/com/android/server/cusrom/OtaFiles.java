package com.android.server.cusrom;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.Set;

/**
 * Fail OTA dalam /data/ota_package dan keputusan fail mana disimpan semasa boot.
 *
 * "<zip>.sha" mencatat "<sha256> <datetime build>". Dahulu keputusan hanya bergantung pada nama
 * dalam cusrom_ota_state; keadaan yang ditulis sebelum feed dibaca (menyemak, gagal tanpa internet)
 * tiada nama, jadi reset selepas itu memadam muat turun separa. Kini tarikh dalam .sha sudah cukup.
 *
 * Tiada kebergantungan Android (boleh diuji pada JVM biasa).
 */
final class OtaFiles {
    static final String PREFIX = "CusRom-";
    private static final String[] EXT = {".zip", ".zip.part", ".zip.parts", ".zip.parts.tmp", ".zip.sha"};

    private OtaFiles() { }

    static File part(File f) { return new File(f.getPath() + ".part"); }
    static File parts(File f) { return new File(f.getPath() + ".parts"); }
    static File id(File f) { return new File(f.getPath() + ".sha"); }

    /** {sha256, datetime}; datetime "0" jika tiada (format lama), sha "" jika fail tiada/rosak. */
    static String[] readId(File zip) {
        try {
            String[] p = new String(Files.readAllBytes(id(zip).toPath()), StandardCharsets.US_ASCII).trim().split("\\s+");
            return new String[]{p[0], p.length > 1 ? p[1] : "0"};
        } catch (Exception e) {
            return new String[]{"", "0"};
        }
    }

    static void writeId(File zip, String sha, long datetime) throws IOException {
        try (FileOutputStream o = new FileOutputStream(id(zip))) {
            o.write((sha + " " + datetime).getBytes(StandardCharsets.US_ASCII));
            o.getFD().sync();   // reset paksa: .sha kosong akan membuang fail separa
        }
    }

    static void discard(File zip) {
        zip.delete();
        part(zip).delete();
        parts(zip).delete();
        new File(parts(zip).getPath() + ".tmp").delete();
        id(zip).delete();
    }

    /** Zip yang disimpan: build lebih baharu daripada ROM semasa, ikut keadaan atau ikut .sha. */
    static Set<String> keep(File dir, String state, long local) {
        Set<String> out = new HashSet<>();
        String[] p = state == null ? new String[0] : state.split("\\|", -1);
        if (p.length >= 6 && !p[3].isEmpty() && num(p[4]) > local) out.add(p[3]);
        String[] fs = dir.list();
        if (fs != null) for (String n : fs) {
            if (!n.startsWith(PREFIX) || !n.endsWith(".zip.sha")) continue;
            String zip = n.substring(0, n.length() - 4);
            if (num(readId(new File(dir, zip))[1]) > local) out.add(zip);
        }
        return out;
    }

    /** Padam fail CusRom lain; pulangkan nama yang dipadam. */
    static Set<String> removeOthers(File dir, Set<String> keep) {
        Set<String> gone = new HashSet<>();
        String[] fs = dir.list();
        if (fs == null) return gone;
        for (String n : fs) {
            if (!n.startsWith(PREFIX)) continue;
            for (String x : EXT) {
                if (!n.endsWith(x)) continue;
                String zip = n.substring(0, n.length() - x.length()) + ".zip";
                if (!keep.contains(zip) && new File(dir, n).delete()) gone.add(n);
                break;
            }
        }
        return gone;
    }

    static long num(String s) {
        try { return Long.parseLong(s); } catch (Exception e) { return 0; }
    }
}
