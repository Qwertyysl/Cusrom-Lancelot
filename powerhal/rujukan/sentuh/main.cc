#include "all.h"
#include "InteractionHandler.h"
static auto t0 = std::chrono::steady_clock::now();
long ms() { return std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now() - t0).count(); }
int main() { auto w = [](const char *s) { std::ofstream(getenv("IDLE")) << s; }; w("active\n");
 auto *h = new aidl::google::hardware::power::impl::pixel::InteractionHandler(); h->Init();
 for (auto [at, d] : {std::pair{0, 100}, {300, 400}, {500, 700}, {600, 100}, {1500, 400}}) { std::this_thread::sleep_until(t0 + std::chrono::milliseconds(at)); if (at == 1500) w("idle\n"); h->Acquire(d); }
 std::this_thread::sleep_until(t0 + std::chrono::milliseconds(1800)); fflush(stdout); _exit(0); }
