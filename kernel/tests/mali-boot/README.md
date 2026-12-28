# Ujian pemandu Mali penuh dalam QEMU

Kernel ROM sebenar dibut dalam QEMU `virt`, dengan GPU Mali-G52 simulasi (`cusrom_model.c`) di bawah
`readl`/`writel` pemandu. `uji.c` ialah init: ia memacu `/dev/mali0` dan mencetak setiap keputusan
sebagai `T: ...`. Baris `T:` pemandu C dan Rust mesti sama.

1. `pasang.sh <pokok kernel>` pada salinan ujian sahaja (ia mematikan regulator dan jam GPU).
2. `binaduo.sh c rust`, `rd.sh`, kemudian `python3 jalan.py c` dan `python3 jalan.py rust`; `diff t.c t.rust`.
   Klien 32-bit: `rd.sh 32`, kemudian `RD=rd32.gz T=32 python3 jalan.py c` (dan `rust`). Satu kumpulan sahaja: `"kumpulan=zones"`.
3. Tekanan: `T=s python3 jalan.py rust 50 "stres=6"`. Bilangan arahan:
   `T=l SMP=1 QX="-icount shift=0,sleep=off" python3 jalan.py rust 50 "laju=1"`.

`binaduo.sh`, `rd.sh` dan skrip `kernel/mali-rust/alat` memakai laluan folder kerja yang tetap (`S=...`); ubah dahulu.

Kernel dalam release: `simbol-rom.py <Image> <keluar>` menyenaraikan simbolnya, `but-rom.py <nama>` membutnya tanpa GPU.

Binaan ujian untuk phone: workflow `Build CusROM` dengan `mali_rust`, dan `base_build` sama dengan ROM sandaran
(asas lebih baharu memasang recovery lebih baharu, yang boleh menolak ROM sandaran).

Yang tidak dapat diuji di sini: jam, voltan dan kuasa GPU sebenar, shader sebenar, cache tidak koheren.
