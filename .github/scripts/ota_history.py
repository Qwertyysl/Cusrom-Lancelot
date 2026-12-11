"""Sejarah changelog dalam ota/lancelot.changelog.json supaya Assistant boleh tunjuk
semua perubahan sejak build yang dipasang (A -> C termasuk B).

Guna: ota_history.py NEW OLD [OLD_REVS_DIR] [--empty]
  NEW           out/lancelot.changelog.json (entri build ini; ditulis semula di tempat)
  OLD           ota/lancelot.changelog.json sedia ada (boleh tiada)
  OLD_REVS_DIR  folder berisi versi lama fail itu (0.json = terbaru) untuk isi sejarah sekali
  --empty       build tanpa perubahan: entri sejarahnya kosong, medan atas kekal yang lama
"""
import json, os, sys

CAP = 200          # entri; juga dihadkan saiz (get() Assistant potong pada 1 MiB)
MAX_BYTES = 500_000
KEYS = ("version", "name", "datetime", "tag", "changelog", "changelog_ms")


def entry(d):
    return {k: d.get(k, [] if k.startswith("changelog") else "") for k in KEYS}


def dedupe(hist):
    """Buang baris yang sudah ada dalam entri lebih lama (changelog dulu bertimbun)."""
    hist = sorted(hist, key=lambda e: e["datetime"], reverse=True)
    out, seen = [], set()
    for e in hist:
        if e["tag"] in seen:
            continue
        seen.add(e["tag"])
        out.append(dict(e))
    for i, e in enumerate(out):
        older = out[i + 1] if i + 1 < len(out) else None
        for k in ("changelog", "changelog_ms"):
            if older:
                prev = set(older.get("_raw_" + k, older[k]))
                e["_raw_" + k] = e[k]
                e[k] = [l for l in e[k] if l not in prev]
    for e in out:
        for k in ("changelog", "changelog_ms"):
            e.pop("_raw_" + k, None)
    return out


def main():
    args = [a for a in sys.argv[1:] if a != "--empty"]
    empty = "--empty" in sys.argv
    new_p, old_p = args[0], args[1]
    revs = args[2] if len(args) > 2 else None
    new = json.load(open(new_p))
    old = json.load(open(old_p)) if os.path.exists(old_p) else {}

    hist = old.get("history")
    if hist is None:
        hist = []
        if revs and os.path.isdir(revs):
            # Isi sekali dari sejarah branch ota (append-only); dedupe buang baris berulang
            raw = []
            for f in os.listdir(revs):
                try:
                    raw.append(entry(json.load(open(os.path.join(revs, f)))))
                except Exception:
                    pass
            hist = dedupe(raw)
        elif old:
            hist = [entry(old)]

    me = entry(new)
    if empty:
        me["changelog"], me["changelog_ms"] = [], []
        for k in ("changelog", "changelog_ms"):
            new[k] = old.get(k) or new[k]   # klien lama: medan atas kekal changelog sebelumnya
    hist = [e for e in hist if e.get("tag") != me["tag"]]
    hist.insert(0, me)
    hist.sort(key=lambda e: e.get("datetime", 0), reverse=True)
    hist = hist[:CAP]
    while len(hist) > 1 and len(json.dumps(hist, ensure_ascii=False).encode()) > MAX_BYTES:
        hist.pop()
    new["history"] = hist
    open(new_p, "w").write(json.dumps(new, indent=2, ensure_ascii=False))


if __name__ == "__main__":
    main()
