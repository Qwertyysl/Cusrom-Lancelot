# Tampalan calon (TIDAK dikenakan semasa bina)

Disemak dan dikompil, tetapi belum diluluskan untuk ROM. Pindahkan ke `kernel/patches/`
(dengan nombor) untuk mengaktifkan.

- `zram-remove-additional-locking.patch`: buang kunci slot kedua dalam `zram_bvec_rw`.
  Profil asal datang dari peranti dengan pemampat perkakasan (`eh_compress_irq`); kesan
  pada lancelot belum diukur.
- `zsmalloc-copy-page.patch`: `copy_page` dalam `zs_page_migrate` sahaja; kesan kecil.
