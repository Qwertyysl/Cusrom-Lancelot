// SPDX-License-Identifier: GPL-2.0
/* Bandingkan cusrom_mali.rs dengan kod C asal kbase r32p1. Fungsi C di bawah disalin tanpa ubah
 * daripada driver Arm (GPL-2.0); hanya jenis dan makro kernel di atasnya ditulis untuk ujian ini.
 * Bina dan jalankan: kernel/tests/mali-parity.sh */
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <stdbool.h>
#include <time.h>
#include <errno.h>
typedef uint64_t u64; typedef uint32_t u32; typedef int64_t s64; typedef uint64_t phys_addr_t;
#define PAGE_SHIFT 12
#define PAGE_MASK (~0xfffULL)
#define KBASE_LOCK_REGION_MAX_SIZE_LOG2 (48)
#define KBASE_LOCK_REGION_MIN_SIZE_LOG2 (15)
#define MAX(a, b) ((a) > (b) ? (a) : (b))
#define fls64(x) ((x) ? 64 - __builtin_clzll(x) : 0)
#define WRITE_ONCE(x, v) (*(volatile __typeof__(x) *)&(x) = (v))
#define WARN_ON_ONCE(x) ((void)(x))
#define lockdep_assert_held(x) ((void)(x))
#define NSEC_PER_SEC 1000000000L
#define div_s64(a, b) ((s64)(a) / (int32_t)(b))
#define MIDGARD_MMU_BOTTOMLEVEL 3
#define KBASE_MMU_PAGE_ENTRIES 512
#define KBASE_REG_GPU_WR (1ul << 2)
#define KBASE_REG_GPU_NX (1ul << 3)
#define KBASE_REG_SHARE_IN (1ul << 9)
#define KBASE_REG_SHARE_BOTH (1ul << 10)
#define KBASE_REG_GPU_RD (1ul << 13)
#define KBASE_REG_MEMATTR_VALUE(x) (((x) & (7ul << 16)) >> 16)
#define SHARE_BOTH_BITS (2ULL << 8)
#define SHARE_INNER_BITS (3ULL << 8)
struct tagged_addr { phys_addr_t tagged_addr; };
#define as_phys_addr_t(t) ((t).tagged_addr & PAGE_MASK)
struct kbase_ccswe { int access; u64 timestamp_ns, cycles_elapsed; u32 gpu_freq, prev_gpu_freq; };

/* ---- kod C asal ---- */
#define ENTRY_TYPE_MASK     3ULL
/* For valid ATEs bit 1 = ((level == 3) ? 1 : 0).
 * Valid ATE entries at level 3 are flagged with the value 3.
 * Valid ATE entries at level 0-2 are flagged with the value 1.
 */
#define ENTRY_IS_ATE_L3		3ULL
#define ENTRY_IS_ATE_L02	1ULL
#define ENTRY_IS_INVAL		2ULL
#define ENTRY_IS_PTE		3ULL

#define ENTRY_ATTR_BITS (7ULL << 2)	/* bits 4:2 */
#define ENTRY_ACCESS_RW (1ULL << 6)     /* bits 6:7 */
#define ENTRY_ACCESS_RO (3ULL << 6)
#define ENTRY_SHARE_BITS (3ULL << 8)	/* bits 9:8 */
#define ENTRY_ACCESS_BIT (1ULL << 10)
#define ENTRY_NX_BIT (1ULL << 54)

#define UNUSED_BIT_POSITION_IN_PAGE_DESCRIPTOR (55)
#define VALID_ENTRY_MASK ((u64)0xF << UNUSED_BIT_POSITION_IN_PAGE_DESCRIPTOR)

/* Helper Function to perform assignment of page table entries, to
 * ensure the use of strd, which is required on LPAE systems.
 */
static inline void page_table_entry_set(u64 *pte, u64 phy)
{
	WRITE_ONCE(*pte, phy);
}

static phys_addr_t pte_to_phy_addr(u64 entry)
{
	if (!(entry & 1))
		return 0;

	entry &= ~VALID_ENTRY_MASK;
	return entry & ~0xFFF;
}

static int ate_is_valid(u64 ate, int const level)
{
	if (level == MIDGARD_MMU_BOTTOMLEVEL)
		return ((ate & ENTRY_TYPE_MASK) == ENTRY_IS_ATE_L3);
	else
		return ((ate & ENTRY_TYPE_MASK) == ENTRY_IS_ATE_L02);
}

static int pte_is_valid(u64 pte, int const level)
{
	/* PTEs cannot exist at the bottom level */
	if (level == MIDGARD_MMU_BOTTOMLEVEL)
		return false;
	return ((pte & ENTRY_TYPE_MASK) == ENTRY_IS_PTE);
}

/*
 * Map KBASE_REG flags to MMU flags
 */
static u64 get_mmu_flags(unsigned long flags)
{
	u64 mmu_flags;

	/* store mem_attr index as 4:2 (macro called ensures 3 bits already) */
	mmu_flags = KBASE_REG_MEMATTR_VALUE(flags) << 2;

	/* Set access flags - note that AArch64 stage 1 does not support
	 * write-only access, so we use read/write instead
	 */
	if (flags & KBASE_REG_GPU_WR)
		mmu_flags |= ENTRY_ACCESS_RW;
	else if (flags & KBASE_REG_GPU_RD)
		mmu_flags |= ENTRY_ACCESS_RO;

	/* nx if requested */
	mmu_flags |= (flags & KBASE_REG_GPU_NX) ? ENTRY_NX_BIT : 0;

	if (flags & KBASE_REG_SHARE_BOTH) {
		/* inner and outer shareable */
		mmu_flags |= SHARE_BOTH_BITS;
	} else if (flags & KBASE_REG_SHARE_IN) {
		/* inner shareable coherency */
		mmu_flags |= SHARE_INNER_BITS;
	}

	return mmu_flags;
}

static void entry_set_ate(u64 *entry,
		struct tagged_addr phy,
		unsigned long flags,
		int const level)
{
	if (level == MIDGARD_MMU_BOTTOMLEVEL)
		page_table_entry_set(entry, as_phys_addr_t(phy) |
				get_mmu_flags(flags) |
				ENTRY_ACCESS_BIT | ENTRY_IS_ATE_L3);
	else
		page_table_entry_set(entry, as_phys_addr_t(phy) |
				get_mmu_flags(flags) |
				ENTRY_ACCESS_BIT | ENTRY_IS_ATE_L02);
}

static unsigned int get_num_valid_entries(u64 *pgd)
{
	register unsigned int num_of_valid_entries;

	num_of_valid_entries =
		(unsigned int)((pgd[2] & VALID_ENTRY_MASK) >>
			       (UNUSED_BIT_POSITION_IN_PAGE_DESCRIPTOR - 8));
	num_of_valid_entries |=
		(unsigned int)((pgd[1] & VALID_ENTRY_MASK) >>
			       (UNUSED_BIT_POSITION_IN_PAGE_DESCRIPTOR - 4));
	num_of_valid_entries |=
		(unsigned int)((pgd[0] & VALID_ENTRY_MASK) >>
			       (UNUSED_BIT_POSITION_IN_PAGE_DESCRIPTOR));

	return num_of_valid_entries;
}

static void set_num_valid_entries(u64 *pgd, unsigned int num_of_valid_entries)
{
	WARN_ON_ONCE(num_of_valid_entries > KBASE_MMU_PAGE_ENTRIES);

	pgd[0] &= ~VALID_ENTRY_MASK;
	pgd[0] |= ((u64)(num_of_valid_entries & 0xF)
		   << UNUSED_BIT_POSITION_IN_PAGE_DESCRIPTOR);

	pgd[1] &= ~VALID_ENTRY_MASK;
	pgd[1] |= ((u64)((num_of_valid_entries >> 4) & 0xF)
		   << UNUSED_BIT_POSITION_IN_PAGE_DESCRIPTOR);

	pgd[2] &= ~VALID_ENTRY_MASK;
	pgd[2] |= ((u64)((num_of_valid_entries >> 8) & 0xF)
		   << UNUSED_BIT_POSITION_IN_PAGE_DESCRIPTOR);
}

static void entry_set_pte(u64 *pgd, u64 vpfn, phys_addr_t phy)
{
	unsigned int nr_entries = get_num_valid_entries(pgd);

	page_table_entry_set(&pgd[vpfn], (phy & PAGE_MASK) | ENTRY_ACCESS_BIT |
						 ENTRY_IS_PTE);

	set_num_valid_entries(pgd, nr_entries + 1);
}

static void entries_invalidate(u64 *entry, u32 count)
{
	u32 i;

	for (i = 0; i < count; i++)
		page_table_entry_set(entry + i, ENTRY_IS_INVAL);
}

static int lock_region(u64 pfn, u32 num_pages, u64 *lockaddr)
{
	const u64 lockaddr_base = pfn << PAGE_SHIFT;
	const u64 lockaddr_end = ((pfn + num_pages) << PAGE_SHIFT) - 1;
	u64 lockaddr_size_log2;

	if (num_pages == 0)
		return -EINVAL;

	/* The MMU lock region is a self-aligned region whose size
	 * is a power of 2 and that contains both start and end
	 * of the address range determined by pfn and num_pages.
	 * The size of the MMU lock region can be defined as the
	 * largest divisor that yields the same result when both
	 * start and end addresses are divided by it.
	 *
	 * For instance: pfn=0x4F000 num_pages=2 describe the
	 * address range between 0x4F000 and 0x50FFF. It is only
	 * 2 memory pages. However there isn't a single lock region
	 * of 8 kB that encompasses both addresses because 0x4F000
	 * would fall into the [0x4E000, 0x4FFFF] region while
	 * 0x50000 would fall into the [0x50000, 0x51FFF] region.
	 * The minimum lock region size that includes the entire
	 * address range is 128 kB, and the region would be
	 * [0x40000, 0x5FFFF].
	 *
	 * The region size can be found by comparing the desired
	 * start and end addresses and finding the highest bit
	 * that differs. The smallest naturally aligned region
	 * must include this bit change, hence the desired region
	 * starts with this bit (and subsequent bits) set to 0
	 * and ends with the bit (and subsequent bits) set to 1.
	 *
	 * In the example above: 0x4F000 ^ 0x50FFF = 0x1FFFF
	 * therefore the highest bit that differs is bit #16
	 * and the region size (as a logarithm) is 16 + 1 = 17, i.e. 128 kB.
	 */
	lockaddr_size_log2 = fls64(lockaddr_base ^ lockaddr_end);

	/* Cap the size against minimum and maximum values allowed. */
	if (lockaddr_size_log2 > KBASE_LOCK_REGION_MAX_SIZE_LOG2)
		return -EINVAL;

	lockaddr_size_log2 =
		MAX(lockaddr_size_log2, KBASE_LOCK_REGION_MIN_SIZE_LOG2);

	/* Represent the result in a way that is compatible with HW spec.
	 *
	 * Upper bits are used for the base address, whose lower bits
	 * are cleared to avoid confusion because they are going to be ignored
	 * by the MMU anyway, since lock regions shall be aligned with
	 * a multiple of their size and cannot start from any address.
	 *
	 * Lower bits are used for the size, which is represented as
	 * logarithm minus one of the actual size.
	 */
	*lockaddr = lockaddr_base & ~((1ull << lockaddr_size_log2) - 1);
	*lockaddr |= lockaddr_size_log2 - 1;

	return 0;
}

static u64 kbasep_ccswe_cycle_at_no_lock(
	struct kbase_ccswe *self, u64 timestamp_ns)
{
	s64 diff_s, diff_ns;
	u32 gpu_freq;

	lockdep_assert_held(&self->access);

	diff_ns = timestamp_ns - self->timestamp_ns;
	gpu_freq = diff_ns > 0 ? self->gpu_freq : self->prev_gpu_freq;

	diff_s = div_s64(diff_ns, NSEC_PER_SEC);
	diff_ns -= diff_s * NSEC_PER_SEC;

	return self->cycles_elapsed + diff_s * gpu_freq
		+ div_s64(diff_ns * gpu_freq, NSEC_PER_SEC);
}
/* ---- tamat kod C asal ---- */

u64 cusrom_mali_cycles(u64, u64, u64, u32, u32);
int cusrom_mali_lock_region(u64, u32, u64 *);
u64 cusrom_mali_pte_to_phys(u64);
int cusrom_mali_ate_is_valid(u64, int);
int cusrom_mali_pte_is_valid(u64, int);
u64 cusrom_mali_ate(u64, u64, int);
u32 cusrom_mali_count(const u64 *);
void cusrom_mali_set_count(u64 *, u32);
u32 cusrom_mali_set_pte(u64 *, u64, u64);
void cusrom_mali_invalidate(u64 *, u32);

/* dipakai oleh cusrom_mali_hwcnt.rs dalam objek yang sama; diuji oleh mali-hwcnt.c */
void cusrom_mali_warn(u32 l) { abort(); }
void *cusrom_mali_alloc(size_t n, bool z) { abort(); }
void cusrom_mali_free(const void *p) { abort(); }
unsigned long cusrom_mali_alloc_pages(size_t n, unsigned int *o) { abort(); }
void cusrom_mali_free_pages(unsigned long a, unsigned int o) { abort(); }

/* pembalut yang sama seperti dalam kernel */
static void r_set_ate(u64 *e, struct tagged_addr p, unsigned long f, int l)
{ page_table_entry_set(e, cusrom_mali_ate(as_phys_addr_t(p), f, l)); }
static unsigned int r_count(u64 *p) { return cusrom_mali_count(p); }
static void r_set_pte(u64 *p, u64 i, phys_addr_t a) { WARN_ON_ONCE(cusrom_mali_set_pte(p, i, a) > 512); }
static void r_inval(u64 *e, u32 n) { cusrom_mali_invalidate(e, n); }

static u64 s = 0x9e3779b97f4a7c15ULL;
static u64 rnd(void) { s ^= s << 13; s ^= s >> 7; s ^= s << 17; return s; }
/* nombor rawak dengan panjang bit rawak, supaya nilai kecil dan tepi turut kena */
static u64 r(void) { u64 v = rnd() >> (rnd() & 63); return (rnd() & 7) ? v : v & (v + 1); }

static unsigned long n_cmp;
#define SAMA(nama, a, b) do { u64 x_ = (u64)(a), y_ = (u64)(b); n_cmp++; if (x_ != y_) { \
	printf("BEZA %s: C=%llx Rust=%llx (pusingan %ld)\n", nama, (unsigned long long)x_, \
	(unsigned long long)y_, i); return 1; } } while (0)

static int banding(long n)
{
	static u64 a[512], b[512];
	for (long i = 0; i < n; i++) {
		u64 v = r(), pfn = r() & ((1ULL << 52) - 1), la = 7, lb = 7;
		/* had yang dipakai driver ialah u32; 0 dan saiz besar turut diuji */
		u32 np = (rnd() & 15) ? (u32)r() : 0;
		int lvl = rnd() & 3;
		if (i < 4096) { pfn = i >> 3; np = i & 7; }
		SAMA("lock ret", lock_region(pfn, np, &la), cusrom_mali_lock_region(pfn, np, &lb));
		SAMA("lock addr", la, lb);
		SAMA("pte_to_phy", pte_to_phy_addr(v), cusrom_mali_pte_to_phys(v));
		SAMA("ate_valid", ate_is_valid(v, lvl), cusrom_mali_ate_is_valid(v, lvl));
		SAMA("pte_valid", pte_is_valid(v, lvl), cusrom_mali_pte_is_valid(v, lvl));
		struct tagged_addr t = { r() };
		u64 f = rnd() & 0xfffffff, ea, eb;
		entry_set_ate(&ea, t, f, lvl); r_set_ate(&eb, t, f, lvl);
		SAMA("ate", ea, eb);
		struct kbase_ccswe c = { 0, r(), r(), (u32)r(), (u32)r() };
		u64 now = (rnd() & 1) ? c.timestamp_ns + r() : c.timestamp_ns - (r() >> 8);
		/* melebihi ini darab s64 dalam C asal melimpah (tidak ditakrif) */
		s64 d = (s64)(now - c.timestamp_ns);
		if (d > -(1LL << 60) && d < (1LL << 60))
			SAMA("kitaran", kbasep_ccswe_cycle_at_no_lock(&c, now),
			     cusrom_mali_cycles(now, c.timestamp_ns, c.cycles_elapsed, c.gpu_freq, c.prev_gpu_freq));
		if (i % 64 == 0) {
			for (int k = 0; k < 512; k++) a[k] = b[k] = r();
			for (int k = 0; k < 24; k++) {
				u32 m = rnd() % 513, o = rnd() % (513 - m); u64 ix = rnd() % 512, p = r();
				if (rnd() & 1) ix &= 3;
				SAMA("count", get_num_valid_entries(a), r_count(b));
				switch (rnd() % 3) {
				case 0: entry_set_pte(a, ix, p); r_set_pte(b, ix, p); break;
				case 1: set_num_valid_entries(a, (u32)p); cusrom_mali_set_count(b, (u32)p); break;
				case 2: entries_invalidate(a + o, m); r_inval(b + o, m); break;
				}
				SAMA("jadual", memcmp(a, b, sizeof(a)), 0);
			}
		}
	}
	return 0;
}

/* jadual fungsi seperti struct kbase_mmu_mode; volatile supaya panggilan kekal tidak langsung */
struct ops {
	void (*ate)(u64 *, struct tagged_addr, unsigned long, int);
	void (*pte)(u64 *, u64, phys_addr_t);
	void (*inval)(u64 *, u32);
	unsigned int (*count)(u64 *);
	int (*lock)(u64, u32, u64 *);
};
static const struct ops ops_c = { entry_set_ate, entry_set_pte, entries_invalidate, get_num_valid_entries, lock_region };
static const struct ops ops_r = { r_set_ate, r_set_pte, r_inval, r_count, cusrom_mali_lock_region };

static double ns(void) { struct timespec t; clock_gettime(CLOCK_MONOTONIC, &t); return t.tv_sec * 1e9 + t.tv_nsec; }

static double ukur(const struct ops *volatile *op, int kes, long n)
{
	static u64 pg[512]; static volatile u64 sink; u64 la = 0;
	double t = ns();
	for (long i = 0; i < n; i++) {
		struct tagged_addr p = { (u64)i << 12 };
		switch (kes) {
		case 0: (*op)->ate(&pg[i & 511], p, 0x1600cUL, 3); break;
		case 1: (*op)->pte(pg, i & 511, (u64)i << 12); break;
		case 2: (*op)->inval(pg, 512); break;
		case 3: sink += (*op)->count(pg); break;
		case 4: (*op)->lock(i, (i & 1023) + 1, &la); sink += la; break;
		}
	}
	return (ns() - t) / n;
}

static int cmp(const void *a, const void *b) { double d = *(double *)a - *(double *)b; return (d > 0) - (d < 0); }

int main(int c, char **v)
{
	long n = c > 1 ? atol(v[1]) : 2000000;
	if (banding(n)) return 1;
	printf("sama: %lu perbandingan C lawan Rust, 0 beza\n", n_cmp);
	if (c > 2) {
		static const char *nm[] = { "petakan 1 halaman", "sambung jadual", "kosongkan 512 entri", "kira entri", "kunci kawasan" };
		const struct ops *volatile o;
		for (int k = 0; k < 5; k++) {
			double t[2][21]; long m = k == 2 ? 20000 : 2000000;
			for (int j = 0; j < 21; j++) for (int w = 0; w < 2; w++) { /* berselang-seli */
				int x = w ^ (j & 1); o = x ? &ops_r : &ops_c; t[x][j] = ukur(&o, k, m); }
			for (int w = 0; w < 2; w++) qsort(t[w], 21, sizeof(double), cmp);
			printf("%-20s C %7.2f ns  Rust %7.2f ns  (%+.0f%%)\n", nm[k], t[0][10], t[1][10], (t[1][10] / t[0][10] - 1) * 100);
		}
	}
	return 0;
}
