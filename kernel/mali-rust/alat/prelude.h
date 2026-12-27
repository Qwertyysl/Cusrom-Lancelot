/* after the includes of every driver file: macros whose kernel form is inline asm */
#ifndef CMP_DECL
#define CMP_DECL
extern int cmp_warn(int cond, const char *file, int line);
extern int cmp_warn_once(int cond, const char *file, int line);
extern void cmp_bug(const char *file, int line) __attribute__((noreturn));
extern void cmp_mb(void), cmp_rmb(void), cmp_wmb(void), cmp_smp_mb(void), cmp_smp_rmb(void), cmp_smp_wmb(void);
extern void cmp_might_sleep(void);
extern int cmp_cond_resched(void);
extern struct task_struct *cmp_current(void);
extern int cmp_static_key_on(struct static_key *k);
#endif
#undef WARN
#undef WARN_ON
#undef WARN_ONCE
#undef WARN_ON_ONCE
#undef BUG
#undef BUG_ON
#undef smp_mb
#undef smp_rmb
#undef smp_wmb
#undef mb
#undef rmb
#undef wmb
#undef dma_wmb
#undef dma_rmb
#undef might_sleep
#undef cond_resched
#undef current
#define WARN_ON(c) cmp_warn(!!(c), __FILE__, __LINE__)
#define WARN(c, fmt, ...) ({ int __w = !!(c); if (__w) { printk(fmt, ##__VA_ARGS__); cmp_warn(1, __FILE__, __LINE__); } __w; })
#define WARN_ON_ONCE(c) cmp_warn_once(!!(c), __FILE__, __LINE__)
#define WARN_ONCE(c, fmt, ...) cmp_warn_once(!!(c), __FILE__, __LINE__)
#define BUG() cmp_bug(__FILE__, __LINE__)
#define BUG_ON(c) do { if (c) BUG(); } while (0)
#define mb() cmp_mb()
#define rmb() cmp_rmb()
#define wmb() cmp_wmb()
#define smp_mb() cmp_smp_mb()
#define smp_rmb() cmp_smp_rmb()
#define smp_wmb() cmp_smp_wmb()
#define might_sleep() cmp_might_sleep()
#define cond_resched() cmp_cond_resched()
#define current cmp_current()
#undef container_of
#define container_of(ptr, type, member) ({ void *__mptr = (void *)(ptr); ((type *)(__mptr - offsetof(type, member))); })
#undef ARRAY_SIZE
#define ARRAY_SIZE(a) (sizeof(a) / sizeof((a)[0]))
#undef static_branch_unlikely
#undef static_branch_likely
#define static_branch_unlikely(x) cmp_static_key_on(&(x)->key)
#define static_branch_likely(x) cmp_static_key_on(&(x)->key)
#undef ___wait_event
#define ___wait_event(wq_head, condition, state, exclusive, ret, cmd) ({ \
	struct wait_queue_entry __wq_entry; \
	long __ret = ret; \
	int __intr = 0; \
	init_wait_entry(&__wq_entry, exclusive ? WQ_FLAG_EXCLUSIVE : 0); \
	for (;;) { \
		long __int = prepare_to_wait_event(&wq_head, &__wq_entry, state); \
		if (condition) \
			break; \
		if (___wait_is_interruptible(state) && __int) { \
			__ret = __int; \
			__intr = 1; \
			break; \
		} \
		cmd; \
	} \
	if (!__intr) \
		finish_wait(&wq_head, &__wq_entry); \
	__ret; \
})
#undef kunmap_atomic
#define kunmap_atomic(addr) __kunmap_atomic(addr)
/* file-level kernel macros live in the C companion (cusrom_mali_kernel.c) */
#undef EXPORT_SYMBOL
#undef EXPORT_SYMBOL_GPL
#undef EXPORT_TRACEPOINT_SYMBOL_GPL
#undef module_param
#undef module_param_array
#undef module_param_cb
#undef MODULE_PARM_DESC
#undef MODULE_DEVICE_TABLE
#undef module_platform_driver
#undef module_init
#undef module_exit
#undef MODULE_LICENSE
#undef MODULE_VERSION
#undef MODULE_SOFTDEP
#define CMP_NONE struct cmp_none
#define EXPORT_SYMBOL(x) CMP_NONE
#define EXPORT_SYMBOL_GPL(x) CMP_NONE
#define EXPORT_TRACEPOINT_SYMBOL_GPL(x) CMP_NONE
#define module_param(...) CMP_NONE
#define module_param_array(...) CMP_NONE
#define module_param_cb(n, ops, arg, perm) const void *cmp_keep_##n = ops
#define MODULE_PARM_DESC(...) CMP_NONE
#define MODULE_DEVICE_TABLE(...) CMP_NONE
#define module_platform_driver(d) struct platform_driver *cmp_keep_##d = &d
#define module_init(...) CMP_NONE
#define module_exit(...) CMP_NONE
#define MODULE_LICENSE(...) CMP_NONE
#define MODULE_VERSION(...) CMP_NONE
#define MODULE_SOFTDEP(...) CMP_NONE
#ifndef CMP_DECL2
#define CMP_DECL2
extern unsigned int cmp_readl(const volatile void *addr);
extern void cmp_writel(unsigned int v, volatile void *addr);
extern int cmp_get_user(void *to, const void *from, unsigned long n);
extern int cmp_put_user(void *to, const void *from, unsigned long n);
#endif
#undef readl
#undef writel
#undef get_user
#undef put_user
#define readl(a) cmp_readl(a)
#define writel(v, a) cmp_writel(v, a)
#define get_user(x, p) ({ __typeof__(*(p)) __g; int __e = cmp_get_user(&__g, (p), sizeof(__g)); (x) = __g; __e; })
#define put_user(x, p) ({ __typeof__(*(p)) __g = (x); cmp_put_user((p), &__g, sizeof(__g)); })
#undef BUILD_BUG_ON
#undef BUILD_BUG_ON_MSG
#undef compiletime_assert
#define BUILD_BUG_ON(c) do { } while (0)
#define BUILD_BUG_ON_MSG(c, m) do { } while (0)
#define compiletime_assert(c, m) do { } while (0)
#ifndef CMP_DECL3
#define CMP_DECL3
extern unsigned int cmp_load_acquire(const unsigned int *p);
extern void cmp_store_release(unsigned int *p, unsigned int v);
#endif
#undef smp_store_release
#undef smp_load_acquire
#define smp_load_acquire(p) ({ typedef char __t[sizeof(*(p)) == 4 ? 1 : -1]; (__typeof__(*(p)))cmp_load_acquire((const unsigned int *)(p)); })
#define smp_store_release(p, v) do { typedef char __t[sizeof(*(p)) == 4 ? 1 : -1]; cmp_store_release((unsigned int *)(p), (unsigned int)(v)); } while (0)
