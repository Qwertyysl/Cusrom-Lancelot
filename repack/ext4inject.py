#!/usr/bin/env python3
"""
Ubah imej ext4 Android tanpa root (guna debugfs dari e2fsprogs).

  ext4inject.py <image.img> --add <src_dir> [--remove path ...] [--label u:object_r:system_file:s0]

--add      : salin seluruh isi <src_dir> ke root imej (folder 0755, fail 0644,
             skrip .sh 0755, pemilik root:root, label SELinux --label).
             Sama seperti cara pemasang MindTheGapps.
--remove   : buang fail/folder (rekursif) dari imej. Laluan relatif ke root imej,
             contoh: priv-app/Updater
Selepas itu e2fsck -fn dijalankan untuk sahkan filesystem tak rosak.
"""
import argparse
import os
import subprocess
import sys
import tempfile

DEBUGFS = os.environ.get("DEBUGFS", "debugfs")


def dbg(img, cmd):
    r = subprocess.run([DEBUGFS, "-R", cmd, img], capture_output=True, text=True)
    return r.stdout


# laluan yang dibuang dalam panggilan ini (semakan wujud dibuat atas imej ASAL, sebelum skrip
# debugfs dijalankan) -> anggap tiada supaya --remove + --add laluan sama berfungsi
REMOVED = set()


def exists(img, path):
    p = "/" + path.strip("/")
    if any(p == r or p.startswith(r.rstrip("/") + "/") for r in REMOVED):
        return False
    out = subprocess.run([DEBUGFS, "-R", f"stat {q(path)}", img], capture_output=True, text=True)
    return "Inode:" in out.stdout


def list_dir(img, path):
    """Pulang [(name, is_dir)] guna 'ls -p' (format /ino/mode/uid/gid/name/size/)."""
    items = []
    for line in dbg(img, f"ls -p {q(path)}").splitlines():
        f = line.strip().split("/")
        if len(f) < 7:
            continue
        ino, mode, name = f[1], f[2], f[5]
        # slot direktori kosong (selepas fail dipadam) muncul sebagai /0/000000/0/0//0/
        if name in (".", "..", "") or ino == "0":
            continue
        items.append((name, mode.startswith("04")))
    return items


def remove_cmds(img, path, cmds):
    for name, is_dir in list_dir(img, path):
        child = f"{path}/{name}"
        if is_dir:
            remove_cmds(img, child, cmds)
        else:
            cmds.append(f"rm {q(child)}")
    cmds.append(f"rmdir {q(path)}")


def q(p):
    return '"' + p.replace('"', '\\"') + '"'


def build_add_cmds(img, src, label_file, cmds):
    for root, dirs, files in os.walk(src):
        dirs.sort()
        rel = os.path.relpath(root, src)
        dest_dir = "/" if rel == "." else "/" + rel.replace(os.sep, "/")
        if rel != "." and not exists(img, dest_dir):
            # folder BARU sahaja diberi pemilik/label; folder sedia ada tak disentuh
            parent, name = dest_dir.rsplit("/", 1)
            cmds.append(f"cd {q(parent or '/')}")
            cmds.append(f"mkdir {q(name)}")
            cmds += [f"sif {q(dest_dir)} mode 040755", f"sif {q(dest_dir)} uid 0",
                     f"sif {q(dest_dir)} gid 0", f"ea_set -f {q(label_file)} {q(dest_dir)} security.selinux"]
        for fn in sorted(files):
            dest = f"{dest_dir.rstrip('/')}/{fn}"
            if exists(img, dest):
                cmds.append(f"rm {q(dest)}")
            mode = "0100755" if fn.endswith(".sh") or "." not in fn else "0100644"
            cmds += [f"cd {q(dest_dir)}", f"write {q(os.path.join(root, fn))} {q(fn)}",
                     f"sif {q(dest)} mode {mode}", f"sif {q(dest)} uid 0", f"sif {q(dest)} gid 0",
                     f"ea_set -f {q(label_file)} {q(dest)} security.selinux"]


def free_mb(img):
    out = subprocess.run(["dumpe2fs", "-h", img], capture_output=True, text=True).stdout
    vals = dict(l.split(":", 1) for l in out.splitlines() if ":" in l)
    return int(vals["Free blocks"].strip()) * int(vals["Block size"].strip()) // (1 << 20)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("image")
    ap.add_argument("--add")
    ap.add_argument("--remove", nargs="*", default=[])
    ap.add_argument("--label", default="u:object_r:system_file:s0")
    a = ap.parse_args()

    before = free_mb(a.image)
    cmds = []
    for p in a.remove:
        p = "/" + p.strip("/")
        if not exists(a.image, p):
            print(f"[ext4] (tiada, langkau) {p}")
            continue
        is_dir = "Type: directory" in dbg(a.image, f"stat {q(p)}")
        if is_dir:
            remove_cmds(a.image, p, cmds)
            REMOVED.add(p)
        else:
            cmds.append(f"rm {q(p)}")
        REMOVED.add(p)
        print(f"[ext4] buang {p}")

    with tempfile.TemporaryDirectory() as td:
        label_file = os.path.join(td, "label")
        with open(label_file, "wb") as f:
            f.write(a.label.encode() + b"\0")   # Android simpan label dengan NUL di hujung
        if a.add:
            build_add_cmds(a.image, a.add, label_file, cmds)
        script = os.path.join(td, "cmds")
        with open(script, "w") as f:
            f.write("\n".join(cmds) + "\n")
        r = subprocess.run([DEBUGFS, "-w", "-f", script, a.image], capture_output=True, text=True)
        errs = [l for l in r.stderr.splitlines()
                if l.strip() and not l.startswith("debugfs ") and "Allocated inode" not in l]
        if r.returncode != 0 or errs:
            print("\n".join(errs[:30]))
            sys.exit("[ext4] debugfs gagal")

    fsck = subprocess.run(["e2fsck", "-fn", a.image], capture_output=True, text=True)
    if fsck.returncode not in (0,):
        print(fsck.stdout[-2000:])
        sys.exit("[ext4] e2fsck jumpa ralat — imej TIDAK selamat")
    print(f"[ext4] {os.path.basename(a.image)}: OK (ruang kosong {before} MB -> {free_mb(a.image)} MB)")


if __name__ == "__main__":
    main()
