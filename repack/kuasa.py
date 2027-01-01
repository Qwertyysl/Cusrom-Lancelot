#!/usr/bin/env python3
"""Tukar rc power HAL vendor supaya servis vendor.power-hal-aidl menjalankan HAL Rust.

Hanya laluan binari ditukar: kelas, pengguna, keutamaan dan semua pencetus asal kekal. Servis itu bukan oneshot, jadi init
memulakannya semula sendiri jika ia mati. HAL C++ dibuang oleh build_rom.py selepas rc ini diterima.

Guna: kuasa.py <rc asal> <rc hasil> <laluan HAL Rust> [hujah HAL Rust...]
"""
import re
import sys

SERVIS = "vendor.power-hal-aidl"


def tukar(rc: str, binari: str) -> str:
    """ValueError jika rc bukan bentuk yang dikenali: pemanggil kekal dengan HAL C++."""
    blok = re.findall(rf"^service {re.escape(SERVIS)} \S+.*\n(?:[ \t]+\S.*\n)+", rc, re.M)
    if len(blok) != 1 or len(re.findall(r"^service ", rc, re.M)) != 1:
        raise ValueError(f"blok service {SERVIS} tidak dikenali")
    pilihan = blok[0].split("\n", 1)[1]
    if re.search(r"^\s+(oneshot|disabled)\b", pilihan, re.M) or "class hal" not in pilihan:
        raise ValueError(f"init tidak akan memulakan {SERVIS} semula")
    return rc.replace(blok[0], f"service {SERVIS} {binari}\n{pilihan}")


if __name__ == "__main__":
    a = sys.argv
    if len(a) < 4:
        sys.exit(__doc__)
    open(a[2], "w").write(tukar(open(a[1]).read(), " ".join(a[3:])))
