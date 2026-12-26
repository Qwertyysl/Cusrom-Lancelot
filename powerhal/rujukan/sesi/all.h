#pragma once
#include <algorithm>
#include <array>
#include <atomic>
#include <chrono>
#include <cinttypes>
#include <cstdarg>
#include <cmath>
#include <functional>
#include <map>
#include <memory>
#include <mutex>
#include <optional>
#include <queue>
#include <set>
#include <sstream>
#include <string>
#include <unordered_map>
#include <unordered_set>
#include <variant>
#include <vector>
#include <cstring>
#include <errno.h>
#include <linux/types.h>
#include <unistd.h>
#define GUARDED_BY(x)
#define REQUIRES(x)
#define EXCLUDES(x)
#define ATRACE_CALL()
#define ATRACE_NAME(x)
#define ATRACE_INT(a, b) ((void)(a), (void)(b))
#define ATRACE_ENABLED() false
#define ALOGV(...)
#define ALOGD(...)
#define ALOGI(...)
#define ALOGW(...)
#define ALOGE(...)
#define SCHED_FLAG_KEEP_ALL 0x18
#define SCHED_FLAG_UTIL_CLAMP_MIN 0x20
#define SCHED_FLAG_UTIL_CLAMP_MAX 0x40
#define AID_APP_START 10000
#define AID_SYSTEM 1000
std::chrono::steady_clock::time_point fakeNow();
int fakeSetattr(int tid, int min, int max);
struct NullLog { template <class T> NullLog &operator<<(const T &) { return *this; } };
#define LOG(x) NullLog()
#define PLOG(x) NullLog()
enum { EX_NONE = 0, EX_ILLEGAL_ARGUMENT = -3, EX_ILLEGAL_STATE = -5, EX_UNSUPPORTED_OPERATION = -7 };
namespace ndk {
struct ScopedAStatus { int c = 0; static ScopedAStatus ok() { return {}; } static ScopedAStatus fromExceptionCode(int c) { return {c}; } bool isOk() const { return !c; } };
template <class T> struct enum_range { constexpr const T *begin() const { return &last; } constexpr const T *end() const { return &last + 1; } static constexpr T last = T::LAST; };
}
namespace aidl::android::hardware::power {
enum class SessionHint { CPU_LOAD_UP, CPU_LOAD_DOWN, CPU_LOAD_RESET, CPU_LOAD_RESUME, POWER_EFFICIENCY, GPU_LOAD_UP, GPU_LOAD_DOWN, GPU_LOAD_RESET, CPU_LOAD_SPIKE, GPU_LOAD_SPIKE, LAST = 9 };
enum class SessionMode { POWER_EFFICIENCY, GRAPHICS_PIPELINE, AUTO_CPU, AUTO_GPU, LAST = 3 };
enum class SessionTag { OTHER, SURFACEFLINGER, HWUI, GAME, APP, SYSUI, LAST = 5 };
struct WorkDuration { int64_t timeStampNanos = 0, durationNanos = 0, workPeriodStartTimestampNanos = 0, cpuDurationNanos = 0, gpuDurationNanos = 0, intendedPresentTimestampNanos = 0; };
struct SessionConfig { int64_t id; };
struct ChannelMessage {};
inline std::string toString(SessionHint h) { const char *n[] = {"CPU_LOAD_UP", "CPU_LOAD_DOWN", "CPU_LOAD_RESET", "CPU_LOAD_RESUME", "POWER_EFFICIENCY", "GPU_LOAD_UP", "GPU_LOAD_DOWN", "GPU_LOAD_RESET", "CPU_LOAD_SPIKE", "GPU_LOAD_SPIKE"}; int i = int(h); return i >= 0 && i < 10 ? n[i] : std::to_string(i); }
inline std::string toString(SessionMode h) { return std::to_string(int(h)); }
inline std::string toString(SessionTag h) { return std::to_string(int(h)); }
struct BnPowerHintSession { virtual ~BnPowerHintSession() = default;
  virtual ndk::ScopedAStatus close() = 0; virtual ndk::ScopedAStatus pause() = 0; virtual ndk::ScopedAStatus resume() = 0;
  virtual ndk::ScopedAStatus updateTargetWorkDuration(int64_t) = 0; virtual ndk::ScopedAStatus reportActualWorkDuration(const std::vector<WorkDuration> &) = 0;
  virtual ndk::ScopedAStatus sendHint(SessionHint) = 0; virtual ndk::ScopedAStatus setMode(SessionMode, bool) = 0;
  virtual ndk::ScopedAStatus setThreads(const std::vector<int32_t> &) = 0; virtual ndk::ScopedAStatus getSessionConfig(SessionConfig *) = 0; };
}
namespace aidl::android::hardware::thermal { enum class ThrottlingSeverity { NONE }; inline std::string toString(ThrottlingSeverity) { return "NONE"; } }
namespace aidl::android::hardware::common::fmq { template <class T, class F> struct MQDescriptor {}; struct SynchronizedReadWrite {}; }
namespace android {
template <class T> using sp = std::shared_ptr<T>;
struct Thread {}; struct Message {}; struct MessageHandler {};
template <class T, class F> struct AidlMessageQueue {};
namespace hardware { struct EventFlag {}; }
namespace base {
inline std::string StringPrintf(const char *f, ...) { char b[2048]; va_list a; va_start(a, f); vsnprintf(b, 2048, f, a); va_end(a); return b; }
template <class T> inline bool WriteStringToFd(const T &, int) { return true; }
template <class T> inline bool ReadFileToString(const T &, std::string *) { return false; }
}
}
inline bool SetTaskProfiles(int, const std::vector<std::string> &) { return true; }
namespace powerhal::flags { inline bool ramp_down_sf_prefer_high_cap() { return false; } }
