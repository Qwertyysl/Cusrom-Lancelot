#!/usr/bin/env python3
"""Tukar rc power HAL vendor supaya HAL Rust dicuba dahulu dan HAL C++ asal menjadi sandaran.

- vendor.power-hal-aidl (nama asal) menjalankan HAL Rust, oneshot: mati sekali = init berhenti mencubanya.
- vendor.power-hal-asal ialah HAL C++ yang tidak diubah, dimulakan sebaik sahaja yang Rust berhenti.
- persist.vendor.powerhal.enjin = asal | rust memilih enjin tanpa flash (adb root).

Guna: kuasa.py <rc asal> <rc hasil> <laluan HAL Rust> [hujah HAL Rust...]
"""
import re
import sys

RUST, ASAL = "vendor.power-hal-aidl", "vendor.power-hal-asal"


def tukar(rc: str, binari: str) -> str:
    """ValueError jika rc bukan bentuk yang dikenali: pemanggil kekal dengan HAL C++."""
    blok = re.findall(rf"^service {re.escape(RUST)} \S+.*\n(?:[ \t]+\S.*\n)+", rc, re.M)
    if len(blok) != 1 or "oneshot" in blok[0] or "disabled" in blok[0]:
        raise ValueError(f"blok service {RUST} tidak dikenali")
    kepala, pilihan = blok[0].split("\n", 1)
    asal = f"{kepala.replace(RUST, ASAL)}\n{pilihan}    disabled\n"
    baharu = f"service {RUST} {binari}\n{pilihan}    oneshot\n"
    lain = rc.replace(blok[0], "")
    # "restart" servis yang sudah berhenti akan memulakannya: hanya enjin yang sedang hidup dimulakan semula
    ulang = f"    restart {RUST}\n"
    n = lain.count(ulang)
    if n == 0 or lain.count(f"restart {RUST}") != n:
        raise ValueError("arahan restart tidak dikenali")
    lain = lain.replace(ulang, "    setprop vendor.powerhal.ulang 1\n")
    return lain.rstrip("\n") + f"""

# ---- CusRom: HAL Rust dahulu, HAL C++ asal sebagai sandaran
{baharu}
{asal}
on property:init.svc.{RUST}=stopped
    start {ASAL}

on property:init.svc.{RUST}=running
    stop {ASAL}

on property:vendor.powerhal.ulang=1 && property:init.svc.{RUST}=running
    setprop vendor.powerhal.ulang 0
    restart {RUST}

on property:vendor.powerhal.ulang=1 && property:init.svc.{ASAL}=running
    setprop vendor.powerhal.ulang 0
    restart {ASAL}

on property:persist.vendor.powerhal.enjin=asal
    stop {RUST}

on property:persist.vendor.powerhal.enjin=rust
    start {RUST}
"""


if __name__ == "__main__":
    a = sys.argv
    if len(a) < 4:
        sys.exit(__doc__)
    open(a[2], "w").write(tukar(open(a[1]).read(), " ".join(a[3:])))
