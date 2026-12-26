#include "all.h"
#include "PowerHintSession.h"
#include <iostream>
#include <fstream>
using namespace aidl::google::hardware::power::impl::pixel; using namespace aidl::android::hardware::power;
std::priority_queue<Q> gQ; static int64_t gNow; static std::set<int> dead; static std::map<int, std::pair<int,int>> val;
std::chrono::steady_clock::time_point fakeNow() { return std::chrono::steady_clock::time_point(std::chrono::nanoseconds(gNow)); }
int fakeSetattr(int t, int a, int b) { if (dead.count(t)) { errno = ESRCH; return -1; } val[t] = {a, b}; return 0; }
int main() {
  auto *hm = ::android::perfmgr::HintManager::GetInstance();
  { std::ifstream f(getenv("CFG")); double v[20]; for (auto &x : v) f >> x; auto o = std::nullopt;
    hm->cfg = std::make_shared<::android::perfmgr::AdpfConfig>("X", v[0], v[1], v[2], v[3], v[4], v[5], v[6], v[7], v[8], v[9], v[10], v[11], v[12], v[13], v[14], v[15], v[16], v[17], v[18], o, o, 0, o,o,o,o,o,o,o,o,o,o,o,o,o, v[19], v[19], o, o); }
  std::map<int64_t, std::shared_ptr<PowerHintSession<>>> s; int64_t next = 0; std::string line;
  while (std::getline(std::cin, line)) {
    std::istringstream in(line); std::string op; in >> gNow >> op; std::vector<int64_t> a; int64_t x; while (in >> x) a.push_back(x);
    val.clear(); hm->done.clear(); int r = 0; auto ints = [&](int k) { return std::vector<int32_t>(a.begin() + k, a.end()); };
    if (op == "create") { s[++next] = std::make_shared<PowerHintSession<>>(a[0], a[1], ints(4), a[2], SessionTag(a[3])); }
    else if (op == "dead") dead.insert(a[0]);
    else if (op == "wait") { while (!gQ.empty() && gQ.top().t <= fakeNow()) { auto q = gQ.top(); gQ.pop(); q.f(); } }
    else { auto &p = s[a[0]];
      if (op == "close") r = p->close().c; else if (op == "pause") r = p->pause().c; else if (op == "resume") r = p->resume().c;
      else if (op == "target") r = p->updateTargetWorkDuration(a[1]).c; else if (op == "threads") r = p->setThreads(ints(1)).c;
      else if (op == "mode") r = p->setMode(SessionMode(a[1]), a[2]).c; else if (op == "hint") r = p->sendHint(SessionHint(a[1])).c;
      else if (op == "report") { std::vector<WorkDuration> w; for (size_t i = 1; i < a.size(); i++) w.push_back({.durationNanos = a[i], .cpuDurationNanos = a[i]}); r = p->reportActualWorkDuration(w).c; } }
    std::cout << line << " | " << r << " "; std::string h; for (auto &d : hm->done) if (d.starts_with("EXPENSIVE")) h += d;
    std::cout << (h.empty() ? "-" : h); for (auto &[t, v] : val) std::cout << " " << t << "=" << v.first << "," << v.second; std::cout << "\n";
  }
}
