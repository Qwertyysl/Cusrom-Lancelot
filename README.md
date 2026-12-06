# Workspace Custom ROM — Redmi 9 (lancelot)

ROM custom untuk Redmi 9 (`lancelot`, MT6768 / Helio G80), berasaskan **LineageOS 24.0 (Android 17)**:

- **Kernel custom.** Kernel LineageOS 4.19 dengan config tambahan dalam `kernel/custom.config`.
- **GApps minimum.** MindTheGapps dibina terus dalam ROM, tapi app Google yang tak perlu dibuang. Yang tinggal cuma Play Store, Play Services, sync Contacts/Calendar, Setup dan Restore, dan TTS.
- **Tools sekali klik.** Ada tools untuk backup, restore dan flash di PC.

```
lancelot-rom-workspace/
├── config.env            <- SEMUA tetapan di sini
├── manifest/lancelot.xml <- senarai repo GitHub (device, kernel, vendor, gapps)
├── vendor_extra/         <- customisasi ROM (product.mk) -> vendor/extra
├── kernel/custom.config  <- tweak kernel
├── build/                <- script build (jalan di Linux / WSL2)
│   ├── 01-setup-host.sh  <- sekali sahaja: pasang semua keperluan
│   ├── 02-sync.sh        <- muat turun / kemas kini source
│   ├── 03-apply-custom.sh<- pasang customisasi (auto)
│   └── 04-build.sh       <- build rom | kernel | clean
├── tools/lancelot_tool.py<- backup / restore / flash (Windows/Linux/macOS)
├── MENU.bat  BACKUP.bat  FLASH-ROM.bat   <- double-click (Windows)
└── menu.sh   backup.sh   flash-rom.sh    <- Linux
```

---

## LANGKAH 0 — BACKUP DULU (wajib)

Partition `nvram`, `nvdata`, `nvcfg`, `persist`, `protect1/2` dan `proinfo` simpan **IMEI, kalibrasi signal, MAC WiFi/BT**. Kalau partition ni rosak dan tiada backup, phone tak boleh call.

**Windows:** double-click **`BACKUP.bat`**. **Linux:** `./backup.sh`

Tool ni pilih kaedah sendiri:
- **Kalau phone ada root (Magisk/KernelSU):** dia backup terus dari phone yang hidup.
- **Kalau tiada root:** dia guna **mtkclient** (mod BROM). Ikut arahan di skrin: matikan phone, tahan **Vol Up + Vol Down**, kemudian pasang kabel.

Backup disimpan dalam folder `backups/<tarikh>/`, siap dengan `SHA256SUMS.txt`. **Salin folder tu ke Google Drive / pendrive juga.**

Kalau nanti IMEI hilang: `MENU.bat` → **3. Restore partition kritikal**.

### Driver (Windows)
| Untuk | Pasang |
|---|---|
| adb / fastboot | [Google USB Driver](https://developer.android.com/studio/run/win-usb) atau Xiaomi USB driver |
| mtkclient (BROM) | [UsbDk](https://github.com/daynix/UsbDk/releases) (fail `.msi` 64-bit) |
| Python | [python.org](https://www.python.org/downloads/) — tick **"Add python.exe to PATH"** |

adb/fastboot dimuat turun automatik dari Google pada kali pertama tool dijalankan.

### Linux: kebenaran USB untuk mtkclient
```bash
sudo usermod -aG plugdev,dialout $USER   # kemudian logout/login
```
Rujuk `Setup/Linux` dalam repo mtkclient untuk udev rules.

---

## LANGKAH 1 — Sediakan PC build

**Keperluan:** Ubuntu 22.04/24.04 (atau **WSL2** di Windows), **32GB RAM** (atau 16GB + swap 16GB+), **300GB+ SSD** kosong, internet laju.

### Kalau guna WSL2 (Windows)
1. PowerShell (Admin): `wsl --install -d Ubuntu-24.04`
2. Buat fail `C:\Users\<nama>\.wslconfig`:
   ```ini
   [wsl2]
   memory=24GB
   swap=32GB
   processors=8
   ```
   (Laraskan ikut PC kau. Bagi memory ~75% daripada RAM sebenar.)
3. `wsl --shutdown`, kemudian buka Ubuntu semula.
4. **Letak workspace & source dalam Linux** (`~/`), BUKAN `/mnt/c/...`. Kalau letak di `/mnt/c`, build jadi 5–10x lebih lambat.

### Pasang semua keperluan
```bash
cd ~
# salin / git clone workspace ni ke ~/lancelot-rom-workspace
cd ~/lancelot-rom-workspace
./build/01-setup-host.sh
```
Tutup terminal, kemudian buka semula.

---

## LANGKAH 2 — Tetapan
Buka `config.env`. Benda yang biasa diubah:
- `GAPPS="mindthegapps"` atau `"none"`
- `GAPPS_REMOVE="..."` — app Google mana yang nak dibuang
- `WINDOWS_COPY_DIR="/mnt/c/Users/<nama>/Desktop/lancelot-release"` — kalau guna WSL2, hasil build disalin terus ke Windows untuk flash

## LANGKAH 3 — Muat turun source
```bash
./build/02-sync.sh
```
Kali pertama, sync ni muat turun ~100GB+ dan ambil masa beberapa jam. Untuk update kemudian, run semula script yang sama.

## LANGKAH 4 — Build
```bash
./build/04-build.sh rom       # ROM penuh (kali pertama 3-10+ jam ikut PC)
./build/04-build.sh kernel    # boot.img + dtbo.img sahaja (cepat, untuk test kernel)
```
Hasil build masuk ke `~/lancelot/release/<tarikh>-rom/`:
`lineage-24.0-*-UNOFFICIAL-lancelot.zip`, `recovery.img`, `boot.img`, `dtbo.img`, `SHA256SUMS.txt`

Build kali kedua dan seterusnya jauh lebih cepat sebab ccache.

---

## LANGKAH 5 — Flash
> **Syarat (dari wiki LineageOS):** phone mesti sedang guna **MIUI 13 stok, Android 12** (firmware terkini, contoh V13.0.4.0.SJCMIXM untuk Global) **sebelum** pasang kali pertama. Kalau phone dah guna custom ROM lain, flash balik MIUI 13 (Android 12) guna Fastboot ROM rasmi dulu.

Salin folder release ke PC Windows (atau set `WINDOWS_COPY_DIR`), kemudian:

| Nak buat | Klik |
|---|---|
| Pasang kali pertama (padam data) | `FLASH-ROM.bat` atau `MENU.bat` → 4 |
| Update ROM (data kekal) | `MENU.bat` → 5 |
| Test kernel baru sahaja | `MENU.bat` → 6 |

Tool akan semak checksum, masuk fastboot, flash recovery, dan bimbing kau langkah demi langkah dalam recovery sampai sideload siap.

**Kalau bootloop lepas flash kernel:** flash `boot.img` dari folder build sebelum ni (MENU → 6, pilih folder lama), atau buat update ROM dengan zip yang sama.

---

## Ubah suai seterusnya
| Nak ubah | Fail |
|---|---|
| Tweak kernel | `kernel/custom.config` → `./build/04-build.sh kernel` → MENU 6 |
| App Google | `GAPPS_REMOVE` dalam `config.env` |
| Prop / pakej sistem | `vendor_extra/product.mk` |
| Guna fork kernel sendiri | tukar `name=` dalam `manifest/lancelot.xml` ke repo GitHub kau |

**Prinsip:** ubah **satu benda** sahaja, build, test kat phone, dan baru teruskan. Kalau ada masalah, ambil log:
```bash
adb logcat -b all -d > logcat.txt
adb shell dmesg > dmesg.txt      # perlu root / userdebug
```

## Masalah biasa
- **VoLTE / call tak jalan:** wajib semak. Malaysia dah tiada 3G, jadi tanpa VoLTE kau tak boleh call. Hantar logcat (`-b radio`).
- **mtkclient "Waiting for PreLoader VCOM" tak bergerak:** cuba port USB lain (USB 2.0 lebih baik), kabel asal, dan pastikan UsbDk dipasang (Windows).
- **`repo sync` gagal di tengah jalan:** run semula `./build/02-sync.sh`. Dia akan sambung dari tempat ia berhenti.
- **Build mati "Killed" / out of memory:** tambah swap, atau kurangkan `JOBS` dalam `config.env`.
