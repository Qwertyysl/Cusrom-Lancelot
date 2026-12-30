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


def semak_hwc(elf: bytes):
    """Modul HWC mesti arm64 dan hanya bergantung pada pustaka yang sentiasa ada: jika ia gagal dimuat, skrin gelap."""
    import struct
    if elf[:4] != b"\x7fELF" or elf[18:20] != b"\xb7\x00":
        raise SystemExit("modul HWC bukan ELF arm64")
    off, = struct.unpack_from("<Q", elf, 32)
    n, = struct.unpack_from("<H", elf, 56)
    seg = [struct.unpack_from("<IIQQQQQQ", elf, off + 56 * i) for i in range(n)]
    ke_fail = lambda v: next(v - s[3] + s[2] for s in seg if s[0] == 1 and s[3] <= v < s[3] + s[5])
    dyn = next(s for s in seg if s[0] == 2)
    tag = [struct.unpack_from("<QQ", elf, dyn[2] + 16 * i) for i in range(dyn[5] // 16)]
    strtab = ke_fail(next(v for t, v in tag if t == 5))
    nama = lambda o: elf[strtab + o:elf.index(b"\0", strtab + o)].decode()
    perlu = {nama(v) for t, v in tag if t == 1}
    if not perlu <= {"libc.so", "libdl.so", "libm.so", "liblog.so"}:
        raise SystemExit(f"modul HWC bergantung pada {perlu}")
    if b"\0HMI\0" not in elf:
        raise SystemExit("modul HWC tanpa simbol HMI")
