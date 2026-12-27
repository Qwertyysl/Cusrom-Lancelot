// SPDX-License-Identifier: GPL-2.0
/*
 * Software model of a job-manager Mali (G52 r1p0, 2 cores) for the QEMU test.
 *
 * Models: IRQs, power domains, reset, cache clean, counter samples, address
 * spaces with a real walk of the page tables the driver wrote, translation
 * and permission faults with retry, and the three job slots with their NEXT
 * registers, soft stop and hard stop.
 *
 * Job types understood: 1 NULL (payload u32: run time in microseconds),
 * 2 WRITE_VALUE (payload u64 address, u32 type, u32 0, u64 value; 8 bytes),
 * 3 HANG (payload u32: 0 stops on a hard stop, 1 only on a GPU reset).
 *
 * Writing "d<pages>" to /proc/cusrom_model returns the fd of a new dma-buf.
 */
#define CUSROM_MODEL_SELF
#include <linux/kernel.h>
#include <linux/mm.h>
#include <linux/module.h>
#include <linux/dma-buf.h>
#include <linux/hrtimer.h>
#include <linux/interrupt.h>
#include <linux/irq.h>
#include <linux/of_irq.h>
#include <linux/proc_fs.h>
#include <linux/scatterlist.h>
#include <linux/seq_file.h>
#include <linux/slab.h>
#include <linux/uaccess.h>
#include <linux/vmalloc.h>
#include "cusrom_model.h"

#define MFG_PHYS 0x0d000000UL
#define GPU_PHYS 0x0d040000UL
#define NAS 8
#define NSLOT 3
#define R(o) m.r[(o) / 4]
#define R64(o) ((u64)R(o) | (u64)R((o) + 4) << 32)
#define JS(s, o) (0x1800 + (s) * 0x80 + (o))
#define AS(n, o) (0x2400 + (n) * 0x40 + (o))
#define PA_MASK 0x0000fffffffff000ULL

enum { I_GPU, I_MMU, I_JOB };
struct slot {
	struct hrtimer t;
	int act, stall_as;	/* running; waiting for this AS, -1 if not */
	int failed;		/* no new job until the interrupt is cleared */
	u64 pc;
	int hang;		/* 1: until a hard stop, 2: until a reset */
	u32 us, want;		/* run time, and the run time the job asked for */
};
static struct {
	raw_spinlock_t l;
	u32 r[0x4000 / 4], mfg[0x400];
	u64 tab[NAS], cfg[NAS];
	struct slot s[NSLOT];
	u32 js_state, sample, irq_n[3];
	int virq[3];
	/* counters for /proc/cusrom_model */
	u32 jobs, writes, faults, resets, stops, cleans, samples;
	u32 slow_us;
	int bufs;
} m;

static const u16 raw_reg[3] = { 0x20, 0x2000, 0x1000 };

/* call without the lock */
static void lines(void)
{
	unsigned long f;
	int i, p[3];

	raw_spin_lock_irqsave(&m.l, f);
	for (i = 0; i < 3; i++)
		p[i] = !!(R(raw_reg[i]) & R(raw_reg[i] + 8));
	raw_spin_unlock_irqrestore(&m.l, f);
	for (i = 0; i < 3; i++)
		if (p[i] && m.virq[i]) {
			m.irq_n[i]++;
			irq_set_irqchip_state(m.virq[i], IRQCHIP_STATE_PENDING, true);
		}
}

/* 0, or the fault code; *pa is valid when it returns 0 */
static int walk(int as, u64 va, bool wr, phys_addr_t *pa)
{
	u64 t = m.tab[as], e;
	int lv;

	if ((m.cfg[as] & 0xf) != 6)
		return 0x100;
	t &= PA_MASK;
	for (lv = 0; lv < 4; lv++) {
		int sh = 39 - 9 * lv;

		if (!pfn_valid(t >> PAGE_SHIFT))
			return 0x100;
		e = READ_ONCE(((u64 *)phys_to_virt(t))[(va >> sh) & 511]);
		if (lv == 3 ? (e & 3) != 3 : !(e & 1))
			return 0xc0 + lv;
		if (lv == 3 || (e & 3) == 1) {
			if (!(e & (1 << 10)))
				return 0xd8 + lv;
			if (!(e & (1 << 6)) || (wr && (e & (1 << 7))))
				return 0xc8 + lv;
			*pa = (e & PA_MASK & ~((1ULL << sh) - 1)) | (va & ((1ULL << sh) - 1));
			return pfn_valid(*pa >> PAGE_SHIFT) ? 0 : 0x100;
		}
		t = e & PA_MASK;
	}
	return 0x100;
}

static int gpu_rw(int as, u64 va, void *b, int n, bool wr, u64 *bad)
{
	phys_addr_t p;
	int e;

	while (n) {
		int k = min_t(int, n, PAGE_SIZE - (va & ~PAGE_MASK));

		e = walk(as, va, wr, &p);
		if (e) {
			*bad = va;
			return e;
		}
		if (wr)
			memcpy(phys_to_virt(p), b, k);
		else
			memcpy(b, phys_to_virt(p), k);
		n -= k; va += k; b += k;
	}
	return 0;
}

static void start(int s)
{
	struct slot *q = &m.s[s];
	u32 h[9] = { 0 };
	u64 bad;
	u32 us = m.slow_us ? m.slow_us : 60;

	if (q->act || q->failed || R(JS(s, 0x60)) != 1)
		return;
	R(JS(s, 0x00)) = R(JS(s, 0x40)); R(JS(s, 0x04)) = R(JS(s, 0x44));
	R(JS(s, 0x10)) = R(JS(s, 0x50)); R(JS(s, 0x14)) = R(JS(s, 0x54));
	R(JS(s, 0x18)) = R(JS(s, 0x58)); R(JS(s, 0x1c)) = R(JS(s, 0x5c));
	R(JS(s, 0x60)) = 0;
	R(JS(s, 0x24)) = 8;
	q->act = 1; q->stall_as = -1; q->pc = R64(JS(s, 0x00));
	if (!gpu_rw(R(JS(s, 0x18)) & 0xf & (NAS - 1), q->pc, h, 36, false, &bad) &&
	    ((h[4] >> 1) & 127) == 1 && h[8]) {
		us = min(h[8], 2000000U);
		q->want = us;
	} else {
		q->want = 0;
	}
	q->us = us;
	q->hang = ((h[4] >> 1) & 127) == 3 ? 1 + (h[8] == 1) : 0;
	if (q->hang)
		return;
	hrtimer_start(&q->t, us * 1000ULL, HRTIMER_MODE_REL);
}

static void finish(int s, u32 st)
{
	struct slot *q = &m.s[s];

	q->act = 0; q->stall_as = -1;
	R(JS(s, 0x24)) = st;
	R(JS(s, 0x08)) = q->pc; R(JS(s, 0x0c)) = q->pc >> 32;
	if (st != 1) {
		q->failed = 1;
		R(0x1000) |= 1 << (s + 16);
	} else {
		R(0x1000) |= 1 << s;
		m.jobs++;
	}
	start(s);
}

static enum hrtimer_restart run(struct hrtimer *t)
{
	struct slot *q = container_of(t, struct slot, t);
	int s = q - m.s, as, e = 0, wr = 0, n = 0;
	unsigned long f;
	u64 bad = 0;

	raw_spin_lock_irqsave(&m.l, f);
	if (!q->act || q->hang)
		goto out;
	as = R(JS(s, 0x18)) & (NAS - 1);
	while (q->pc && n++ < 4096) {
		u32 h[16], one = 1;

		wr = 0;
		e = gpu_rw(as, q->pc, h, 32, false, &bad);
		if (e)
			break;
		if (((h[4] >> 1) & 127) == 2) {
			e = gpu_rw(as, q->pc, h, 56, false, &bad);
			if (e)
				break;
			wr = 1;
			e = gpu_rw(as, h[8] | (u64)h[9] << 32, &h[12], 8, true, &bad);
			if (e)
				break;
			m.writes++;
		} else if (((h[4] >> 1) & 127) != 1) {
			finish(s, 0x40);
			goto out;
		}
		wr = 1;
		e = gpu_rw(as, q->pc, &one, 4, true, &bad);
		if (e)
			break;
		q->pc = h[6] | (u64)h[7] << 32;
	}
	if (!e) {
		finish(s, 1);
	} else if (e == 0x100) {
		finish(s, 0x48);
	} else {
		m.faults++;
		q->stall_as = as;
		if (!(R(0x2000) & (1 << as))) {
			R(AS(as, 0x1c)) = e | (wr ? 3 : 2) << 8;
			R(AS(as, 0x20)) = bad; R(AS(as, 0x24)) = bad >> 32;
			R(0x2000) |= 1 << as;
		}
	}
out:
	raw_spin_unlock_irqrestore(&m.l, f);
	lines();
	return HRTIMER_NORESTART;
}

static void as_cmd(int as, u32 c)
{
	int s;

	if (c == 1) {
		m.tab[as] = R64(AS(as, 0)); m.cfg[as] = R64(AS(as, 0x30));
	}
	if (c < 3 && c != 1)
		return;
	for (s = 0; s < NSLOT; s++)
		if (m.s[s].act && m.s[s].stall_as == as) {
			m.s[s].stall_as = -1;
			hrtimer_start(&m.s[s].t, 20000, HRTIMER_MODE_REL);
		}
}

static void sample(void)
{
	u64 va = R64(0x60), bad;
	int as = R(0x68) >> 4 & (NAS - 1), b, i;
	u32 c[64];

	m.sample++; m.samples++;
	/* job manager, tiler, one L2, two shader cores */
	for (b = 0; b < 5; b++) {
		static const u8 en[5] = { 0, 2, 4, 1, 1 };

		for (i = 0; i < 64; i++)
			c[i] = i < 4 ? 0 : b * 1000 + i * (m.sample & 3);
		c[2] = R(0x6c + en[b] * 4);
		if (gpu_rw(as, va + b * 256, c, 256, true, &bad))
			pr_err("model: counter sample to a bad address %llx\n", bad);
	}
	R(0x20) |= 1 << 16;
}

static void reset(void)
{
	int i;

	m.resets++;
	for (i = 0; i < NSLOT; i++) {
		m.s[i].act = m.s[i].failed = 0;
		m.s[i].stall_as = -1;
	}
	memset(m.r, 0, sizeof(m.r)); memset(m.tab, 0, sizeof(m.tab)); memset(m.cfg, 0, sizeof(m.cfg));
	m.js_state = 0;
	R(0x000) = 0x74021000;		/* arch 7.4, product 2, r1p0 */
	R(0x004) = 0x07110206; R(0x00c) = 0x809; R(0x010) = 1; R(0x014) = 0x2830;
	R(0x018) = 0xff; R(0x01c) = 7;
	R(0x0a0) = 0x180; R(0x0a4) = 0x180; R(0x0a8) = 0x180; R(0x0ac) = 0x0a040400 | 0x6000;
	R(0x0b0) = 0xfe001e; R(0x0b4) = 0xffff; R(0x0b8) = 0x9f81ffff;
	R(0x0c0) = 0x20e; R(0x0c4) = 0x1fe; R(0x0c8) = 0x7e;
	R(0x100) = 3; R(0x110) = 1; R(0x120) = 1; R(0xe00) = 1;
	R(0x300) = 3;
	R(0x20) = 1 << 8;
}

static u32 rd(u32 o)
{
	u64 t;

	switch (o) {
	case 0x02c: return R(0x020) & R(0x028);
	case 0x100c: return R(0x1000) & R(0x1008);
	case 0x200c: return R(0x2000) & R(0x2008);
	case 0x1010: return m.js_state;
	case 0x090: case 0x094: case 0x098: case 0x09c:
		t = ktime_get_mono_fast_ns() / (o < 0x98 ? 2 : 77);
		return o & 4 ? t >> 32 : t;
	}
	return o < 0x4000 ? R(o) : 0;
}

static void wr(u32 o, u32 v)
{
	int s, i;

	if (o == 0x030) {
		switch (v & 0xff) {
		case 1: case 2: reset(); break;
		case 4: sample(); break;
		case 5: R(0x034) |= 1 << 6; break;
		case 6: R(0x034) &= ~(1 << 6); break;
		case 7: case 8: m.cleans++; R(0x038)++; R(0x20) |= 1 << 17; break;
		}
	} else if (o == 0x20 || o == 0x1000 || o == 0x2000) {
		R(o) |= v;
	} else if (o == 0x24 || o == 0x2004) {
		R(o - 4) &= ~v;
	} else if (o == 0x1004) {
		R(0x1000) &= ~v;
		for (s = 0; s < NSLOT; s++)
			if ((v | v >> 16) & (1 << s)) {
				if (v & (1 << (s + 16)))
					m.s[s].failed = 0;
				start(s);
				m.js_state &= ~(0x10001 << s);
				m.js_state |= m.s[s].act << s | (R(JS(s, 0x60)) == 1) << (s + 16);
			}
	} else if (o >= 0x180 && o < 0x200 && !(o & 0xf)) {
		static const u16 pres[4] = { 0x100, 0x110, 0x120, 0 };

		i = (o >> 4) & 3;
		if (i < 3) {
			if (o < 0x1c0) {
				R(0x140 + i * 16) |= v & R(pres[i]);
				/* the tiler and the shaders pull up the first L2 */
				if (v)
					R(0x160) |= 1;
			} else {
				R(0x140 + i * 16) &= ~v;
				if (i == 2 && !R(0x160))
					R(0x140) = R(0x150) = 0;
			}
			if (v)
				R(0x20) |= 3 << 9;
		}
	} else if (o == 0xe20 || o == 0xe30) {
		if (o == 0xe20)
			R(0xe10) |= v & R(0xe00);
		else
			R(0xe10) &= ~v;
		if (v)
			R(0x20) |= 3 << 9;
	} else if (o >= 0x1800 && o < 0x1800 + NSLOT * 0x80) {
		s = (o - 0x1800) / 0x80;
		R(o) = v;
		i = o & 0x7f;
		if (i == 0x60) {
			start(s);
		} else if (i == 0x20 && m.s[s].act && v >= 2) {
			int fl = !!(R(JS(s, 0x18)) & (1 << 11));

			if (m.s[s].hang > !!(v & 1))
				return;
			if (v < 4 || (v >> 1 & 1) == fl) {
				struct slot *q = &m.s[s];
				u32 left = ktime_to_us(hrtimer_get_remaining(&q->t)) > 0 ?
					ktime_to_us(hrtimer_get_remaining(&q->t)) : 0;
				u64 bad;

				/* like a real job, a NULL job keeps the progress it made */
				if (q->us == q->want && q->us)
					gpu_rw(R(JS(s, 0x18)) & (NAS - 1), q->pc + 32, &left, 4, true, &bad);
				m.stops++;
				finish(s, v & 1 ? 4 : 3);
			}
		}
	} else if (o >= 0x2400 && o < 0x2400 + NAS * 0x40) {
		i = o & 0x3f;
		if (i != 0x28 && i != 0x1c)
			R(o) = v;
		if (i == 0x18)
			as_cmd((o - 0x2400) / 0x40, v);
	} else if (o == 0x28 || o == 0x1008 || o == 0x2008 || (o >= 0x48 && o < 0x80) || o == 0x304 ||
		   (o >= 0xf00 && o < 0xf10) || (o >= 0x2c0 && o < 0x2cc)) {
		R(o) = v;
	} else {
		pr_warn("model: write %x to register %x\n", v, o);
	}
}

static phys_addr_t phys(const volatile void __iomem *a)
{
	return ((phys_addr_t)vmalloc_to_pfn((void *)a) << PAGE_SHIFT) | ((unsigned long)a & ~PAGE_MASK);
}

u32 cusrom_model_readl(const volatile void __iomem *a)
{
	phys_addr_t p = phys(a);
	unsigned long f;
	u32 v;

	if (p >= MFG_PHYS && p < MFG_PHYS + 0x1000)
		return (p & 0xfff) == 0x178 ? 4 : m.mfg[(p & 0xfff) / 4];
	if (p < GPU_PHYS || p >= GPU_PHYS + 0x4000) {
		WARN_ONCE(1, "model: read outside the GPU %pa\n", &p);
		return 0;
	}
	raw_spin_lock_irqsave(&m.l, f);
	v = rd(p - GPU_PHYS);
	raw_spin_unlock_irqrestore(&m.l, f);
	return v;
}

void cusrom_model_writel(u32 v, volatile void __iomem *a)
{
	phys_addr_t p = phys(a);
	unsigned long f;

	if (p >= MFG_PHYS && p < MFG_PHYS + 0x1000) {
		m.mfg[(p & 0xfff) / 4] = v;
		return;
	}
	if (p < GPU_PHYS || p >= GPU_PHYS + 0x4000) {
		WARN_ONCE(1, "model: write outside the GPU %pa\n", &p);
		return;
	}
	raw_spin_lock_irqsave(&m.l, f);
	wr(p - GPU_PHYS, v);
	raw_spin_unlock_irqrestore(&m.l, f);
	lines();
}

/* page tables of every active address space: entry count and a hash without the physical addresses */
static void tab(u64 t, int lv, u64 va, u64 *n, u64 *h)
{
	int i;

	for (i = 0; i < 512; i++) {
		u64 e = READ_ONCE(((u64 *)phys_to_virt(t & PA_MASK))[i]), v = va | (u64)i << (39 - 9 * lv);

		if (!(e & 1))
			continue;
		n[lv]++;
		*h = (*h ^ v ^ (e & ~PA_MASK)) * 0x100000001b3ULL;
		if (lv < 3 && (e & 3) == 3 && pfn_valid((e & PA_MASK) >> PAGE_SHIFT))
			tab(e, lv + 1, v, n, h);
	}
}

static int show(struct seq_file *f, void *p)
{
	int i;

	seq_printf(f, "jobs %u writes %u faults %u resets %u stops %u samples %u\nabufs left %d\n",
		   m.jobs, m.writes, m.faults, m.resets, m.stops, m.samples, m.bufs);
	for (i = 0; i < NAS; i++) {
		u64 n[4] = { 0 }, h = 0xcbf29ce484222325ULL;

		if ((m.cfg[i] & 0xf) != 6)
			continue;
		tab(m.tab[i], 0, 0, n, &h);
		seq_printf(f, "as cfg %llx entries %llu %llu %llu %llu hash %016llx\n", m.cfg[i], n[0], n[1], n[2], n[3], h);
	}
	return 0;
}

/* a plain dma-buf, as gralloc would give */
struct buf { int n; struct page *p[]; };

static struct sg_table *buf_map(struct dma_buf_attachment *a, enum dma_data_direction d)
{
	struct buf *b = a->dmabuf->priv;
	struct sg_table *t = kzalloc(sizeof(*t), GFP_KERNEL);
	int e = t ? sg_alloc_table_from_pages(t, b->p, b->n, 0, (size_t)b->n << PAGE_SHIFT, GFP_KERNEL) : -ENOMEM;

	if (!e && !dma_map_sg(a->dev, t->sgl, t->orig_nents, d))
		e = -EIO;
	return e ? ERR_PTR(e) : t;
}

static void buf_unmap(struct dma_buf_attachment *a, struct sg_table *t, enum dma_data_direction d)
{
	dma_unmap_sg(a->dev, t->sgl, t->orig_nents, d);
	sg_free_table(t);
	kfree(t);
}

static void buf_release(struct dma_buf *d)
{
	struct buf *b = d->priv;

	while (b->n--)
		__free_page(b->p[b->n]);
	kfree(b);
	m.bufs--;
}

static void *buf_kmap(struct dma_buf *d, unsigned long i) { return page_address(((struct buf *)d->priv)->p[i]); }

static int buf_mmap(struct dma_buf *d, struct vm_area_struct *v)
{
	struct buf *b = d->priv;
	unsigned long a;
	int i = v->vm_pgoff, e = 0;

	for (a = v->vm_start; !e && a < v->vm_end; a += PAGE_SIZE, i++)
		e = i < b->n ? vm_insert_page(v, a, b->p[i]) : -EINVAL;
	return e;
}

static const struct dma_buf_ops buf_ops = {
	.map_dma_buf = buf_map, .unmap_dma_buf = buf_unmap, .release = buf_release, .map = buf_kmap, .mmap = buf_mmap,
};

static int buf_new(int n)
{
	DEFINE_DMA_BUF_EXPORT_INFO(x);
	struct buf *b;
	struct dma_buf *d;

	if (n < 1 || n > 4096)
		return -EINVAL;
	b = kzalloc(sizeof(*b) + n * sizeof(b->p[0]), GFP_KERNEL);
	while (b && b->n < n && (b->p[b->n] = alloc_page(GFP_KERNEL | __GFP_ZERO)))
		b->n++;
	x.ops = &buf_ops; x.size = (size_t)n << PAGE_SHIFT; x.flags = O_RDWR; x.priv = b;
	d = b && b->n == n ? dma_buf_export(&x) : ERR_PTR(-ENOMEM);
	if (IS_ERR(d))
		return PTR_ERR(d);
	m.bufs++;
	return dma_buf_fd(d, O_CLOEXEC);
}

static ssize_t set(struct file *f, const char __user *b, size_t n, loff_t *o)
{
	char k[16] = "";
	int e, v;

	if (n < sizeof(k) && !copy_from_user(k, b, n) && k[0] == 'd')
		return kstrtoint(k + 1, 0, &v) ? -EINVAL : buf_new(v);
	e = kstrtou32_from_user(b, n, 0, &m.slow_us);

	return e ? e : n;
}

static int opn(struct inode *i, struct file *f) { return single_open(f, show, NULL); }
static const struct file_operations fops = {
	.open = opn, .read = seq_read, .write = set, .llseek = seq_lseek, .release = single_release,
};

static int __init model_init(void)
{
	struct device_node *n = of_find_compatible_node(NULL, NULL, "arm,mali-valhall");
	int i;

	raw_spin_lock_init(&m.l);
	for (i = 0; i < NSLOT; i++) {
		hrtimer_init(&m.s[i].t, CLOCK_MONOTONIC, HRTIMER_MODE_REL);
		m.s[i].t.function = run;
	}
	for (i = 0; n && i < 3; i++)
		m.virq[i] = irq_of_parse_and_map(n, i);
	reset();
	m.resets = 0; R(0x20) = 0;
	proc_create("cusrom_model", 0666, NULL, &fops);
	pr_info("model: Mali-G52 ready, irq %d %d %d\n", m.virq[0], m.virq[1], m.virq[2]);
	return 0;
}
fs_initcall(model_init);
