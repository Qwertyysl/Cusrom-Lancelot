/* SPDX-License-Identifier: GPL-2.0 */
/* Ganti bagi header kernel, supaya mali_kbase_hwcnt_{types,gpu}.c asal boleh dibina di luar kernel.
 * Fungsi awam fail itu dinamakan semula c_* supaya boleh dipaut bersama versi Rust. */
#pragma once
#include <errno.h>
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>
#include <string.h>
typedef uint64_t u64; typedef uint32_t u32; typedef uint16_t u16; typedef uint8_t u8;
#define BITS_PER_BYTE 8
#define U32_MAX UINT32_MAX
#define U64_MAX UINT64_MAX
#define fls64(x) ((x) ? 64 - __builtin_clzll(x) : 0)
/* [0] = C, [1] = Rust */
extern unsigned long n_warn[2], n_live[2];
extern long gagal_pada;
void *uji_alloc(int w, size_t n, bool zero);
void uji_free(int w, const void *p);
unsigned long uji_pages(int w, size_t n, unsigned int *order);
#define WARN_ON(x) ({ bool c_ = !!(x); n_warn[0] += c_; c_; })
#define GFP_KERNEL 0
#define __GFP_ZERO 1
#define kmalloc(n, f) uji_alloc(0, n, false)
#define kzalloc(n, f) uji_alloc(0, n, true)
#define kmalloc_array(n, s, f) uji_alloc(0, (n) * (s), false)
#define kfree(p) uji_free(0, p)
static inline unsigned int get_order(size_t n) { unsigned int o = 0; while ((4096UL << o) < n) o++; return o; }
static inline unsigned long __get_free_pages(int f, unsigned int o) { unsigned int x; return uji_pages(0, 4096UL << o, &x); }
#define free_pages(a, o) uji_free(0, (void *)(a))
#ifdef ASAL_C
#define N(x) c_##x
#define kbase_hwcnt_metadata_create N(kbase_hwcnt_metadata_create)
#define kbase_hwcnt_metadata_destroy N(kbase_hwcnt_metadata_destroy)
#define kbase_hwcnt_enable_map_alloc N(kbase_hwcnt_enable_map_alloc)
#define kbase_hwcnt_enable_map_free N(kbase_hwcnt_enable_map_free)
#define kbase_hwcnt_dump_buffer_alloc N(kbase_hwcnt_dump_buffer_alloc)
#define kbase_hwcnt_dump_buffer_free N(kbase_hwcnt_dump_buffer_free)
#define kbase_hwcnt_dump_buffer_array_alloc N(kbase_hwcnt_dump_buffer_array_alloc)
#define kbase_hwcnt_dump_buffer_array_free N(kbase_hwcnt_dump_buffer_array_free)
#define kbase_hwcnt_dump_buffer_zero N(kbase_hwcnt_dump_buffer_zero)
#define kbase_hwcnt_dump_buffer_zero_strict N(kbase_hwcnt_dump_buffer_zero_strict)
#define kbase_hwcnt_dump_buffer_zero_non_enabled N(kbase_hwcnt_dump_buffer_zero_non_enabled)
#define kbase_hwcnt_dump_buffer_copy N(kbase_hwcnt_dump_buffer_copy)
#define kbase_hwcnt_dump_buffer_copy_strict N(kbase_hwcnt_dump_buffer_copy_strict)
#define kbase_hwcnt_dump_buffer_accumulate N(kbase_hwcnt_dump_buffer_accumulate)
#define kbase_hwcnt_dump_buffer_accumulate_strict N(kbase_hwcnt_dump_buffer_accumulate_strict)
#define kbase_hwcnt_jm_metadata_create N(kbase_hwcnt_jm_metadata_create)
#define kbase_hwcnt_jm_metadata_destroy N(kbase_hwcnt_jm_metadata_destroy)
#define kbase_hwcnt_gpu_metadata_create_truncate_64 N(kbase_hwcnt_gpu_metadata_create_truncate_64)
#define kbase_hwcnt_dump_buffer_copy_strict_narrow N(kbase_hwcnt_dump_buffer_copy_strict_narrow)
#define kbase_hwcnt_jm_dump_get N(kbase_hwcnt_jm_dump_get)
#define kbase_hwcnt_gpu_enable_map_to_physical N(kbase_hwcnt_gpu_enable_map_to_physical)
#define kbase_hwcnt_gpu_set_to_physical N(kbase_hwcnt_gpu_set_to_physical)
#define kbase_hwcnt_gpu_enable_map_from_physical N(kbase_hwcnt_gpu_enable_map_from_physical)
#define kbase_hwcnt_gpu_patch_dump_headers N(kbase_hwcnt_gpu_patch_dump_headers)
#endif
