// SPDX-License-Identifier: GPL-2.0
/*
 * init of the QEMU test: drives /dev/mali0 and prints every result as "T: ...".
 * The lines must be the same for the C and the Rust driver. "I: ..." lines are
 * timing dependent and only informative.
 */
#define _GNU_SOURCE
#include <errno.h>
#include <fcntl.h>
#include <poll.h>
#include <sched.h>
#include <signal.h>
#include <setjmp.h>
#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <dirent.h>
#include <pthread.h>
#include <sys/ioctl.h>
#include <sys/mman.h>
#include <sys/mount.h>
#include <sys/reboot.h>
#include <sys/stat.h>
#include <sys/sysmacros.h>
#include <sys/wait.h>
#include <time.h>
#include <unistd.h>
#include <linux/types.h>
#include <stddef.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdint.h>
typedef __u32 u32;
#include <mali_kbase_ioctl.h>
#include <mali_base_kernel.h>
#include <mali_kbase_hwcnt_reader.h>

typedef __u64 u64;
static int kmsg = -1;
static void out(const char *f, ...)
{
	char b[900]; va_list a; int n;

	va_start(a, f); n = vsnprintf(b, sizeof(b), f, a); va_end(a);
	if (n > (int)sizeof(b) - 1) n = sizeof(b) - 1;
	if (write(kmsg, b, n) < 0) {}
}
#define T(f, ...) out("T: " f "\n", ##__VA_ARGS__)
#define I(f, ...) out("I: " f "\n", ##__VA_ARGS__)
static u64 hash(const void *p, size_t n)
{
	u64 h = 0xcbf29ce484222325ULL; const unsigned char *c = p;

	while (n--) h = (h ^ *c++) * 0x100000001b3ULL;
	return h;
}
static u64 now(void) { struct timespec t; clock_gettime(CLOCK_MONOTONIC, &t); return t.tv_sec * 1000ULL + t.tv_nsec / 1000000; }
static int io(int fd, unsigned long c, void *a) { int r = ioctl(fd, c, a); return r < 0 ? -errno : r; }

/* read that reports SIGBUS/SIGSEGV instead of dying */
static sigjmp_buf lompat;
static void isyarat(int s) { siglongjmp(lompat, s); }
static u64 intai(u64 a)
{
	u64 v; int s = sigsetjmp(lompat, 1);

	if (s) return 0xdead0000 + s;
	signal(SIGBUS, isyarat); signal(SIGSEGV, isyarat); v = *(volatile u64 *)a;
	signal(SIGBUS, SIG_DFL); signal(SIGSEGV, SIG_DFL); return v;
}

#define RW (BASE_MEM_PROT_CPU_RD | BASE_MEM_PROT_CPU_WR | BASE_MEM_PROT_GPU_RD | BASE_MEM_PROT_GPU_WR)
#define PG 4096UL

static int buka(void)
{
	struct kbase_ioctl_version_check v = { 11, 31 };
	struct kbase_ioctl_set_flags f = { 0 };
	int fd = open("/dev/mali0", O_RDWR | O_CLOEXEC), a, b;

	if (fd < 0) return -errno;
	a = io(fd, KBASE_IOCTL_VERSION_CHECK, &v); b = io(fd, KBASE_IOCTL_SET_FLAGS, &f);
	if (a || b) { out("T: open failed %d %d\n", a, b); close(fd); return -1; }
	return fd;
}
/* allocate and map; same VA for 64-bit processes */
static void ingat(u64 g, u64 n);
static void *mem(int fd, u64 va, u64 com, u64 ext, u64 fl, u64 *gpu, int *err)
{
	union kbase_ioctl_mem_alloc a = { .in = { va, com, ext, fl } };
	int r = io(fd, KBASE_IOCTL_MEM_ALLOC, &a); void *p;

	if (err) *err = r;
	if (r) return NULL;
	if (a.out.flags & (BASE_MEM_NEED_MMAP | BASE_MEM_SAME_VA)) {
		int prot = (fl & BASE_MEM_PROT_CPU_RD ? PROT_READ : 0) | (fl & BASE_MEM_PROT_CPU_WR ? PROT_WRITE : 0);

		p = mmap(NULL, va * PG, prot, MAP_SHARED, fd, a.out.gpu_va);
		if (p == MAP_FAILED) { if (err) *err = -errno; return NULL; }
		*gpu = (u64)(uintptr_t)p; ingat(*gpu, va); return p;
	}
	*gpu = a.out.gpu_va;
	return NULL;
}
/* SAME_VA memory is freed by unmapping it; the ioctl must refuse it */
static struct { u64 g, n; } peta[256];
static void ingat(u64 g, u64 n) { int i; for (i = 0; i < 256; i++) if (!peta[i].g) { peta[i].g = g; peta[i].n = n; return; } }
static int bebas(int fd, u64 g)
{
	struct kbase_ioctl_mem_free f = { g }; int r = io(fd, KBASE_IOCTL_MEM_FREE, &f), i;

	for (i = 0; i < 256; i++) if (g && peta[i].g == g) { peta[i].g = 0; if (r) return r * 1000 + (munmap((void *)g, peta[i].n * PG) ? -errno : 0); }
	return r;
}
static u64 tanya(int fd, u64 g, u64 q, int *e)
{
	union kbase_ioctl_mem_query m = { .in = { g, q } };

	*e = io(fd, KBASE_IOCTL_MEM_QUERY, &m); return *e ? 0 : m.out.value;
}
static void kerja_null(void *p, u32 us, u64 next)
{
	u32 *h = p; memset(h, 0, 64); h[4] = 1 | 1 << 1; h[6] = next; h[7] = next >> 32; h[8] = us;
}
static void kerja_tulis(void *p, u64 to, u64 v, u64 next)
{
	u32 *h = p; memset(h, 0, 64); h[4] = 1 | 2 << 1; h[6] = next; h[7] = next >> 32;
	h[8] = to; h[9] = to >> 32; h[10] = 7; h[12] = v; h[13] = v >> 32;
}
static int hantar(int fd, struct base_jd_atom *a, int n)
{
	struct kbase_ioctl_job_submit s = { (u64)(uintptr_t)a, n, sizeof(*a) };

	return io(fd, KBASE_IOCTL_JOB_SUBMIT, &s);
}
/* wait for n events; codes[atom] = event code */
static int tunggu(int fd, int n, u32 *codes, int ms)
{
	int got = 0; u64 t = now() + ms;

	while (got < n) {
		struct pollfd p = { fd, POLLIN, 0 }; struct base_jd_event_v2 e; int left = (int)(t - now());

		if (left <= 0 || poll(&p, 1, left) <= 0) break;
		if (read(fd, &e, sizeof(e)) != sizeof(e)) break;
		if (codes) codes[e.atom_number] = e.event_code;
		got++;
	}
	return got;
}
static struct base_jd_atom atom(int no, u64 jc, u32 req)
{
	struct base_jd_atom a; memset(&a, 0, sizeof(a)); a.atom_number = no; a.jc = jc; a.core_req = req; return a;
}
static void model(const char *w)
{
	char b[1200]; int f = open("/proc/cusrom_model", O_RDONLY), n = read(f, b, sizeof(b) - 1); char *s, *q;

	close(f); if (n < 0) return; b[n] = 0;
	for (s = strtok_r(b, "\n", &q); s; s = strtok_r(NULL, "\n", &q)) if (s[0] == 'a') T("%s %s", w, s); else I("%s %s", w, s);
}
static void baca(const char *p, int t)
{
	char b[3000]; int f = open(p, O_RDONLY), n; char *c;

	if (f < 0) { T("%s open %d", p, errno); return; }
	n = read(f, b, sizeof(b) - 1); close(f);
	if (n < 0) { T("%s read %d", p, errno); return; }
	b[n] = 0; for (c = b; *c; c++) if (*c == '\n') *c = '|';
	b[700] = 0;
	if (t) T("%s = %s", p, b); else I("%s = %s", p, b);
}
static int tulis(const char *p, const char *v)
{
	int f = open(p, O_WRONLY), n;

	if (f < 0) return -errno;
	n = write(f, v, strlen(v)); n = n < 0 ? -errno : n; close(f); return n;
}

static void uji_asas(void)
{
	int fd = buka(), n, i; struct kbase_ioctl_get_gpuprops g = { 0 }; char *b;
	struct kbase_ioctl_get_ddk_version d = { 0 }; char v[64] = ""; struct kbase_ioctl_get_context_id c = { 0 };
	struct kbase_ioctl_disjoint_query q = { 0 }; struct kbase_ioctl_version_check vc = { 11, 99 };
	struct kbase_ioctl_context_priority_check pc;

	T("open %d", fd >= 0); if (fd < 0) return;
	n = io(fd, KBASE_IOCTL_GET_GPUPROPS, &g); b = malloc(n > 0 ? n : 1); g.buffer = (u64)(uintptr_t)b; g.size = n;
	T("gpuprops %d %d", n, io(fd, KBASE_IOCTL_GET_GPUPROPS, &g));
	for (i = 0; i < n;) {	/* free memory at boot depends on the kernel's own size */
		u32 key = *(u32 *)(b + i), z = 1 << (key & 3);

		if (key >> 2 == KBASE_GPUPROP_GPU_AVAILABLE_MEMORY_SIZE) memset(b + i + 4, 0, z);
		i += 4 + z;
	}
	T("gpuprops hash %016llx", hash(b, n > 0 ? n : 0));
	for (i = 0; i < n;) {	/* key/size pairs, as text, so a difference can be found */
		char l[800]; int k = 0;

		while (i < n && k < 600) { u32 key = *(u32 *)(b + i), z = 1 << (key & 3); u64 x = 0; i += 4; memcpy(&x, b + i, z); i += z; k += sprintf(l + k, "%u:%llx ", key >> 2, x); }
		T("props %s", l);
	}
	T("ddk size %d", n = io(fd, KBASE_IOCTL_GET_DDK_VERSION, &d)); d.version_buffer = (u64)(uintptr_t)v; d.size = 64;
	n = io(fd, KBASE_IOCTL_GET_DDK_VERSION, &d); T("ddk %d %s", n, v);
	T("ctx id %d", io(fd, KBASE_IOCTL_GET_CONTEXT_ID, &c)); T("disjoint %d %u", io(fd, KBASE_IOCTL_DISJOINT_QUERY, &q), q.counter);
	T("version again %d %u.%u", io(fd, KBASE_IOCTL_VERSION_CHECK, &vc), vc.major, vc.minor);
	for (i = 0; i < 5; i++) { pc.priority = i; n = io(fd, KBASE_IOCTL_CONTEXT_PRIORITY_CHECK, &pc); T("priority %d -> %d %d", i, n, pc.priority); }
	T("bad ioctl %d", io(fd, _IO(0x80, 200), NULL));
	close(fd);
}

static void uji_mem(void)
{
	static const u64 F[] = { RW, RW | BASE_MEM_SAME_VA, RW | BASE_MEM_CACHED_CPU | BASE_MEM_SAME_VA, RW | BASE_MEM_COHERENT_LOCAL,
		RW | BASE_MEM_COHERENT_SYSTEM, RW | BASE_MEM_PROT_GPU_EX, BASE_MEM_PROT_CPU_RD | BASE_MEM_PROT_GPU_RD | BASE_MEM_PROT_GPU_EX,
		RW | BASE_MEM_GROW_ON_GPF, RW | BASE_MEM_TILER_ALIGN_TOP, RW | BASE_MEM_UNCACHED_GPU, 0, BASE_MEM_PROT_CPU_RD, ~0ULL,
		RW | BASE_MEM_PROTECTED, RW | BASE_MEM_KERNEL_SYNC, RW | BASE_MEM_FLAG_MAP_FIXED, BASE_MEM_PROT_GPU_RD | BASE_MEM_PROT_GPU_WR };
	int fd = buka(), e, i, j, k; u64 g; char *p;

	for (i = 0; i < (int)(sizeof(F) / 8); i++) for (j = 0; j < 4; j++) {
		static const u64 S[4][3] = { { 1, 1, 0 }, { 64, 7, 0 }, { 600, 520, 0 }, { 256, 3, 32 } }; u64 x[3];

		g = 0; p = mem(fd, S[j][0], S[j][1], S[j][2], F[i], &g, &e);
		for (k = 0; k < 3; k++) x[k] = e ? 0 : tanya(fd, g, k == 0 ? KBASE_MEM_QUERY_COMMIT_SIZE : k == 1 ? KBASE_MEM_QUERY_VA_SIZE : KBASE_MEM_QUERY_FLAGS, &(int){ 0 });
		T("alloc fl %llx sz %d -> %d va %llx commit %llu va %llu flags %llx", F[i], j, e, g, x[0], x[1], x[2]);
		if (!e && p && (F[i] & 3) == 3 && j == 1) { memset(p, 0x5a, 7 * PG); T("content %016llx", hash(p, 7 * PG)); }
		if (!e) T("free %d", bebas(fd, g));
	}
	T("double free %d", bebas(fd, 0x123456000)); T("free 0 %d", bebas(fd, 0));
	p = mem(fd, 512, 16, 0, RW | BASE_MEM_SAME_VA, &g, &e); T("commit base %d", e);
	for (i = 0; i < 12; i++) {
		static const u64 C[] = { 32, 17, 512, 1, 0, 300, 299, 513, 40, 40, 2, 100 }; struct kbase_ioctl_mem_commit c = { g, C[i] };

		e = io(fd, KBASE_IOCTL_MEM_COMMIT, &c); T("commit %llu -> %d now %llu", C[i], e, tanya(fd, g, KBASE_MEM_QUERY_COMMIT_SIZE, &k));
		if (!e && C[i]) { memset(p, i, C[i] * PG); T("fill %016llx", hash(p, C[i] * PG)); }
	}
	{	/* flags, sync, offsets */
		struct kbase_ioctl_mem_flags_change fc = { g, BASE_MEM_DONT_NEED, BASE_MEM_DONT_NEED }; struct kbase_ioctl_mem_sync s = { g, (u64)(uintptr_t)p, PG, 1 };
		union kbase_ioctl_mem_find_cpu_offset o = { .in = { g, (u64)(uintptr_t)p + 100, 50 } }; union kbase_ioctl_mem_find_gpu_start_and_offset s2 = { .in = { g + 3 * PG + 8, 16 } };

		T("dont need %d", io(fd, KBASE_IOCTL_MEM_FLAGS_CHANGE, &fc)); fc.flags = 0; T("need %d", io(fd, KBASE_IOCTL_MEM_FLAGS_CHANGE, &fc));
		fc.mask = 1; T("bad change %d", io(fd, KBASE_IOCTL_MEM_FLAGS_CHANGE, &fc));
		for (i = 0; i < 4; i++) { s.type = i; T("sync %d %d", i, io(fd, KBASE_IOCTL_MEM_SYNC, &s)); }
		e = io(fd, KBASE_IOCTL_MEM_FIND_CPU_OFFSET, &o); T("cpu offset %d %llx", e, o.out.offset);
		e = io(fd, KBASE_IOCTL_MEM_FIND_GPU_START_AND_OFFSET, &s2); T("gpu start %d %llx %llx", e, s2.out.start, s2.out.offset);
	}
	{	/* alias and import */
		u64 a; struct base_mem_aliasing_info ai[3] = { { { { 0 } }, 0, 4 }, { { { 0 } }, 2, 4 }, { { { 0 } }, 1, 1 } }; union kbase_ioctl_mem_alias al; char *q = mem(fd, 16, 16, 0, RW | BASE_MEM_COHERENT_LOCAL | BASE_MEM_SAME_VA, &a, &e);
		char *u = mmap(NULL, 20 * PG, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0); struct base_mem_import_user_buffer ub = { (u64)(uintptr_t)u, 9 * PG }; union kbase_ioctl_mem_import im;

		for (i = 0; i < 16; i++) *(u64 *)(q + i * PG) = 1000 + i;
		for (i = 0; i < 3; i++) memcpy(&ai[i].handle, &a, 8);
		al.in.flags = RW | BASE_MEM_COHERENT_LOCAL; al.in.stride = 8; al.in.nents = 3; al.in.aliasing_info = (u64)(uintptr_t)ai;
		e = io(fd, KBASE_IOCTL_MEM_ALIAS, &al); T("alias %d flags %llx va %llx pages %llu", e, al.out.flags, al.out.gpu_va, al.out.va_pages);
		if (!e) { u64 av = al.out.gpu_va; char *m = al.out.flags & BASE_MEM_NEED_MMAP ? mmap(NULL, al.out.va_pages * PG, PROT_READ, MAP_SHARED, fd, av) : NULL; T("alias map %d", m == MAP_FAILED ? errno : 0); if (m && m != MAP_FAILED) { av = (u64)(uintptr_t)m; ingat(av, al.out.va_pages); T("alias content %llx %llx", intai(av + PG), intai(av + 9 * PG)); } T("alias commit %llu free %d", tanya(fd, av, KBASE_MEM_QUERY_COMMIT_SIZE, &k), bebas(fd, av)); }
		for (i = 0; i < 20; i++) *(u64 *)(u + i * PG) = 7000 + i;
		for (j = 0; j < 4; j++) {
			static const u64 IF[4] = { RW, RW | BASE_MEM_IMPORT_SHARED, RW | BASE_MEM_COHERENT_SYSTEM, 0 }; memset(&im, 0, sizeof(im)); im.in.flags = IF[j]; im.in.phandle = (u64)(uintptr_t)&ub; im.in.type = BASE_MEM_IMPORT_TYPE_USER_BUFFER;
			e = io(fd, KBASE_IOCTL_MEM_IMPORT, &im); T("import %d -> %d flags %llx pages %llu", j, e, e ? 0 : im.out.flags, e ? 0 : im.out.va_pages);
			if (!e) { u64 iv = im.out.gpu_va; if (im.out.flags & BASE_MEM_NEED_MMAP) { void *m = mmap(NULL, im.out.va_pages * PG, PROT_READ | PROT_WRITE, MAP_SHARED, fd, iv); T("import map %d", m == MAP_FAILED ? errno : 0); if (m != MAP_FAILED) { iv = (u64)(uintptr_t)m; ingat(iv, im.out.va_pages); } } T("import free %d", bebas(fd, iv)); }
		}
		memset(&im, 0, sizeof(im)); im.in.phandle = (u64)(uintptr_t)&(int){ 99 }; im.in.flags = RW; im.in.type = BASE_MEM_IMPORT_TYPE_UMM; T("import bad fd %d", io(fd, KBASE_IOCTL_MEM_IMPORT, &im));
		T("alias src free %d", bebas(fd, a));
	}
	T("free big %d again %d", bebas(fd, g), bebas(fd, g));
	close(fd);
}

static void uji_kerja(void)
{
	int fd = buka(), e, i, n; u64 g, ro, gr; u32 *c = calloc(256, 4); struct base_jd_atom a[64]; char *jc, *d, *r;

	jc = mem(fd, 64, 64, 0, RW | BASE_MEM_SAME_VA, &g, &e); d = mem(fd, 700, 700, 0, RW | BASE_MEM_SAME_VA, &ro, &e); (void)ro;
	kerja_null(jc, 0, 0); a[0] = atom(1, g, BASE_JD_REQ_CS); T("null submit %d", hantar(fd, a, 1)); n = tunggu(fd, 1, c, 3000); T("null events %d code %x hdr %x", n, c[1], *(u32 *)jc);
	model("after null");
	/* one write to every page of a large buffer, as chains of 10 */
	for (i = 0; i < 700; i++) kerja_tulis(jc + 64 + i * 64, (u64)(uintptr_t)d + i * PG + 8 * (i % 500), 0xabc0000 + i, i % 10 == 9 ? 0 : g + 64 + (i + 1) * 64);
	for (n = i = 0; i < 70; i += 35) { int k; for (k = 0; k < 35; k++) a[k] = atom(k + 1, g + 64 + (i + k) * 640, k & 1 ? BASE_JD_REQ_CS : BASE_JD_REQ_FS); e = hantar(fd, a, 35); n += tunggu(fd, 35, c, 5000); }
	for (e = i = 0; i < 700; i++) e += *(u64 *)(d + i * PG + 8 * (i % 500)) == 0xabc0000ULL + i;
	T("write chains events %d good pages %d data %016llx", n, e, hash(d, 700 * PG));
	/* dependencies: each atom overwrites the same word */
	for (i = 0; i < 40; i++) { kerja_tulis(jc + i * 64, (u64)(uintptr_t)d, i, 0); a[i] = atom(i + 1, g + i * 64, i % 3 == 0 ? BASE_JD_REQ_T : i % 3 == 1 ? BASE_JD_REQ_FS : BASE_JD_REQ_CS); a[i].prio = i % 4; if (i) { a[i].pre_dep[0].atom_id = i; a[i].pre_dep[0].dependency_type = i & 1 ? BASE_JD_DEP_TYPE_DATA : BASE_JD_DEP_TYPE_ORDER; } }
	T("dep submit %d", hantar(fd, a, 40)); n = tunggu(fd, 40, c, 5000); T("dep events %d last %llu", n, *(u64 *)d);
	/* faults: unmapped, read only, bad job type, then a dependent atom */
	r = mem(fd, 4, 4, 0, BASE_MEM_PROT_CPU_RD | BASE_MEM_PROT_CPU_WR | BASE_MEM_PROT_GPU_RD | BASE_MEM_SAME_VA, &ro, &e); T("ro alloc %d", e); (void)r;
	memset(c, 0, 1024); kerja_tulis(jc, 0x7000000000, 1, 0); a[0] = atom(1, g, BASE_JD_REQ_CS); a[1] = atom(2, 0, BASE_JD_REQ_DEP); a[1].pre_dep[0].atom_id = 1; a[1].pre_dep[0].dependency_type = 1;
	T("unmapped submit %d", hantar(fd, a, 2)); n = tunggu(fd, 2, c, 9000); T("unmapped events %d codes %x %x", n, c[1], c[2]); close(fd);
	fd = buka(); jc = mem(fd, 8, 8, 0, RW | BASE_MEM_SAME_VA, &g, &e); r = mem(fd, 4, 4, 0, BASE_MEM_PROT_CPU_RD | BASE_MEM_PROT_CPU_WR | BASE_MEM_PROT_GPU_RD | BASE_MEM_SAME_VA, &ro, &e);
	kerja_tulis(jc, ro, 1, 0); a[0] = atom(1, g, BASE_JD_REQ_CS); hantar(fd, a, 1); n = tunggu(fd, 1, c, 9000); T("read-only events %d code %x content %llx", n, c[1], *(u64 *)r); close(fd);
	fd = buka(); jc = mem(fd, 8, 8, 0, RW | BASE_MEM_SAME_VA, &g, &e); memset(jc, 0, 64); ((u32 *)jc)[4] = 1 | 99 << 1; a[0] = atom(1, g, BASE_JD_REQ_FS); a[1] = atom(2, 0, BASE_JD_REQ_DEP); a[1].pre_dep[0].atom_id = 1; a[1].pre_dep[0].dependency_type = 1; hantar(fd, a, 2); n = tunggu(fd, 2, c, 5000); T("bad type events %d codes %x %x", n, c[1], c[2]);
	/* growable region: fault, grow, retry */
	{ u64 com; union kbase_ioctl_mem_alloc al = { .in = { 1024, 1, 64, BASE_MEM_PROT_GPU_RD | BASE_MEM_PROT_GPU_WR | BASE_MEM_PROT_CPU_RD | BASE_MEM_GROW_ON_GPF | BASE_MEM_SAME_VA } }; char *m;
	  e = io(fd, KBASE_IOCTL_MEM_ALLOC, &al); gr = al.out.gpu_va; m = e ? NULL : mmap(NULL, 1024 * PG, PROT_READ, MAP_SHARED, fd, gr); T("growable %d map %d", e, m == MAP_FAILED); if (m && m != MAP_FAILED) gr = (u64)(uintptr_t)m;
	  for (i = 0; i < 6; i++) { static const int P[] = { 0, 1, 60, 200, 900, 1023 }; kerja_tulis(jc, gr + P[i] * PG, 0x600d0000 + i, 0); a[0] = atom(1, g, BASE_JD_REQ_CS); hantar(fd, a, 1); n = tunggu(fd, 1, c, 5000); com = tanya(fd, gr, KBASE_MEM_QUERY_COMMIT_SIZE, &e); T("grow page %d events %d code %x commit %llu value %llx", P[i], n, c[1], com, n == 1 && c[1] == 1 ? *(u64 *)(m + P[i] * PG) : 0); }
	  model("after grow"); }
	/* invalid atoms */
	a[0] = atom(1, g, BASE_JD_REQ_CS); a[0].pre_dep[0].atom_id = 1; a[0].pre_dep[0].dependency_type = 7; T("bad dep submit %d", hantar(fd, a, 1)); n = tunggu(fd, 1, c, 2000); T("bad dep events %d code %x", n, c[1]);
	a[0] = atom(3, 0, BASE_JD_REQ_CS); T("null jc submit %d", hantar(fd, a, 1)); n = tunggu(fd, 1, c, 2000); T("null jc events %d code %x", n, c[3]);
	T("too many %d", hantar(fd, a, 100000));
	close(fd);
}

static void uji_lembut(void)
{
	int fd = buka(), e, i, n, st, fn; u64 g; u32 c[256] = { 0 }; struct base_jd_atom a[16]; char *m = mem(fd, 32, 32, 0, RW | BASE_MEM_SAME_VA | BASE_MEM_CACHED_CPU, &g, &e);
	struct kbase_ioctl_soft_event_update su = { g + 64, 1, 0 }; struct kbase_ioctl_stream_create sc = { "uji" };

	/* events */
	m[64] = 0; a[0] = atom(1, g + 64, BASE_JD_REQ_SOFT_EVENT_WAIT); a[1] = atom(2, g + 128, BASE_JD_REQ_SOFT_EVENT_SET); a[2] = atom(3, g + 128, BASE_JD_REQ_SOFT_EVENT_WAIT); a[3] = atom(4, g + 128, BASE_JD_REQ_SOFT_EVENT_RESET); a[3].pre_dep[0].atom_id = 3; a[3].pre_dep[0].dependency_type = 1;
	T("event submit %d", hantar(fd, a, 4)); n = tunggu(fd, 3, c, 2000); T("event first %d %x %x %x byte %d", n, c[2], c[3], c[4], m[128]);
	T("event update %d", io(fd, KBASE_IOCTL_SOFT_EVENT_UPDATE, &su)); n = tunggu(fd, 1, c, 2000); T("event second %d %x byte %d", n, c[1], m[64]);
	a[0] = atom(1, g + 256, BASE_JD_REQ_SOFT_EVENT_WAIT); hantar(fd, a, 1); n = tunggu(fd, 1, c, 6000); T("event timeout %d %x", n, c[1]);
	/* time */
	a[0] = atom(1, g + 1024, BASE_JD_REQ_SOFT_DUMP_CPU_GPU_TIME); T("time submit %d", hantar(fd, a, 1)); n = tunggu(fd, 1, c, 2000); { u64 *t = (u64 *)(m + 1024); T("time %d %x sane %d %d", n, c[1], t[0] > 0, t[1] > 0); }
	{ union kbase_ioctl_get_cpu_gpu_timeinfo t; memset(&t, 0, sizeof(t)); t.in.request_flags = 7; e = io(fd, KBASE_IOCTL_GET_CPU_GPU_TIMEINFO, &t); T("timeinfo %d sane %d %d", e, t.out.timestamp > 0, t.out.cycle_counter > 0); t.in.request_flags = 0x80; T("timeinfo bad %d", io(fd, KBASE_IOCTL_GET_CPU_GPU_TIMEINFO, &t)); }
	/* fences */
	st = io(fd, KBASE_IOCTL_STREAM_CREATE, &sc); T("stream %d", st >= 0);
	{ struct base_fence *f = (void *)(m + 2048); struct kbase_ioctl_fence_validate v; f->basep.fd = -1; f->basep.stream_fd = st; kerja_null(m, 300000, 0);
	  a[0] = atom(1, g, BASE_JD_REQ_CS); a[1] = atom(2, (u64)(uintptr_t)f, BASE_JD_REQ_SOFT_FENCE_TRIGGER); a[1].pre_dep[0].atom_id = 1; a[1].pre_dep[0].dependency_type = 1; T("fence submit %d", hantar(fd, a, 2)); fn = f->basep.fd; T("fence fd %d", fn >= 0); v.fd = fn; T("fence valid %d", io(fd, KBASE_IOCTL_FENCE_VALIDATE, &v)); v.fd = kmsg; T("fence invalid %d", io(fd, KBASE_IOCTL_FENCE_VALIDATE, &v));
	  { struct pollfd p = { fn, POLLIN, 0 }; T("fence early %d", poll(&p, 1, 0)); }
	  a[0] = atom(3, (u64)(uintptr_t)f, BASE_JD_REQ_SOFT_FENCE_WAIT); T("fence wait submit %d", hantar(fd, a, 1)); n = tunggu(fd, 3, c, 5000); { struct pollfd p = { fn, POLLIN, 0 }; T("fence events %d codes %x %x %x late %d", n, c[1], c[2], c[3], poll(&p, 1, 1000)); } close(fn); close(st); }
	/* external resource on a user buffer */
	{ char *u = aligned_alloc(4096, 5 * PG); struct base_mem_import_user_buffer ub = { (u64)(uintptr_t)u, 5 * PG }; union kbase_ioctl_mem_import im = { .in = { RW, (u64)(uintptr_t)&ub, BASE_MEM_IMPORT_TYPE_USER_BUFFER } }; struct base_external_resource er; struct { u64 count; struct base_external_resource r; } *er2 = (void *)(m + 3000 / 8 * 8); u64 iv; void *mm;
	  memset(u, 0, 5 * PG); e = io(fd, KBASE_IOCTL_MEM_IMPORT, &im); iv = im.out.gpu_va; mm = im.out.flags & BASE_MEM_NEED_MMAP ? mmap(NULL, im.out.va_pages * PG, PROT_READ | PROT_WRITE, MAP_SHARED, fd, iv) : NULL; if (mm && mm != MAP_FAILED) { iv = (u64)(uintptr_t)mm; ingat(iv, im.out.va_pages); } T("extres import %d map %d", e, mm == MAP_FAILED);
	  er.ext_resource = iv | BASE_EXT_RES_ACCESS_EXCLUSIVE; for (i = 0; i < 5; i++) { kerja_tulis(m, iv + i * PG + 16, 0xe000 + i, 0); a[0] = atom(1, g, BASE_JD_REQ_CS | BASE_JD_REQ_EXTERNAL_RESOURCES); a[0].nr_extres = 1; a[0].extres_list = (u64)(uintptr_t)&er; n = hantar(fd, a, 1); n = tunggu(fd, 1, c, 3000); T("extres write %d ev %d code %x value %llx", i, n, c[1], *(u64 *)(u + i * PG + 16)); }
	  { struct kbase_ioctl_sticky_resource_map sm = { 1, (u64)(uintptr_t)&iv }; T("sticky map %d", io(fd, KBASE_IOCTL_STICKY_RESOURCE_MAP, &sm)); kerja_tulis(m, iv + 24, 0xf00, 0); a[0] = atom(1, g, BASE_JD_REQ_CS); hantar(fd, a, 1); n = tunggu(fd, 1, c, 3000); T("sticky write %x value %llx", c[1], *(u64 *)(u + 24)); T("sticky unmap %d", io(fd, KBASE_IOCTL_STICKY_RESOURCE_UNMAP, &sm)); T("sticky unmap again %d", io(fd, KBASE_IOCTL_STICKY_RESOURCE_UNMAP, &sm)); }
	  er2->count = 1; er2->r.ext_resource = iv; a[0] = atom(1, (u64)(uintptr_t)er2, BASE_JD_REQ_SOFT_EXT_RES_MAP); a[0].nr_extres = 1; hantar(fd, a, 1); n = tunggu(fd, 1, c, 3000); T("soft extres map ev %d code %x", n, c[1]); a[0] = atom(1, (u64)(uintptr_t)er2, BASE_JD_REQ_SOFT_EXT_RES_UNMAP); a[0].nr_extres = 1; hantar(fd, a, 1); n = tunggu(fd, 1, c, 3000); T("soft extres unmap ev %d code %x", n, c[1]);
	  T("extres free %d", bebas(fd, iv)); }
	close(fd);
}

static void uji_jit(void)
{
	int fd = buka(), e, i, n; u64 g; u32 c[256] = { 0 }; struct base_jd_atom a[4]; char *m; struct kbase_ioctl_mem_jit_init ji = { 4096, 16, 50, 0, { 0 }, 4096 };

	/* the zone must be made before any other allocation */
	T("jit init %d", io(fd, KBASE_IOCTL_MEM_JIT_INIT, &ji)); T("jit again %d", io(fd, KBASE_IOCTL_MEM_JIT_INIT, &ji));
	m = mem(fd, 32, 32, 0, RW | BASE_MEM_SAME_VA | BASE_MEM_CACHED_CPU, &g, &e);
	/* just in time memory */
	{ struct base_jit_alloc_info *ja = (void *)(m + 4096); 
	  for (i = 0; i < 12; i++) { u64 *res = (u64 *)(m + 8192 + 8 * i); int k = i % 4; unsigned char *ids = (void *)(m + 12288); memset(ja, 0, sizeof(*ja)); ja->gpu_alloc_addr = (u64)(uintptr_t)res; ja->va_pages = 64 << k; ja->commit_pages = 8 << k; ja->extension = 32; ja->id = k + 1; ja->bin_id = k; ja->max_allocations = 4; ja->usage_id = i; *res = 0; ids[0] = k + 1;
	    a[0] = atom(1, (u64)(uintptr_t)ja, BASE_JD_REQ_SOFT_JIT_ALLOC); a[0].nr_extres = 1; a[0].jit_id[0] = k + 1; T("jit alloc submit %d", hantar(fd, a, 1)); n = tunggu(fd, 1, c, 3000); T("jit alloc %d ev %d code %x va %llx commit %llu", i, n, c[1], *res, tanya(fd, *res, KBASE_MEM_QUERY_COMMIT_SIZE, &e));
	    if (*res) { u64 w[3] = { *res, *res + (8UL << k) * PG, *res + ((64UL << k) - 1) * PG }; int z; for (z = 0; z < 3; z++) { kerja_tulis(m, w[z], 0x99, 0); a[0] = atom(2, g, BASE_JD_REQ_CS); hantar(fd, a, 1); n = tunggu(fd, 1, c, 3000); T("jit write %d ev %d code %x commit %llu", z, n, c[2], tanya(fd, *res, KBASE_MEM_QUERY_COMMIT_SIZE, &e)); } }
	    a[0] = atom(3, (u64)(uintptr_t)ids, BASE_JD_REQ_SOFT_JIT_FREE); a[0].nr_extres = 1; hantar(fd, a, 1); n = tunggu(fd, 1, c, 3000); T("jit free ev %d code %x", n, c[3]); } }
	close(fd);
}

static void uji_henti(void)
{
	int f1 = buka(), f2 = buka(), e, n; u64 g1, g2, t; u32 c[256] = { 0 }; struct base_jd_atom a[4]; char *m1 = mem(f1, 4, 4, 0, RW | BASE_MEM_SAME_VA, &g1, &e), *m2 = mem(f2, 4, 4, 0, RW | BASE_MEM_SAME_VA, &g2, &e);

	/* a long job must be soft stopped for the other context, then both finish */
	kerja_null(m1, 700000, 0); kerja_null(m2, 100, 0); a[0] = atom(1, g1, BASE_JD_REQ_CS); hantar(f1, a, 1); usleep(20000); a[0] = atom(1, g2, BASE_JD_REQ_CS); a[0].prio = BASE_JD_PRIO_HIGH; t = now(); hantar(f2, a, 1); n = tunggu(f2, 1, c, 9000); T("preempt second %d %x", n, c[1]); I("second waited %llu ms", now() - t); n = tunggu(f1, 1, c, 9000); T("preempt first %d %x", n, c[1]);
	/* POST_TERM and close while a job runs */
	kerja_null(m1, 1500000, 0); a[0] = atom(1, g1, BASE_JD_REQ_CS); a[1] = atom(2, g1, BASE_JD_REQ_FS); a[2] = atom(3, 0, BASE_JD_REQ_DEP); a[2].pre_dep[0].atom_id = 1; a[2].pre_dep[0].dependency_type = 1; hantar(f1, a, 3); usleep(20000); T("post term %d", io(f1, KBASE_IOCTL_POST_TERM, NULL)); T("close busy %d", close(f1));
	kerja_null(m2, 100, 0); a[0] = atom(2, g2, BASE_JD_REQ_CS); hantar(f2, a, 1); n = tunggu(f2, 1, c, 5000); T("alive after close %d %x", n, c[2]); model("after stop"); close(f2);
}

static void uji_ukur(void)
{
	int fd = buka(), r, e, i, n, tl; u64 g; u32 v = 0, c[256] = { 0 }, sz = 0; char *m = mem(fd, 4, 4, 0, RW | BASE_MEM_SAME_VA, &g, &e); struct base_jd_atom a[2]; struct kbase_ioctl_hwcnt_reader_setup s = { 4, ~0u, ~0u, ~0u, ~0u }; static char b[65536];

	tulis("/sys/class/misc/mali0/device/power_policy", "always_on");	/* else a sample depends on which core is asleep */
	r = io(fd, KBASE_IOCTL_HWCNT_READER_SETUP, &s); T("hwcnt reader %d", r >= 0);
	if (r >= 0) {
		void *p; struct kbase_hwcnt_reader_metadata md;

		e = io(r, KBASE_HWCNT_READER_GET_HWVER, &v); T("hwver %d %u", e, v); e = io(r, KBASE_HWCNT_READER_GET_BUFFER_SIZE, &sz); T("buffer size %d %u", e, sz); p = mmap(NULL, (sz * 4 + PG - 1) & -PG, PROT_READ, MAP_SHARED, r, 0); T("hwcnt map %d", p == MAP_FAILED ? errno : 0);
		for (i = 0; i < 6; i++) { struct pollfd pf = { r, POLLIN, 0 }; kerja_null(m, 0, 0); a[0] = atom(1, g, BASE_JD_REQ_CS); hantar(fd, a, 1); tunggu(fd, 1, c, 2000); T("dump %d", io(r, KBASE_HWCNT_READER_DUMP, (void *)(long)i)); T("poll %d", poll(&pf, 1, 2000)); memset(&md, 0, sizeof(md)); T("get %d", io(r, KBASE_HWCNT_READER_GET_BUFFER, &md)); if (p != MAP_FAILED) T("sample idx %u event %u data %016llx", md.buffer_idx, md.event_id, hash((char *)p + md.buffer_idx * sz, sz)); T("put %d", io(r, KBASE_HWCNT_READER_PUT_BUFFER, &md)); if (i == 3) T("clear %d", io(r, KBASE_HWCNT_READER_CLEAR, 0)); }
		T("interval %d", io(r, KBASE_HWCNT_READER_SET_INTERVAL, (void *)20000000L)); { struct pollfd pf = { r, POLLIN, 0 }; T("periodic %d", poll(&pf, 1, 3000)); } T("interval off %d", io(r, KBASE_HWCNT_READER_SET_INTERVAL, 0)); close(r);
	}
	tulis("/sys/class/misc/mali0/device/power_policy", "coarse_demand");
	{ struct kbase_ioctl_tlstream_acquire ta = { 0 }; tl = io(fd, KBASE_IOCTL_TLSTREAM_ACQUIRE, &ta); T("tlstream %d", tl >= 0); if (tl >= 0) { int tot = 0; a[0] = atom(1, g, BASE_JD_REQ_CS); hantar(fd, a, 1); tunggu(fd, 1, c, 2000); T("flush %d", io(fd, KBASE_IOCTL_TLSTREAM_FLUSH, 0)); for (i = 0; i < 50; i++) { struct pollfd p = { tl, POLLIN, 0 }; if (poll(&p, 1, 200) <= 0) break; n = read(tl, b, sizeof(b)); if (n <= 0) break; if (!tot) T("tl header %016llx", hash(b, n > 1024 ? 1024 : n)); tot += n; } T("tlstream bytes %d", tot > 2000); I("tlstream %d bytes", tot); close(tl); } }
	{ union kbase_kinstr_jm_fd k = { .in = { 64 } }; int kj = io(fd, KBASE_IOCTL_KINSTR_JM_FD, &k); T("kinstr fd %d size %u ver %u", kj >= 0, k.out.size, k.out.version); if (kj >= 0) { struct pollfd p = { kj, POLLIN, 0 }; a[0] = atom(5, g, BASE_JD_REQ_CS); hantar(fd, a, 1); tunggu(fd, 1, c, 2000); T("kinstr poll %d", poll(&p, 1, 1000)); n = read(kj, b, k.out.size * 32); T("kinstr read %d", n); for (i = 0; i + k.out.size <= n; i += k.out.size) T("kinstr state %d atom %d", b[i + 8], b[i + 9]); close(kj); } }
	close(fd);
}

static int dmabuf(int n)
{
	char b[16]; int f = open("/proc/cusrom_model", O_RDWR), r;

	sprintf(b, "d%d", n); r = write(f, b, strlen(b)); r = r < 0 ? -errno : r; close(f); return r;
}
/* every gralloc buffer on Android takes this path */
static void uji_dmabuf(void)
{
	int fd = buka(), e, i, n, b, j; u64 g; u32 c[256] = { 0 }; struct base_jd_atom a[4]; char *m = mem(fd, 8, 8, 0, RW | BASE_MEM_SAME_VA, &g, &e);

	for (j = 0; j < 4; j++) {
		static const int P[] = { 1, 33, 700, 2048 }; static const u64 F[] = { RW, RW | BASE_MEM_IMPORT_SHARED, RW | BASE_MEM_IMPORT_SYNC_ON_MAP_UNMAP, RW | BASE_MEM_COHERENT_LOCAL };
		union kbase_ioctl_mem_import im; struct base_external_resource er; struct { u64 count; struct base_external_resource r; } *l = (void *)(m + 4096); u64 iv, off; char *p, *q;

		b = dmabuf(P[j]); T("dmabuf %d pages %d", P[j], b > 0); memset(&im, 0, sizeof(im)); im.in.flags = F[j]; im.in.phandle = (u64)(uintptr_t)&b; im.in.type = BASE_MEM_IMPORT_TYPE_UMM;
		e = io(fd, KBASE_IOCTL_MEM_IMPORT, &im); T("umm import %d flags %llx pages %llu", e, e ? 0 : im.out.flags, e ? 0 : im.out.va_pages); if (e) { close(b); continue; }
		p = mmap(NULL, P[j] * PG, PROT_READ | PROT_WRITE, MAP_SHARED, b, 0); T("dmabuf map %d", p == MAP_FAILED); iv = im.out.gpu_va;
		q = mmap(NULL, P[j] * PG, PROT_READ | PROT_WRITE, MAP_SHARED, fd, iv); T("gpu map %d", q == MAP_FAILED ? errno : 0); if (q != MAP_FAILED && im.out.flags & BASE_MEM_NEED_MMAP) { iv = (u64)(uintptr_t)q; ingat(iv, P[j]); }
		off = (P[j] - 1) * PG + 40; er.ext_resource = iv | (j & 1 ? BASE_EXT_RES_ACCESS_EXCLUSIVE : 0);
		kerja_tulis(m, iv + off, 0xd00d + j, 0); a[0] = atom(1, g, BASE_JD_REQ_CS | BASE_JD_REQ_EXTERNAL_RESOURCES); a[0].nr_extres = 1; a[0].extres_list = (u64)(uintptr_t)&er; hantar(fd, a, 1); n = tunggu(fd, 1, c, 3000); T("umm write ev %d code %x value %llx %llx", n, c[1], *(u64 *)(p + off), intai((u64)(uintptr_t)q + off));
		{ struct kbase_ioctl_sticky_resource_map sm = { 1, (u64)(uintptr_t)&iv }; T("sticky map %d", io(fd, KBASE_IOCTL_STICKY_RESOURCE_MAP, &sm)); kerja_tulis(m, iv + 24, 0xf00 + j, 0); a[0] = atom(1, g, BASE_JD_REQ_FS); hantar(fd, a, 1); n = tunggu(fd, 1, c, 3000); T("sticky write %x value %llx", c[1], *(u64 *)(p + 24)); T("sticky unmap %d again %d", io(fd, KBASE_IOCTL_STICKY_RESOURCE_UNMAP, &sm), io(fd, KBASE_IOCTL_STICKY_RESOURCE_UNMAP, &sm)); }
		l->count = 1; l->r.ext_resource = iv; for (i = 0; i < 3; i++) { a[i] = atom(i + 1, i == 1 ? g : (u64)(uintptr_t)l, i == 0 ? BASE_JD_REQ_SOFT_EXT_RES_MAP : i == 1 ? BASE_JD_REQ_CS : BASE_JD_REQ_SOFT_EXT_RES_UNMAP); a[i].nr_extres = i != 1; if (i) { a[i].pre_dep[0].atom_id = i; a[i].pre_dep[0].dependency_type = 1; } }
		kerja_tulis(m, iv + off, 0xbeef + j, 0); T("soft map submit %d", hantar(fd, a, 3)); n = tunggu(fd, 3, c, 3000); T("soft map ev %d codes %x %x %x value %llx", n, c[1], c[2], c[3], *(u64 *)(p + off));
		munmap(p, P[j] * PG); close(b); if (j != 2) T("umm free %d", bebas(fd, iv));
	}
	close(fd);
}
/* jobs that never end: hard stop, then full GPU reset */
static void uji_reset(void)
{
	int fd, i, n, e; u64 g; u32 c[256]; struct base_jd_atom a[4]; char p[200] = "/sys/class/misc/mali0/device/js_timeouts", *m;

	T("timeouts %d", tulis(p, "50 50 200 200 200 400 400 400")); T("period %d", tulis("/sys/class/misc/mali0/device/js_scheduling_period", "20")); T("reset timeout %d", tulis("/sys/class/misc/mali0/device/reset_timeout", "100"));
	for (i = 0; i < 6; i++) {
		fd = buka(); m = mem(fd, 4, 4, 0, RW | BASE_MEM_SAME_VA, &g, &e); memset(m, 0, 64); ((u32 *)m)[4] = 1 | 3 << 1; ((u32 *)m)[8] = i & 1; memset(c, 0, sizeof(c));
		kerja_tulis(m + 128, g + 256, 0x11 + i, 0); a[0] = atom(1, g, i & 2 ? BASE_JD_REQ_FS : BASE_JD_REQ_CS); a[1] = atom(2, g + 128, BASE_JD_REQ_CS); a[1].pre_dep[0].atom_id = 1; a[1].pre_dep[0].dependency_type = 2; a[2] = atom(3, 0, BASE_JD_REQ_DEP); a[2].pre_dep[0].atom_id = 1; a[2].pre_dep[0].dependency_type = 1;
		T("hang %d submit %d", i, hantar(fd, a, 3)); n = tunggu(fd, 3, c, 9000); T("hang events %d codes %x %x %x", n, c[1], c[2], c[3]);
		a[0] = atom(4, g + 128, BASE_JD_REQ_CS); hantar(fd, a, 1); n = tunggu(fd, 1, c, 4000); T("after hang ev %d code %x value %llx", n, c[4], *(u64 *)(m + 256)); munmap(m, 4 * PG); close(fd);
	}
}

/* 32-bit clients only: GPU addresses that differ from the CPU's (custom VA and exec zones) */
static void uji_zon(void)
{
	int fd = buka(), e, i, j, n; u64 g, h[6], v; u32 c[256] = { 0 }; struct base_jd_atom a[2]; struct kbase_ioctl_mem_exec_init x = { 1024 }; struct kbase_ioctl_mem_jit_init ji = { 4096, 16, 50, 0, { 0 }, 4096 }; char *jc, *p;
	static const u64 F[6] = { RW, RW | BASE_MEM_CACHED_CPU, RW | BASE_MEM_COHERENT_LOCAL, RW | BASE_MEM_GROW_ON_GPF, RW | BASE_MEM_TILER_ALIGN_TOP | BASE_MEM_GROW_ON_GPF, BASE_MEM_PROT_CPU_RD | BASE_MEM_PROT_CPU_WR | BASE_MEM_PROT_GPU_RD | BASE_MEM_PROT_GPU_EX };

	T("zone exec init %d again %d", io(fd, KBASE_IOCTL_MEM_EXEC_INIT, &x), io(fd, KBASE_IOCTL_MEM_EXEC_INIT, &x)); T("zone jit init %d", io(fd, KBASE_IOCTL_MEM_JIT_INIT, &ji));
	jc = mem(fd, 8, 8, 0, RW | BASE_MEM_SAME_VA, &g, &e); T("zone jc %d", jc != NULL); if (!jc) return;
	for (j = 0; j < 3; j++) {
		for (i = 0; i < 6; i++) {
			int grow = i == 3 || i == 4;

			h[i] = 0; mem(fd, 300, grow ? 32 : 300, grow ? 32 : 0, F[i], &h[i], &e); T("zone %d.%d alloc %d va %llx", j, i, e, h[i]); if (e) continue;
			p = mmap(NULL, 300 * PG, PROT_READ | PROT_WRITE, MAP_SHARED, fd, h[i]); T("zone map %d", p == MAP_FAILED ? errno : 0);
			for (n = 0; n < 3 && i < 5; n++) { static const int P[] = { 0, 40, 299 }; v = h[i] + P[n] * PG + 32; kerja_tulis(jc, v, 0xcafe00 + n, 0); a[0] = atom(1, g, BASE_JD_REQ_CS); hantar(fd, a, 1); e = tunggu(fd, 1, c, 9000); T("zone write %d ev %d code %x value %llx commit %llu", P[n], e, c[1], p == MAP_FAILED ? 0 : intai((u64)(uintptr_t)p + P[n] * PG + 32), tanya(fd, h[i], KBASE_MEM_QUERY_COMMIT_SIZE, &e)); }
			{ struct kbase_ioctl_mem_commit m = { h[i], 9 }; T("zone shrink %d", io(fd, KBASE_IOCTL_MEM_COMMIT, &m)); if (p != MAP_FAILED) { T("zone past end %llx", intai((u64)(uintptr_t)p + 20 * PG)); T("zone unmap %d", munmap(p, 300 * PG)); } }
		}
		for (i = j & 1 ? 5 : 0; i >= 0 && i < 6; i += j & 1 ? -1 : 1) if (h[i]) T("zone free %d twice %d", bebas(fd, h[i]), bebas(fd, h[i]));
	}
	/* fill the zone with holes, then use them */
	{ static u64 z[400]; u64 s = 0; for (i = 0; i < 400; i++) { z[i] = 0; mem(fd, 1 + i * 7 % 90, 1, 0, RW, &z[i], &e); s = s * 31 + z[i] + e; } for (i = 0; i < 400; i += 3) bebas(fd, z[i]); for (i = 0; i < 400; i += 3) { z[i] = 0; mem(fd, 1 + i * 5 % 40, 1, 0, RW, &z[i], &e); s = s * 31 + z[i] + e; } T("zone placement %016llx", s); for (e = i = 0; i < 400; i++) e += bebas(fd, z[i]); T("zone holes free %d", e); }
	/* just in time memory lives in the custom zone */
	{ struct base_jit_alloc_info *ja = (void *)(jc + 4096); unsigned char *ids = (void *)(jc + 12288); u64 *res = (void *)(jc + 8192); for (i = 0; i < 6; i++) { memset(ja, 0, sizeof(*ja)); ja->gpu_alloc_addr = g + 8192; ja->va_pages = 128; ja->commit_pages = 8 + i * 10; ja->extension = 32; ja->id = 1; ja->max_allocations = 4; *res = 0; ids[0] = 1; a[0] = atom(1, g + 4096, BASE_JD_REQ_SOFT_JIT_ALLOC); a[0].nr_extres = 1; a[0].jit_id[0] = 1; hantar(fd, a, 1); n = tunggu(fd, 1, c, 3000); T("zone jit %d ev %d code %x va %llx", i, n, c[1], *res); if (*res) { kerja_tulis(jc, *res + 127 * PG, 1, 0); a[0] = atom(1, g, BASE_JD_REQ_CS); hantar(fd, a, 1); n = tunggu(fd, 1, c, 3000); T("zone jit write %x commit %llu", c[1], tanya(fd, *res, KBASE_MEM_QUERY_COMMIT_SIZE, &e)); } a[0] = atom(1, g + 12288, BASE_JD_REQ_SOFT_JIT_FREE); a[0].nr_extres = 1; hantar(fd, a, 1); n = tunggu(fd, 1, c, 3000); T("zone jit free %x", c[1]); } }
	close(fd);
	/* a write to executable memory faults and the context loses its address space; which later jobs
	 * still fail depends on when it is scheduled again, also in C, so only count those */
	for (e = j = 0; j < 20; j++) {
		fd = buka(); io(fd, KBASE_IOCTL_MEM_EXEC_INIT, &x); jc = mem(fd, 2, 2, 0, RW | BASE_MEM_SAME_VA, &g, &i); h[0] = 0; mem(fd, 4, 4, 0, F[5], &h[0], &i); T("exec alloc %d va %llx", i, h[0]);
		for (n = 0; n < 6; n++) { kerja_tulis(jc, n ? g + 128 : h[0], 1, 0); a[0] = atom(1, g, BASE_JD_REQ_CS); hantar(fd, a, 1); c[1] = 0; i = tunggu(fd, 1, c, 9000); if (!n) T("exec write ev %d failed %d", i, c[1] != 1); else if (c[1] == 1) e++; if (n == 3) usleep(20000); }
		close(fd);
	}
	I("jobs that worked after a fault: %d of 100", e);
}
/* same random sequence for both drivers; every result goes into one hash */
static u64 rawak(u32 seed, int fd, int nops, int *bad)
{
	u64 h = 0xcbf29ce484222325ULL, jg; int e, i, live = 0; struct { u64 g, va, com; char *p; } r[40]; char *jc = mem(fd, 16, 16, 0, RW | BASE_MEM_SAME_VA, &jg, &e); struct base_jd_atom a[32]; u32 c[256];
	#define RN(n) ((seed = seed * 1664525u + 1013904223u, (seed >> 8)) % (n))
	#define MIX(x) (h = (h ^ (u64)(x)) * 0x100000001b3ULL)

	memset(r, 0, sizeof(r)); if (!jc) { *bad += 1; return 0; }
	for (i = 0; i < nops; i++) {
		int k = RN(40), op = RN(10);

		if (!r[k].p) {
			u64 fl = RW | BASE_MEM_SAME_VA | (RN(2) ? BASE_MEM_CACHED_CPU : 0) | (RN(3) ? 0 : BASE_MEM_COHERENT_LOCAL); r[k].va = 1 + RN(900); r[k].com = 1 + RN(r[k].va); r[k].p = mem(fd, r[k].va, r[k].com, 0, fl, &r[k].g, &e); MIX(e); if (r[k].p) live++;
		} else if (op < 3) {
			MIX(bebas(fd, r[k].g)); r[k].p = NULL; live--;
		} else if (op < 6) {
			struct kbase_ioctl_mem_commit m = { r[k].g, RN(r[k].va + 1) }; e = io(fd, KBASE_IOCTL_MEM_COMMIT, &m); MIX(e); if (!e) r[k].com = m.pages; MIX(tanya(fd, r[k].g, KBASE_MEM_QUERY_COMMIT_SIZE, &e));
		} else if (r[k].com) {
			int n = 1 + RN(30), j, got; for (j = 0; j < n; j++) { u64 off = RN(r[k].com) * PG + 8 * RN(512); kerja_tulis(jc + j * 64, (u64)(uintptr_t)r[k].p + off, seed, 0); a[j] = atom(j + 1, jg + j * 64, RN(2) ? BASE_JD_REQ_CS : BASE_JD_REQ_FS); a[j].prio = RN(3); if (j) { a[j].pre_dep[0].atom_id = j; a[j].pre_dep[0].dependency_type = 1; } }
			memset(c, 0, sizeof(c)); MIX(hantar(fd, a, n)); got = tunggu(fd, n, c, 20000); MIX(got); for (j = 1; j <= n; j++) { MIX(c[j]); if (c[j] != 1) ++*bad; }
			for (j = 0; j < n; j++) { u32 *q = (u32 *)(jc + j * 64); u64 to = q[8] | (u64)q[9] << 32; MIX(*(u64 *)to); }
		}
	}
	for (i = 0; i < 40; i++) if (r[i].p) { MIX(hash(r[i].p, r[i].com > 4 ? 4 * PG : r[i].com * PG) != 0); if (i & 1) MIX(bebas(fd, r[i].g)); }
	(void)live; return h;
}
static void uji_rawak(void)
{
	int i, bad = 0, st, ok = 0; u64 t = now(); pid_t p[6];

	for (i = 0; i < 4; i++) { int fd = buka(); u64 h = rawak(1234 + i, fd, 250, &bad); T("random %d hash %016llx bad %d", i, h, bad); model("after random"); close(fd); }
	I("random took %llu ms", now() - t); t = now();
	/* several processes at once; two are killed in the middle */
	for (i = 0; i < 6; i++) if (!(p[i] = fork())) { int fd, b = 0; memset(peta, 0, sizeof(peta)); fd = buka(); if (fd < 0) _exit(9); rawak(77 + i, fd, i < 2 ? 100000 : 150, &b); _exit(b ? 1 : 0); }
	usleep(1200000); kill(p[0], SIGKILL); kill(p[1], SIGKILL);
	for (i = 0; i < 6; i++) { waitpid(p[i], &st, 0); if (i < 2 ? WIFSIGNALED(st) : WIFEXITED(st) && !WEXITSTATUS(st)) ok++; else I("process %d status %x", i, st); }
	T("parallel ok %d of 6", ok); I("parallel took %llu ms", now() - t);
}
/* boot with "stres=<rounds>" */
static void uji_stres(void)
{
	int i, k, n = atoi(getenv("stres")), st, ok = 0; pid_t p[8]; u64 t = now();

	for (i = 0; i < n; i++) {
		for (k = 0; k < 8; k++) if (!(p[k] = fork())) { int fd, b = 0; u64 h; memset(peta, 0, sizeof(peta)); fd = buka(); if (fd < 0) _exit(9); h = rawak(i * 8 + k + 5000, fd, k < 2 ? 100000 : 120, &b); T("stress %d.%d hash %016llx bad %d", i, k, h, b); close(fd); _exit(b ? 1 : 0); }
		usleep(200000 + i * 37000 % 500000); kill(p[0], SIGKILL); usleep(100000); kill(p[1], SIGKILL);
		for (k = 0; k < 8; k++) { waitpid(p[k], &st, 0); if (k < 2 ? WIFSIGNALED(st) : WIFEXITED(st) && !WEXITSTATUS(st)) ok++; else T("stress %d.%d status %x", i, k, st); }
	}
	T("stress ok %d of %d", ok, n * 8); I("stress took %llu ms", now() - t);
}
/* boot with "laju=1" under -icount: time is then a count of instructions */
static u64 ns(void) { struct timespec t; clock_gettime(CLOCK_MONOTONIC, &t); return t.tv_sec * 1000000000ULL + t.tv_nsec; }
static void uji_laju(void)
{
	int fd = buka(), e, i, j, k; u64 g, t, x; u32 c[256]; struct base_jd_atom a[40]; char *jc = mem(fd, 16, 16, 0, RW | BASE_MEM_SAME_VA, &g, &e); struct kbase_ioctl_get_context_id id;
	static const char *const N[] = { "smallest ioctl", "allocate, map, free 1 page", "allocate, map, free 256 pages", "commit 1..200 pages and back", "submit and finish 1 job", "submit and finish 40 jobs", "write fault, grow, retry", "open and close a context" };

	tulis("/sys/class/misc/mali0/device/power_policy", "always_on");
	for (k = 0; k < 8; k++) {
		u64 best = ~0ULL, gr; char *m = k == 3 || k == 6 ? mem(fd, 4096, 1, k == 6 ? 1 : 0, RW | BASE_MEM_SAME_VA | (k == 6 ? BASE_MEM_GROW_ON_GPF : 0), &gr, &e) : NULL; (void)m;

		for (j = 0; j < 5; j++) {
			t = ns();
			for (i = 0; i < 40; i++) {
				if (k == 0) io(fd, KBASE_IOCTL_GET_CONTEXT_ID, &id);
				if (k == 1 || k == 2) { mem(fd, k == 1 ? 1 : 256, k == 1 ? 1 : 256, 0, RW | BASE_MEM_SAME_VA, &x, &e); bebas(fd, x); }
				if (k == 3) { struct kbase_ioctl_mem_commit m = { gr, 200 }; io(fd, KBASE_IOCTL_MEM_COMMIT, &m); m.pages = 1; io(fd, KBASE_IOCTL_MEM_COMMIT, &m); }
				if (k == 4) { kerja_null(jc, 1, 0); a[0] = atom(1, g, BASE_JD_REQ_CS); hantar(fd, a, 1); tunggu(fd, 1, c, 2000); }
				if (k == 6) { kerja_tulis(jc, gr + (j * 40 + i + 1) * 8 * PG, 1, 0); a[0] = atom(1, g, BASE_JD_REQ_CS); hantar(fd, a, 1); tunggu(fd, 1, c, 2000); }
				if (k == 7) close(buka());
			}
			if (k == 5) for (e = 0; e < 5; e++) { for (i = 0; i < 40; i++) { kerja_null(jc + i * 64, 1, 0); a[i] = atom(i + 1, g + i * 64, i & 1 ? BASE_JD_REQ_CS : BASE_JD_REQ_FS); } hantar(fd, a, 40); tunggu(fd, 40, c, 2000); }
			t = ns() - t; if (t < best) best = t;
		}
		I("speed %s: %llu", N[k], best / (k == 5 ? 5 : 40));
	}
	close(fd);
}
static void uji_sysfs(void)
{
	static const char *const R1[] = { "gpuinfo", "core_mask", "power_policy", "js_timeouts", "soft_job_timeout", "js_scheduling_period", "reset_timeout", "dvfs_period", "pm_poweroff", "mem_pool_max_size", "lp_mem_pool_max_size", "js_ctx_scheduling_mode", "scheduling/serialize_jobs", "mempool/ctx_default_max_size", "mempool/max_size" };
	static const char *const W[][2] = { { "power_policy", "always_on" }, { "power_policy", "coarse_demand" }, { "power_policy", "tiada" }, { "core_mask", "0x1" }, { "core_mask", "0x3" }, { "core_mask", "0x0" }, { "js_timeouts", "30000 1000 2000 3000 4000 5000 6000 7000" }, { "js_scheduling_period", "50" }, { "soft_job_timeout", "2000" }, { "reset_timeout", "300" }, { "dvfs_period", "120" }, { "mem_pool_max_size", "2048" }, { "scheduling/serialize_jobs", "intra-slot" }, { "scheduling/serialize_jobs", "none" }, { "js_ctx_scheduling_mode", "1" }, { "js_ctx_scheduling_mode", "0" } };
	char d[200] = "", p[400]; DIR *x = opendir("/sys/bus/platform/devices"); struct dirent *q; unsigned i; int bad = 0, fd;

	while (x && (q = readdir(x))) if (strstr(q->d_name, "mali")) snprintf(d, sizeof(d), "/sys/bus/platform/devices/%s", q->d_name);
	T("sysfs %s", d);
	for (i = 0; i < sizeof(R1) / sizeof(*R1); i++) { snprintf(p, sizeof(p), "%s/%s", d, R1[i]); baca(p, 1); }
	for (i = 0; i < sizeof(W) / sizeof(*W); i++) { snprintf(p, sizeof(p), "%s/%s", d, W[i][0]); T("write %s %s -> %d", W[i][0], W[i][1], tulis(p, W[i][1])); baca(p, 1); fd = buka(); rawak(i, fd, 12, &bad); close(fd); }
	T("jobs under every setting, bad %d", bad);
	baca("/proc/mtk_mali/utilization", 0); baca("/proc/mali/memory_usage", 0);
}
static void bersih(const char *w)
{	/* nothing may stay allocated once every context is closed */
	char b[400] = ""; DIR *x; struct dirent *q; int n = 0;

	usleep(300000); x = opendir("/sys/devices/platform"); (void)b; (void)q; if (x) closedir(x);
	x = opendir("/sys/class/misc/mali0/device/kprcs"); while (x && (q = readdir(x))) if (q->d_name[0] != '.') n++; T("%s: processes left in kprcs %d", w, n);
	{ char p[100] = "/sys/class/misc/mali0/device/total_gpu_mem"; baca(p, 1); }
}

int main(void)
{
	int maj = 10, min = -1; FILE *f; char l[100], n[60];

	mkdir("/proc", 0755); mkdir("/sys", 0755); mkdir("/dev", 0755); mount("proc", "/proc", "proc", 0, 0); mount("sysfs", "/sys", "sysfs", 0, 0); mkdir("/dbg", 0755); mount("debugfs", "/sys/kernel/debug", "debugfs", 0, 0);
	mknod("/dev/kmsg", S_IFCHR | 0600, makedev(1, 11)); kmsg = open("/dev/kmsg", O_WRONLY); signal(SIGPIPE, SIG_IGN);
	f = fopen("/proc/misc", "r"); while (f && fgets(l, 100, f)) { int k; if (sscanf(l, "%d %59s", &k, n) == 2 && !strcmp(n, "mali0")) min = k; } if (f) fclose(f);
	T("mali0 %s", min >= 0 ? "present" : "MISSING"); mknod("/dev/mali0", S_IFCHR | 0600, makedev(maj, min));
	if (min >= 0) {
		static void (*const F[])(void) = { uji_asas, uji_mem, uji_kerja, uji_lembut, uji_jit, uji_dmabuf, uji_henti, uji_ukur, uji_sysfs, uji_rawak, uji_zon, uji_reset };
		static const char *const N[] = { "basic", "memory", "jobs", "soft jobs", "jit", "dma-buf", "stop", "counters", "sysfs", "random", "zones", "reset" }; unsigned i;

		if (getenv("stres") || getenv("laju")) { pid_t p = fork(); int st; if (!p) { getenv("stres") ? uji_stres() : uji_laju(); _exit(0); } waitpid(p, &st, 0); T("extra exit %x", st); bersih("extra"); model("end"); T("END"); for (;;) pause(); }
		/* one process each: a crash or a leak is contained and seen */
		for (i = 0; i < sizeof(F) / sizeof(*F); i++) {
			int st; pid_t p; u64 t = now();

			if (F[i] == uji_zon && sizeof(long) == 8) continue;
			if (getenv("kumpulan") && strcmp(getenv("kumpulan"), N[i])) continue;	/* one group only */
			if (!(p = fork())) { F[i](); _exit(0); }
			waitpid(p, &st, 0); T("== %s: exit %x", N[i], st); I("%s took %llu ms", N[i], now() - t); bersih(N[i]);
		}
		model("end");
	}
	T("END"); sync(); for (;;) pause();
}
