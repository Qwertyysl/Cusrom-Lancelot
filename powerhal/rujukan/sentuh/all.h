#pragma once
#include <chrono>
#include <thread>
#include <mutex>
#include <condition_variable>
#include <map>
#include <string>
#include <cstring>
#include <cstdio>
#include <fstream>
#include <poll.h>
#include <fcntl.h>
#include <unistd.h>
#include <sys/eventfd.h>
#include <time.h>
#include <memory>
#include <pthread.h>
#define ATRACE_CALL()
#define ALOGV(...)
#define ALOGE(...)
#define ALOGW(...)
#define ALOGW_IF(...)
long ms();
namespace android::base { inline bool GetBoolProperty(const char*, bool d) { return d; }
inline unsigned GetUintProperty(const char *k, unsigned) { std::string s = k; return s.ends_with("idle_wait") ? 50 : s.ends_with("min") ? 100 : s.ends_with("max") ? 1000 : 50; } }
namespace android::perfmgr { struct HintManager { static HintManager *GetInstance() { static HintManager h; return &h; }
bool DoHint(const char *, std::chrono::milliseconds = {}) { printf("mula %ld\n", ms()); return true; } bool EndHint(const char *) { printf("tamat %ld\n", ms()); return true; } }; }
