// SPDX-License-Identifier: GPL-2.0
/* Bandingkan cusrom_mali_hwcnt.rs dengan mali_kbase_hwcnt_{types,gpu}.c asal: input rawak yang sama,
 * kemudian hasil, ingatan dan bilangan WARN mesti sama. Bina: kernel/tests/mali-hwcnt.sh */
#include <stdio.h>
#include <stdlib.h>
#include <time.h>
#include "mali_kbase_hwcnt_types.h"
#include "mali_kbase_hwcnt_gpu.h"

typedef struct kbase_hwcnt_metadata MD; typedef struct kbase_hwcnt_enable_map EM;
typedef struct kbase_hwcnt_dump_buffer DB; typedef struct kbase_hwcnt_dump_buffer_array DA;
#define F2(ret, f, args) ret c_##f args; static ret (*const f##_[2]) args = { c_##f, f };
F2(int, kbase_hwcnt_metadata_create, (const struct kbase_hwcnt_description *, const MD **))
F2(void, kbase_hwcnt_metadata_destroy, (const MD *))
F2(int, kbase_hwcnt_enable_map_alloc, (const MD *, EM *))
F2(void, kbase_hwcnt_enable_map_free, (EM *))
F2(int, kbase_hwcnt_dump_buffer_alloc, (const MD *, DB *))
F2(void, kbase_hwcnt_dump_buffer_free, (DB *))
F2(int, kbase_hwcnt_dump_buffer_array_alloc, (const MD *, size_t, DA *))
F2(void, kbase_hwcnt_dump_buffer_array_free, (DA *))
F2(void, kbase_hwcnt_dump_buffer_zero, (DB *, const EM *))
F2(void, kbase_hwcnt_dump_buffer_zero_strict, (DB *))
F2(void, kbase_hwcnt_dump_buffer_zero_non_enabled, (DB *, const EM *))
F2(void, kbase_hwcnt_dump_buffer_copy, (DB *, const DB *, const EM *))
F2(void, kbase_hwcnt_dump_buffer_copy_strict, (DB *, const DB *, const EM *))
F2(void, kbase_hwcnt_dump_buffer_accumulate, (DB *, const DB *, const EM *))
F2(void, kbase_hwcnt_dump_buffer_accumulate_strict, (DB *, const DB *, const EM *))
F2(int, kbase_hwcnt_jm_metadata_create, (const struct kbase_hwcnt_gpu_info *, enum kbase_hwcnt_set, const MD **, size_t *))
F2(void, kbase_hwcnt_jm_metadata_destroy, (const MD *))
F2(int, kbase_hwcnt_gpu_metadata_create_truncate_64, (const MD **, const MD *))
F2(void, kbase_hwcnt_dump_buffer_copy_strict_narrow, (DB *, const DB *, const EM *))
F2(int, kbase_hwcnt_jm_dump_get, (DB *, void *, const EM *, u64, const struct kbase_hwcnt_curr_config *, bool))
F2(void, kbase_hwcnt_gpu_enable_map_to_physical, (struct kbase_hwcnt_physical_enable_map *, const EM *))
F2(void, kbase_hwcnt_gpu_set_to_physical, (enum kbase_hwcnt_physical_set *, enum kbase_hwcnt_set))
F2(void, kbase_hwcnt_gpu_enable_map_from_physical, (EM *, const struct kbase_hwcnt_physical_enable_map *))
F2(void, kbase_hwcnt_gpu_patch_dump_headers, (DB *, const EM *))

unsigned long n_warn[2], n_live[2]; long gagal_pada = -1; static long n_alloc[2];
void *uji_alloc(int w, size_t n, bool zero)
{
	if (n_alloc[w]++ == gagal_pada) return NULL;
	void *p = malloc(n ? n : 1);
	if (!p) abort();
	memset(p, zero ? 0 : 0xa5, n); n_live[w]++; return p;
}
void uji_free(int w, const void *p) { if (p) n_live[w]--; free((void *)p); }
unsigned long uji_pages(int w, size_t n, unsigned int *o)
{ *o = get_order(n); return (unsigned long)uji_alloc(w, 4096UL << *o, true); }
/* cusrom_mali_glue.c */
void cusrom_mali_warn(u32 l) { n_warn[1]++; }
void *cusrom_mali_alloc(size_t n, bool z) { return uji_alloc(1, n, z); }
void cusrom_mali_free(const void *p) { uji_free(1, p); }
unsigned long cusrom_mali_alloc_pages(size_t n, unsigned int *o) { return uji_pages(1, n, o); }
void cusrom_mali_free_pages(unsigned long a, unsigned int o) { uji_free(1, (void *)a); }

static u64 s = 0x9e3779b97f4a7c15ULL;
static u64 rnd(void) { s ^= s << 13; s ^= s >> 7; s ^= s << 17; return s; }
static unsigned long n_cmp; static long it;
static void sama_(const char *n, bool ok, int l)
{ n_cmp++; if (!ok) { printf("BEZA %s (baris %d, pusingan %ld)\n", n, l, it); exit(1); } }
#define SAMA(n, x) sama_(n, x, __LINE__)
#define DUA for (int w = 0; w < 2; w++)

static void banding_md(const MD *a, const MD *b)
{
	SAMA("metadata", a->grp_cnt == b->grp_cnt && a->enable_map_bytes == b->enable_map_bytes &&
	     a->dump_buf_bytes == b->dump_buf_bytes && a->avail_mask == b->avail_mask && a->clk_cnt == b->clk_cnt);
	for (size_t g = 0; g < a->grp_cnt; g++) {
		const struct kbase_hwcnt_group_metadata *x = &a->grp_metadata[g], *y = &b->grp_metadata[g];
		SAMA("kumpulan", x->type == y->type && x->blk_cnt == y->blk_cnt && x->enable_map_index == y->enable_map_index &&
		     x->dump_buf_index == y->dump_buf_index && x->avail_mask_index == y->avail_mask_index);
		SAMA("blok", !memcmp(x->blk_metadata, y->blk_metadata, x->blk_cnt * sizeof(*x->blk_metadata)));
	}
	SAMA("susunan", (char *)a->grp_metadata - (char *)a == (char *)b->grp_metadata - (char *)b);
}

static const MD *md[2]; static EM em[2]; static DB d[2], src[2]; static size_t nb, nc, nm;
static void periksa(const char *n)
{
	SAMA(n, !memcmp(d[0].dump_buf, d[1].dump_buf, nb) && !memcmp(d[0].clk_cnt_buf, d[1].clk_cnt_buf, nc));
	SAMA("peta", !memcmp(em[0].hwcnt_enable_map, em[1].hwcnt_enable_map, nm) && em[0].clk_enable_map == em[1].clk_enable_map);
	if (n_warn[0] != n_warn[1]) printf("WARN dalam %s: C=%lu Rust=%lu\n", n, n_warn[0], n_warn[1]);
	SAMA("WARN", n_warn[0] == n_warn[1]);
	SAMA("peruntukan", n_live[0] == n_live[1] && n_alloc[0] == n_alloc[1]);
}
static void isi(void)
{
	static u64 q[4096];
	int gaya = rnd() & 7;
	for (size_t i = 0; i < nm / 8; i++) q[i] = gaya == 0 ? 0 : gaya == 1 ? ~0ULL : rnd() & (gaya & 1 ? rnd() & rnd() & rnd() : ~0ULL) & (rnd() & 3 ? ~0ULL : 0);
	DUA memcpy(em[w].hwcnt_enable_map, q, nm);
	em[0].clk_enable_map = em[1].clk_enable_map = rnd();
	for (size_t i = 0; i < nb / 4; i++) {
		u32 a = rnd() >> (rnd() & 31), b = rnd() & 7 ? rnd() >> (rnd() & 31) : ~0u;
		DUA { d[w].dump_buf[i] = a; src[w].dump_buf[i] = b; }
	}
	for (size_t i = 0; i < nc / 8; i++) { u64 a = rnd(), b = rnd(); DUA { d[w].clk_cnt_buf[i] = a; src[w].clk_cnt_buf[i] = b; } }
}

static void umum(void)
{
	isi(); DUA kbase_hwcnt_dump_buffer_zero_[w](&d[w], &em[w]); periksa("zero");
	isi(); DUA kbase_hwcnt_dump_buffer_zero_non_enabled_[w](&d[w], &em[w]); periksa("zero_non_enabled");
	isi(); DUA kbase_hwcnt_dump_buffer_copy_[w](&d[w], &src[w], &em[w]); periksa("copy");
	isi(); DUA kbase_hwcnt_dump_buffer_copy_strict_[w](&d[w], &src[w], &em[w]); periksa("copy_strict");
	isi(); DUA kbase_hwcnt_dump_buffer_accumulate_[w](&d[w], &src[w], &em[w]); periksa("accumulate");
	isi(); DUA kbase_hwcnt_dump_buffer_accumulate_strict_[w](&d[w], &src[w], &em[w]); periksa("accumulate_strict");
	/* input salah: WARN dan pulang tanpa menyentuh apa-apa */
	EM lain = em[0]; lain.metadata = (void *)&lain; int k = rnd() & 3;
#define SALAH(f) DUA f##_[w](k == 0 ? NULL : &d[w], k == 1 ? NULL : k == 2 ? &d[w] : &src[w], k == 3 ? &lain : &em[w]); periksa(#f);
	isi(); SALAH(kbase_hwcnt_dump_buffer_copy) SALAH(kbase_hwcnt_dump_buffer_copy_strict)
	SALAH(kbase_hwcnt_dump_buffer_accumulate) SALAH(kbase_hwcnt_dump_buffer_accumulate_strict)
	DUA kbase_hwcnt_dump_buffer_zero_[w](k == 0 ? NULL : &d[w], k == 1 ? NULL : &lain); periksa("zero salah");
	DUA kbase_hwcnt_dump_buffer_zero_non_enabled_[w](k == 0 ? NULL : &d[w], k == 1 ? NULL : &lain); periksa("zero_ne salah");
	isi(); DUA kbase_hwcnt_dump_buffer_zero_strict_[w](rnd() & 15 ? &d[w] : &d[w]); periksa("zero_strict");
	DUA kbase_hwcnt_dump_buffer_zero_strict_[w](NULL); periksa("zero_strict null");
}

static void gpu(void)
{
	struct kbase_hwcnt_physical_enable_map p[2]; memset(p, 0x5a, sizeof(p));
	isi(); DUA kbase_hwcnt_gpu_enable_map_to_physical_[w](&p[w], &em[w]);
	SAMA("to_physical", !memcmp(&p[0], &p[1], sizeof(p[0])));
	p[0].fe_bm = rnd(); p[0].shader_bm = rnd(); p[0].tiler_bm = rnd(); p[0].mmu_l2_bm = rnd();
	DUA kbase_hwcnt_gpu_enable_map_from_physical_[w](&em[w], &p[0]); periksa("from_physical");
	isi(); DUA kbase_hwcnt_gpu_patch_dump_headers_[w](&d[w], &em[w]); periksa("patch_headers");
	DUA { kbase_hwcnt_gpu_enable_map_to_physical_[w](NULL, &em[w]); kbase_hwcnt_gpu_enable_map_from_physical_[w](&em[w], NULL);
	      kbase_hwcnt_gpu_patch_dump_headers_[w](NULL, &em[w]); } periksa("gpu null");
	for (int k = 0; k < 3; k++) {
		struct kbase_hwcnt_curr_config c = { rnd() % 6, rnd() }; u64 core = rnd(); bool acc = rnd() & 1; int r[2]; unsigned long wr = n_warn[0];
		isi(); DUA r[w] = kbase_hwcnt_jm_dump_get_[w](&d[w], src[w].dump_buf, &em[w], core, &c, acc);
		/* C memberi amaran dua kali bagi kumpulan bukan V5, Rust sekali */
		SAMA("jm_dump_get WARN", (n_warn[0] == wr) == (n_warn[1] == wr)); n_warn[1] = n_warn[0];
		SAMA("jm_dump_get ret", r[0] == r[1]); periksa("jm_dump_get");
		DUA r[w] = kbase_hwcnt_jm_dump_get_[w](&d[w], k ? src[w].dump_buf : NULL, k == 1 ? NULL : k == 2 ? &em[!w] : &em[w], core, &c, acc);
		SAMA("jm_dump_get salah", r[0] == r[1] && r[0] == -EINVAL); periksa("jm_dump_get salah");
	}
	/* 128 -> 64 nilai; C asal membaca kumpulan pertama walaupun tiada satu pun */
	if (!md[0]->grp_cnt) return;
	const MD *n[2] = { (void *)1, (void *)1 }; int r[2];
	if (!(rnd() & 7)) gagal_pada = n_alloc[0]; /* ingatan habis */
	DUA r[w] = kbase_hwcnt_gpu_metadata_create_truncate_64_[w](&n[w], md[w]);
	gagal_pada = -1;
	SAMA("truncate ret", r[0] == r[1]);
	if (r[0] || !n[0]) { SAMA("truncate out", n[0] == n[1]); return; }
	banding_md(n[0], n[1]);
	DB t[2]; EM te[2]; size_t tb = n[0]->dump_buf_bytes, tm = n[0]->enable_map_bytes;
	DUA { if (kbase_hwcnt_dump_buffer_alloc_[w](n[w], &t[w]) || kbase_hwcnt_enable_map_alloc_[w](n[w], &te[w])) abort(); }
	for (size_t i = 0; i < tm / 8; i++) te[0].hwcnt_enable_map[i] = te[1].hwcnt_enable_map[i] = rnd();
	te[0].clk_enable_map = te[1].clk_enable_map = rnd(); isi();
	DUA kbase_hwcnt_dump_buffer_copy_strict_narrow_[w](&t[w], &src[w], &te[w]);
	SAMA("narrow", !memcmp(t[0].dump_buf, t[1].dump_buf, tb) && !memcmp(t[0].clk_cnt_buf, t[1].clk_cnt_buf, nc));
	DUA { kbase_hwcnt_dump_buffer_copy_strict_narrow_[w](&src[w], &t[w], &te[w]); kbase_hwcnt_dump_buffer_copy_strict_narrow_[w](&d[w], &src[w], &em[w]);
	      kbase_hwcnt_dump_buffer_copy_strict_narrow_[w](&t[w], NULL, &te[w]); }
	periksa("narrow salah");
	DUA { kbase_hwcnt_dump_buffer_free_[w](&t[w]); kbase_hwcnt_enable_map_free_[w](&te[w]); kbase_hwcnt_metadata_destroy_[w](n[w]); }
}

static void pusingan(void)
{
	/* fungsi backend GPU menulis pengepala setiap blok, jadi ia tidak menyokong blok < 4 nilai */
	bool kecil = false;
	int r[2]; bool jm = rnd() & 1; n_alloc[0] = n_alloc[1] = 0; gagal_pada = rnd() & 7 ? -1 : (long)(rnd() % 6);
	md[0] = md[1] = NULL;
	if (jm) {
		struct kbase_hwcnt_gpu_info i = { rnd() % 5, rnd() >> (rnd() & 63), rnd() % 5, rnd() & 1 ? 64 : 128 };
		if (rnd() & 1) i.core_mask &= 0xff;
		int set = rnd() % 3; size_t b[2] = { 7, 7 };
		DUA r[w] = kbase_hwcnt_jm_metadata_create_[w](&i, set, &md[w], &b[w]);
		SAMA("jm saiz", b[0] == b[1]);
	} else {
		struct kbase_hwcnt_block_description bl[4][5]; struct kbase_hwcnt_group_description g[4];
		struct kbase_hwcnt_description de = { rnd() % 4, g, rnd(), rnd() & 15 ? rnd() % 9 : 60 + rnd() % 10 };
		bool v5 = rnd() & 1; kecil = rnd() & 1;
		for (int i = 0; i < 4; i++) {
			g[i] = (struct kbase_hwcnt_group_description){ v5 ? 0 : rnd() & 1, rnd() % 6, bl[i] };
			for (int j = 0; j < 5; j++) bl[i][j] = (struct kbase_hwcnt_block_description){ rnd() % 12, rnd() % 4, kecil ? rnd() % 9 : 4 + rnd() % 5, rnd() % 200 };
		}
		DUA r[w] = kbase_hwcnt_metadata_create_[w](&de, &md[w]);
	}
	SAMA("create ret", r[0] == r[1] && !md[0] == !md[1] && n_warn[0] == n_warn[1]);
	if (r[0]) return;
	banding_md(md[0], md[1]);
	nb = md[0]->dump_buf_bytes; nm = md[0]->enable_map_bytes; nc = md[0]->clk_cnt * 8;
	/* peruntukan, termasuk kegagalan ingatan */
	EM e0[2]; DB d0[2], s0[2]; DA ar[2]; int k[4][2]; size_t n = 1 + rnd() % 4; memset(ar, 0, sizeof(ar));
	DUA { k[0][w] = kbase_hwcnt_enable_map_alloc_[w](md[w], &e0[w]); k[1][w] = kbase_hwcnt_dump_buffer_alloc_[w](md[w], &d0[w]);
	      k[2][w] = kbase_hwcnt_dump_buffer_alloc_[w](md[w], &s0[w]); k[3][w] = kbase_hwcnt_dump_buffer_array_alloc_[w](md[w], n, &ar[w]); }
	for (int i = 0; i < 4; i++) SAMA("alloc ret", k[i][0] == k[i][1]);
	SAMA("alloc baki", n_live[0] == n_live[1] && n_alloc[0] == n_alloc[1]);
	if (!k[3][0]) {
		SAMA("array", ar[0].page_order == ar[1].page_order && ar[0].buf_cnt == ar[1].buf_cnt);
		for (size_t i = 0; i < n; i++) SAMA("array buf",
			(unsigned long)ar[0].bufs[i].dump_buf - ar[0].page_addr == (unsigned long)ar[1].bufs[i].dump_buf - ar[1].page_addr &&
			(unsigned long)ar[0].bufs[i].clk_cnt_buf - ar[0].page_addr == (unsigned long)ar[1].bufs[i].clk_cnt_buf - ar[1].page_addr &&
			ar[1].bufs[i].metadata == md[1]);
		DUA kbase_hwcnt_dump_buffer_array_free_[w](&ar[w]);
		SAMA("array free", !memcmp(&ar[0], &ar[1], sizeof(DA)));
	}
	if (!k[0][0] && !k[1][0] && !k[2][0]) {
		gagal_pada = -1; DUA { em[w] = e0[w]; d[w] = d0[w]; src[w] = s0[w]; }
		umum(); if (!kecil) gpu();
	}
	DUA { if (!k[0][w]) kbase_hwcnt_enable_map_free_[w](&e0[w]); if (!k[1][w]) kbase_hwcnt_dump_buffer_free_[w](&d0[w]);
	      if (!k[2][w]) kbase_hwcnt_dump_buffer_free_[w](&s0[w]);
	      (jm ? kbase_hwcnt_jm_metadata_destroy_ : kbase_hwcnt_metadata_destroy_)[w](md[w]); }
	if (!k[1][0]) SAMA("free", !memcmp(&d0[0], &d0[1], sizeof(DB)));
}

static double ns(void) { struct timespec t; clock_gettime(CLOCK_MONOTONIC, &t); return t.tv_sec * 1e9 + t.tv_nsec; }
static int cmp(const void *a, const void *b) { double x = *(double *)a - *(double *)b; return (x > 0) - (x < 0); }
static void ukur(void) /* G52 MC2: 1 L2, 2 teras, 64 nilai */
{
	struct kbase_hwcnt_gpu_info i = { 1, 3, 1, 64 }; size_t b; struct kbase_hwcnt_curr_config c = { 1, 3 };
	DUA { kbase_hwcnt_jm_metadata_create_[w](&i, 0, &md[w], &b); kbase_hwcnt_enable_map_alloc_[w](md[w], &em[w]);
	      kbase_hwcnt_dump_buffer_alloc_[w](md[w], &d[w]); kbase_hwcnt_dump_buffer_alloc_[w](md[w], &src[w]); }
	nb = md[0]->dump_buf_bytes; nm = md[0]->enable_map_bytes; nc = 8; isi(); DUA memset(em[w].hwcnt_enable_map, 255, nm);
	static const char *nm_[] = { "baca dump GPU", "kumpul", "salin strict", "peta ke GPU" };
	for (int k = 0; k < 4; k++) {
		double t[2][21];
		for (int j = 0; j < 21; j++) for (int x = 0; x < 2; x++) {
			int w = x ^ (j & 1); struct kbase_hwcnt_physical_enable_map p; double t0 = ns();
			for (int q = 0; q < 20000; q++) switch (k) {
			case 0: kbase_hwcnt_jm_dump_get_[w](&d[w], src[w].dump_buf, &em[w], 3, &c, false); break;
			case 1: kbase_hwcnt_dump_buffer_accumulate_[w](&d[w], &src[w], &em[w]); break;
			case 2: kbase_hwcnt_dump_buffer_copy_strict_[w](&d[w], &src[w], &em[w]); break;
			case 3: kbase_hwcnt_gpu_enable_map_to_physical_[w](&p, &em[w]); break; }
			t[w][j] = (ns() - t0) / 20000;
		}
		DUA qsort(t[w], 21, sizeof(double), cmp);
		printf("%-14s C %7.1f ns  Rust %7.1f ns  (%+.0f%%)\n", nm_[k], t[0][10], t[1][10], (t[1][10] / t[0][10] - 1) * 100);
	}
}

int main(int c, char **v)
{
	long n = c > 1 ? atol(v[1]) : 100000;
	for (it = 0; it < n; it++) pusingan();
	DUA { enum kbase_hwcnt_physical_set p; for (int i = 0; i < 3; i++) { kbase_hwcnt_gpu_set_to_physical_[w](&p, i); SAMA("set", (int)p == i); } }
	SAMA("ingatan bocor", !n_live[0] && !n_live[1]);
	printf("sama: %ld pusingan, %lu perbandingan, 0 beza, WARN C=%lu Rust=%lu, tiada ingatan bocor\n", n, n_cmp, n_warn[0], n_warn[1]);
	if (c > 2) ukur();
}
