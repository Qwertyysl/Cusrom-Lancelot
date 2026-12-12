# Tampalan kernel yang dimatikan

Tidak dikenakan oleh `apply-patches.sh` (hanya `kernel/patches/*.patch`).

Dimatikan 2026-12-12 kerana sistem kerap beku ("Process system isn't responding").
Log rom-20261212-57 (R1), 09:29:

- Paparan: CMDQ SW timeout (menunggu DISP_RDMA0_EOF). Penimbal arahan sudah sampai ke
  hujung tetapi IRQ 202 kekal "pending" dan tidak dilayan.
- CPU 1, 2 dan 6: kiraan MCDI 0 selama kira-kira 15 s, iaitu tidak pernah memasuki idle.
- GPU Mali: "CLEAN_CACHES_COMPLETED bit stuck" diikuti reset GPU 17 s kemudian.
- system_server tersekat dalam SurfaceFlinger captureLayers sambil memegang kunci WindowManager.
- ANR SystemUI pada 10 Dis pula ada fence GPU yang tidak pernah diisyaratkan.

Keempat-empat tampalan ini masuk bersama (1093492, 9 Dis). Tiada satu pun ciri yang diminta.
Dua yang paling disyaki menyentuh terus laluan yang terlibat:

- 0003: pemasa kluster MCDI (idle dalam CPU, penghantaran sampukan).
- 0004: wakeup Mali selepas kerja GPU siap.

0005 (zram, tidak disahkan dalam ACK) dan 0006 dibuang bersama supaya kernel kembali kepada
sumber LineageOS untuk semua perubahan 9 Dis. Kembalikan satu demi satu sahaja, selepas
beberapa hari tanpa beku.
