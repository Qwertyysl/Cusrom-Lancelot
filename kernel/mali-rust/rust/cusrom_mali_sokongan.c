/* SPDX-License-Identifier: GPL-2.0 */
/*
 * C side of the Rust Mali driver (cusrom_mali_penuh). Generated, do not edit.
 *
 * cmh_*: kernel functions that only exist as inline code or macros in the headers
 * cmt_*: addresses handed to the kernel as callbacks; the symbol is the CFI jump table
 *        entry, so an indirect call from the kernel passes its CFI check
 * cmp_*: barriers, WARN and register access
 */
#define CUSROM_MALI_SOKONGAN 1
#include <linux/debugfs.h>
#include <mali_kbase.h>
#include <mali_kbase_as_fault_debugfs.h>
#include <device/mali_kbase_device.h>
#include <mali_kbase_cache_policy.h>
#include <backend/gpu/mali_kbase_cache_policy_backend.h>
#include <mali_kbase_ccswe.h>
#include <mali_kbase_linux.h>
#include <linux/math64.h>
#include <linux/time.h>
#include <mali_kbase_config_defaults.h>
#include <linux/clk.h>
#include <asm/div64.h>
#include <backend/gpu/mali_kbase_clk_rate_trace_mgr.h>
#include <mali_kbase_defs.h>
#include <linux/ioport.h>
#include <linux/of.h>
#include <linux/of_address.h>
#include <linux/device.h>
#include <linux/delay.h>
#include <linux/spinlock.h>
#include <mali_kbase_config.h>
#include <platform/mt6768/mali_kbase_cpu_mt6768.h>
#include <platform/mt6768/mali_kbase_config_platform.h>
#include <platform/mtk_platform_common.h>
#include <ged_dvfs.h>
#include <mtk_gpufreq.h>
#include <mtk_gpu_log.h>
#include <mtk_idle.h>
#include <linux/version.h>
#include <gpu/mali_kbase_gpu_regmap.h>
#include <mali_kbase_mem_linux.h>
#include <mali_kbase_ctx_sched.h>
#include <mali_kbase_mem_pool_group.h>
#include <tl/mali_kbase_timeline.h>
#include <mmu/mali_kbase_mmu.h>
#include <context/mali_kbase_context_internal.h>
#include <mali_kbase_dma_fence.h>
#include <mali_kbase_kinstr_jm.h>
#include <mali_kbase_gator.h>
#include <mali_kbase_mem_profile_debugfs_buf_size.h>
#include <mali_kbase_mem.h>
#include <mali_kbase_mem_pool_debugfs.h>
#include <mali_kbase_debugfs_helper.h>
#include <mali_kbase_regs_history_debugfs.h>
#include <mali_kbase_hwaccess_backend.h>
#include <mali_kbase_hwaccess_time.h>
#include <mali_kbase_reset_gpu.h>
#include <uapi/gpu/arm/midgard/mali_kbase_ioctl.h>
#include <mali_kbase_hwcnt_context.h>
#include <mali_kbase_hwcnt_virtualizer.h>
#include <mali_kbase_hwcnt_legacy.h>
#include <mali_kbase_vinstr.h>
#include <mali_kbase_cs_experimental.h>
#include <backend/gpu/mali_kbase_pm_internal.h>
#include <mali_kbase_dvfs_debugfs.h>
#include <linux/module.h>
#include <linux/init.h>
#include <linux/poll.h>
#include <linux/kernel.h>
#include <linux/errno.h>
#include <linux/platform_device.h>
#include <linux/of_platform.h>
#include <linux/miscdevice.h>
#include <linux/list.h>
#include <linux/semaphore.h>
#include <linux/fs.h>
#include <linux/uaccess.h>
#include <linux/interrupt.h>
#include <linux/mm.h>
#include <linux/compat.h>
#include <linux/mman.h>
#include <mali_kbase_hw.h>
#include <linux/clk-provider.h>
#include <linux/log2.h>
#include <linux/pm_opp.h>
#include <linux/pm_runtime.h>
#include <context/mali_kbase_context.h>
#include <mali_kbase_caps.h>
#include <mali_linux_trace.h>
#include <linux/io.h>
#include <tl/mali_kbase_tracepoints.h>
#include <mali_kbase_hwaccess_jm.h>
#include <mali_kbase_debug_job_fault.h>
#include <debug/mali_kbase_debug_ktrace_internal.h>
#include <debug/backend/mali_kbase_debug_ktrace_jm.h>
#include <mali_kbase_debug_mem_view.h>
#include <linux/file.h>
#include <linux/seq_file.h>
#include <linux/slab.h>
#include <linux/dma-mapping.h>
#include <linux/types.h>
#include <linux/oom.h>
#include <mali_kbase_hwaccess_instr.h>
#include <linux/priority_control_manager.h>
#include <device/mali_kbase_device_internal.h>
#include <backend/gpu/mali_kbase_irq_internal.h>
#include <gpu/mali_kbase_gpu_fault.h>
#include <backend/gpu/mali_kbase_instr_internal.h>
#include <backend/gpu/mali_kbase_jm_internal.h>
#include <backend/gpu/mali_kbase_js_internal.h>
#include <mali_kbase_dummy_job_wa.h>
#include <linux/firmware.h>
#include <mali_kbase_debug.h>
#include <linux/atomic.h>
#include <mali_kbase_fence.h>
#include <mali_kbase_fence_defs.h>
#include <mali_kbase_gator_api.h>
#include <mali_kbase_gator_hwcnt_names.h>
#include <mali_kbase_hwcnt_types.h>
#include <mali_kbase_hwcnt_gpu.h>
#include <mali_kbase_gpuprops.h>
#include <mali_kbase_hwaccess_gpuprops.h>
#include <linux/moduleparam.h>
#include <mali_base_hwconfig_features.h>
#include <mali_base_hwconfig_issues.h>
#include <mali_kbase_hwcnt_accumulator.h>
#include <mali_kbase_hwcnt_backend.h>
#include <linux/mutex.h>
#include <mali_kbase_hwcnt_backend_jm.h>
#include <backend/gpu/mali_kbase_pm_ca.h>
#include <linux/dma-buf.h>
#include <linux/random.h>
#include <linux/ratelimit.h>
#include <linux/sched/signal.h>
#include <mali_kbase_jm.h>
#include <mali_kbase_js.h>
#include <uapi/gpu/arm/midgard/mali_kbase_kinstr_jm_reader.h>
#include <backend/gpu/mali_kbase_jm_rb.h>
#include <asm/barrier.h>
#include <linux/anon_inodes.h>
#include <linux/circ_buf.h>
#include <linux/kref.h>
#include <linux/ktime.h>
#include <linux/rculist_bl.h>
#include <linux/wait.h>
#include <mali_kbase_bits.h>
#include <backend/gpu/mali_kbase_l2_mmu_config.h>
#include <linux/bug.h>
#include <mali_kbase_native_mgm.h>
#include <mali_kbase_trace_gpu_mem.h>
#include <linux/kmemleak.h>
#include <linux/shrinker.h>
#include <linux/cache.h>
#include <linux/memory_group_manager.h>
#include <linux/highmem.h>
#include <backend/gpu/mali_kbase_instr_defs.h>
#include <mmu/mali_kbase_mmu_hw.h>
#include <mmu/mali_kbase_mmu_internal.h>
#include <linux/bitops.h>
#include <linux/gfp.h>
#include <mali_kbase_pm.h>
#include <backend/gpu/mali_kbase_devfreq.h>
#include <mali_kbase_smc.h>
#include <backend/gpu/mali_kbase_pm_defs.h>
#include <asm/cacheflush.h>
#include <uapi/gpu/arm/midgard/mali_base_kernel.h>
#include <linux/pfn.h>
#include <linux/sched.h>
#include <linux/workqueue.h>
#include <mali_kbase_sync.h>
#include <linux/fdtable.h>
#include <linux/sync_file.h>
#include <tl/mali_kbase_timeline_priv.h>
#include <linux/string.h>
#include <linux/stringify.h>
#include <linux/timer.h>
#include <tl/mali_kbase_tlstream.h>
#include <tl/mali_kbase_tl_serialize.h>
#include <uapi/gpu/arm/midgard/mali_kbase_hwcnt_reader.h>
#include <mali_malisw.h>
#include <linux/fcntl.h>
#include <linux/hrtimer.h>
#include <platform/mtk_mfg_counter.h>
#include <platform/mtk_platform_common/mtk_gpu_dvfs.h>
#include <mtk_gpu_utility.h>
#include <platform/mtk_platform_common/mtk_gpu_power_sspm_ipi.h>
#include <string.h>
#include <linux/proc_fs.h>
#include <mali_power_gpu_frequency_trace.h>
#include "cusrom_mali_unit.h"

#pragma clang diagnostic ignored "-Wmissing-prototypes"
#pragma clang diagnostic ignored "-Wvisibility"

struct GPU_PMU;
struct attribute;
struct clk;
struct dentry;
struct device;
struct device_attribute;
struct device_node;
struct dma_fence;
struct dma_fence_cb;
struct file;
struct file_operations;
struct hlist_bl_head;
struct hlist_bl_node;
struct hrtimer;
struct inode;
struct kbase_clk_rate_listener;
struct kbase_context;
struct kbase_device;
struct kbase_fault;
struct kbase_hwcnt_backend;
struct kbase_hwcnt_backend_info;
struct kbase_hwcnt_dump_buffer;
struct kbase_hwcnt_enable_map;
struct kbase_hwcnt_metadata;
struct kbase_jd_atom;
struct kbase_mmu_setup;
struct kbase_mmu_table;
struct kbase_reg_zone;
struct kbase_va_region;
struct kernel_param;
struct kobj_attribute;
struct kobject;
struct kref;
struct list_head;
struct memory_group_manager_device;
struct mm_struct;
struct mutex;
struct notifier_block;
struct page;
struct platform_device;
struct poll_table_struct;
struct protected_mode_device;
struct rb_node;
struct resource;
struct scatterlist;
struct semaphore;
struct seq_file;
struct shrink_control;
struct shrinker;
struct static_key;
struct tagged_addr;
struct task_struct;
struct thread_info;
struct timer_list;
struct timeval;
struct vm_area_struct;
struct vm_fault;
struct work_struct;
struct workqueue_struct;

int cmp_warn(int cond, const char *file, int line)
{
	if (unlikely(cond)) {
		pr_warn("mali: WARN at %s:%d\n", file, line);
		WARN_ON(1);
	}
	return cond;
}

int cmp_warn_once(int cond, const char *file, int line)
{
	static bool once;

	if (unlikely(cond) && !once) {
		once = true;
		return cmp_warn(cond, file, line);
	}
	return cond;
}

void __noreturn cmp_bug(const char *file, int line)
{
	pr_emerg("mali: BUG at %s:%d\n", file, line);
	BUG();
}

void cmp_mb(void) { mb(); }
void cmp_rmb(void) { rmb(); }
void cmp_wmb(void) { wmb(); }
void cmp_smp_mb(void) { smp_mb(); }
void cmp_smp_rmb(void) { smp_rmb(); }
void cmp_smp_wmb(void) { smp_wmb(); }
void cmp_might_sleep(void) { might_sleep(); }
int cmp_cond_resched(void) { return cond_resched(); }
struct task_struct *cmp_current(void) { return current; }
int cmp_static_key_on(struct static_key *k) { return static_key_enabled(k); }
unsigned int cmp_readl(const volatile void __iomem *a) { return readl(a); }
void cmp_writel(unsigned int v, volatile void __iomem *a) { writel(v, a); }
unsigned int cmp_load_acquire(const unsigned int *p) { return smp_load_acquire(p); }
void cmp_store_release(unsigned int *p, unsigned int v) { smp_store_release(p, v); }

int cmp_get_user(void *to, const void __user *from, unsigned long n)
{
	if (copy_from_user(to, from, n)) {
		memset(to, 0, n);
		return -EFAULT;
	}
	return 0;
}

int cmp_put_user(void __user *to, const void *from, unsigned long n)
{
	return copy_to_user(to, from, n) ? -EFAULT : 0;
}

#ifdef CUSROM_MALI_UNIT_smc
#ifndef __asmeq
/*
 * This is used to ensure the compiler did actually allocate the register we
 * asked it for some inline assembly sequences.  Apparently we can't trust the
 * compiler from one version to another so a bit of paranoia won't hurt.  This
 * string is meant to be concatenated with the inline asm string and will
 * cause compilation to stop on mismatch.  (for details, see gcc PR 15089)
 */
#define __asmeq(x, y)  ".ifnc " x "," y " ; .err ; .endif\n\t"
#endif

u64 invoke_smc_fid(u64 function_id,
		u64 arg0, u64 arg1, u64 arg2)
{
	register u64 x0 asm("x0") = function_id;
	register u64 x1 asm("x1") = arg0;
	register u64 x2 asm("x2") = arg1;
	register u64 x3 asm("x3") = arg2;

	asm volatile(
			__asmeq("%0", "x0")
			__asmeq("%1", "x1")
			__asmeq("%2", "x2")
			__asmeq("%3", "x3")
			"smc    #0\n"
			: "+r" (x0)
			: "r" (x1), "r" (x2), "r" (x3));

	return x0;
}
#endif

/* inline kernel functions */
void cmh_ClearPagePrivate(struct page * a0) { (ClearPagePrivate)(a0); }
void * cmh_ERR_PTR(long a0) { return (ERR_PTR)(a0); }
void cmh_INIT_HLIST_BL_NODE(struct hlist_bl_node * a0) { (INIT_HLIST_BL_NODE)(a0); }
void cmh_INIT_LIST_HEAD(struct list_head * a0) { (INIT_LIST_HEAD)(a0); }
bool cmh_IS_ERR(const void * a0) { return (IS_ERR)(a0); }
bool cmh_IS_ERR_OR_NULL(const void * a0) { return (IS_ERR_OR_NULL)(a0); }
long cmh_PTR_ERR(const void * a0) { return (PTR_ERR)(a0); }
void cmh_SetPagePrivate(struct page * a0) { (SetPagePrivate)(a0); }
unsigned int cmh___arch_hweight32(unsigned int a0) { return (__arch_hweight32)(a0); }
unsigned long cmh___arch_hweight64(__u64 a0) { return (__arch_hweight64)(a0); }
__u32 cmh___be32_to_cpup(const __be32 * a0) { return (__be32_to_cpup)(a0); }
unsigned long cmh___clear_user(void * a0, unsigned long a1) { return (__clear_user)(a0, a1); }
void cmh___init_work(struct work_struct * a0, int a1) { (__init_work)(a0, a1); }
void cmh___kunmap_atomic(void * a0) { (__kunmap_atomic)(a0); }
void cmh___preempt_count_add(int a0) { (__preempt_count_add)(a0); }
bool cmh___preempt_count_dec_and_test(void) { return (__preempt_count_dec_and_test)(); }
unsigned long cmh___range_ok(const void * a0, unsigned long a1) { return (__range_ok)(a0, a1); }
struct page * cmh_alloc_pages_node(int a0, gfp_t a1, unsigned int a2) { return (alloc_pages_node)(a0, a1, a2); }
bool cmh_arm64_kernel_unmapped_at_el0(void) { return (arm64_kernel_unmapped_at_el0)(); }
void cmh_atomic_add(int a0, atomic_t * a1) { (atomic_add)(a0, a1); }
int cmh_atomic_add_return(int a0, atomic_t * a1) { return (atomic_add_return)(a0, a1); }
void cmh_atomic_and(int a0, atomic_t * a1) { (atomic_and)(a0, a1); }
int cmh_atomic_cmpxchg(atomic_t * a0, int a1, int a2) { return (atomic_cmpxchg)(a0, a1, a2); }
bool cmh_atomic_dec_and_test(atomic_t * a0) { return (atomic_dec_and_test)(a0); }
void cmh_atomic_long_add(long a0, atomic_long_t * a1) { (atomic_long_add)(a0, a1); }
void cmh_atomic_or(int a0, atomic_t * a1) { (atomic_or)(a0, a1); }
int cmh_atomic_read(const atomic_t * a0) { return (atomic_read)(a0); }
void cmh_atomic_set(atomic_t * a0, int a1) { (atomic_set)(a0, a1); }
void cmh_atomic_sub(int a0, atomic_t * a1) { (atomic_sub)(a0, a1); }
int cmh_atomic_sub_return(int a0, atomic_t * a1) { return (atomic_sub_return)(a0, a1); }
int cmh_bitmap_andnot(unsigned long * a0, const unsigned long * a1, const unsigned long * a2, unsigned int a3) { return (bitmap_andnot)(a0, a1, a2, a3); }
void cmh_bitmap_clear(unsigned long * a0, unsigned int a1, unsigned int a2) { (bitmap_clear)(a0, a1, a2); }
void cmh_bitmap_copy(unsigned long * a0, const unsigned long * a1, unsigned int a2) { (bitmap_copy)(a0, a1, a2); }
int cmh_bitmap_empty(const unsigned long * a0, unsigned int a1) { return (bitmap_empty)(a0, a1); }
void cmh_bitmap_set(unsigned long * a0, unsigned int a1, unsigned int a2) { (bitmap_set)(a0, a1, a2); }
int cmh_bitmap_weight(const unsigned long * a0, unsigned int a1) { return (bitmap_weight)(a0, a1); }
int cmh_cache_line_size(void) { return (cache_line_size)(); }
void cmh_clear_bit(unsigned int a0, volatile unsigned long * a1) { (clear_bit)(a0, a1); }
void cmh_clear_highpage(struct page * a0) { (clear_highpage)(a0); }
void cmh_clk_disable_unprepare(struct clk * a0) { (clk_disable_unprepare)(a0); }
int cmh_clk_prepare_enable(struct clk * a0) { return (clk_prepare_enable)(a0); }
void * cmh_compat_ptr(compat_uptr_t a0) { return (compat_ptr)(a0); }
unsigned long cmh_copy_from_user(void * a0, const void * a1, unsigned long a2) { return (copy_from_user)(a0, a1, a2); }
unsigned long cmh_copy_to_user(void * a0, const void * a1, unsigned long a2) { return (copy_to_user)(a0, a1, a2); }
struct dentry * cmh_debugfs_create_file(const char * a0, umode_t a1, struct dentry * a2, void * a3, const struct file_operations * a4) { return (debugfs_create_file)(a0, a1, a2, a3, a4); }
void cmh_destroy_hrtimer_on_stack(struct hrtimer * a0) { (destroy_hrtimer_on_stack)(a0); }
void * cmh_dev_get_drvdata(const struct device * a0) { return (dev_get_drvdata)(a0); }
const char * cmh_dev_name(const struct device * a0) { return (dev_name)(a0); }
void cmh_dev_set_drvdata(struct device * a0, void * a1) { (dev_set_drvdata)(a0, a1); }
u64 cmh_div_u64(u64 a0, u32 a1) { return (div_u64)(a0, a1); }
struct dma_fence * cmh_dma_fence_get(struct dma_fence * a0) { return (dma_fence_get)(a0); }
bool cmh_dma_fence_is_signaled(struct dma_fence * a0) { return (dma_fence_is_signaled)(a0); }
void cmh_dma_fence_put(struct dma_fence * a0) { (dma_fence_put)(a0); }
void cmh_dma_fence_set_error(struct dma_fence * a0, int a1) { (dma_fence_set_error)(a0, a1); }
dma_addr_t cmh_dma_map_page_attrs(struct device * a0, struct page * a1, size_t a2, size_t a3, enum dma_data_direction a4, unsigned long a5) { return (dma_map_page_attrs)(a0, a1, a2, a3, a4, a5); }
int cmh_dma_mapping_error(struct device * a0, dma_addr_t a1) { return (dma_mapping_error)(a0, a1); }
int cmh_dma_set_coherent_mask(struct device * a0, u64 a1) { return (dma_set_coherent_mask)(a0, a1); }
int cmh_dma_set_mask(struct device * a0, u64 a1) { return (dma_set_mask)(a0, a1); }
int cmh_dma_set_max_seg_size(struct device * a0, unsigned int a1) { return (dma_set_max_seg_size)(a0, a1); }
void cmh_dma_sync_sg_for_cpu(struct device * a0, struct scatterlist * a1, int a2, enum dma_data_direction a3) { (dma_sync_sg_for_cpu)(a0, a1, a2, a3); }
void cmh_dma_sync_sg_for_device(struct device * a0, struct scatterlist * a1, int a2, enum dma_data_direction a3) { (dma_sync_sg_for_device)(a0, a1, a2, a3); }
void cmh_dma_sync_single_for_cpu(struct device * a0, dma_addr_t a1, size_t a2, enum dma_data_direction a3) { (dma_sync_single_for_cpu)(a0, a1, a2, a3); }
void cmh_dma_sync_single_for_device(struct device * a0, dma_addr_t a1, size_t a2, enum dma_data_direction a3) { (dma_sync_single_for_device)(a0, a1, a2, a3); }
void cmh_dma_unmap_page_attrs(struct device * a0, dma_addr_t a1, size_t a2, enum dma_data_direction a3, unsigned long a4) { (dma_unmap_page_attrs)(a0, a1, a2, a3, a4); }
void cmh_do_gettimeofday(struct timeval * a0) { (do_gettimeofday)(a0); }
int cmh_fatal_signal_pending(struct task_struct * a0) { return (fatal_signal_pending)(a0); }
int cmh_ffs(int a0) { return (ffs)(a0); }
struct vm_area_struct * cmh_find_vma_intersection(struct mm_struct * a0, unsigned long a1, unsigned long a2) { return (find_vma_intersection)(a0, a1, a2); }
int cmh_fls64(__u64 a0) { return (fls64)(a0); }
struct task_struct * cmh_get_current(void) { return (get_current)(); }
struct task_struct * cmh_get_task_struct(struct task_struct * a0) { return (get_task_struct)(a0); }
void cmh_hlist_bl_add_head_rcu(struct hlist_bl_node * a0, struct hlist_bl_head * a1) { (hlist_bl_add_head_rcu)(a0, a1); }
void cmh_hlist_bl_del_rcu(struct hlist_bl_node * a0) { (hlist_bl_del_rcu)(a0); }
struct hlist_bl_node * cmh_hlist_bl_first_rcu(struct hlist_bl_head * a0) { return (hlist_bl_first_rcu)(a0); }
void cmh_hlist_bl_lock(struct hlist_bl_head * a0) { (hlist_bl_lock)(a0); }
void cmh_hlist_bl_unlock(struct hlist_bl_head * a0) { (hlist_bl_unlock)(a0); }
u64 cmh_hrtimer_forward_now(struct hrtimer * a0, ktime_t a1) { return (hrtimer_forward_now)(a0, a1); }
void cmh_hrtimer_init_on_stack(struct hrtimer * a0, clockid_t a1, enum hrtimer_mode a2) { (hrtimer_init_on_stack)(a0, a1, a2); }
void cmh_hrtimer_start(struct hrtimer * a0, ktime_t a1, const enum hrtimer_mode a2) { (hrtimer_start)(a0, a1, a2); }
unsigned int cmh_iminor(const struct inode * a0) { return (iminor)(a0); }
bool cmh_in_compat_syscall(void) { return (in_compat_syscall)(); }
bool cmh_is_power_of_2(unsigned long a0) { return (is_power_of_2)(a0); }
struct kbase_reg_zone * cmh_kbase_ctx_reg_zone_get_nolock(struct kbase_context * a0, unsigned long a1) { return (kbase_ctx_reg_zone_get_nolock)(a0, a1); }
void cmh_kbase_kinstr_jm_atom_hw_release(struct kbase_jd_atom *const a0) { (kbase_kinstr_jm_atom_hw_release)(a0); }
void cmh_kbase_kinstr_jm_atom_hw_submit(struct kbase_jd_atom *const a0) { (kbase_kinstr_jm_atom_hw_submit)(a0); }
base_jd_prio cmh_kbasep_js_sched_prio_to_atom_prio(int a0) { return (kbasep_js_sched_prio_to_atom_prio)(a0); }
void * cmh_kcalloc(size_t a0, size_t a1, gfp_t a2) { return (kcalloc)(a0, a1, a2); }
void * cmh_kmalloc(size_t a0, gfp_t a1) { return (kmalloc)(a0, a1); }
void * cmh_kmalloc_array(size_t a0, size_t a1, gfp_t a2) { return (kmalloc_array)(a0, a1, a2); }
void * cmh_kmap(struct page * a0) { return (kmap)(a0); }
void * cmh_kmap_atomic(struct page * a0) { return (kmap_atomic)(a0); }
void cmh_kref_get(struct kref * a0) { (kref_get)(a0); }
void cmh_kref_init(struct kref * a0) { (kref_init)(a0); }
int cmh_kref_put(struct kref * a0, __typeof__(void (*)(struct kref *)) a1) { return (kref_put)(a0, a1); }
int cmh_kstrtoul(const char * a0, unsigned int a1, unsigned long * a2) { return (kstrtoul)(a0, a1, a2); }
int cmh_ksys_close(unsigned int a0) { return (ksys_close)(a0); }
ktime_t cmh_ktime_add_ms(const ktime_t a0, const u64 a1) { return (ktime_add_ms)(a0, a1); }
bool cmh_ktime_after(const ktime_t a0, const ktime_t a1) { return (ktime_after)(a0, a1); }
u64 cmh_ktime_get_raw_ns(void) { return (ktime_get_raw_ns)(); }
s64 cmh_ktime_to_ms(const ktime_t a0) { return (ktime_to_ms)(a0); }
s64 cmh_ktime_to_ns(const ktime_t a0) { return (ktime_to_ns)(a0); }
void cmh_kunmap(struct page * a0) { (kunmap)(a0); }
void * cmh_kzalloc(size_t a0, gfp_t a1) { return (kzalloc)(a0, a1); }
void cmh_list_add(struct list_head * a0, struct list_head * a1) { (list_add)(a0, a1); }
void cmh_list_add_tail(struct list_head * a0, struct list_head * a1) { (list_add_tail)(a0, a1); }
void cmh_list_del(struct list_head * a0) { (list_del)(a0); }
void cmh_list_del_init(struct list_head * a0) { (list_del_init)(a0); }
int cmh_list_empty(const struct list_head * a0) { return (list_empty)(a0); }
void cmh_list_move(struct list_head * a0, struct list_head * a1) { (list_move)(a0, a1); }
void cmh_list_move_tail(struct list_head * a0, struct list_head * a1) { (list_move_tail)(a0, a1); }
void cmh_list_splice(const struct list_head * a0, struct list_head * a1) { (list_splice)(a0, a1); }
void cmh_list_splice_init(struct list_head * a0, struct list_head * a1) { (list_splice_init)(a0, a1); }
void cmh_list_splice_tail_init(struct list_head * a0, struct list_head * a1) { (list_splice_tail_init)(a0, a1); }
void cmh_mmap_assert_locked(struct mm_struct * a0) { (mmap_assert_locked)(a0); }
void cmh_mmap_read_lock(struct mm_struct * a0) { (mmap_read_lock)(a0); }
void cmh_mmap_read_unlock(struct mm_struct * a0) { (mmap_read_unlock)(a0); }
void cmh_mmap_write_downgrade(struct mm_struct * a0) { (mmap_write_downgrade)(a0); }
void cmh_mmap_write_lock(struct mm_struct * a0) { (mmap_write_lock)(a0); }
void cmh_mmap_write_unlock(struct mm_struct * a0) { (mmap_write_unlock)(a0); }
void cmh_mmdrop(struct mm_struct * a0) { (mmdrop)(a0); }
void cmh_mmgrab(struct mm_struct * a0) { (mmgrab)(a0); }
unsigned long cmh_msecs_to_jiffies(const unsigned int a0) { return (msecs_to_jiffies)(a0); }
void cmh_mutex_destroy(struct mutex * a0) { (mutex_destroy)(a0); }
ktime_t cmh_ns_to_ktime(u64 a0) { return (ns_to_ktime)(a0); }
int cmh_numa_node_id(void) { return (numa_node_id)(); }
void cmh_of_node_put(struct device_node * a0) { (of_node_put)(a0); }
int cmh_of_property_read_u32(const struct device_node * a0, const char * a1, u32 * a2) { return (of_property_read_u32)(a0, a1, a2); }
int cmh_of_property_read_u32_array(const struct device_node * a0, const char * a1, u32 * a2, size_t a3) { return (of_property_read_u32_array)(a0, a1, a2, a3); }
int cmh_of_property_read_u8(const struct device_node * a0, const char * a1, u8 * a2) { return (of_property_read_u8)(a0, a1, a2); }
void * cmh_platform_get_drvdata(const struct platform_device * a0) { return (platform_get_drvdata)(a0); }
void cmh_pm_runtime_mark_last_busy(struct device * a0) { (pm_runtime_mark_last_busy)(a0); }
void cmh_poll_wait(struct file * a0, wait_queue_head_t * a1, poll_table * a2) { (poll_wait)(a0, a1, a2); }
int cmh_preempt_count(void) { return (preempt_count)(); }
void cmh_put_page(struct page * a0) { (put_page)(a0); }
void cmh_put_task_struct(struct task_struct * a0) { (put_task_struct)(a0); }
bool cmh_queue_work(struct workqueue_struct * a0, struct work_struct * a1) { return (queue_work)(a0, a1); }
void cmh_rb_link_node(struct rb_node * a0, struct rb_node * a1, struct rb_node ** a2) { (rb_link_node)(a0, a1, a2); }
void cmh_rcu_read_lock(void) { (rcu_read_lock)(); }
void cmh_rcu_read_unlock(void) { (rcu_read_unlock)(); }
int cmh_request_irq(unsigned int a0, irq_handler_t a1, unsigned long a2, const char * a3, void * a4) { return (request_irq)(a0, a1, a2, a3, a4); }
resource_size_t cmh_resource_size(const struct resource * a0) { return (resource_size)(a0); }
bool cmh_schedule_work(struct work_struct * a0) { return (schedule_work)(a0); }
void cmh_sema_init(struct semaphore * a0, int a1) { (sema_init)(a0, a1); }
void cmh_set_bit(unsigned int a0, volatile unsigned long * a1) { (set_bit)(a0, a1); }
dma_addr_t cmh_sg_phys(struct scatterlist * a0) { return (sg_phys)(a0); }
void cmh_spin_lock(spinlock_t * a0) { (spin_lock)(a0); }
void cmh_spin_lock_bh(spinlock_t * a0) { (spin_lock_bh)(a0); }
void cmh_spin_unlock(spinlock_t * a0) { (spin_unlock)(a0); }
void cmh_spin_unlock_bh(spinlock_t * a0) { (spin_unlock_bh)(a0); }
void cmh_spin_unlock_irqrestore(spinlock_t * a0, unsigned long a1) { (spin_unlock_irqrestore)(a0, a1); }
raw_spinlock_t * cmh_spinlock_check(spinlock_t * a0) { return (spinlock_check)(a0); }
bool cmh_static_key_false(struct static_key * a0) { return static_key_enabled(a0); }
int cmh_sysfs_create_file(struct kobject * a0, const struct attribute * a1) { return (sysfs_create_file)(a0, a1); }
void cmh_sysfs_remove_file(struct kobject * a0, const struct attribute * a1) { (sysfs_remove_file)(a0, a1); }
pid_t cmh_task_pid_nr(struct task_struct * a0) { return (task_pid_nr)(a0); }
int cmh_test_bit(int a0, const volatile unsigned long * a1) { return (test_bit)(a0, a1); }
int cmh_test_ti_thread_flag(struct thread_info * a0, int a1) { return (test_ti_thread_flag)(a0, a1); }
int cmh_timer_pending(const struct timer_list * a0) { return (timer_pending)(a0); }
void cmh_trace_gpu_frequency(unsigned int a0, unsigned int a1) { (trace_gpu_frequency)(a0, a1); }
void cmh_trace_gpu_mem_total(uint32_t a0, uint32_t a1, uint64_t a2) { (trace_gpu_mem_total)(a0, a1, a2); }
void cmh_trace_mali_jit_alloc(struct kbase_va_region * a0, u8 a1) { (trace_mali_jit_alloc)(a0, a1); }
void cmh_trace_mali_jit_free(struct kbase_va_region * a0, u8 a1) { (trace_mali_jit_free)(a0, a1); }
void cmh_trace_mali_jit_report(struct kbase_jd_atom * a0, struct kbase_va_region * a1, unsigned int a2, u64 a3, u64 a4) { (trace_mali_jit_report)(a0, a1, a2, a3, a4); }
void cmh_trace_mali_jit_report_gpu_mem(u64 a0, u64 a1, u64 * a2, unsigned int a3) { (trace_mali_jit_report_gpu_mem)(a0, a1, a2, a3); }
void cmh_trace_mali_jit_report_pressure(struct kbase_va_region * a0, u64 a1, u64 a2, unsigned int a3) { (trace_mali_jit_report_pressure)(a0, a1, a2, a3); }
void cmh_trace_mali_jit_trim(size_t a0) { (trace_mali_jit_trim)(a0); }
void cmh_trace_mali_jit_trim_from_region(struct kbase_va_region * a0, size_t a1, size_t a2, size_t a3, size_t a4) { (trace_mali_jit_trim_from_region)(a0, a1, a2, a3, a4); }
void cmh_trace_mali_mmu_page_fault_grow(struct kbase_va_region * a0, struct kbase_fault * a1, size_t a2) { (trace_mali_mmu_page_fault_grow)(a0, a1, a2); }
void cmh_trace_sysgraph(enum sysgraph_msg a0, unsigned int a1, unsigned int a2) { (trace_sysgraph)(a0, a1, a2); }
void cmh_trace_sysgraph_gpu(enum sysgraph_msg a0, unsigned int a1, unsigned int a2, unsigned int a3) { (trace_sysgraph_gpu)(a0, a1, a2, a3); }
unsigned long cmh_vma_pages(struct vm_area_struct * a0) { return (vma_pages)(a0); }

/* callbacks */
#define CFI_ENTRY __attribute__((cfi_canonical_jump_table))
extern int assign_irqs(struct kbase_device * a0);
CFI_ENTRY int cmt_assign_irqs(struct kbase_device * a0) { return (assign_irqs)(a0); }
extern struct task_struct * cmp_current(void);
CFI_ENTRY struct task_struct * cmt_cmp_current(void) { return (cmp_current)(); }
extern long dma_fence_default_wait(struct dma_fence * a0, bool a1, long a2);
CFI_ENTRY long cmt_dma_fence_default_wait(struct dma_fence * a0, bool a1, long a2) { return (dma_fence_default_wait)(a0, a1, a2); }
extern int kbase_clk_rate_trace_manager_init(struct kbase_device * a0);
CFI_ENTRY int cmt_kbase_clk_rate_trace_manager_init(struct kbase_device * a0) { return (kbase_clk_rate_trace_manager_init)(a0); }
extern void kbase_clk_rate_trace_manager_term(struct kbase_device * a0);
CFI_ENTRY void cmt_kbase_clk_rate_trace_manager_term(struct kbase_device * a0) { (kbase_clk_rate_trace_manager_term)(a0); }
extern int kbase_context_add_to_dev_list(struct kbase_context * a0);
CFI_ENTRY int cmt_kbase_context_add_to_dev_list(struct kbase_context * a0) { return (kbase_context_add_to_dev_list)(a0); }
extern int kbase_context_common_init(struct kbase_context * a0);
CFI_ENTRY int cmt_kbase_context_common_init(struct kbase_context * a0) { return (kbase_context_common_init)(a0); }
extern void kbase_context_common_term(struct kbase_context * a0);
CFI_ENTRY void cmt_kbase_context_common_term(struct kbase_context * a0) { (kbase_context_common_term)(a0); }
extern int kbase_context_mem_alloc_page(struct kbase_context * a0);
CFI_ENTRY int cmt_kbase_context_mem_alloc_page(struct kbase_context * a0) { return (kbase_context_mem_alloc_page)(a0); }
extern void kbase_context_mem_pool_free(struct kbase_context * a0);
CFI_ENTRY void cmt_kbase_context_mem_pool_free(struct kbase_context * a0) { (kbase_context_mem_pool_free)(a0); }
extern int kbase_context_mem_pool_group_init(struct kbase_context * a0);
CFI_ENTRY int cmt_kbase_context_mem_pool_group_init(struct kbase_context * a0) { return (kbase_context_mem_pool_group_init)(a0); }
extern void kbase_context_mem_pool_group_term(struct kbase_context * a0);
CFI_ENTRY void cmt_kbase_context_mem_pool_group_term(struct kbase_context * a0) { (kbase_context_mem_pool_group_term)(a0); }
extern int kbase_context_mmu_init(struct kbase_context * a0);
CFI_ENTRY int cmt_kbase_context_mmu_init(struct kbase_context * a0) { return (kbase_context_mmu_init)(a0); }
extern void kbase_context_mmu_term(struct kbase_context * a0);
CFI_ENTRY void cmt_kbase_context_mmu_term(struct kbase_context * a0) { (kbase_context_mmu_term)(a0); }
extern void kbase_context_remove_from_dev_list(struct kbase_context * a0);
CFI_ENTRY void cmt_kbase_context_remove_from_dev_list(struct kbase_context * a0) { (kbase_context_remove_from_dev_list)(a0); }
extern void kbase_context_sticky_resource_term(struct kbase_context * a0);
CFI_ENTRY void cmt_kbase_context_sticky_resource_term(struct kbase_context * a0) { (kbase_context_sticky_resource_term)(a0); }
extern int kbase_ctx_sched_init(struct kbase_device * a0);
CFI_ENTRY int cmt_kbase_ctx_sched_init(struct kbase_device * a0) { return (kbase_ctx_sched_init)(a0); }
extern void kbase_ctx_sched_term(struct kbase_device * a0);
CFI_ENTRY void cmt_kbase_ctx_sched_term(struct kbase_device * a0) { (kbase_ctx_sched_term)(a0); }
extern int kbase_debug_job_fault_dev_init(struct kbase_device * a0);
CFI_ENTRY int cmt_kbase_debug_job_fault_dev_init(struct kbase_device * a0) { return (kbase_debug_job_fault_dev_init)(a0); }
extern void kbase_debug_job_fault_dev_term(struct kbase_device * a0);
CFI_ENTRY void cmt_kbase_debug_job_fault_dev_term(struct kbase_device * a0) { (kbase_debug_job_fault_dev_term)(a0); }
extern int kbase_device_coherency_init(struct kbase_device * a0);
CFI_ENTRY int cmt_kbase_device_coherency_init(struct kbase_device * a0) { return (kbase_device_coherency_init)(a0); }
extern int kbase_device_early_init(struct kbase_device * a0);
CFI_ENTRY int cmt_kbase_device_early_init(struct kbase_device * a0) { return (kbase_device_early_init)(a0); }
extern void kbase_device_early_term(struct kbase_device * a0);
CFI_ENTRY void cmt_kbase_device_early_term(struct kbase_device * a0) { (kbase_device_early_term)(a0); }
extern int kbase_device_hwcnt_context_init(struct kbase_device * a0);
CFI_ENTRY int cmt_kbase_device_hwcnt_context_init(struct kbase_device * a0) { return (kbase_device_hwcnt_context_init)(a0); }
extern void kbase_device_hwcnt_context_term(struct kbase_device * a0);
CFI_ENTRY void cmt_kbase_device_hwcnt_context_term(struct kbase_device * a0) { (kbase_device_hwcnt_context_term)(a0); }
extern int kbase_device_hwcnt_virtualizer_init(struct kbase_device * a0);
CFI_ENTRY int cmt_kbase_device_hwcnt_virtualizer_init(struct kbase_device * a0) { return (kbase_device_hwcnt_virtualizer_init)(a0); }
extern void kbase_device_hwcnt_virtualizer_term(struct kbase_device * a0);
CFI_ENTRY void cmt_kbase_device_hwcnt_virtualizer_term(struct kbase_device * a0) { (kbase_device_hwcnt_virtualizer_term)(a0); }
extern int kbase_device_io_history_init(struct kbase_device * a0);
CFI_ENTRY int cmt_kbase_device_io_history_init(struct kbase_device * a0) { return (kbase_device_io_history_init)(a0); }
extern void kbase_device_io_history_term(struct kbase_device * a0);
CFI_ENTRY void cmt_kbase_device_io_history_term(struct kbase_device * a0) { (kbase_device_io_history_term)(a0); }
extern int kbase_device_late_init(struct kbase_device * a0);
CFI_ENTRY int cmt_kbase_device_late_init(struct kbase_device * a0) { return (kbase_device_late_init)(a0); }
extern void kbase_device_late_term(struct kbase_device * a0);
CFI_ENTRY void cmt_kbase_device_late_term(struct kbase_device * a0) { (kbase_device_late_term)(a0); }
extern int kbase_device_list_init(struct kbase_device * a0);
CFI_ENTRY int cmt_kbase_device_list_init(struct kbase_device * a0) { return (kbase_device_list_init)(a0); }
extern void kbase_device_list_term(struct kbase_device * a0);
CFI_ENTRY void cmt_kbase_device_list_term(struct kbase_device * a0) { (kbase_device_list_term)(a0); }
extern void kbase_device_misc_deregister(struct kbase_device * a0);
CFI_ENTRY void cmt_kbase_device_misc_deregister(struct kbase_device * a0) { (kbase_device_misc_deregister)(a0); }
extern int kbase_device_misc_init(struct kbase_device * a0);
CFI_ENTRY int cmt_kbase_device_misc_init(struct kbase_device * a0) { return (kbase_device_misc_init)(a0); }
extern int kbase_device_misc_register(struct kbase_device * a0);
CFI_ENTRY int cmt_kbase_device_misc_register(struct kbase_device * a0) { return (kbase_device_misc_register)(a0); }
extern void kbase_device_misc_term(struct kbase_device * a0);
CFI_ENTRY void cmt_kbase_device_misc_term(struct kbase_device * a0) { (kbase_device_misc_term)(a0); }
extern int kbase_device_pcm_dev_init(struct kbase_device *const a0);
CFI_ENTRY int cmt_kbase_device_pcm_dev_init(struct kbase_device *const a0) { return (kbase_device_pcm_dev_init)(a0); }
extern void kbase_device_pcm_dev_term(struct kbase_device *const a0);
CFI_ENTRY void cmt_kbase_device_pcm_dev_term(struct kbase_device *const a0) { (kbase_device_pcm_dev_term)(a0); }
extern int kbase_device_pm_init(struct kbase_device * a0);
CFI_ENTRY int cmt_kbase_device_pm_init(struct kbase_device * a0) { return (kbase_device_pm_init)(a0); }
extern void kbase_device_pm_term(struct kbase_device * a0);
CFI_ENTRY void cmt_kbase_device_pm_term(struct kbase_device * a0) { (kbase_device_pm_term)(a0); }
extern int kbase_device_populate_max_freq(struct kbase_device * a0);
CFI_ENTRY int cmt_kbase_device_populate_max_freq(struct kbase_device * a0) { return (kbase_device_populate_max_freq)(a0); }
extern int kbase_device_timeline_init(struct kbase_device * a0);
CFI_ENTRY int cmt_kbase_device_timeline_init(struct kbase_device * a0) { return (kbase_device_timeline_init)(a0); }
extern void kbase_device_timeline_term(struct kbase_device * a0);
CFI_ENTRY void cmt_kbase_device_timeline_term(struct kbase_device * a0) { (kbase_device_timeline_term)(a0); }
extern int kbase_device_vinstr_init(struct kbase_device * a0);
CFI_ENTRY int cmt_kbase_device_vinstr_init(struct kbase_device * a0) { return (kbase_device_vinstr_init)(a0); }
extern void kbase_device_vinstr_term(struct kbase_device * a0);
CFI_ENTRY void cmt_kbase_device_vinstr_term(struct kbase_device * a0) { (kbase_device_vinstr_term)(a0); }
extern void kbase_dummy_job_wa_cleanup(struct kbase_device * a0);
CFI_ENTRY void cmt_kbase_dummy_job_wa_cleanup(struct kbase_device * a0) { (kbase_dummy_job_wa_cleanup)(a0); }
extern void kbase_event_cleanup(struct kbase_context * a0);
CFI_ENTRY void cmt_kbase_event_cleanup(struct kbase_context * a0) { (kbase_event_cleanup)(a0); }
extern int kbase_event_init(struct kbase_context * a0);
CFI_ENTRY int cmt_kbase_event_init(struct kbase_context * a0) { return (kbase_event_init)(a0); }
extern struct tagged_addr * kbase_get_cpu_phy_pages(struct kbase_va_region * a0);
CFI_ENTRY struct tagged_addr * cmt_kbase_get_cpu_phy_pages(struct kbase_va_region * a0) { return (kbase_get_cpu_phy_pages)(a0); }
extern struct tagged_addr * kbase_get_gpu_phy_pages(struct kbase_va_region * a0);
CFI_ENTRY struct tagged_addr * cmt_kbase_get_gpu_phy_pages(struct kbase_va_region * a0) { return (kbase_get_gpu_phy_pages)(a0); }
extern void kbase_gpuprops_free_user_buffer(struct kbase_device * a0);
CFI_ENTRY void cmt_kbase_gpuprops_free_user_buffer(struct kbase_device * a0) { (kbase_gpuprops_free_user_buffer)(a0); }
extern int kbase_gpuprops_populate_user_buffer(struct kbase_device * a0);
CFI_ENTRY int cmt_kbase_gpuprops_populate_user_buffer(struct kbase_device * a0) { return (kbase_gpuprops_populate_user_buffer)(a0); }
extern int kbase_instr_backend_init(struct kbase_device * a0);
CFI_ENTRY int cmt_kbase_instr_backend_init(struct kbase_device * a0) { return (kbase_instr_backend_init)(a0); }
extern void kbase_instr_backend_term(struct kbase_device * a0);
CFI_ENTRY void cmt_kbase_instr_backend_term(struct kbase_device * a0) { (kbase_instr_backend_term)(a0); }
extern void kbase_jd_cancel(struct kbase_device * a0, struct kbase_jd_atom * a1);
CFI_ENTRY void cmt_kbase_jd_cancel(struct kbase_device * a0, struct kbase_jd_atom * a1) { (kbase_jd_cancel)(a0, a1); }
extern void kbase_jd_done_worker(struct work_struct * a0);
CFI_ENTRY void cmt_kbase_jd_done_worker(struct work_struct * a0) { (kbase_jd_done_worker)(a0); }
extern void kbase_jd_exit(struct kbase_context * a0);
CFI_ENTRY void cmt_kbase_jd_exit(struct kbase_context * a0) { (kbase_jd_exit)(a0); }
extern int kbase_jd_init(struct kbase_context * a0);
CFI_ENTRY int cmt_kbase_jd_init(struct kbase_context * a0) { return (kbase_jd_init)(a0); }
extern int kbase_jit_init(struct kbase_context * a0);
CFI_ENTRY int cmt_kbase_jit_init(struct kbase_context * a0) { return (kbase_jit_init)(a0); }
extern void kbase_jit_term(struct kbase_context * a0);
CFI_ENTRY void cmt_kbase_jit_term(struct kbase_context * a0) { (kbase_jit_term)(a0); }
extern void kbase_ktrace_hook_wrapper(void * a0);
CFI_ENTRY void cmt_kbase_ktrace_hook_wrapper(void * a0) { (kbase_ktrace_hook_wrapper)(a0); }
extern void kbase_mem_evictable_deinit(struct kbase_context * a0);
CFI_ENTRY void cmt_kbase_mem_evictable_deinit(struct kbase_context * a0) { (kbase_mem_evictable_deinit)(a0); }
extern int kbase_mem_evictable_init(struct kbase_context * a0);
CFI_ENTRY int cmt_kbase_mem_evictable_init(struct kbase_context * a0) { return (kbase_mem_evictable_init)(a0); }
extern int kbase_mem_init(struct kbase_device * a0);
CFI_ENTRY int cmt_kbase_mem_init(struct kbase_device * a0) { return (kbase_mem_init)(a0); }
extern void kbase_mem_kref_free(struct kref * a0);
CFI_ENTRY void cmt_kbase_mem_kref_free(struct kref * a0) { (kbase_mem_kref_free)(a0); }
extern size_t kbase_mem_pool_debugfs_max_size(void *const a0, const size_t a1);
CFI_ENTRY size_t cmt_kbase_mem_pool_debugfs_max_size(void *const a0, const size_t a1) { return (kbase_mem_pool_debugfs_max_size)(a0, a1); }
extern void kbase_mem_pool_debugfs_set_max_size(void *const a0, const size_t a1, const size_t a2);
CFI_ENTRY void cmt_kbase_mem_pool_debugfs_set_max_size(void *const a0, const size_t a1, const size_t a2) { (kbase_mem_pool_debugfs_set_max_size)(a0, a1, a2); }
extern size_t kbase_mem_pool_debugfs_size(void *const a0, const size_t a1);
CFI_ENTRY size_t cmt_kbase_mem_pool_debugfs_size(void *const a0, const size_t a1) { return (kbase_mem_pool_debugfs_size)(a0, a1); }
extern void kbase_mem_pool_debugfs_trim(void *const a0, const size_t a1, const size_t a2);
CFI_ENTRY void cmt_kbase_mem_pool_debugfs_trim(void *const a0, const size_t a1, const size_t a2) { (kbase_mem_pool_debugfs_trim)(a0, a1, a2); }
extern void kbase_mem_term(struct kbase_device * a0);
CFI_ENTRY void cmt_kbase_mem_term(struct kbase_device * a0) { (kbase_mem_term)(a0); }
extern void kbase_mmu_bus_fault_worker(struct work_struct * a0);
CFI_ENTRY void cmt_kbase_mmu_bus_fault_worker(struct work_struct * a0) { (kbase_mmu_bus_fault_worker)(a0); }
extern void kbase_mmu_get_as_setup(struct kbase_mmu_table * a0, struct kbase_mmu_setup *const a1);
CFI_ENTRY void cmt_kbase_mmu_get_as_setup(struct kbase_mmu_table * a0, struct kbase_mmu_setup *const a1) { (kbase_mmu_get_as_setup)(a0, a1); }
extern void kbase_mmu_page_fault_worker(struct work_struct * a0);
CFI_ENTRY void cmt_kbase_mmu_page_fault_worker(struct work_struct * a0) { (kbase_mmu_page_fault_worker)(a0); }
extern int kbase_protected_mode_init(struct kbase_device * a0);
CFI_ENTRY int cmt_kbase_protected_mode_init(struct kbase_device * a0) { return (kbase_protected_mode_init)(a0); }
extern void kbase_protected_mode_term(struct kbase_device * a0);
CFI_ENTRY void cmt_kbase_protected_mode_term(struct kbase_device * a0) { (kbase_protected_mode_term)(a0); }
extern int kbase_region_tracker_init(struct kbase_context * a0);
CFI_ENTRY int cmt_kbase_region_tracker_init(struct kbase_context * a0) { return (kbase_region_tracker_init)(a0); }
extern void kbase_region_tracker_term(struct kbase_context * a0);
CFI_ENTRY void cmt_kbase_region_tracker_term(struct kbase_context * a0) { (kbase_region_tracker_term)(a0); }
extern int kbase_sticky_resource_init(struct kbase_context * a0);
CFI_ENTRY int cmt_kbase_sticky_resource_init(struct kbase_context * a0) { return (kbase_sticky_resource_init)(a0); }
extern void kbase_sync_fence_wait_worker(struct work_struct * a0);
CFI_ENTRY void cmt_kbase_sync_fence_wait_worker(struct work_struct * a0) { (kbase_sync_fence_wait_worker)(a0); }
extern int kbase_sysfs_init(struct kbase_device * a0);
CFI_ENTRY int cmt_kbase_sysfs_init(struct kbase_device * a0) { return (kbase_sysfs_init)(a0); }
extern void kbase_sysfs_term(struct kbase_device * a0);
CFI_ENTRY void cmt_kbase_sysfs_term(struct kbase_device * a0) { (kbase_sysfs_term)(a0); }
extern int kbasep_js_devdata_init(struct kbase_device *const a0);
CFI_ENTRY int cmt_kbasep_js_devdata_init(struct kbase_device *const a0) { return (kbasep_js_devdata_init)(a0); }
extern void kbasep_js_devdata_term(struct kbase_device * a0);
CFI_ENTRY void cmt_kbasep_js_devdata_term(struct kbase_device * a0) { (kbasep_js_devdata_term)(a0); }
extern int kbasep_js_kctx_init(struct kbase_context *const a0);
CFI_ENTRY int cmt_kbasep_js_kctx_init(struct kbase_context *const a0) { return (kbasep_js_kctx_init)(a0); }
extern void kbasep_js_kctx_term(struct kbase_context * a0);
CFI_ENTRY void cmt_kbasep_js_kctx_term(struct kbase_context * a0) { (kbasep_js_kctx_term)(a0); }
extern int kbasep_platform_context_init(struct kbase_context * a0);
CFI_ENTRY int cmt_kbasep_platform_context_init(struct kbase_context * a0) { return (kbasep_platform_context_init)(a0); }
extern void kbasep_platform_context_term(struct kbase_context * a0);
CFI_ENTRY void cmt_kbasep_platform_context_term(struct kbase_context * a0) { (kbasep_platform_context_term)(a0); }
extern void kbasep_soft_job_timeout_worker(struct timer_list * a0);
CFI_ENTRY void cmt_kbasep_soft_job_timeout_worker(struct timer_list * a0) { (kbasep_soft_job_timeout_worker)(a0); }
extern int mali_get_gpu_pmu_deinit(void);
CFI_ENTRY int cmt_mali_get_gpu_pmu_deinit(void) { return (mali_get_gpu_pmu_deinit)(); }
extern void mtk_common_cal_gpu_utilization(unsigned int * a0, unsigned int * a1, unsigned int * a2);
CFI_ENTRY void cmt_mtk_common_cal_gpu_utilization(unsigned int * a0, unsigned int * a1, unsigned int * a2) { (mtk_common_cal_gpu_utilization)(a0, a1, a2); }
extern int mtk_common_device_init(struct kbase_device * a0);
CFI_ENTRY int cmt_mtk_common_device_init(struct kbase_device * a0) { return (mtk_common_device_init)(a0); }
extern void mtk_common_device_term(struct kbase_device * a0);
CFI_ENTRY void cmt_mtk_common_device_term(struct kbase_device * a0) { (mtk_common_device_term)(a0); }
extern void mtk_common_ged_dvfs_commit(unsigned long a0, int a1, int * a2);
CFI_ENTRY void cmt_mtk_common_ged_dvfs_commit(unsigned long a0, int a1, int * a2) { (mtk_common_ged_dvfs_commit)(a0, a1, a2); }
extern int mtk_platform_device_init(struct kbase_device * a0);
CFI_ENTRY int cmt_mtk_platform_device_init(struct kbase_device * a0) { return (mtk_platform_device_init)(a0); }
extern void mtk_platform_device_term(struct kbase_device * a0);
CFI_ENTRY void cmt_mtk_platform_device_term(struct kbase_device * a0) { (mtk_platform_device_term)(a0); }
extern loff_t no_llseek(struct file * a0, loff_t a1, int a2);
CFI_ENTRY loff_t cmt_no_llseek(struct file * a0, loff_t a1, int a2) { return (no_llseek)(a0, a1, a2); }
extern int param_get_int(char * a0, const struct kernel_param * a1);
CFI_ENTRY int cmt_param_get_int(char * a0, const struct kernel_param * a1) { return (param_get_int)(a0, a1); }
extern void pm_callback_power_resume(struct kbase_device * a0);
CFI_ENTRY void cmt_pm_callback_power_resume(struct kbase_device * a0) { (pm_callback_power_resume)(a0); }
extern void pm_callback_power_suspend(struct kbase_device * a0);
CFI_ENTRY void cmt_pm_callback_power_suspend(struct kbase_device * a0) { (pm_callback_power_suspend)(a0); }
extern int registers_map(struct kbase_device * a0);
CFI_ENTRY int cmt_registers_map(struct kbase_device * a0) { return (registers_map)(a0); }
extern void registers_unmap(struct kbase_device * a0);
CFI_ENTRY void cmt_registers_unmap(struct kbase_device * a0) { (registers_unmap)(a0); }
extern loff_t seq_lseek(struct file * a0, loff_t a1, int a2);
CFI_ENTRY loff_t cmt_seq_lseek(struct file * a0, loff_t a1, int a2) { return (seq_lseek)(a0, a1, a2); }
extern ssize_t seq_read(struct file * a0, char * a1, size_t a2, loff_t * a3);
CFI_ENTRY ssize_t cmt_seq_read(struct file * a0, char * a1, size_t a2, loff_t * a3) { return (seq_read)(a0, a1, a2, a3); }
extern int single_release(struct inode * a0, struct file * a1);
CFI_ENTRY int cmt_single_release(struct inode * a0, struct file * a1) { return (single_release)(a0, a1); }
#ifdef CUSROM_MALI_UNIT_clk_rate_trace_mgr
extern int cmr_clk_rate_trace_mgr_gpu_clk_rate_change_notifier(struct notifier_block * a0, unsigned long a1, void * a2);
CFI_ENTRY int cmt_clk_rate_trace_mgr_gpu_clk_rate_change_notifier(struct notifier_block * a0, unsigned long a1, void * a2) { return cmr_clk_rate_trace_mgr_gpu_clk_rate_change_notifier(a0, a1, a2); }
#endif
#ifdef CUSROM_MALI_UNIT_config_mt6768
extern void cmr_config_mt6768_pm_callback_power_off(struct kbase_device * a0);
CFI_ENTRY void cmt_config_mt6768_pm_callback_power_off(struct kbase_device * a0) { cmr_config_mt6768_pm_callback_power_off(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_config_mt6768
extern int cmr_config_mt6768_pm_callback_power_on(struct kbase_device * a0);
CFI_ENTRY int cmt_config_mt6768_pm_callback_power_on(struct kbase_device * a0) { return cmr_config_mt6768_pm_callback_power_on(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_context
extern ssize_t cmr_context_dma_buf_gpu_mem_show(struct kobject * a0, struct kobj_attribute * a1, char * a2);
CFI_ENTRY ssize_t cmt_context_dma_buf_gpu_mem_show(struct kobject * a0, struct kobj_attribute * a1, char * a2) { return cmr_context_dma_buf_gpu_mem_show(a0, a1, a2); }
#endif
#ifdef CUSROM_MALI_UNIT_context
extern void cmr_context_kbase_kprcs_release(struct kobject * a0);
CFI_ENTRY void cmt_context_kbase_kprcs_release(struct kobject * a0) { cmr_context_kbase_kprcs_release(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_context
extern ssize_t cmr_context_total_gpu_mem_show(struct kobject * a0, struct kobj_attribute * a1, char * a2);
CFI_ENTRY ssize_t cmt_context_total_gpu_mem_show(struct kobject * a0, struct kobj_attribute * a1, char * a2) { return cmr_context_total_gpu_mem_show(a0, a1, a2); }
#endif
#ifdef CUSROM_MALI_UNIT_context_jm
extern void cmr_context_jm_kbase_context_flush_jobs(struct kbase_context * a0);
CFI_ENTRY void cmt_context_jm_kbase_context_flush_jobs(struct kbase_context * a0) { cmr_context_jm_kbase_context_flush_jobs(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_context_jm
extern void cmr_context_jm_kbase_context_free(struct kbase_context * a0);
CFI_ENTRY void cmt_context_jm_kbase_context_free(struct kbase_context * a0) { cmr_context_jm_kbase_context_free(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_context_jm
extern int cmr_context_jm_kbase_context_kbase_kinstr_jm_init(struct kbase_context * a0);
CFI_ENTRY int cmt_context_jm_kbase_context_kbase_kinstr_jm_init(struct kbase_context * a0) { return cmr_context_jm_kbase_context_kbase_kinstr_jm_init(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_context_jm
extern void cmr_context_jm_kbase_context_kbase_kinstr_jm_term(struct kbase_context * a0);
CFI_ENTRY void cmt_context_jm_kbase_context_kbase_kinstr_jm_term(struct kbase_context * a0) { cmr_context_jm_kbase_context_kbase_kinstr_jm_term(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_context_jm
extern int cmr_context_jm_kbase_context_kbase_timer_setup(struct kbase_context * a0);
CFI_ENTRY int cmt_context_jm_kbase_context_kbase_timer_setup(struct kbase_context * a0) { return cmr_context_jm_kbase_context_kbase_timer_setup(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_context_jm
extern int cmr_context_jm_kbase_context_submit_check(struct kbase_context * a0);
CFI_ENTRY int cmt_context_jm_kbase_context_submit_check(struct kbase_context * a0) { return cmr_context_jm_kbase_context_submit_check(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_context_jm
extern int cmr_context_jm_kbase_dma_fence_init(struct kbase_context * a0);
CFI_ENTRY int cmt_context_jm_kbase_dma_fence_init(struct kbase_context * a0) { return cmr_context_jm_kbase_dma_fence_init(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_context_jm
extern void cmr_context_jm_kbase_dma_fence_term(struct kbase_context * a0);
CFI_ENTRY void cmt_context_jm_kbase_dma_fence_term(struct kbase_context * a0) { cmr_context_jm_kbase_dma_fence_term(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_core_linux
extern ssize_t cmr_core_linux_dma_buf_gpu_mem_show(struct device * a0, struct device_attribute * a1, char *const a2);
CFI_ENTRY ssize_t cmt_core_linux_dma_buf_gpu_mem_show(struct device * a0, struct device_attribute * a1, char *const a2) { return cmr_core_linux_dma_buf_gpu_mem_show(a0, a1, a2); }
#endif
#ifdef CUSROM_MALI_UNIT_core_linux
extern int cmr_core_linux_kbase_check_flags(int a0);
CFI_ENTRY int cmt_core_linux_kbase_check_flags(int a0) { return cmr_core_linux_kbase_check_flags(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_core_linux
extern int cmr_core_linux_kbase_device_resume(struct device * a0);
CFI_ENTRY int cmt_core_linux_kbase_device_resume(struct device * a0) { return cmr_core_linux_kbase_device_resume(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_core_linux
extern int cmr_core_linux_kbase_device_runtime_idle(struct device * a0);
CFI_ENTRY int cmt_core_linux_kbase_device_runtime_idle(struct device * a0) { return cmr_core_linux_kbase_device_runtime_idle(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_core_linux
extern int cmr_core_linux_kbase_device_runtime_resume(struct device * a0);
CFI_ENTRY int cmt_core_linux_kbase_device_runtime_resume(struct device * a0) { return cmr_core_linux_kbase_device_runtime_resume(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_core_linux
extern int cmr_core_linux_kbase_device_runtime_suspend(struct device * a0);
CFI_ENTRY int cmt_core_linux_kbase_device_runtime_suspend(struct device * a0) { return cmr_core_linux_kbase_device_runtime_suspend(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_core_linux
extern int cmr_core_linux_kbase_device_suspend(struct device * a0);
CFI_ENTRY int cmt_core_linux_kbase_device_suspend(struct device * a0) { return cmr_core_linux_kbase_device_suspend(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_core_linux
extern unsigned long cmr_core_linux_kbase_get_unmapped_area(struct file *const a0, const unsigned long a1, const unsigned long a2, const unsigned long a3, const unsigned long a4);
CFI_ENTRY unsigned long cmt_core_linux_kbase_get_unmapped_area(struct file *const a0, const unsigned long a1, const unsigned long a2, const unsigned long a3, const unsigned long a4) { return cmr_core_linux_kbase_get_unmapped_area(a0, a1, a2, a3, a4); }
#endif
#ifdef CUSROM_MALI_UNIT_core_linux
extern long cmr_core_linux_kbase_ioctl(struct file * a0, unsigned int a1, unsigned long a2);
CFI_ENTRY long cmt_core_linux_kbase_ioctl(struct file * a0, unsigned int a1, unsigned long a2) { return cmr_core_linux_kbase_ioctl(a0, a1, a2); }
#endif
#ifdef CUSROM_MALI_UNIT_core_linux
extern int cmr_core_linux_kbase_mmap(struct file *const a0, struct vm_area_struct *const a1);
CFI_ENTRY int cmt_core_linux_kbase_mmap(struct file *const a0, struct vm_area_struct *const a1) { return cmr_core_linux_kbase_mmap(a0, a1); }
#endif
#ifdef CUSROM_MALI_UNIT_core_linux
extern int cmr_core_linux_kbase_open(struct inode * a0, struct file * a1);
CFI_ENTRY int cmt_core_linux_kbase_open(struct inode * a0, struct file * a1) { return cmr_core_linux_kbase_open(a0, a1); }
#endif
#ifdef CUSROM_MALI_UNIT_core_linux
extern int cmr_core_linux_kbase_platform_device_probe(struct platform_device * a0);
CFI_ENTRY int cmt_core_linux_kbase_platform_device_probe(struct platform_device * a0) { return cmr_core_linux_kbase_platform_device_probe(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_core_linux
extern int cmr_core_linux_kbase_platform_device_remove(struct platform_device * a0);
CFI_ENTRY int cmt_core_linux_kbase_platform_device_remove(struct platform_device * a0) { return cmr_core_linux_kbase_platform_device_remove(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_core_linux
extern unsigned int cmr_core_linux_kbase_poll(struct file * a0, poll_table * a1);
CFI_ENTRY unsigned int cmt_core_linux_kbase_poll(struct file * a0, poll_table * a1) { return cmr_core_linux_kbase_poll(a0, a1); }
#endif
#ifdef CUSROM_MALI_UNIT_core_linux
extern ssize_t cmr_core_linux_kbase_read(struct file * a0, char * a1, size_t a2, loff_t * a3);
CFI_ENTRY ssize_t cmt_core_linux_kbase_read(struct file * a0, char * a1, size_t a2, loff_t * a3) { return cmr_core_linux_kbase_read(a0, a1, a2, a3); }
#endif
#ifdef CUSROM_MALI_UNIT_core_linux
extern int cmr_core_linux_kbase_release(struct inode * a0, struct file * a1);
CFI_ENTRY int cmt_core_linux_kbase_release(struct inode * a0, struct file * a1) { return cmr_core_linux_kbase_release(a0, a1); }
#endif
#ifdef CUSROM_MALI_UNIT_core_linux
extern ssize_t cmr_core_linux_kbase_show_gpuinfo(struct device * a0, struct device_attribute * a1, char * a2);
CFI_ENTRY ssize_t cmt_core_linux_kbase_show_gpuinfo(struct device * a0, struct device_attribute * a1, char * a2) { return cmr_core_linux_kbase_show_gpuinfo(a0, a1, a2); }
#endif
#ifdef CUSROM_MALI_UNIT_core_linux
extern int cmr_core_linux_kbasep_protected_mode_disable(struct protected_mode_device * a0);
CFI_ENTRY int cmt_core_linux_kbasep_protected_mode_disable(struct protected_mode_device * a0) { return cmr_core_linux_kbasep_protected_mode_disable(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_core_linux
extern int cmr_core_linux_kbasep_protected_mode_enable(struct protected_mode_device * a0);
CFI_ENTRY int cmt_core_linux_kbasep_protected_mode_enable(struct protected_mode_device * a0) { return cmr_core_linux_kbasep_protected_mode_enable(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_core_linux
extern void cmr_core_linux_kbasep_protected_mode_hwcnt_disable_worker(struct work_struct * a0);
CFI_ENTRY void cmt_core_linux_kbasep_protected_mode_hwcnt_disable_worker(struct work_struct * a0) { cmr_core_linux_kbasep_protected_mode_hwcnt_disable_worker(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_core_linux
extern ssize_t cmr_core_linux_set_core_mask(struct device * a0, struct device_attribute * a1, const char * a2, size_t a3);
CFI_ENTRY ssize_t cmt_core_linux_set_core_mask(struct device * a0, struct device_attribute * a1, const char * a2, size_t a3) { return cmr_core_linux_set_core_mask(a0, a1, a2, a3); }
#endif
#ifdef CUSROM_MALI_UNIT_core_linux
extern ssize_t cmr_core_linux_set_dvfs_period(struct device * a0, struct device_attribute * a1, const char * a2, size_t a3);
CFI_ENTRY ssize_t cmt_core_linux_set_dvfs_period(struct device * a0, struct device_attribute * a1, const char * a2, size_t a3) { return cmr_core_linux_set_dvfs_period(a0, a1, a2, a3); }
#endif
#ifdef CUSROM_MALI_UNIT_core_linux
extern ssize_t cmr_core_linux_set_js_ctx_scheduling_mode(struct device * a0, struct device_attribute * a1, const char * a2, size_t a3);
CFI_ENTRY ssize_t cmt_core_linux_set_js_ctx_scheduling_mode(struct device * a0, struct device_attribute * a1, const char * a2, size_t a3) { return cmr_core_linux_set_js_ctx_scheduling_mode(a0, a1, a2, a3); }
#endif
#ifdef CUSROM_MALI_UNIT_core_linux
extern ssize_t cmr_core_linux_set_js_scheduling_period(struct device * a0, struct device_attribute * a1, const char * a2, size_t a3);
CFI_ENTRY ssize_t cmt_core_linux_set_js_scheduling_period(struct device * a0, struct device_attribute * a1, const char * a2, size_t a3) { return cmr_core_linux_set_js_scheduling_period(a0, a1, a2, a3); }
#endif
#ifdef CUSROM_MALI_UNIT_core_linux
extern ssize_t cmr_core_linux_set_js_timeouts(struct device * a0, struct device_attribute * a1, const char * a2, size_t a3);
CFI_ENTRY ssize_t cmt_core_linux_set_js_timeouts(struct device * a0, struct device_attribute * a1, const char * a2, size_t a3) { return cmr_core_linux_set_js_timeouts(a0, a1, a2, a3); }
#endif
#ifdef CUSROM_MALI_UNIT_core_linux
extern ssize_t cmr_core_linux_set_lp_mem_pool_max_size(struct device * a0, struct device_attribute * a1, const char * a2, size_t a3);
CFI_ENTRY ssize_t cmt_core_linux_set_lp_mem_pool_max_size(struct device * a0, struct device_attribute * a1, const char * a2, size_t a3) { return cmr_core_linux_set_lp_mem_pool_max_size(a0, a1, a2, a3); }
#endif
#ifdef CUSROM_MALI_UNIT_core_linux
extern ssize_t cmr_core_linux_set_lp_mem_pool_size(struct device * a0, struct device_attribute * a1, const char * a2, size_t a3);
CFI_ENTRY ssize_t cmt_core_linux_set_lp_mem_pool_size(struct device * a0, struct device_attribute * a1, const char * a2, size_t a3) { return cmr_core_linux_set_lp_mem_pool_size(a0, a1, a2, a3); }
#endif
#ifdef CUSROM_MALI_UNIT_core_linux
extern ssize_t cmr_core_linux_set_mem_pool_max_size(struct device * a0, struct device_attribute * a1, const char * a2, size_t a3);
CFI_ENTRY ssize_t cmt_core_linux_set_mem_pool_max_size(struct device * a0, struct device_attribute * a1, const char * a2, size_t a3) { return cmr_core_linux_set_mem_pool_max_size(a0, a1, a2, a3); }
#endif
#ifdef CUSROM_MALI_UNIT_core_linux
extern ssize_t cmr_core_linux_set_mem_pool_size(struct device * a0, struct device_attribute * a1, const char * a2, size_t a3);
CFI_ENTRY ssize_t cmt_core_linux_set_mem_pool_size(struct device * a0, struct device_attribute * a1, const char * a2, size_t a3) { return cmr_core_linux_set_mem_pool_size(a0, a1, a2, a3); }
#endif
#ifdef CUSROM_MALI_UNIT_core_linux
extern ssize_t cmr_core_linux_set_pm_poweroff(struct device * a0, struct device_attribute * a1, const char * a2, size_t a3);
CFI_ENTRY ssize_t cmt_core_linux_set_pm_poweroff(struct device * a0, struct device_attribute * a1, const char * a2, size_t a3) { return cmr_core_linux_set_pm_poweroff(a0, a1, a2, a3); }
#endif
#ifdef CUSROM_MALI_UNIT_core_linux
extern ssize_t cmr_core_linux_set_policy(struct device * a0, struct device_attribute * a1, const char * a2, size_t a3);
CFI_ENTRY ssize_t cmt_core_linux_set_policy(struct device * a0, struct device_attribute * a1, const char * a2, size_t a3) { return cmr_core_linux_set_policy(a0, a1, a2, a3); }
#endif
#ifdef CUSROM_MALI_UNIT_core_linux
extern ssize_t cmr_core_linux_set_reset_timeout(struct device * a0, struct device_attribute * a1, const char * a2, size_t a3);
CFI_ENTRY ssize_t cmt_core_linux_set_reset_timeout(struct device * a0, struct device_attribute * a1, const char * a2, size_t a3) { return cmr_core_linux_set_reset_timeout(a0, a1, a2, a3); }
#endif
#ifdef CUSROM_MALI_UNIT_core_linux
extern ssize_t cmr_core_linux_set_simplified_ctx_default_max_size(struct device * a0, struct device_attribute * a1, const char * a2, size_t a3);
CFI_ENTRY ssize_t cmt_core_linux_set_simplified_ctx_default_max_size(struct device * a0, struct device_attribute * a1, const char * a2, size_t a3) { return cmr_core_linux_set_simplified_ctx_default_max_size(a0, a1, a2, a3); }
#endif
#ifdef CUSROM_MALI_UNIT_core_linux
extern ssize_t cmr_core_linux_set_simplified_lp_mem_pool_max_size(struct device * a0, struct device_attribute * a1, const char * a2, size_t a3);
CFI_ENTRY ssize_t cmt_core_linux_set_simplified_lp_mem_pool_max_size(struct device * a0, struct device_attribute * a1, const char * a2, size_t a3) { return cmr_core_linux_set_simplified_lp_mem_pool_max_size(a0, a1, a2, a3); }
#endif
#ifdef CUSROM_MALI_UNIT_core_linux
extern ssize_t cmr_core_linux_set_simplified_mem_pool_max_size(struct device * a0, struct device_attribute * a1, const char * a2, size_t a3);
CFI_ENTRY ssize_t cmt_core_linux_set_simplified_mem_pool_max_size(struct device * a0, struct device_attribute * a1, const char * a2, size_t a3) { return cmr_core_linux_set_simplified_mem_pool_max_size(a0, a1, a2, a3); }
#endif
#ifdef CUSROM_MALI_UNIT_core_linux
extern ssize_t cmr_core_linux_set_soft_job_timeout(struct device * a0, struct device_attribute * a1, const char * a2, size_t a3);
CFI_ENTRY ssize_t cmt_core_linux_set_soft_job_timeout(struct device * a0, struct device_attribute * a1, const char * a2, size_t a3) { return cmr_core_linux_set_soft_job_timeout(a0, a1, a2, a3); }
#endif
#ifdef CUSROM_MALI_UNIT_core_linux
extern ssize_t cmr_core_linux_show_core_mask(struct device * a0, struct device_attribute * a1, char *const a2);
CFI_ENTRY ssize_t cmt_core_linux_show_core_mask(struct device * a0, struct device_attribute * a1, char *const a2) { return cmr_core_linux_show_core_mask(a0, a1, a2); }
#endif
#ifdef CUSROM_MALI_UNIT_core_linux
extern ssize_t cmr_core_linux_show_dvfs_period(struct device * a0, struct device_attribute * a1, char *const a2);
CFI_ENTRY ssize_t cmt_core_linux_show_dvfs_period(struct device * a0, struct device_attribute * a1, char *const a2) { return cmr_core_linux_show_dvfs_period(a0, a1, a2); }
#endif
#ifdef CUSROM_MALI_UNIT_core_linux
extern ssize_t cmr_core_linux_show_js_ctx_scheduling_mode(struct device * a0, struct device_attribute * a1, char *const a2);
CFI_ENTRY ssize_t cmt_core_linux_show_js_ctx_scheduling_mode(struct device * a0, struct device_attribute * a1, char *const a2) { return cmr_core_linux_show_js_ctx_scheduling_mode(a0, a1, a2); }
#endif
#ifdef CUSROM_MALI_UNIT_core_linux
extern ssize_t cmr_core_linux_show_js_scheduling_period(struct device * a0, struct device_attribute * a1, char *const a2);
CFI_ENTRY ssize_t cmt_core_linux_show_js_scheduling_period(struct device * a0, struct device_attribute * a1, char *const a2) { return cmr_core_linux_show_js_scheduling_period(a0, a1, a2); }
#endif
#ifdef CUSROM_MALI_UNIT_core_linux
extern ssize_t cmr_core_linux_show_js_timeouts(struct device * a0, struct device_attribute * a1, char *const a2);
CFI_ENTRY ssize_t cmt_core_linux_show_js_timeouts(struct device * a0, struct device_attribute * a1, char *const a2) { return cmr_core_linux_show_js_timeouts(a0, a1, a2); }
#endif
#ifdef CUSROM_MALI_UNIT_core_linux
extern ssize_t cmr_core_linux_show_lp_mem_pool_max_size(struct device * a0, struct device_attribute * a1, char *const a2);
CFI_ENTRY ssize_t cmt_core_linux_show_lp_mem_pool_max_size(struct device * a0, struct device_attribute * a1, char *const a2) { return cmr_core_linux_show_lp_mem_pool_max_size(a0, a1, a2); }
#endif
#ifdef CUSROM_MALI_UNIT_core_linux
extern ssize_t cmr_core_linux_show_lp_mem_pool_size(struct device * a0, struct device_attribute * a1, char *const a2);
CFI_ENTRY ssize_t cmt_core_linux_show_lp_mem_pool_size(struct device * a0, struct device_attribute * a1, char *const a2) { return cmr_core_linux_show_lp_mem_pool_size(a0, a1, a2); }
#endif
#ifdef CUSROM_MALI_UNIT_core_linux
extern ssize_t cmr_core_linux_show_mem_pool_max_size(struct device * a0, struct device_attribute * a1, char *const a2);
CFI_ENTRY ssize_t cmt_core_linux_show_mem_pool_max_size(struct device * a0, struct device_attribute * a1, char *const a2) { return cmr_core_linux_show_mem_pool_max_size(a0, a1, a2); }
#endif
#ifdef CUSROM_MALI_UNIT_core_linux
extern ssize_t cmr_core_linux_show_mem_pool_size(struct device * a0, struct device_attribute * a1, char *const a2);
CFI_ENTRY ssize_t cmt_core_linux_show_mem_pool_size(struct device * a0, struct device_attribute * a1, char *const a2) { return cmr_core_linux_show_mem_pool_size(a0, a1, a2); }
#endif
#ifdef CUSROM_MALI_UNIT_core_linux
extern ssize_t cmr_core_linux_show_pm_poweroff(struct device * a0, struct device_attribute * a1, char *const a2);
CFI_ENTRY ssize_t cmt_core_linux_show_pm_poweroff(struct device * a0, struct device_attribute * a1, char *const a2) { return cmr_core_linux_show_pm_poweroff(a0, a1, a2); }
#endif
#ifdef CUSROM_MALI_UNIT_core_linux
extern ssize_t cmr_core_linux_show_policy(struct device * a0, struct device_attribute * a1, char *const a2);
CFI_ENTRY ssize_t cmt_core_linux_show_policy(struct device * a0, struct device_attribute * a1, char *const a2) { return cmr_core_linux_show_policy(a0, a1, a2); }
#endif
#ifdef CUSROM_MALI_UNIT_core_linux
extern ssize_t cmr_core_linux_show_reset_timeout(struct device * a0, struct device_attribute * a1, char *const a2);
CFI_ENTRY ssize_t cmt_core_linux_show_reset_timeout(struct device * a0, struct device_attribute * a1, char *const a2) { return cmr_core_linux_show_reset_timeout(a0, a1, a2); }
#endif
#ifdef CUSROM_MALI_UNIT_core_linux
extern ssize_t cmr_core_linux_show_serialize_jobs_sysfs(struct device * a0, struct device_attribute * a1, char * a2);
CFI_ENTRY ssize_t cmt_core_linux_show_serialize_jobs_sysfs(struct device * a0, struct device_attribute * a1, char * a2) { return cmr_core_linux_show_serialize_jobs_sysfs(a0, a1, a2); }
#endif
#ifdef CUSROM_MALI_UNIT_core_linux
extern ssize_t cmr_core_linux_show_simplified_ctx_default_max_size(struct device * a0, struct device_attribute * a1, char *const a2);
CFI_ENTRY ssize_t cmt_core_linux_show_simplified_ctx_default_max_size(struct device * a0, struct device_attribute * a1, char *const a2) { return cmr_core_linux_show_simplified_ctx_default_max_size(a0, a1, a2); }
#endif
#ifdef CUSROM_MALI_UNIT_core_linux
extern ssize_t cmr_core_linux_show_simplified_lp_mem_pool_max_size(struct device * a0, struct device_attribute * a1, char *const a2);
CFI_ENTRY ssize_t cmt_core_linux_show_simplified_lp_mem_pool_max_size(struct device * a0, struct device_attribute * a1, char *const a2) { return cmr_core_linux_show_simplified_lp_mem_pool_max_size(a0, a1, a2); }
#endif
#ifdef CUSROM_MALI_UNIT_core_linux
extern ssize_t cmr_core_linux_show_simplified_mem_pool_max_size(struct device * a0, struct device_attribute * a1, char *const a2);
CFI_ENTRY ssize_t cmt_core_linux_show_simplified_mem_pool_max_size(struct device * a0, struct device_attribute * a1, char *const a2) { return cmr_core_linux_show_simplified_mem_pool_max_size(a0, a1, a2); }
#endif
#ifdef CUSROM_MALI_UNIT_core_linux
extern ssize_t cmr_core_linux_show_soft_job_timeout(struct device * a0, struct device_attribute * a1, char *const a2);
CFI_ENTRY ssize_t cmt_core_linux_show_soft_job_timeout(struct device * a0, struct device_attribute * a1, char *const a2) { return cmr_core_linux_show_soft_job_timeout(a0, a1, a2); }
#endif
#ifdef CUSROM_MALI_UNIT_core_linux
extern ssize_t cmr_core_linux_store_serialize_jobs_sysfs(struct device * a0, struct device_attribute * a1, const char * a2, size_t a3);
CFI_ENTRY ssize_t cmt_core_linux_store_serialize_jobs_sysfs(struct device * a0, struct device_attribute * a1, const char * a2, size_t a3) { return cmr_core_linux_store_serialize_jobs_sysfs(a0, a1, a2, a3); }
#endif
#ifdef CUSROM_MALI_UNIT_core_linux
extern ssize_t cmr_core_linux_total_gpu_mem_show(struct device * a0, struct device_attribute * a1, char *const a2);
CFI_ENTRY ssize_t cmt_core_linux_total_gpu_mem_show(struct device * a0, struct device_attribute * a1, char *const a2) { return cmr_core_linux_total_gpu_mem_show(a0, a1, a2); }
#endif
#ifdef CUSROM_MALI_UNIT_device
extern int cmr_device_mali_oom_notifier_handler(struct notifier_block * a0, unsigned long a1, void * a2);
CFI_ENTRY int cmt_device_mali_oom_notifier_handler(struct notifier_block * a0, unsigned long a1, void * a2) { return cmr_device_mali_oom_notifier_handler(a0, a1, a2); }
#endif
#ifdef CUSROM_MALI_UNIT_device_jm
extern int cmr_device_jm_kbase_backend_late_init(struct kbase_device * a0);
CFI_ENTRY int cmt_device_jm_kbase_backend_late_init(struct kbase_device * a0) { return cmr_device_jm_kbase_backend_late_init(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_device_jm
extern void cmr_device_jm_kbase_backend_late_term(struct kbase_device * a0);
CFI_ENTRY void cmt_device_jm_kbase_backend_late_term(struct kbase_device * a0) { cmr_device_jm_kbase_backend_late_term(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_device_jm
extern int cmr_device_jm_kbase_device_debugfs_init(struct kbase_device * a0);
CFI_ENTRY int cmt_device_jm_kbase_device_debugfs_init(struct kbase_device * a0) { return cmr_device_jm_kbase_device_debugfs_init(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_device_jm
extern void cmr_device_jm_kbase_device_debugfs_term(struct kbase_device * a0);
CFI_ENTRY void cmt_device_jm_kbase_device_debugfs_term(struct kbase_device * a0) { cmr_device_jm_kbase_device_debugfs_term(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_device_jm
extern int cmr_device_jm_kbase_device_hwcnt_backend_jm_init(struct kbase_device * a0);
CFI_ENTRY int cmt_device_jm_kbase_device_hwcnt_backend_jm_init(struct kbase_device * a0) { return cmr_device_jm_kbase_device_hwcnt_backend_jm_init(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_device_jm
extern void cmr_device_jm_kbase_device_hwcnt_backend_jm_term(struct kbase_device * a0);
CFI_ENTRY void cmt_device_jm_kbase_device_hwcnt_backend_jm_term(struct kbase_device * a0) { cmr_device_jm_kbase_device_hwcnt_backend_jm_term(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_dummy_job_wa
extern ssize_t cmr_dummy_job_wa_show_dummy_job_wa_info(struct device *const a0, struct device_attribute *const a1, char *const a2);
CFI_ENTRY ssize_t cmt_dummy_job_wa_show_dummy_job_wa_info(struct device *const a0, struct device_attribute *const a1, char *const a2) { return cmr_dummy_job_wa_show_dummy_job_wa_info(a0, a1, a2); }
#endif
#ifdef CUSROM_MALI_UNIT_event
extern void cmr_event_kbase_event_process_noreport_worker(struct work_struct * a0);
CFI_ENTRY void cmt_event_kbase_event_process_noreport_worker(struct work_struct * a0) { cmr_event_kbase_event_process_noreport_worker(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_fence_ops
extern bool cmr_fence_ops_kbase_fence_enable_signaling(struct dma_fence * a0);
CFI_ENTRY bool cmt_fence_ops_kbase_fence_enable_signaling(struct dma_fence * a0) { return cmr_fence_ops_kbase_fence_enable_signaling(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_fence_ops
extern void cmr_fence_ops_kbase_fence_fence_value_str(struct dma_fence * a0, char * a1, int a2);
CFI_ENTRY void cmt_fence_ops_kbase_fence_fence_value_str(struct dma_fence * a0, char * a1, int a2) { cmr_fence_ops_kbase_fence_fence_value_str(a0, a1, a2); }
#endif
#ifdef CUSROM_MALI_UNIT_fence_ops
extern const char * cmr_fence_ops_kbase_fence_get_driver_name(struct dma_fence * a0);
CFI_ENTRY const char * cmt_fence_ops_kbase_fence_get_driver_name(struct dma_fence * a0) { return cmr_fence_ops_kbase_fence_get_driver_name(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_fence_ops
extern const char * cmr_fence_ops_kbase_fence_get_timeline_name(struct dma_fence * a0);
CFI_ENTRY const char * cmt_fence_ops_kbase_fence_get_timeline_name(struct dma_fence * a0) { return cmr_fence_ops_kbase_fence_get_timeline_name(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_gator_api
extern void cmr_gator_api_dump_worker(struct work_struct * a0);
CFI_ENTRY void cmt_gator_api_dump_worker(struct work_struct * a0) { cmr_gator_api_dump_worker(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_hwcnt_backend_jm
extern int cmr_hwcnt_backend_jm_kbasep_hwcnt_backend_jm_dump_clear(struct kbase_hwcnt_backend * a0);
CFI_ENTRY int cmt_hwcnt_backend_jm_kbasep_hwcnt_backend_jm_dump_clear(struct kbase_hwcnt_backend * a0) { return cmr_hwcnt_backend_jm_kbasep_hwcnt_backend_jm_dump_clear(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_hwcnt_backend_jm
extern void cmr_hwcnt_backend_jm_kbasep_hwcnt_backend_jm_dump_disable(struct kbase_hwcnt_backend * a0);
CFI_ENTRY void cmt_hwcnt_backend_jm_kbasep_hwcnt_backend_jm_dump_disable(struct kbase_hwcnt_backend * a0) { cmr_hwcnt_backend_jm_kbasep_hwcnt_backend_jm_dump_disable(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_hwcnt_backend_jm
extern int cmr_hwcnt_backend_jm_kbasep_hwcnt_backend_jm_dump_enable(struct kbase_hwcnt_backend * a0, const struct kbase_hwcnt_enable_map * a1);
CFI_ENTRY int cmt_hwcnt_backend_jm_kbasep_hwcnt_backend_jm_dump_enable(struct kbase_hwcnt_backend * a0, const struct kbase_hwcnt_enable_map * a1) { return cmr_hwcnt_backend_jm_kbasep_hwcnt_backend_jm_dump_enable(a0, a1); }
#endif
#ifdef CUSROM_MALI_UNIT_hwcnt_backend_jm
extern int cmr_hwcnt_backend_jm_kbasep_hwcnt_backend_jm_dump_enable_nolock(struct kbase_hwcnt_backend * a0, const struct kbase_hwcnt_enable_map * a1);
CFI_ENTRY int cmt_hwcnt_backend_jm_kbasep_hwcnt_backend_jm_dump_enable_nolock(struct kbase_hwcnt_backend * a0, const struct kbase_hwcnt_enable_map * a1) { return cmr_hwcnt_backend_jm_kbasep_hwcnt_backend_jm_dump_enable_nolock(a0, a1); }
#endif
#ifdef CUSROM_MALI_UNIT_hwcnt_backend_jm
extern int cmr_hwcnt_backend_jm_kbasep_hwcnt_backend_jm_dump_get(struct kbase_hwcnt_backend * a0, struct kbase_hwcnt_dump_buffer * a1, const struct kbase_hwcnt_enable_map * a2, bool a3);
CFI_ENTRY int cmt_hwcnt_backend_jm_kbasep_hwcnt_backend_jm_dump_get(struct kbase_hwcnt_backend * a0, struct kbase_hwcnt_dump_buffer * a1, const struct kbase_hwcnt_enable_map * a2, bool a3) { return cmr_hwcnt_backend_jm_kbasep_hwcnt_backend_jm_dump_get(a0, a1, a2, a3); }
#endif
#ifdef CUSROM_MALI_UNIT_hwcnt_backend_jm
extern int cmr_hwcnt_backend_jm_kbasep_hwcnt_backend_jm_dump_request(struct kbase_hwcnt_backend * a0, u64 * a1);
CFI_ENTRY int cmt_hwcnt_backend_jm_kbasep_hwcnt_backend_jm_dump_request(struct kbase_hwcnt_backend * a0, u64 * a1) { return cmr_hwcnt_backend_jm_kbasep_hwcnt_backend_jm_dump_request(a0, a1); }
#endif
#ifdef CUSROM_MALI_UNIT_hwcnt_backend_jm
extern int cmr_hwcnt_backend_jm_kbasep_hwcnt_backend_jm_dump_wait(struct kbase_hwcnt_backend * a0);
CFI_ENTRY int cmt_hwcnt_backend_jm_kbasep_hwcnt_backend_jm_dump_wait(struct kbase_hwcnt_backend * a0) { return cmr_hwcnt_backend_jm_kbasep_hwcnt_backend_jm_dump_wait(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_hwcnt_backend_jm
extern int cmr_hwcnt_backend_jm_kbasep_hwcnt_backend_jm_init(const struct kbase_hwcnt_backend_info * a0, struct kbase_hwcnt_backend ** a1);
CFI_ENTRY int cmt_hwcnt_backend_jm_kbasep_hwcnt_backend_jm_init(const struct kbase_hwcnt_backend_info * a0, struct kbase_hwcnt_backend ** a1) { return cmr_hwcnt_backend_jm_kbasep_hwcnt_backend_jm_init(a0, a1); }
#endif
#ifdef CUSROM_MALI_UNIT_hwcnt_backend_jm
extern const struct kbase_hwcnt_metadata * cmr_hwcnt_backend_jm_kbasep_hwcnt_backend_jm_metadata(const struct kbase_hwcnt_backend_info * a0);
CFI_ENTRY const struct kbase_hwcnt_metadata * cmt_hwcnt_backend_jm_kbasep_hwcnt_backend_jm_metadata(const struct kbase_hwcnt_backend_info * a0) { return cmr_hwcnt_backend_jm_kbasep_hwcnt_backend_jm_metadata(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_hwcnt_backend_jm
extern void cmr_hwcnt_backend_jm_kbasep_hwcnt_backend_jm_on_freq_change(struct kbase_clk_rate_listener * a0, u32 a1, u32 a2);
CFI_ENTRY void cmt_hwcnt_backend_jm_kbasep_hwcnt_backend_jm_on_freq_change(struct kbase_clk_rate_listener * a0, u32 a1, u32 a2) { cmr_hwcnt_backend_jm_kbasep_hwcnt_backend_jm_on_freq_change(a0, a1, a2); }
#endif
#ifdef CUSROM_MALI_UNIT_hwcnt_backend_jm
extern void cmr_hwcnt_backend_jm_kbasep_hwcnt_backend_jm_term(struct kbase_hwcnt_backend * a0);
CFI_ENTRY void cmt_hwcnt_backend_jm_kbasep_hwcnt_backend_jm_term(struct kbase_hwcnt_backend * a0) { cmr_hwcnt_backend_jm_kbasep_hwcnt_backend_jm_term(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_hwcnt_backend_jm
extern u64 cmr_hwcnt_backend_jm_kbasep_hwcnt_backend_jm_timestamp_ns(struct kbase_hwcnt_backend * a0);
CFI_ENTRY u64 cmt_hwcnt_backend_jm_kbasep_hwcnt_backend_jm_timestamp_ns(struct kbase_hwcnt_backend * a0) { return cmr_hwcnt_backend_jm_kbasep_hwcnt_backend_jm_timestamp_ns(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_irq_linux
extern irqreturn_t cmr_irq_linux_kbase_gpu_irq_handler(int a0, void * a1);
CFI_ENTRY irqreturn_t cmt_irq_linux_kbase_gpu_irq_handler(int a0, void * a1) { return cmr_irq_linux_kbase_gpu_irq_handler(a0, a1); }
#endif
#ifdef CUSROM_MALI_UNIT_irq_linux
extern irqreturn_t cmr_irq_linux_kbase_job_irq_handler(int a0, void * a1);
CFI_ENTRY irqreturn_t cmt_irq_linux_kbase_job_irq_handler(int a0, void * a1) { return cmr_irq_linux_kbase_job_irq_handler(a0, a1); }
#endif
#ifdef CUSROM_MALI_UNIT_irq_linux
extern irqreturn_t cmr_irq_linux_kbase_mmu_irq_handler(int a0, void * a1);
CFI_ENTRY irqreturn_t cmt_irq_linux_kbase_mmu_irq_handler(int a0, void * a1) { return cmr_irq_linux_kbase_mmu_irq_handler(a0, a1); }
#endif
#ifdef CUSROM_MALI_UNIT_jd
extern void cmr_jd_jd_cancel_worker(struct work_struct * a0);
CFI_ENTRY void cmt_jd_jd_cancel_worker(struct work_struct * a0) { cmr_jd_jd_cancel_worker(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_jm_hw
extern void cmr_jm_hw_kbasep_reset_timeout_worker(struct work_struct * a0);
CFI_ENTRY void cmt_jm_hw_kbasep_reset_timeout_worker(struct work_struct * a0) { cmr_jm_hw_kbasep_reset_timeout_worker(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_jm_hw
extern enum hrtimer_restart cmr_jm_hw_kbasep_reset_timer_callback(struct hrtimer * a0);
CFI_ENTRY enum hrtimer_restart cmt_jm_hw_kbasep_reset_timer_callback(struct hrtimer * a0) { return cmr_jm_hw_kbasep_reset_timer_callback(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_js
extern void cmr_js_js_return_worker(struct work_struct * a0);
CFI_ENTRY void cmt_js_js_return_worker(struct work_struct * a0) { cmr_js_js_return_worker(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_js_backend
extern enum hrtimer_restart cmr_js_backend_timer_callback(struct hrtimer * a0);
CFI_ENTRY enum hrtimer_restart cmt_js_backend_timer_callback(struct hrtimer * a0) { return cmr_js_backend_timer_callback(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_kinstr_jm
extern void cmr_kinstr_jm_kbase_kinstr_jm_release(struct kref *const a0);
CFI_ENTRY void cmt_kinstr_jm_kbase_kinstr_jm_release(struct kref *const a0) { cmr_kinstr_jm_kbase_kinstr_jm_release(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_kinstr_jm
extern __poll_t cmr_kinstr_jm_reader_poll(struct file *const a0, struct poll_table_struct *const a1);
CFI_ENTRY __poll_t cmt_kinstr_jm_reader_poll(struct file *const a0, struct poll_table_struct *const a1) { return cmr_kinstr_jm_reader_poll(a0, a1); }
#endif
#ifdef CUSROM_MALI_UNIT_kinstr_jm
extern ssize_t cmr_kinstr_jm_reader_read(struct file *const a0, char *const a1, const size_t a2, loff_t *const a3);
CFI_ENTRY ssize_t cmt_kinstr_jm_reader_read(struct file *const a0, char *const a1, const size_t a2, loff_t *const a3) { return cmr_kinstr_jm_reader_read(a0, a1, a2, a3); }
#endif
#ifdef CUSROM_MALI_UNIT_kinstr_jm
extern int cmr_kinstr_jm_reader_release(struct inode *const a0, struct file *const a1);
CFI_ENTRY int cmt_kinstr_jm_reader_release(struct inode *const a0, struct file *const a1) { return cmr_kinstr_jm_reader_release(a0, a1); }
#endif
#ifdef CUSROM_MALI_UNIT_mem
extern void cmr_mem_kbase_jit_destroy_worker(struct work_struct * a0);
CFI_ENTRY void cmt_mem_kbase_jit_destroy_worker(struct work_struct * a0) { cmr_mem_kbase_jit_destroy_worker(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_mem_linux
extern void cmr_mem_linux_kbase_cpu_vm_close(struct vm_area_struct * a0);
CFI_ENTRY void cmt_mem_linux_kbase_cpu_vm_close(struct vm_area_struct * a0) { cmr_mem_linux_kbase_cpu_vm_close(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_mem_linux
extern vm_fault_t cmr_mem_linux_kbase_cpu_vm_fault(struct vm_fault * a0);
CFI_ENTRY vm_fault_t cmt_mem_linux_kbase_cpu_vm_fault(struct vm_fault * a0) { return cmr_mem_linux_kbase_cpu_vm_fault(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_mem_linux
extern void cmr_mem_linux_kbase_cpu_vm_open(struct vm_area_struct * a0);
CFI_ENTRY void cmt_mem_linux_kbase_cpu_vm_open(struct vm_area_struct * a0) { cmr_mem_linux_kbase_cpu_vm_open(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_mem_linux
extern unsigned long cmr_mem_linux_kbase_mem_evictable_reclaim_count_objects(struct shrinker * a0, struct shrink_control * a1);
CFI_ENTRY unsigned long cmt_mem_linux_kbase_mem_evictable_reclaim_count_objects(struct shrinker * a0, struct shrink_control * a1) { return cmr_mem_linux_kbase_mem_evictable_reclaim_count_objects(a0, a1); }
#endif
#ifdef CUSROM_MALI_UNIT_mem_linux
extern unsigned long cmr_mem_linux_kbase_mem_evictable_reclaim_scan_objects(struct shrinker * a0, struct shrink_control * a1);
CFI_ENTRY unsigned long cmt_mem_linux_kbase_mem_evictable_reclaim_scan_objects(struct shrinker * a0, struct shrink_control * a1) { return cmr_mem_linux_kbase_mem_evictable_reclaim_scan_objects(a0, a1); }
#endif
#ifdef CUSROM_MALI_UNIT_mem_pool
extern unsigned long cmr_mem_pool_kbase_mem_pool_reclaim_count_objects(struct shrinker * a0, struct shrink_control * a1);
CFI_ENTRY unsigned long cmt_mem_pool_kbase_mem_pool_reclaim_count_objects(struct shrinker * a0, struct shrink_control * a1) { return cmr_mem_pool_kbase_mem_pool_reclaim_count_objects(a0, a1); }
#endif
#ifdef CUSROM_MALI_UNIT_mem_pool
extern unsigned long cmr_mem_pool_kbase_mem_pool_reclaim_scan_objects(struct shrinker * a0, struct shrink_control * a1);
CFI_ENTRY unsigned long cmt_mem_pool_kbase_mem_pool_reclaim_scan_objects(struct shrinker * a0, struct shrink_control * a1) { return cmr_mem_pool_kbase_mem_pool_reclaim_scan_objects(a0, a1); }
#endif
#ifdef CUSROM_MALI_UNIT_mem_pool_debugfs
extern int cmr_mem_pool_debugfs_kbase_mem_pool_debugfs_max_size_open(struct inode * a0, struct file * a1);
CFI_ENTRY int cmt_mem_pool_debugfs_kbase_mem_pool_debugfs_max_size_open(struct inode * a0, struct file * a1) { return cmr_mem_pool_debugfs_kbase_mem_pool_debugfs_max_size_open(a0, a1); }
#endif
#ifdef CUSROM_MALI_UNIT_mem_pool_debugfs
extern int cmr_mem_pool_debugfs_kbase_mem_pool_debugfs_max_size_show(struct seq_file * a0, void * a1);
CFI_ENTRY int cmt_mem_pool_debugfs_kbase_mem_pool_debugfs_max_size_show(struct seq_file * a0, void * a1) { return cmr_mem_pool_debugfs_kbase_mem_pool_debugfs_max_size_show(a0, a1); }
#endif
#ifdef CUSROM_MALI_UNIT_mem_pool_debugfs
extern ssize_t cmr_mem_pool_debugfs_kbase_mem_pool_debugfs_max_size_write(struct file * a0, const char * a1, size_t a2, loff_t * a3);
CFI_ENTRY ssize_t cmt_mem_pool_debugfs_kbase_mem_pool_debugfs_max_size_write(struct file * a0, const char * a1, size_t a2, loff_t * a3) { return cmr_mem_pool_debugfs_kbase_mem_pool_debugfs_max_size_write(a0, a1, a2, a3); }
#endif
#ifdef CUSROM_MALI_UNIT_mem_pool_debugfs
extern int cmr_mem_pool_debugfs_kbase_mem_pool_debugfs_open(struct inode * a0, struct file * a1);
CFI_ENTRY int cmt_mem_pool_debugfs_kbase_mem_pool_debugfs_open(struct inode * a0, struct file * a1) { return cmr_mem_pool_debugfs_kbase_mem_pool_debugfs_open(a0, a1); }
#endif
#ifdef CUSROM_MALI_UNIT_mem_pool_debugfs
extern int cmr_mem_pool_debugfs_kbase_mem_pool_debugfs_size_show(struct seq_file * a0, void * a1);
CFI_ENTRY int cmt_mem_pool_debugfs_kbase_mem_pool_debugfs_size_show(struct seq_file * a0, void * a1) { return cmr_mem_pool_debugfs_kbase_mem_pool_debugfs_size_show(a0, a1); }
#endif
#ifdef CUSROM_MALI_UNIT_mem_pool_debugfs
extern ssize_t cmr_mem_pool_debugfs_kbase_mem_pool_debugfs_write(struct file * a0, const char * a1, size_t a2, loff_t * a3);
CFI_ENTRY ssize_t cmt_mem_pool_debugfs_kbase_mem_pool_debugfs_write(struct file * a0, const char * a1, size_t a2, loff_t * a3) { return cmr_mem_pool_debugfs_kbase_mem_pool_debugfs_write(a0, a1, a2, a3); }
#endif
#ifdef CUSROM_MALI_UNIT_mmu_mode_aarch64
extern int cmr_mmu_mode_aarch64_ate_is_valid(u64 a0, const int a1);
CFI_ENTRY int cmt_mmu_mode_aarch64_ate_is_valid(u64 a0, const int a1) { return cmr_mmu_mode_aarch64_ate_is_valid(a0, a1); }
#endif
#ifdef CUSROM_MALI_UNIT_mmu_mode_aarch64
extern void cmr_mmu_mode_aarch64_entries_invalidate(u64 * a0, u32 a1);
CFI_ENTRY void cmt_mmu_mode_aarch64_entries_invalidate(u64 * a0, u32 a1) { cmr_mmu_mode_aarch64_entries_invalidate(a0, a1); }
#endif
#ifdef CUSROM_MALI_UNIT_mmu_mode_aarch64
extern void cmr_mmu_mode_aarch64_entry_set_ate(u64 * a0, struct tagged_addr a1, unsigned long a2, const int a3);
CFI_ENTRY void cmt_mmu_mode_aarch64_entry_set_ate(u64 * a0, struct tagged_addr a1, unsigned long a2, const int a3) { cmr_mmu_mode_aarch64_entry_set_ate(a0, a1, a2, a3); }
#endif
#ifdef CUSROM_MALI_UNIT_mmu_mode_aarch64
extern void cmr_mmu_mode_aarch64_entry_set_pte(u64 * a0, u64 a1, phys_addr_t a2);
CFI_ENTRY void cmt_mmu_mode_aarch64_entry_set_pte(u64 * a0, u64 a1, phys_addr_t a2) { cmr_mmu_mode_aarch64_entry_set_pte(a0, a1, a2); }
#endif
#ifdef CUSROM_MALI_UNIT_mmu_mode_aarch64
extern unsigned int cmr_mmu_mode_aarch64_get_num_valid_entries(u64 * a0);
CFI_ENTRY unsigned int cmt_mmu_mode_aarch64_get_num_valid_entries(u64 * a0) { return cmr_mmu_mode_aarch64_get_num_valid_entries(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_mmu_mode_aarch64
extern void cmr_mmu_mode_aarch64_mmu_disable_as(struct kbase_device * a0, int a1);
CFI_ENTRY void cmt_mmu_mode_aarch64_mmu_disable_as(struct kbase_device * a0, int a1) { cmr_mmu_mode_aarch64_mmu_disable_as(a0, a1); }
#endif
#ifdef CUSROM_MALI_UNIT_mmu_mode_aarch64
extern void cmr_mmu_mode_aarch64_mmu_update(struct kbase_device * a0, struct kbase_mmu_table * a1, int a2);
CFI_ENTRY void cmt_mmu_mode_aarch64_mmu_update(struct kbase_device * a0, struct kbase_mmu_table * a1, int a2) { cmr_mmu_mode_aarch64_mmu_update(a0, a1, a2); }
#endif
#ifdef CUSROM_MALI_UNIT_mmu_mode_aarch64
extern int cmr_mmu_mode_aarch64_pte_is_valid(u64 a0, const int a1);
CFI_ENTRY int cmt_mmu_mode_aarch64_pte_is_valid(u64 a0, const int a1) { return cmr_mmu_mode_aarch64_pte_is_valid(a0, a1); }
#endif
#ifdef CUSROM_MALI_UNIT_mmu_mode_aarch64
extern phys_addr_t cmr_mmu_mode_aarch64_pte_to_phy_addr(u64 a0);
CFI_ENTRY phys_addr_t cmt_mmu_mode_aarch64_pte_to_phy_addr(u64 a0) { return cmr_mmu_mode_aarch64_pte_to_phy_addr(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_mmu_mode_aarch64
extern void cmr_mmu_mode_aarch64_set_num_valid_entries(u64 * a0, unsigned int a1);
CFI_ENTRY void cmt_mmu_mode_aarch64_set_num_valid_entries(u64 * a0, unsigned int a1) { cmr_mmu_mode_aarch64_set_num_valid_entries(a0, a1); }
#endif
#ifdef CUSROM_MALI_UNIT_mtk_mfg_counter
extern uint32_t cmr_mtk_mfg_counter__read_alu_u_rate(void);
CFI_ENTRY uint32_t cmt_mtk_mfg_counter__read_alu_u_rate(void) { return cmr_mtk_mfg_counter__read_alu_u_rate(); }
#endif
#ifdef CUSROM_MALI_UNIT_mtk_mfg_counter
extern uint32_t cmr_mtk_mfg_counter__read_alu_u_rate_w_loading(void);
CFI_ENTRY uint32_t cmt_mtk_mfg_counter__read_alu_u_rate_w_loading(void) { return cmr_mtk_mfg_counter__read_alu_u_rate_w_loading(); }
#endif
#ifdef CUSROM_MALI_UNIT_mtk_mfg_counter
extern uint32_t cmr_mtk_mfg_counter__read_lsc_u_rate(void);
CFI_ENTRY uint32_t cmt_mtk_mfg_counter__read_lsc_u_rate(void) { return cmr_mtk_mfg_counter__read_lsc_u_rate(); }
#endif
#ifdef CUSROM_MALI_UNIT_mtk_mfg_counter
extern uint32_t cmr_mtk_mfg_counter__read_lsc_u_rate_w_loading(void);
CFI_ENTRY uint32_t cmt_mtk_mfg_counter__read_lsc_u_rate_w_loading(void) { return cmr_mtk_mfg_counter__read_lsc_u_rate_w_loading(); }
#endif
#ifdef CUSROM_MALI_UNIT_mtk_mfg_counter
extern uint32_t cmr_mtk_mfg_counter__read_shader_u_rate(void);
CFI_ENTRY uint32_t cmt_mtk_mfg_counter__read_shader_u_rate(void) { return cmr_mtk_mfg_counter__read_shader_u_rate(); }
#endif
#ifdef CUSROM_MALI_UNIT_mtk_mfg_counter
extern uint32_t cmr_mtk_mfg_counter__read_shader_u_rate_w_loading(void);
CFI_ENTRY uint32_t cmt_mtk_mfg_counter__read_shader_u_rate_w_loading(void) { return cmr_mtk_mfg_counter__read_shader_u_rate_w_loading(); }
#endif
#ifdef CUSROM_MALI_UNIT_mtk_mfg_counter
extern uint32_t cmr_mtk_mfg_counter__read_tex_u_rate(void);
CFI_ENTRY uint32_t cmt_mtk_mfg_counter__read_tex_u_rate(void) { return cmr_mtk_mfg_counter__read_tex_u_rate(); }
#endif
#ifdef CUSROM_MALI_UNIT_mtk_mfg_counter
extern uint32_t cmr_mtk_mfg_counter__read_tex_u_rate_w_loading(void);
CFI_ENTRY uint32_t cmt_mtk_mfg_counter__read_tex_u_rate_w_loading(void) { return cmr_mtk_mfg_counter__read_tex_u_rate_w_loading(); }
#endif
#ifdef CUSROM_MALI_UNIT_mtk_mfg_counter
extern uint32_t cmr_mtk_mfg_counter__read_var_u_rate(void);
CFI_ENTRY uint32_t cmt_mtk_mfg_counter__read_var_u_rate(void) { return cmr_mtk_mfg_counter__read_var_u_rate(); }
#endif
#ifdef CUSROM_MALI_UNIT_mtk_mfg_counter
extern uint32_t cmr_mtk_mfg_counter__read_var_u_rate_w_loading(void);
CFI_ENTRY uint32_t cmt_mtk_mfg_counter__read_var_u_rate_w_loading(void) { return cmr_mtk_mfg_counter__read_var_u_rate_w_loading(); }
#endif
#ifdef CUSROM_MALI_UNIT_mtk_mfg_counter
extern int cmr_mtk_mfg_counter_mali_get_gpu_pmu_init(struct GPU_PMU * a0, int a1, int * a2);
CFI_ENTRY int cmt_mtk_mfg_counter_mali_get_gpu_pmu_init(struct GPU_PMU * a0, int a1, int * a2) { return cmr_mtk_mfg_counter_mali_get_gpu_pmu_init(a0, a1, a2); }
#endif
#ifdef CUSROM_MALI_UNIT_mtk_mfg_counter
extern int cmr_mtk_mfg_counter_mali_get_gpu_pmu_swapnreset(struct GPU_PMU * a0, int a1);
CFI_ENTRY int cmt_mtk_mfg_counter_mali_get_gpu_pmu_swapnreset(struct GPU_PMU * a0, int a1) { return cmr_mtk_mfg_counter_mali_get_gpu_pmu_swapnreset(a0, a1); }
#endif
#ifdef CUSROM_MALI_UNIT_mtk_mfg_counter
extern int cmr_mtk_mfg_counter_mali_get_gpu_pmu_swapnreset_stop(void);
CFI_ENTRY int cmt_mtk_mfg_counter_mali_get_gpu_pmu_swapnreset_stop(void) { return cmr_mtk_mfg_counter_mali_get_gpu_pmu_swapnreset_stop(); }
#endif
#ifdef CUSROM_MALI_UNIT_mtk_platform_common
extern int cmr_mtk_platform_common_mtk_common_gpu_utilization_open(struct inode * a0, struct file * a1);
CFI_ENTRY int cmt_mtk_platform_common_mtk_common_gpu_utilization_open(struct inode * a0, struct file * a1) { return cmr_mtk_platform_common_mtk_common_gpu_utilization_open(a0, a1); }
#endif
#ifdef CUSROM_MALI_UNIT_mtk_platform_common
extern int cmr_mtk_platform_common_mtk_common_gpu_utilization_show(struct seq_file * a0, void * a1);
CFI_ENTRY int cmt_mtk_platform_common_mtk_common_gpu_utilization_show(struct seq_file * a0, void * a1) { return cmr_mtk_platform_common_mtk_common_gpu_utilization_show(a0, a1); }
#endif
#ifdef CUSROM_MALI_UNIT_native_mgm
extern struct page * cmr_native_mgm_kbase_native_mgm_alloc(struct memory_group_manager_device * a0, int a1, gfp_t a2, unsigned int a3);
CFI_ENTRY struct page * cmt_native_mgm_kbase_native_mgm_alloc(struct memory_group_manager_device * a0, int a1, gfp_t a2, unsigned int a3) { return cmr_native_mgm_kbase_native_mgm_alloc(a0, a1, a2, a3); }
#endif
#ifdef CUSROM_MALI_UNIT_native_mgm
extern void cmr_native_mgm_kbase_native_mgm_free(struct memory_group_manager_device * a0, int a1, struct page * a2, unsigned int a3);
CFI_ENTRY void cmt_native_mgm_kbase_native_mgm_free(struct memory_group_manager_device * a0, int a1, struct page * a2, unsigned int a3) { cmr_native_mgm_kbase_native_mgm_free(a0, a1, a2, a3); }
#endif
#ifdef CUSROM_MALI_UNIT_native_mgm
extern u64 cmr_native_mgm_kbase_native_mgm_update_gpu_pte(struct memory_group_manager_device * a0, int a1, int a2, u64 a3);
CFI_ENTRY u64 cmt_native_mgm_kbase_native_mgm_update_gpu_pte(struct memory_group_manager_device * a0, int a1, int a2, u64 a3) { return cmr_native_mgm_kbase_native_mgm_update_gpu_pte(a0, a1, a2, a3); }
#endif
#ifdef CUSROM_MALI_UNIT_native_mgm
extern vm_fault_t cmr_native_mgm_kbase_native_mgm_vmf_insert_pfn_prot(struct memory_group_manager_device * a0, int a1, struct vm_area_struct * a2, unsigned long a3, unsigned long a4, pgprot_t a5);
CFI_ENTRY vm_fault_t cmt_native_mgm_kbase_native_mgm_vmf_insert_pfn_prot(struct memory_group_manager_device * a0, int a1, struct vm_area_struct * a2, unsigned long a3, unsigned long a4, pgprot_t a5) { return cmr_native_mgm_kbase_native_mgm_vmf_insert_pfn_prot(a0, a1, a2, a3, a4, a5); }
#endif
#ifdef CUSROM_MALI_UNIT_pm_always_on
extern bool cmr_pm_always_on_always_on_get_core_active(struct kbase_device * a0);
CFI_ENTRY bool cmt_pm_always_on_always_on_get_core_active(struct kbase_device * a0) { return cmr_pm_always_on_always_on_get_core_active(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_pm_always_on
extern void cmr_pm_always_on_always_on_init(struct kbase_device * a0);
CFI_ENTRY void cmt_pm_always_on_always_on_init(struct kbase_device * a0) { cmr_pm_always_on_always_on_init(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_pm_always_on
extern bool cmr_pm_always_on_always_on_shaders_needed(struct kbase_device * a0);
CFI_ENTRY bool cmt_pm_always_on_always_on_shaders_needed(struct kbase_device * a0) { return cmr_pm_always_on_always_on_shaders_needed(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_pm_always_on
extern void cmr_pm_always_on_always_on_term(struct kbase_device * a0);
CFI_ENTRY void cmt_pm_always_on_always_on_term(struct kbase_device * a0) { cmr_pm_always_on_always_on_term(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_pm_backend
extern void cmr_pm_backend_kbase_pm_gpu_clock_control_worker(struct work_struct * a0);
CFI_ENTRY void cmt_pm_backend_kbase_pm_gpu_clock_control_worker(struct work_struct * a0) { cmr_pm_backend_kbase_pm_gpu_clock_control_worker(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_pm_backend
extern void cmr_pm_backend_kbase_pm_gpu_poweroff_wait_wq(struct work_struct * a0);
CFI_ENTRY void cmt_pm_backend_kbase_pm_gpu_poweroff_wait_wq(struct work_struct * a0) { cmr_pm_backend_kbase_pm_gpu_poweroff_wait_wq(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_pm_backend
extern void cmr_pm_backend_kbase_pm_hwcnt_disable_worker(struct work_struct * a0);
CFI_ENTRY void cmt_pm_backend_kbase_pm_hwcnt_disable_worker(struct work_struct * a0) { cmr_pm_backend_kbase_pm_hwcnt_disable_worker(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_pm_coarse_demand
extern bool cmr_pm_coarse_demand_coarse_demand_get_core_active(struct kbase_device * a0);
CFI_ENTRY bool cmt_pm_coarse_demand_coarse_demand_get_core_active(struct kbase_device * a0) { return cmr_pm_coarse_demand_coarse_demand_get_core_active(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_pm_coarse_demand
extern void cmr_pm_coarse_demand_coarse_demand_init(struct kbase_device * a0);
CFI_ENTRY void cmt_pm_coarse_demand_coarse_demand_init(struct kbase_device * a0) { cmr_pm_coarse_demand_coarse_demand_init(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_pm_coarse_demand
extern bool cmr_pm_coarse_demand_coarse_demand_shaders_needed(struct kbase_device * a0);
CFI_ENTRY bool cmt_pm_coarse_demand_coarse_demand_shaders_needed(struct kbase_device * a0) { return cmr_pm_coarse_demand_coarse_demand_shaders_needed(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_pm_coarse_demand
extern void cmr_pm_coarse_demand_coarse_demand_term(struct kbase_device * a0);
CFI_ENTRY void cmt_pm_coarse_demand_coarse_demand_term(struct kbase_device * a0) { cmr_pm_coarse_demand_coarse_demand_term(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_pm_driver
extern enum hrtimer_restart cmr_pm_driver_kbasep_reset_timeout(struct hrtimer * a0);
CFI_ENTRY enum hrtimer_restart cmt_pm_driver_kbasep_reset_timeout(struct hrtimer * a0) { return cmr_pm_driver_kbasep_reset_timeout(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_pm_driver
extern void cmr_pm_driver_shader_poweroff_timer_stop_callback(struct work_struct * a0);
CFI_ENTRY void cmt_pm_driver_shader_poweroff_timer_stop_callback(struct work_struct * a0) { cmr_pm_driver_shader_poweroff_timer_stop_callback(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_pm_driver
extern enum hrtimer_restart cmr_pm_driver_shader_tick_timer_callback(struct hrtimer * a0);
CFI_ENTRY enum hrtimer_restart cmt_pm_driver_shader_tick_timer_callback(struct hrtimer * a0) { return cmr_pm_driver_shader_tick_timer_callback(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_pm_metrics
extern enum hrtimer_restart cmr_pm_metrics_dvfs_callback(struct hrtimer * a0);
CFI_ENTRY enum hrtimer_restart cmt_pm_metrics_dvfs_callback(struct hrtimer * a0) { return cmr_pm_metrics_dvfs_callback(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_softjobs
extern void cmr_softjobs_kbasep_jit_finish_worker(struct work_struct * a0);
CFI_ENTRY void cmt_softjobs_kbasep_jit_finish_worker(struct work_struct * a0) { cmr_softjobs_kbasep_jit_finish_worker(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_softjobs
extern void cmr_softjobs_kbasep_soft_event_complete_job(struct work_struct * a0);
CFI_ENTRY void cmt_softjobs_kbasep_soft_event_complete_job(struct work_struct * a0) { cmr_softjobs_kbasep_soft_event_complete_job(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_sync_file
extern void cmr_sync_file_kbase_fence_wait_callback(struct dma_fence * a0, struct dma_fence_cb * a1);
CFI_ENTRY void cmt_sync_file_kbase_fence_wait_callback(struct dma_fence * a0, struct dma_fence_cb * a1) { cmr_sync_file_kbase_fence_wait_callback(a0, a1); }
#endif
#ifdef CUSROM_MALI_UNIT_timeline
extern int cmr_timeline_kbase_unprivileged_global_profiling_set(const char * a0, const struct kernel_param * a1);
CFI_ENTRY int cmt_timeline_kbase_unprivileged_global_profiling_set(const char * a0, const struct kernel_param * a1) { return cmr_timeline_kbase_unprivileged_global_profiling_set(a0, a1); }
#endif
#ifdef CUSROM_MALI_UNIT_timeline
extern void cmr_timeline_kbasep_timeline_autoflush_timer_callback(struct timer_list * a0);
CFI_ENTRY void cmt_timeline_kbasep_timeline_autoflush_timer_callback(struct timer_list * a0) { cmr_timeline_kbasep_timeline_autoflush_timer_callback(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_timeline_io
extern int cmr_timeline_io_kbasep_timeline_io_fsync(struct file * a0, loff_t a1, loff_t a2, int a3);
CFI_ENTRY int cmt_timeline_io_kbasep_timeline_io_fsync(struct file * a0, loff_t a1, loff_t a2, int a3) { return cmr_timeline_io_kbasep_timeline_io_fsync(a0, a1, a2, a3); }
#endif
#ifdef CUSROM_MALI_UNIT_timeline_io
extern unsigned int cmr_timeline_io_kbasep_timeline_io_poll(struct file * a0, poll_table * a1);
CFI_ENTRY unsigned int cmt_timeline_io_kbasep_timeline_io_poll(struct file * a0, poll_table * a1) { return cmr_timeline_io_kbasep_timeline_io_poll(a0, a1); }
#endif
#ifdef CUSROM_MALI_UNIT_timeline_io
extern ssize_t cmr_timeline_io_kbasep_timeline_io_read(struct file * a0, char * a1, size_t a2, loff_t * a3);
CFI_ENTRY ssize_t cmt_timeline_io_kbasep_timeline_io_read(struct file * a0, char * a1, size_t a2, loff_t * a3) { return cmr_timeline_io_kbasep_timeline_io_read(a0, a1, a2, a3); }
#endif
#ifdef CUSROM_MALI_UNIT_timeline_io
extern int cmr_timeline_io_kbasep_timeline_io_release(struct inode * a0, struct file * a1);
CFI_ENTRY int cmt_timeline_io_kbasep_timeline_io_release(struct inode * a0, struct file * a1) { return cmr_timeline_io_kbasep_timeline_io_release(a0, a1); }
#endif
#ifdef CUSROM_MALI_UNIT_vinstr
extern enum hrtimer_restart cmr_vinstr_kbasep_vinstr_dump_timer(struct hrtimer * a0);
CFI_ENTRY enum hrtimer_restart cmt_vinstr_kbasep_vinstr_dump_timer(struct hrtimer * a0) { return cmr_vinstr_kbasep_vinstr_dump_timer(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_vinstr
extern void cmr_vinstr_kbasep_vinstr_dump_worker(struct work_struct * a0);
CFI_ENTRY void cmt_vinstr_kbasep_vinstr_dump_worker(struct work_struct * a0) { cmr_vinstr_kbasep_vinstr_dump_worker(a0); }
#endif
#ifdef CUSROM_MALI_UNIT_vinstr
extern long cmr_vinstr_kbasep_vinstr_hwcnt_reader_ioctl(struct file * a0, unsigned int a1, unsigned long a2);
CFI_ENTRY long cmt_vinstr_kbasep_vinstr_hwcnt_reader_ioctl(struct file * a0, unsigned int a1, unsigned long a2) { return cmr_vinstr_kbasep_vinstr_hwcnt_reader_ioctl(a0, a1, a2); }
#endif
#ifdef CUSROM_MALI_UNIT_vinstr
extern int cmr_vinstr_kbasep_vinstr_hwcnt_reader_mmap(struct file * a0, struct vm_area_struct * a1);
CFI_ENTRY int cmt_vinstr_kbasep_vinstr_hwcnt_reader_mmap(struct file * a0, struct vm_area_struct * a1) { return cmr_vinstr_kbasep_vinstr_hwcnt_reader_mmap(a0, a1); }
#endif
#ifdef CUSROM_MALI_UNIT_vinstr
extern unsigned int cmr_vinstr_kbasep_vinstr_hwcnt_reader_poll(struct file * a0, poll_table * a1);
CFI_ENTRY unsigned int cmt_vinstr_kbasep_vinstr_hwcnt_reader_poll(struct file * a0, poll_table * a1) { return cmr_vinstr_kbasep_vinstr_hwcnt_reader_poll(a0, a1); }
#endif
#ifdef CUSROM_MALI_UNIT_vinstr
extern int cmr_vinstr_kbasep_vinstr_hwcnt_reader_release(struct inode * a0, struct file * a1);
CFI_ENTRY int cmt_vinstr_kbasep_vinstr_hwcnt_reader_release(struct inode * a0, struct file * a1) { return cmr_vinstr_kbasep_vinstr_hwcnt_reader_release(a0, a1); }
#endif

/* exported symbols */
#ifdef CUSROM_MALI_UNIT_core_linux
EXPORT_SYMBOL(kbase_find_device);
EXPORT_SYMBOL(kbase_release_device);
#endif
#ifdef CUSROM_MALI_UNIT_mtk_gpu_power_sspm_ipi
EXPORT_SYMBOL(MTKGPUPower_model_start);
EXPORT_SYMBOL(MTKGPUPower_model_start_swpm);
EXPORT_SYMBOL(MTKGPUPower_model_stop);
EXPORT_SYMBOL(MTKGPUPower_model_suspend);
EXPORT_SYMBOL(MTKGPUPower_model_resume);
#endif

#ifdef CUSROM_MALI_UNIT_gpuprops
extern u8 cmr_gpuprops_override_l2_size, cmr_gpuprops_override_l2_hash;
extern u32 cmr_gpuprops_l2_hash_values[ASN_HASH_COUNT];
extern int cmr_gpuprops_num_override_l2_hash_values;
module_param_named(override_l2_size, cmr_gpuprops_override_l2_size, byte, 0000);
module_param_named(override_l2_hash, cmr_gpuprops_override_l2_hash, byte, 0000);
module_param_array_named(l2_hash_values, cmr_gpuprops_l2_hash_values, uint, &cmr_gpuprops_num_override_l2_hash_values, 0000);
#endif
#ifdef CUSROM_MALI_UNIT_pm_driver
extern bool corestack_driver_control;
module_param(corestack_driver_control, bool, 0444);
#endif
#ifdef CUSROM_MALI_UNIT_timeline
extern const struct kernel_param_ops cmr_timeline_kbase_global_unprivileged_profiling_ops;
extern int cmr_timeline_kbase_unprivileged_global_profiling;
module_param_cb(kbase_unprivileged_global_profiling, &cmr_timeline_kbase_global_unprivileged_profiling_ops, &cmr_timeline_kbase_unprivileged_global_profiling, 0600);
#endif
#ifdef CUSROM_MALI_UNIT_core_linux
extern struct platform_driver cmr_core_linux_kbase_platform_driver;
module_platform_driver(cmr_core_linux_kbase_platform_driver);
MODULE_LICENSE("GPL");
MODULE_VERSION(MALI_RELEASE_NAME " (UK version " \
		__stringify(BASE_UK_VERSION_MAJOR) "." \
		__stringify(BASE_UK_VERSION_MINOR) ")");
MODULE_SOFTDEP("pre: memory_group_manager");
#define CREATE_TRACE_POINTS
/* Create the trace points (otherwise we just get code to call a tracepoint) */
#include "mali_linux_trace.h"
#endif

