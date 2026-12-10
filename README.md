# CusRom — ROM custom untuk Redmi 9 (lancelot)

ROM Android 17 untuk **Redmi 9** (M2004J19G / M2004J19C, Helio G80):

- **GApps minimum dah siap dalam ROM.** Ada Play Store, Play Services, sync Contacts/Calendar, Setup dan TTS sahaja. Tiada Google app/Assistant, Wellbeing, Android Auto atau TalkBack.
- **Kernel custom.** Kernel diberi config tambahan (TCP BBR) dan dibina sendiri.
- **Kurang bloat.** App sistem yang tak perlu dibuang.
- **Tuning prestasi fasa 2.** Power HAL (`powerhint.json`) dilaras supaya UI lebih smooth dan bateri lebih jimat. Butiran di bawah.
- **CusROM Bateri.** Semasa cas, notifikasi (nampak juga di skrin kunci) tunjuk **watt masuk, voltan, arus, suhu dan anggaran masa penuh**. Ada butang terus ke **Kawalan Cas**.
- **Animasi 0.75x secara default.** Diset sekali pada boot pertama. Kau boleh tukar balik di Developer options.
- **Peratus bateri dipapar** sebelah ikon secara default. Boleh ditukar di Settings > System > Status bar.
- **Blur tetingkap dimatikan.** Blur sangat berat untuk GPU Mali-G52, dan data analisa tunjuk GPU tak sempat siapkan frame dalam 16.6 ms.
- **Laptop tak perlu compile.** Semua kerja build dibuat percuma di server GitHub.
- **lancelot-tool (Rust).** Satu `.exe` untuk backup, pasang, update dan **kesan & baiki masalah secara automatik**.

```
repack/         skrip build ROM (jalan di server GitHub)
  rom.toml      <- TETAPAN ROM: app mana dibuang, GApps, kernel
kernel/         config kernel custom
tool/           lancelot-tool (Rust)
.github/        workflow automatik (build ROM, build tool)
source-build/   (pilihan, untuk PC besar) build penuh dari source
```

---

## Cara ia berfungsi

```
GitHub Actions (percuma)                         PC kau                     Phone
------------------------                         ------                     -----
build asas Android 17 (mingguan)  --+
MindTheGapps (dibuang yang berat) --+--> CusROM.zip --> lancelot-tool ------> Redmi 9
kernel custom (compile)           --+   + checksum      (semak, flash, pantau, baiki)
```

Tak semua bahagian dibina dari sifar. Device tree, driver dan sistem asas datang dari build mingguan rasmi LineageOS untuk lancelot (`lineage-*-signed.zip`), sebab tu satu-satunya sumber lengkap untuk phone ni. Workflow kita buka zip tu, kemudian:
- masukkan GApps minimum terus ke dalam partition `product` dan `system_ext`,
- buang app yang tak perlu,
- tukar kernel,
- tutup updater rasmi,
- pek semula jadi **CusROM**.

---

## Langkah 1 — Bina ROM (sekali klik, di GitHub)

1. Buka repo ni di GitHub, kemudian pergi ke tab **Actions** dan pilih **Build CusROM**.
2. Tekan **Run workflow**, kemudian **Run workflow** sekali lagi.
3. Tunggu ~1–2 jam. Hasil build keluar di **Releases** sebagai `rom-<tarikh>-<no>`.

ROM juga dibina sendiri **setiap Ahad pagi**, dan setiap kali kau ubah `repack/rom.toml`.
Kalau kernel custom gagal compile, ROM tetap siap dengan kernel asal. Workflow akan papar amaran kuning.

## Langkah 2 — Muat turun tool

**Releases** → `lancelot-tool v2.x` → **lancelot-tool-windows.zip** (Windows) atau **lancelot-tool-linux.tar.gz** (Linux) → extract ke satu folder. Tool kini dalam Bahasa Inggeris.

| Windows | Linux | Guna |
|---|---|---|
| `0-CHECK-SETUP.bat` | `0-check-setup.sh` | **mula di sini**: semak driver, ROM, backup, phone. Yang kurang boleh dipasang terus |
| `MENU.bat` | `menu.sh` | menu penuh |
| `1-BACKUP` | `1-backup.sh` | backup IMEI/NV |
| `2-INSTALL-ROM.bat` | `2-install-rom.sh` | pasang kali pertama |
| `3-UPDATE-ROM` | `3-update-rom.sh` | update (data kekal) |
| `4-DOCTOR.bat` | `4-doctor.sh` | kesan & baiki masalah |
| `5-LOG-REPORT.bat` | `5-log-report.sh` | kumpul log ROM + analisa automatik (crash, lag, bateri, VoLTE, SELinux) -> `REPORT.txt` |
| `6-SMOOTH-ANALYSIS.bat` | `6-smooth-analysis.sh` | ukur lag/jank semasa kau guna phone (frame lambat, CPU, boost, suhu) + pembaikan segera |
| `7-PLAY-REGISTER.bat` | `7-play-register.sh` | baca ID GSF, salin, buka halaman pendaftaran Google (Play Store 'uncertified') |
| `8-FIX-DRIVERS.bat` | `8-fix-drivers.sh` | semak & baiki driver USB |
| `9-STATUSBAR-REPORT.bat` | `9-statusbar-report.sh` | kumpul log & keadaan status bar (ikon notifikasi, media pill) -> zip untuk dibaiki |
| | `linux-usb-setup.sh` | Linux sahaja, sekali: peraturan udev supaya adb/fastboot/mtkclient jalan tanpa sudo |

**Linux:**

```bash
tar -xzf lancelot-tool-linux.tar.gz
```

```bash
./linux-usb-setup.sh
```

Logout dan login semula sekali, kemudian jalankan `./0-check-setup.sh` atau `./menu.sh`. Untuk backup mod BROM tanpa root, tool perlukan `python3` dan `python3-pip` (contoh `sudo apt install python3 python3-pip`).

Jalankan **`0-CHECK-SETUP`** dulu. Tool akan semak setiap keperluan dan tawarkan untuk muat turun dan pasang terus:
- adb/fastboot Google
- Google USB Driver dan UsbDk (Windows akan tanya kebenaran Admin)
- mtkclient
- ROM CusROM
- backup IMEI

**Flash hanya dibenarkan bila semua item WAJIB dah siap.**

lancelot-tool: Copyright (c) 2026 Muhammad Nazmi a.k.a Sikucing. All rights reserved. Boleh dimuat turun dan digunakan untuk phone sendiri sahaja; tidak boleh disalin, diubah, diedar semula atau dijenamakan semula tanpa kebenaran bertulis (lihat `tool/LICENSE`). Pustaka sumber terbuka di dalamnya kekal di bawah lesen masing-masing.

## Langkah 3 — BACKUP (wajib!)

Double-click **`1-BACKUP`**.

Partition `nvram`, `nvdata`, `nvcfg`, `persist` dan `protect1/2` simpan **IMEI, kalibrasi signal dan MAC WiFi/BT**. Kalau partition ni rosak tanpa backup, phone tak boleh call. Tool **tak akan benarkan pasang** selagi backup ni belum ada, kecuali kau sendiri taip pengesahan.

- **Ada root:** backup terus dari phone yang hidup.
- **Tiada root:** tool guna mod BROM. Ikut arahan di skrin: matikan phone, tahan **Vol Up + Vol Down**, kemudian pasang kabel. Tool akan pasang mtkclient sendiri.
  - **Windows** perlukan driver **[UsbDk](https://github.com/daynix/UsbDk/releases)** (pasang fail `.msi` x64, sekali sahaja).
- **Pelan B:** kalau BROM tak jalan (sesetengah firmware sekat), root sementara dengan Magisk di MIUI, kemudian backup semula. Tool akan guna kaedah root secara automatik.

Backup disimpan dalam folder `backups/`. **Salin folder tu ke Google Drive / pendrive juga.**

## Langkah 4 — Pasang

Sebelum mula, pastikan:
- **Bootloader dah unlock** (Mi Unlock).
- Phone guna **MIUI 13 (Android 12)** rasmi.
- **USB debugging ON.**
- Bateri **> 50%**.

Kemudian double-click **`2-INSTALL-ROM`**. Tool akan:

1. **Semak:** model phone (lancelot sahaja), bootloader, bateri, firmware dan backup.
2. **Muat turun** CusROM terkini, kemudian semak **SHA256** setiap fail.
3. **Flash recovery.** Kalau USB putus, tool cuba semula sendiri (maksimum 3 kali).
4. **Masuk recovery.** Kalau MIUI tulis semula recovery, tool kesan dan flash semula.
5. Kau tekan **Format data** di skrin. Tool **sideload** ROM, kemudian baca keputusan pemasangan.
6. **Pantau boot pertama.** Kalau phone bootloop, tool **terus flash semula** boot/dtbo/vbmeta yang sah tanpa tanya.

---

## Pembaikan automatik — apa yang tool buat sendiri, apa yang tool tanya dulu

| Masalah yang dikesan | Tindakan |
|---|---|
| USB putus semasa flash | **Automatik:** tunggu phone, cuba semula (3x) |
| Phone boot ke MIUI, bukan recovery | **Automatik:** flash semula recovery |
| Bootloop / "The system has been destroyed" | **Automatik:** flash boot + dtbo + vbmeta yang sah (data kekal) |
| Masih bootloop | Tanya dulu: pasang semula ROM (data kekal), kemudian format data, kemudian pulih MIUI |
| Fail ROM rosak | **Automatik:** kesan melalui checksum, minta muat turun semula |
| Bootloader terkunci / phone bukan lancelot | **Berhenti.** Tiada apa-apa ditulis |
| Baseband kosong / IMEI hilang | Doktor kesan masalah ni, kemudian cadang Restore (perlu taip `RESTORE`) |
| VoLTE tak berdaftar | Doktor kesan masalah ni dan beri langkah baiki |

**Benda yang tool TAK AKAN buat, walaupun kau suruh:**
- **Lock semula bootloader.** Ini punca brick paling biasa, jadi semua arahan `lock` disekat terus.
- **Tulis partition IMEI/NV**, kecuali melalui menu Restore dengan pengesahan.
- **Sentuh `preloader`**, kecuali semasa pulih MIUI rasmi.
- **Sentuh `efuse`/`otp`.**

Semua arahan direkod dalam folder `logs/`. Fail log ni berguna kalau kau perlu minta tolong.

## Masalah biasa

| Simptom | Buat apa |
|---|---|
| Tool tak nampak phone | Guna kabel data asal dan port USB 2.0 belakang PC. Kemudian pasang [Google USB Driver](https://developer.android.com/studio/run/win-usb) |
| "Signature verification failed" di recovery | Normal untuk ROM custom (sideload). Pilih **Yes** |
| Sideload berhenti di 47% | Normal. Tunggu skrin phone tunjuk siap |
| Bootloop | `4-DOCTOR` |
| Tiada signal / IMEI null | `4-DOCTOR`, kemudian Restore IMEI/NV |
| Tak boleh call | Hidupkan VoLTE (Malaysia tiada 3G). Kalau masih gagal, jalankan Doktor |
| Nak balik ke MIUI | Menu 7. Perlukan *Fastboot ROM* MIUI 13 rasmi (.tgz) |
| Scroll lag bila auto brightness ON | Masalah firmware Redmi 9 (berlaku juga di MIUI). Matikan auto brightness |

## Prestasi & bateri (fasa 2)

| Bahagian | Asal | CusROM `seimbang` | Kesan |
|---|---|---|---|
| Susunan nilai uclamp (libperfmgr) | menaik: boost **kecil** menang bila dua hint aktif | menurun: boost **besar** menang | Buka app sambil sentuh skrin kekal laju |
| Sentuh / skrol (INTERACTION) | kunci min CPU besar 1.44 GHz + kecil 1.5 GHz | boost thread **top-app** (uclamp 50), CPU kecil min 1.275 GHz, CPU besar ikut keperluan | Smooth, kurang bazir kuasa setiap sentuhan |
| Buka app (LAUNCH) | maksimum 3 saat | kekal | App terbuka cepat |
| Kernel | LineageOS 4.19 | + TCP BBR | Rangkaian lebih stabil |

**Profil `laju` (lalai):** semua tuning `seimbang`, ditambah:
- CPU kecil dan besar dikunci laju semasa skrin disentuh
- lantai GPU dinaikkan ke frekuensi tertinggi semasa sentuh dan buka app
- `schedutil` naikkan frekuensi serta-merta
- thread app yang sedang dilihat diutamakan (`latency_sensitive`)
- zRAM baca satu halaman sahaja (`page-cluster 0`)

Tweak ni diambil dari modul PerfMTK, tapi hanya yang memang wujud dalam kernel 4.19. Tukar ke `profile = "seimbang"` atau `"asal"` dalam `repack/rom.toml` kalau mahu.

**Jalan keluar kernel:** setiap release turut membawa `boot-stock.img` dan `vbmeta-stock.img`. Kalau kernel custom bootloop walaupun selepas dibaiki, lancelot-tool akan **tukar ke kernel asal sendiri**. Data kau tak hilang.

**GPU (Mali-G52):** driver kernel **r32p1** sepadan dengan blob userspace **r32p1** (dari Redmi 12C, Android 14).

**Kawalan Cas:** Settings → Battery → Charging control. Kau boleh hadkan cas, contohnya 80%, untuk panjangkan hayat bateri.

## Face unlock & PIN 4 digit terus buka

**Face Unlock CusROM** (app "Face Unlock CusROM" dalam laci app):
1. Buka app → **Daftar muka** → pandang skrin, gerak kepala sedikit kiri/kanan (≈5 saat).
2. Tekan **Uji pengecaman** untuk semak (✓ DIKENALI). Laraskan **Kepekaan** jika susah buka.
3. Kunci phone, kemudian hidupkan skrin / leret ke atas → muka diimbas → terus masuk.

Peraturan Android (tak boleh dielak, demi keselamatan):
- Selepas **restart**, kali pertama **wajib PIN**.
- Selepas ~4 jam tanpa PIN, PIN diperlukan sekali lagi.
- Ini face unlock **kelas lemah** (kamera biasa, tiada sensor 3D) — gambar muka mungkin boleh menipunya.
  App bank/Keystore tak akan terima. Data muka kekal dalam phone sahaja.

**PIN 4 digit auto-confirm** (terus masuk bila PIN betul, tanpa tekan ✓):
Tetapan → Keselamatan → Kunci skrin → **PIN** → masukkan PIN 4 digit → tanda
**"Auto-confirm unlock"** (kini dipapar untuk PIN 4 digit ke atas) → sahkan PIN.
> Nota: skrin kunci akan "tahu" panjang PIN anda (4 digit). Ini sama seperti Pixel dengan PIN 6 digit.
> Boot pertama selepas update ini mungkin lambat 1–2 minit (Android kompil semula `services.jar`).

## Kemas kini terus dari phone (tanpa PC) — dalam ujian

Cara paling selamat masih melalui PC dengan `3-UPDATE-ROM`. Data kau kekal.

Dari phone (Assistant 4.4 ke atas, perlu dipasang sekali melalui PC dahulu):
1. **Assistant › Kemas kini › Muat turun dalam Updater** — Updater muat turun zip dan sahkan tandatangan CusRom. Tunggu sehingga ia tunjuk sudah disahkan.
2. Kembali ke Assistant dan tekan **Pasang**. Phone sediakan fail dan restart ke recovery.
3. Pada "Signature verification failed — Install anyway?" pilih **Yes** (volume untuk alih, power untuk pilih), kemudian **Reboot system now**.

Perkara penting:
- Recovery LineageOS asal tidak diubah (recovery yang diubah pernah menyebabkan bootloop tanpa fastboot). Ia hanya kenal kunci LineageOS, sebab itu soalan "Install anyway" muncul.
- **Jangan** guna butang Install dalam Updater: recovery akan menolak zip tanpa bertanya.
- Penyediaan mengubah fail muat turun. Jika dibatalkan atau gagal, padam muat turun dalam Updater dan muat turun semula.

Untuk pemilik repo: rahsia `CUSROM_OTA_KEY` + `CUSROM_OTA_CERT` (PEM) menandatangani zip. Feed OTA hanya diterbitkan bila **Variable** repo (bukan Secret) `CUSROM_OTA_ENABLE` = `1`.

## Ciri CusROM dalam Settings

Semua ciri muncul terus dalam halaman Settings yang berkaitan (dan dikumpul di **Settings → CusROM**):

| Ciri | Lokasi |
|---|---|
| DNS peribadi pratetap (AdGuard, Bancuh SG, Tiarap, Cloudflare, Quad9, Google, sendiri) | Rangkaian & internet, + jubin Quick Settings "DNS" |
| Fon sistem (Inter, Manrope, Lexend, Nunito, Outfit) & bentuk ikon | Paparan → Fon & bentuk ikon |
| Kesihatan bateri (kapasiti sebenar, kitaran, suhu) | Bateri → Kesihatan bateri |
| Face unlock | Keselamatan |
| **CusRom Sound** — penala speaker & fon kepala (EQ 10 jalur, pemampat, limiter) | Bunyi |
| **Game Space** — FPS sebenar, mod Prestasi/Standard/Jimat, Jangan Ganggu, sekat panggilan | Apps (+ panel tepi kiri dalam game) |
| **Kunci app** — cap jari/PIN | Keselamatan |
| **Mod poket** | Paparan |
| Amaran haba & suhu cas | Notifikasi automatik |
| App tersembunyi & dilindungi | Tekan lama skrin utama → Tetapan Home |

## Ubah suai ROM

Edit **`repack/rom.toml`** terus di GitHub (ikon pensel), kemudian **Commit**. ROM baru akan dibina secara automatik.

- `[gapps] remove`: app Google yang dibuang
- `[debloat]`: app sistem yang dibuang
- `[kernel] custom`: `true`/`false`
- Tweak kernel: `kernel/custom.config`

## Update

Bila ada release baru, jalankan `3-UPDATE-ROM`. Data kau kekal. Kalau update gagal boot, tool pulihkan boot versi sebelumnya secara automatik.
