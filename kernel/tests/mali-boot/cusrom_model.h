/* SPDX-License-Identifier: GPL-2.0 */
/*
 * QEMU test only: sends the driver's register accesses to a software Mali-G52.
 * Included in front of every driver file, C and Rust support alike, so both
 * drivers talk to exactly the same model.
 */
#ifndef CUSROM_MODEL_H
#define CUSROM_MODEL_H
#ifndef __ASSEMBLY__
#include <linux/io.h>
u32 cusrom_model_readl(const volatile void __iomem *a);
void cusrom_model_writel(u32 v, volatile void __iomem *a);
#ifndef CUSROM_MODEL_SELF
#undef readl
#undef writel
#define readl(a) cusrom_model_readl(a)
#define writel(v, a) cusrom_model_writel(v, a)
#endif
#endif
#endif
