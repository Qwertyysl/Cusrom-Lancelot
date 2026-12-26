#pragma once
#include "all.h"
#include "AdpfConfig.h"
namespace android::perfmgr {
struct OtherConfigs { std::optional<bool> enableMetricCollection; std::optional<int> maxNumOfCachedSessionMetrics; bool enableSFPreferHighCap = false; std::optional<std::string> GPUSysfsPath; };
struct HintManager {
  std::shared_ptr<AdpfConfig> cfg; std::vector<std::string> done; OtherConfigs oc;
  static HintManager *GetInstance() { static HintManager h; return &h; }
  bool IsHintSupported(const std::string &h) { return h == "EXPENSIVE_RENDERING"; }
  bool DoHint(const std::string &h) { done.push_back(h); return true; }
  bool DoHint(const std::string &h, std::chrono::milliseconds m) { done.push_back(h + std::to_string(m.count())); return true; }
  bool EndHint(const std::string &) { return true; }
  bool GetAdpfProfileFromDoHint() { return false; } bool SetAdpfProfileFromDoHint(const std::string &) { return false; }
  std::shared_ptr<AdpfConfig> GetAdpfProfile(const std::string & = "") { return cfg; }
  OtherConfigs GetOtherConfigs() { return oc; }
  std::optional<std::string> gpu_sysfs_config_path() { return {}; }
  template <class F> void RegisterAdpfUpdateEvent(const std::string &, F *) {} template <class F> void UnregisterAdpfUpdateEvent(const std::string &, F *) {}
};
}
