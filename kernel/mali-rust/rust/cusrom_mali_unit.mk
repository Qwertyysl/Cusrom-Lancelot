# Whole driver in Rust (test builds only). CUSROM_MALI_PENUHC is the rustc wrapper;
# CUSROM_MALI_C="mem js" keeps those files in C, to find the one that misbehaves.
cusrom_mali_semua := \
	as_fault_debugfs:mali_kbase_as_fault_debugfs \
	cache_policy:mali_kbase_cache_policy \
	cache_policy_backend:mali_kbase_cache_policy_backend \
	ccswe:mali_kbase_ccswe \
	clk_rate_trace_mgr:mali_kbase_clk_rate_trace_mgr \
	config:mali_kbase_config \
	config_mt6768:mali_kbase_config_mt6768 \
	context:mali_kbase_context \
	context_jm:mali_kbase_context_jm \
	core_linux:mali_kbase_core_linux \
	cpu_mt6768:mali_kbase_cpu_mt6768 \
	ctx_sched:mali_kbase_ctx_sched \
	debug:mali_kbase_debug \
	debug_job_fault:mali_kbase_debug_job_fault \
	debug_job_fault_backend:mali_kbase_debug_job_fault_backend \
	debug_ktrace:mali_kbase_debug_ktrace \
	debug_ktrace_jm:mali_kbase_debug_ktrace_jm \
	debug_mem_view:mali_kbase_debug_mem_view \
	debugfs_helper:mali_kbase_debugfs_helper \
	device:mali_kbase_device \
	device_hw:mali_kbase_device_hw \
	device_hw_jm:mali_kbase_device_hw_jm \
	device_jm:mali_kbase_device_jm \
	disjoint_events:mali_kbase_disjoint_events \
	dummy_job_wa:mali_kbase_dummy_job_wa \
	dvfs_debugfs:mali_kbase_dvfs_debugfs \
	event:mali_kbase_event \
	fence:mali_kbase_fence \
	fence_ops:mali_kbase_fence_ops \
	gator_api:mali_kbase_gator_api \
	gpu:mali_kbase_gpu \
	gpu_fault_jm:mali_kbase_gpu_fault_jm \
	gpu_memory_debugfs:mali_kbase_gpu_memory_debugfs \
	gpuprops:mali_kbase_gpuprops \
	gpuprops_backend:mali_kbase_gpuprops_backend \
	hw:mali_kbase_hw \
	hwcnt:mali_kbase_hwcnt \
	hwcnt_backend_jm:mali_kbase_hwcnt_backend_jm \
	hwcnt_legacy:mali_kbase_hwcnt_legacy \
	hwcnt_virtualizer:mali_kbase_hwcnt_virtualizer \
	instr_backend:mali_kbase_instr_backend \
	irq_linux:mali_kbase_irq_linux \
	jd:mali_kbase_jd \
	jd_debugfs:mali_kbase_jd_debugfs \
	jm:mali_kbase_jm \
	jm_as:mali_kbase_jm_as \
	jm_hw:mali_kbase_jm_hw \
	jm_rb:mali_kbase_jm_rb \
	js:mali_kbase_js \
	js_backend:mali_kbase_js_backend \
	js_ctx_attr:mali_kbase_js_ctx_attr \
	kinstr_jm:mali_kbase_kinstr_jm \
	l2_mmu_config:mali_kbase_l2_mmu_config \
	mem:mali_kbase_mem \
	mem_linux:mali_kbase_mem_linux \
	mem_pool:mali_kbase_mem_pool \
	mem_pool_debugfs:mali_kbase_mem_pool_debugfs \
	mem_pool_group:mali_kbase_mem_pool_group \
	mem_profile_debugfs:mali_kbase_mem_profile_debugfs \
	mmap:mali_kbase_mmap \
	mmu:mali_kbase_mmu \
	mmu_hw_direct:mali_kbase_mmu_hw_direct \
	mmu_jm:mali_kbase_mmu_jm \
	mmu_mode_aarch64:mali_kbase_mmu_mode_aarch64 \
	native_mgm:mali_kbase_native_mgm \
	pm:mali_kbase_pm \
	pm_always_on:mali_kbase_pm_always_on \
	pm_backend:mali_kbase_pm_backend \
	pm_ca:mali_kbase_pm_ca \
	pm_coarse_demand:mali_kbase_pm_coarse_demand \
	pm_driver:mali_kbase_pm_driver \
	pm_metrics:mali_kbase_pm_metrics \
	pm_policy:mali_kbase_pm_policy \
	regs_history_debugfs:mali_kbase_regs_history_debugfs \
	smc:mali_kbase_smc \
	softjobs:mali_kbase_softjobs \
	sync_common:mali_kbase_sync_common \
	sync_file:mali_kbase_sync_file \
	time:mali_kbase_time \
	timeline:mali_kbase_timeline \
	timeline_io:mali_kbase_timeline_io \
	timeline_jm:mali_kbase_timeline_jm \
	tlstream:mali_kbase_tlstream \
	trace_gpu_mem:mali_kbase_trace_gpu_mem \
	tracepoints:mali_kbase_tracepoints \
	vinstr:mali_kbase_vinstr \
	mtk_gpu_dvfs:mtk_gpu_dvfs \
	mtk_gpu_power_sspm_ipi:mtk_gpu_power_sspm_ipi \
	mtk_mfg_counter:mtk_mfg_counter \
	mtk_platform_common:mtk_platform_common

cusrom_mali_unit := $(foreach u,$(cusrom_mali_semua),$(if $(filter $(firstword $(subst :, ,$(u))),$(CUSROM_MALI_C)),,$(u)))
cusrom_mali_ganti := $(foreach u,$(cusrom_mali_unit),$(lastword $(subst :, ,$(u))).o)
mali_kbase-y := $(foreach o,$(mali_kbase-y) $(mali_kbase-m),$(if $(filter $(notdir $(o)),$(cusrom_mali_ganti)),,$(o)))
obj-y := $(foreach o,$(obj-y),$(if $(filter $(notdir $(o)),$(cusrom_mali_ganti)),,$(o)))
mali_kbase-y += rust/cusrom_mali_penuh.o rust/cusrom_mali_sokongan.o rust/cusrom_mali_susun.o
cusrom_mali_cfg := $(foreach u,$(cusrom_mali_unit),--cfg unit_$(firstword $(subst :, ,$(u))))
cusrom_mali_def := $(foreach u,$(CUSROM_MALI_C),-DCUSROM_MALI_C_$(u))
CFLAGS_cusrom_mali_sokongan.o += $(cusrom_mali_def) -I$(src)/rust
CFLAGS_cusrom_mali_susun.o += -I$(src)/rust

quiet_cmd_cusrom_mali_penuh = RUSTC   $@
      cmd_cusrom_mali_penuh = $(CUSROM_MALI_PENUHC) $(cusrom_mali_cfg) -o $@ $<

$(obj)/rust/cusrom_mali_penuh.o: $(src)/rust/cusrom_mali.rs $(wildcard $(src)/rust/*.rs) FORCE
	$(call if_changed,cusrom_mali_penuh)
