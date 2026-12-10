# CusRom untuk Redmi 9 (lancelot)

CusRom ialah ROM custom Android 17 untuk **Redmi 9** (M2004J19G / M2004J19C, Helio G80). Ia dibina di atas LineageOS untuk lancelot. Matlamatnya ialah phone yang lebih ringan, lebih lancar dan lebih mudah dijaga, tanpa perlu PC yang kuat atau kemahiran teknikal.

Apa yang membezakan CusRom:

- **Ringan dan bersih.** GApps minimum sudah ada dalam ROM: Play Store, Play Services, sync dan Setup. App sistem yang tidak perlu dibuang.
- **Lancar untuk Helio G80.** Kernel sendiri, tuning Power HAL dan CPU/GPU dilaras khas untuk Mali-G52. Animasi 0.75x secara lalai.
- **CusRom Assistant.** Satu app untuk semua ciri CusRom: kemas kini ROM, Optimize, kesihatan bateri, DNS peribadi, Game Space dan tetapan UI.
- **Kemas kini terus dari phone.** Muat turun, sahkan dan pasang dalam Assistant, dengan senarai perubahan sejak versi yang anda pasang.
- **lancelot-tool untuk PC.** Satu tool (Windows dan Linux) untuk backup, pasang, kemas kini dan baiki masalah secara automatik.
- **Dibina secara terbuka.** Setiap ROM dibina oleh GitHub Actions dari repo ini, lengkap dengan checksum.

---

## Ciri utama

| Bahagian | Ringkasan |
|---|---|
| Pusat Kawalan | Panel kawalan sendiri: jubin Wi-Fi, Bluetooth, data, DNS, lampu suluh dan pemain media. Susunan boleh diubah |
| Bar status | Pulau media di sekeliling notch, nombor pada ikon notifikasi, kelajuan rangkaian pada ikon isyarat (boleh dimatikan) |
| Game Space | Mod prestasi per game, FPS sebenar, rakaman skrin, rekod sesi dan ringkasan 7 hari |
| CusRom Camera | Foto, video, potret, panorama, mod malam, HDR+ dan gaya filem |
| Bateri | Notifikasi cas (watt, suhu, anggaran penuh), Boost cas, anggaran kesihatan bateri yang tetap berfungsi walaupun cas sekejap-sekejap |
| DNS peribadi | Pelayan pratetap (AdGuard dan lain-lain), kiraan iklan disekat, widget skrin utama |
| Optimize | Skor kesihatan peranti, kosongkan cache, tutup app latar, guna RAM per app |
| Lain-lain | Face unlock, kunci app, mod poket, fon sistem, gaya dan pek ikon, mod Tablet/PC |

Semua ciri dibuka dari app **CusRom Assistant** atau dari halaman Settings yang berkaitan.

---

## Sebelum mula

Pastikan semua ini sudah siap:

- **Bootloader sudah unlock** (Mi Unlock). Proses ini memadam data phone.
- Phone menjalankan **MIUI 13 (Android 12) rasmi**.
- **USB debugging** dihidupkan (Settings, About phone, tekan MIUI version 7 kali, kemudian Additional settings, Developer options).
- Bateri **lebih 50%**.
- Kabel data yang baik dan PC Windows atau Linux.

Memasang CusRom kali pertama akan **memadam semua data** dalam phone. Simpan gambar dan fail penting dahulu.

---

## Flash dari mula

### 1. Muat turun lancelot-tool

Pergi ke **Releases** dan pilih release `lancelot-tool` terbaharu:

- Windows: `lancelot-tool-windows.zip`
- Linux: `lancelot-tool-linux.tar.gz`

Extract ke satu folder. Untuk Linux, jalankan sekali sahaja:

```bash
tar -xzf lancelot-tool-linux.tar.gz
```

```bash
./linux-usb-setup.sh
```

Kemudian logout dan login semula. Backup tanpa root di Linux perlukan `python3` dan `python3-pip`.

### 2. Semak persediaan

Jalankan **`0-CHECK-SETUP`** (Windows `.bat`, Linux `.sh`). Tool akan menyemak dan menawarkan untuk memasang apa yang kurang:

- adb dan fastboot
- driver USB (Windows akan minta kebenaran Admin)
- mtkclient untuk backup tanpa root
- fail ROM CusRom terkini

Pemasangan hanya dibenarkan bila semua item wajib sudah siap.

### 3. Backup IMEI (wajib)

Jalankan **`1-BACKUP`**. Partition seperti `nvram`, `nvdata` dan `persist` menyimpan IMEI, kalibrasi isyarat dan alamat MAC. Jika ia rosak tanpa backup, phone tidak boleh membuat panggilan.

- **Ada root:** backup terus dari phone.
- **Tiada root:** tool guna mod BROM. Matikan phone, tahan **Vol Up + Vol Down**, kemudian sambung kabel. Di Windows, driver [UsbDk](https://github.com/daynix/UsbDk/releases) diperlukan sekali.

Backup disimpan dalam folder `backups/`. Salin folder itu ke Google Drive atau pendrive.

### 4. Pasang

Jalankan **`2-INSTALL-ROM`**. Tool akan:

1. Semak model phone, bootloader, bateri dan backup.
2. Muat turun CusRom dan sahkan checksum SHA256.
3. Flash recovery dan masuk ke recovery.
4. Minta anda tekan **Format data** di skrin phone, kemudian sideload ROM.
5. Pantau boot pertama. Jika bootloop, tool membaiki sendiri.

Boot pertama mengambil beberapa minit. Selepas itu, buka **CusRom Assistant** untuk melihat semua ciri.

Nota semasa pasang:
- "Signature verification failed" di recovery adalah normal untuk ROM custom. Pilih **Yes**.
- Sideload kadang-kadang berhenti di 47%. Itu normal, tunggu skrin phone menunjukkan siap.

---

## Kemas kini

**Dari phone:** buka **CusRom Assistant, Kemas kini**. Assistant memuat turun dan mengesahkan ROM baharu, kemudian restart ke recovery. Pada "Signature verification failed, Install anyway?" pilih **Yes** (butang volume untuk alih, power untuk pilih), kemudian **Reboot system now**. Data kekal. Jika anda terlepas beberapa versi, bahagian Apa yang baharu menyenaraikan semua perubahan sejak versi yang anda pasang.

**Dari PC (cara paling selamat):** jalankan **`3-UPDATE-ROM`**. Data kekal. Jika kemas kini gagal boot, tool memulihkan versi sebelumnya secara automatik.

---

## Jika ada masalah

| Simptom | Buat apa |
|---|---|
| Tool tidak nampak phone | Guna kabel data asal dan port USB belakang PC, kemudian jalankan `8-FIX-DRIVERS` |
| Bootloop | `4-DOCTOR` |
| Tiada isyarat atau IMEI kosong | `4-DOCTOR`, kemudian Restore IMEI/NV dari backup |
| Tidak boleh membuat panggilan | Hidupkan VoLTE. Jika masih gagal, jalankan `4-DOCTOR` |
| Phone lag atau bateri cepat habis | `6-SMOOTH-ANALYSIS` atau `5-LOG-REPORT` |
| Play Store "uncertified" | `7-PLAY-REGISTER` |
| Mahu kembali ke MIUI | Menu tool, perlukan Fastboot ROM MIUI 13 rasmi (.tgz) |

Untuk melaporkan masalah, jalankan `5-LOG-REPORT` atau tekan **Kongsi log** di laman utama Assistant, kemudian hantar fail tersebut.

**Perkara yang tool tidak akan buat**, walaupun diminta: lock semula bootloader, menulis partition IMEI/NV tanpa pengesahan, atau menyentuh `preloader`, `efuse` dan `otp`. Semua tindakan direkod dalam folder `logs/`.

---

## Untuk pembangun

ROM dibina sepenuhnya di GitHub Actions. Asas sistem diambil dari build LineageOS rasmi untuk lancelot, kemudian workflow menambah GApps minimum, membuang app yang tidak perlu, menukar kernel, memasang app CusRom dan menandatangani zip.

```
repack/       skrip build ROM; repack/rom.toml ialah tetapan utama
kernel/       config dan patch kernel
app/          CusRom Assistant, Camera dan app sistem lain
tool/         lancelot-tool (Rust)
changelog/    senarai perubahan EN dan MS untuk release seterusnya
.github/      workflow build ROM, tool dan semakan app
```

- Bina ROM: tab **Actions**, pilih **Build CusROM**, tekan **Run workflow**. Hasilnya keluar di Releases sebagai `rom-<tarikh>-<no>`.
- Ubah ROM: edit `repack/rom.toml` (GApps, debloat, kernel, profil prestasi) dan commit.
- Feed OTA ditandatangani dengan rahsia repo `CUSROM_OTA_KEY` dan `CUSROM_OTA_CERT`, dan hanya diterbitkan bila pemboleh ubah repo `CUSROM_OTA_ENABLE` = `1`.

---

## Lesen

lancelot-tool: Copyright (c) 2026 Muhammad Nazmi a.k.a Sikucing. All rights reserved. Boleh dimuat turun dan digunakan untuk phone sendiri sahaja. Tidak boleh disalin, diubah, diedar semula atau dijenamakan semula tanpa kebenaran bertulis (lihat `tool/LICENSE`). Pustaka sumber terbuka di dalamnya kekal di bawah lesen masing-masing.
