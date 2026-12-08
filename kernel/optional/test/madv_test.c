/* Ujian MADV_COLD/MADV_PAGEOUT + process_madvise (ditulis sebagai /init untuk QEMU; boleh disesuaikan untuk adb). */
#define _GNU_SOURCE
#include <errno.h>
#include <fcntl.h>
#include <signal.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/mount.h>
#include <sys/reboot.h>
#include <sys/syscall.h>
#include <sys/swap.h>
#include <sys/uio.h>
#include <sys/wait.h>
#include <unistd.h>

#ifndef MADV_COLD
#define MADV_COLD 20
#endif
#ifndef MADV_PAGEOUT
#define MADV_PAGEOUT 21
#endif
#define NR_PIDFD_OPEN 434
#define NR_PROCESS_MADVISE 440

static int fails;
#define CHECK(c, ...) do { if (c) printf("PASS: " __VA_ARGS__); else { printf("FAIL: " __VA_ARGS__); fails++; } printf("\n"); } while (0)

static void wr(const char *p, const char *v) { int fd = open(p, O_WRONLY); if (fd < 0 || write(fd, v, strlen(v)) < 0) printf("write %s: %s\n", p, strerror(errno)); if (fd >= 0) close(fd); }

static long status_kb(pid_t pid, const char *key) {
	char p[64], line[256]; long v = -1;
	snprintf(p, sizeof p, "/proc/%d/status", pid);
	FILE *f = fopen(p, "r"); if (!f) return -1;
	while (fgets(line, sizeof line, f)) if (!strncmp(line, key, strlen(key))) v = atol(line + strlen(key) + 1);
	fclose(f); return v;
}

static void fill(unsigned char *m, size_t n, unsigned seed) { for (size_t i = 0; i < n; i += 64) m[i] = (unsigned char)(i / 4096 * 31 + seed + i); }
static int verify(unsigned char *m, size_t n, unsigned seed) { for (size_t i = 0; i < n; i += 64) if (m[i] != (unsigned char)(i / 4096 * 31 + seed + i)) return 0; return 1; }

static void setup_swap(void) {
	wr("/sys/block/zram0/comp_algorithm", "lz4");
	wr("/sys/block/zram0/disksize", "268435456");
	int fd = open("/dev/zram0", O_RDWR);
	if (fd < 0) { printf("no zram: %s\n", strerror(errno)); return; }
	unsigned char pg[4096] = {0};
	unsigned int *h = (unsigned int *)(pg + 1024);
	h[0] = 1; h[1] = 268435456 / 4096 - 1; h[2] = 0;
	memcpy(pg + 4096 - 10, "SWAPSPACE2", 10);
	pwrite(fd, pg, sizeof pg, 0); fsync(fd); close(fd);
	if (swapon("/dev/zram0", 0)) printf("swapon: %s\n", strerror(errno));
}

#define SZ (32UL << 20)

int main(void) {
	mount("proc", "/proc", "proc", 0, 0);
	mount("sysfs", "/sys", "sysfs", 0, 0);
	mount("devtmpfs", "/dev", "devtmpfs", 0, 0);
	int con = open("/dev/console", O_RDWR);
	if (con >= 0) { dup2(con, 0); dup2(con, 1); dup2(con, 2); }
	setvbuf(stdout, NULL, _IONBF, 0);
	int kf = open("/dev/kmsg", O_RDONLY | O_NONBLOCK);
	lseek(kf, 0, SEEK_END);
	setup_swap();
	pid_t me = getpid();

	/* 1. self MADV_PAGEOUT on anon */
	unsigned char *m = mmap(0, SZ, PROT_READ|PROT_WRITE, MAP_PRIVATE|MAP_ANONYMOUS, -1, 0);
	fill(m, SZ, 7);
	long s0 = status_kb(me, "VmSwap:");
	int r = madvise(m, SZ, MADV_PAGEOUT);
	long s1 = status_kb(me, "VmSwap:");
	CHECK(r == 0, "madvise PAGEOUT returns 0 (%d %s)", r, r ? strerror(errno) : "");
	CHECK(s1 - s0 > (long)(SZ >> 10) / 2, "PAGEOUT swapped self anon: VmSwap %ld -> %ld kB", s0, s1);
	CHECK(verify(m, SZ, 7), "content intact after refault");
	long s2 = status_kb(me, "VmSwap:");
	printf("info: VmSwap after refault %ld kB\n", s2);

	/* 2. MADV_COLD */
	r = madvise(m, SZ, MADV_COLD);
	CHECK(r == 0 && verify(m, SZ, 7), "madvise COLD ok and content intact");

	/* 3. invalid inputs */
	errno = 0; r = madvise(m, SZ, 99);
	CHECK(r == -1 && errno == EINVAL, "unknown advice EINVAL");
	r = mlock(m, 4096 * 4);
	errno = 0; int r2 = madvise(m, 4096 * 4, MADV_PAGEOUT);
	CHECK(r == 0 && r2 == -1 && errno == EINVAL, "PAGEOUT on mlocked vma EINVAL");
	munlock(m, 4096 * 4);

	/* 4. COW-shared pages after fork are not paged out (mapcount 2) */
	fill(m, SZ, 9);
	int pp[2]; pipe(pp);
	pid_t c = fork();
	if (!c) { char b; read(pp[0], &b, 1); _exit(verify(m, SZ, 9) ? 0 : 1); }
	s0 = status_kb(me, "VmSwap:");
	madvise(m, SZ, MADV_PAGEOUT);
	s1 = status_kb(me, "VmSwap:");
	CHECK(s1 - s0 < 1024, "shared COW pages skipped: VmSwap %ld -> %ld kB", s0, s1);
	write(pp[1], "x", 1); int st; waitpid(c, &st, 0);
	CHECK(WIFEXITED(st) && WEXITSTATUS(st) == 0, "child content intact");

	/* 5. process_madvise on child via pidfd */
	int p2[2], p3[2]; pipe(p2); pipe(p3);
	c = fork();
	if (!c) {
		unsigned char *cm = mmap(0, SZ, PROT_READ|PROT_WRITE, MAP_PRIVATE|MAP_ANONYMOUS, -1, 0);
		fill(cm, SZ, 3);
		write(p2[1], &cm, sizeof cm);
		char b; read(p3[0], &b, 1);
		_exit(verify(cm, SZ, 3) ? 0 : 1);
	}
	unsigned char *caddr; read(p2[0], &caddr, sizeof caddr);
	int pidfd = syscall(NR_PIDFD_OPEN, c, 0);
	struct iovec iov = { caddr, SZ };
	s0 = status_kb(c, "VmSwap:");
	long ret = syscall(NR_PROCESS_MADVISE, pidfd, &iov, 1, MADV_PAGEOUT, 0);
	s1 = status_kb(c, "VmSwap:");
	CHECK(ret == (long)SZ, "process_madvise PAGEOUT returns len (%ld %s)", ret, ret < 0 ? strerror(errno) : "");
	CHECK(s1 - s0 > (long)(SZ >> 10) / 2, "child swapped: VmSwap %ld -> %ld kB", s0, s1);
	errno = 0; ret = syscall(NR_PROCESS_MADVISE, pidfd, &iov, 1, MADV_PAGEOUT, 1);
	CHECK(ret == -1 && errno == EINVAL, "nonzero flags EINVAL");
	errno = 0; ret = syscall(NR_PROCESS_MADVISE, pidfd, &iov, 1, MADV_DONTNEED, 0);
	CHECK(ret == -1 && errno == EINVAL, "DONTNEED via process_madvise EINVAL");
	ret = syscall(NR_PROCESS_MADVISE, pidfd, &iov, 1, MADV_COLD, 0);
	CHECK(ret == (long)SZ, "process_madvise COLD returns len");

	/* 6. unprivileged caller refused */
	pid_t u = fork();
	if (!u) {
		if (setgid(1000) || setuid(1000)) _exit(9);
		errno = 0; long x = syscall(NR_PROCESS_MADVISE, pidfd, &iov, 1, MADV_PAGEOUT, 0);
		_exit(x == -1 && (errno == EPERM || errno == EACCES) ? 0 : 1);
	}
	waitpid(u, &st, 0);
	CHECK(WIFEXITED(st) && WEXITSTATUS(st) == 0, "uid 1000 on root child refused");
	u = fork();
	if (!u) {
		if (setgid(1000) || setuid(1000)) _exit(9);
		unsigned char *um = mmap(0, 1 << 20, PROT_READ|PROT_WRITE, MAP_PRIVATE|MAP_ANONYMOUS, -1, 0);
		fill(um, 1 << 20, 1);
		int self = syscall(NR_PIDFD_OPEN, getpid(), 0);
		struct iovec ui = { um, 1 << 20 };
		errno = 0; long x = syscall(NR_PROCESS_MADVISE, self, &ui, 1, MADV_PAGEOUT, 0);
		_exit(x == -1 && errno == EPERM ? 0 : 1);
	}
	waitpid(u, &st, 0);
	CHECK(WIFEXITED(st) && WEXITSTATUS(st) == 0, "uid 1000 without CAP_SYS_NICE refused (even on self)");

	write(p3[1], "x", 1); waitpid(c, &st, 0);
	CHECK(WIFEXITED(st) && WEXITSTATUS(st) == 0, "child content intact after process_madvise");
	errno = 0; ret = syscall(NR_PROCESS_MADVISE, pidfd, &iov, 1, MADV_PAGEOUT, 0);
	CHECK(ret == -1 && errno == ESRCH, "exited target ESRCH (%s)", strerror(errno));
	close(pidfd);

	/* 7. fork/exit race stress */
	int bad = 0;
	for (int i = 0; i < 300; i++) {
		int q[2]; pipe(q);
		pid_t k = fork();
		if (!k) {
			unsigned char *km = mmap(0, 4 << 20, PROT_READ|PROT_WRITE, MAP_PRIVATE|MAP_ANONYMOUS, -1, 0);
			fill(km, 4 << 20, i);
			write(q[1], &km, sizeof km);
			if (i & 1) { usleep(i % 7 * 100); _exit(0); }
			madvise(km, 4 << 20, MADV_PAGEOUT);
			_exit(verify(km, 4 << 20, i) ? 0 : 1);
		}
		unsigned char *ka; read(q[0], &ka, sizeof ka);
		int fd = syscall(NR_PIDFD_OPEN, k, 0);
		struct iovec ki = { ka, 4 << 20 };
		for (int j = 0; j < 3; j++) syscall(NR_PROCESS_MADVISE, fd, &ki, 1, j & 1 ? MADV_COLD : MADV_PAGEOUT, 0);
		waitpid(k, &st, 0);
		if (!WIFEXITED(st) || WEXITSTATUS(st)) bad++;
		close(fd); close(q[0]); close(q[1]);
	}
	CHECK(bad == 0, "300 fork/exit race iterations, bad=%d", bad);

	/* 8. kernel log scan */
	sync();
	char buf[8192]; int hits = 0; ssize_t n;
	while ((n = read(kf, buf, sizeof buf - 1)) > 0) {
		buf[n] = 0;
		if (strstr(buf, "BUG") || strstr(buf, "WARNING") || strstr(buf, "lockdep") || strstr(buf, "Call Trace") || strstr(buf, "bad page") || strstr(buf, "possible circular")) { hits++; printf("KMSG: %s", buf); }
	}
	CHECK(hits == 0, "no kernel BUG/WARNING/lockdep lines (%d)", hits);
	printf("RESULT: %s fails=%d\n", fails ? "FAILED" : "ALL PASSED", fails);
	fflush(stdout);
	reboot(RB_POWER_OFF);
	return 0;
}
