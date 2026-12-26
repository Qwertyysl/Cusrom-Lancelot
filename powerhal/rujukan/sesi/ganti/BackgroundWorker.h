#pragma once
#include "AdpfTypes.h"
struct Q { std::chrono::steady_clock::time_point t; std::function<void()> f; bool operator<(const Q &o) const { return t > o.t; } };
extern std::priority_queue<Q> gQ;
namespace aidl::google::hardware::power::impl::pixel {
struct PriorityQueueWorkerPool { PriorityQueueWorkerPool(int, const char *) {} };
template <class P> struct TemplatePriorityQueueWorker { std::function<void(const P &)> cb;
  template <class F> TemplatePriorityQueueWorker(F f, std::shared_ptr<PriorityQueueWorkerPool>) : cb(f) {}
  void schedule(const P &p, std::chrono::steady_clock::time_point t) { gQ.push({t, [this, p] { cb(p); }}); } };
}
