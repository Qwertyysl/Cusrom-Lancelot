#!/usr/bin/env python3
"""Buang pakej Google tertentu dari makefile MindTheGapps.

Guna:  patch_gapps.py <path ke vendor/gapps> "Velvet Wellbeing ..."

Ia betulkan sambungan '\\' supaya makefile tak rosak bila item terakhir
dalam satu senarai PRODUCT_PACKAGES dibuang.
"""
import sys
from pathlib import Path

FILES = ["common/common-vendor.mk", "arm64/arm64-vendor.mk"]


def patch(text: str, remove: set[str]) -> tuple[str, list[str]]:
    lines = text.splitlines()
    out, removed, i = [], [], 0
    while i < len(lines):
        line = lines[i]
        if line.strip().startswith("PRODUCT_PACKAGES") and line.rstrip().endswith("\\"):
            head = line.rstrip()[:-1].rstrip()
            items = []
            i += 1
            while i < len(lines):
                raw = lines[i].rstrip()
                cont = raw.endswith("\\")
                tok = raw[:-1].strip() if cont else raw.strip()
                if tok:
                    items.append(tok)
                i += 1
                if not cont:
                    break
            kept = [t for t in items if t not in remove]
            removed += [t for t in items if t in remove]
            if kept:
                out.append(head + " \\")
                for n, t in enumerate(kept):
                    out.append(f"    {t}" + (" \\" if n < len(kept) - 1 else ""))
            continue
        out.append(line)
        i += 1
    return "\n".join(out) + "\n", removed


def main() -> int:
    if len(sys.argv) != 3:
        print(__doc__)
        return 2
    root = Path(sys.argv[1])
    remove = set(sys.argv[2].split())
    all_removed = []
    for rel in FILES:
        f = root / rel
        if not f.exists():
            print(f"[!] Tak jumpa {f} — struktur MindTheGapps mungkin dah berubah.")
            return 1
        new, removed = patch(f.read_text(), remove)
        f.write_text(new)
        all_removed += removed
    missing = remove - set(all_removed)
    print(f"[gapps] Dibuang: {' '.join(sorted(all_removed)) or '(tiada)'}")
    if missing:
        print(f"[gapps] Nota: tiada dalam MindTheGapps (abaikan): {' '.join(sorted(missing))}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
