#!/usr/bin/env bash
# Bina HAL C++ asal di hos (jam, binder dan sched_setattr dipalsukan) untuk dibanding dengan Rust.
#
#     bina.sh <android_hardware_lineage_interfaces/power-libperfmgr/aidl> <libperfmgr> <folder kerja kosong>
#
# Hasil dalam folder kerja: ref (sesi), sentuh (garis masa InteractionHandler). Jana semula jejak:
#     python3 cfg.py 0; python3 gen.py 1 1500 dup | CFG=cf/0.txt ./ref > .../powerhal/tests/jejak.txt
# Benih cfg.py >= 12 merawakkan parameter PID; letak profil tuning sebagai cf/{asal,seimbang,laju}.json.
# Sasaran < 100 us tidak dijana: C++ membahagi dengan 0 dan hasil tukarannya tidak tertakrif pada x86.
set -euo pipefail
A="$1"; P="$2"; W="$3"; H="$(cd "$(dirname "$0")" && pwd)"
mkdir -p "$W"/{src,cf,s1/perfmgr,s2}; cp "$H"/sesi/*.py "$W"
for h in android-base/{thread_annotations,stringprintf,properties,file,logging,parsedouble,unique_fd} \
    fmq/{AidlMessageQueue,EventFlag} utils/{Mutex,Trace,Looper,Thread} log/log private/android_filesystem_config \
    processgroup/processgroup powerhal_flags aidl/android/hardware/thermal/{ThrottlingSeverity,IThermal} \
    aidl/android/hardware/power/{Boost,ChannelConfig,ChannelMessage,IPower,IPowerHintSession,Mode,SessionConfig,SessionTag,SupportInfo,WorkDuration,SessionMode,BnPowerHintSession,SessionHint}; do
  mkdir -p "$W/s1/$(dirname $h)"; echo '#include "all.h"' >"$W/s1/$h.h"
done
cp "$H/sesi/all.h" "$W/s1/"; cp "$H/sesi/HintManager.h" "$P/include/perfmgr/AdpfConfig.h" "$W/s1/perfmgr/"
for f in AdpfTypes AppDescriptorTrace AppHintDesc PowerSessionManager PowerHintSession SessionTaskMap SessionValueEntry \
    SessionRecords SessionMetrics UClampVoter PhysicalQuantityTypes GpuCapacityNode GpuCalculationHelpers TaskRampupMultNode; do
  cp "$A/$f".* "$W/src/"
done
cp "$P/AdpfConfig.cc" "$W/src/AdpfConfig.cpp"; cp -r "$H"/sesi/ganti/* "$H/sesi/main.cc" "$W/src/"
cd "$W"
sed -i 's/std::chrono::steady_clock::now()/fakeNow()/g; /tests\/mocks/d; s/::android::internal::ToString/toString/
        s/static_cast<size_t>(\*(ndk::enum_range<T>().end() - 1)) + 1/static_cast<size_t>(T::LAST) + 1/
        s/syscall(__NR_sched_setattr, tid, attr, 0)/fakeSetattr(tid, attr.sched_util_min, attr.sched_util_max)/' src/*.cpp src/*.h
python3 - src/PowerSessionManager.cpp src/PowerHintSession.cpp <<'P'
import re, sys
for p in sys.argv[1:]:
    t = open(p).read()
    open(p, "w").write(re.sub(r"template class Power\w+<\s*testing::NiceMock.*?;\n", "", t, flags=re.S))
P
ls src/*.cpp src/main.cc | xargs -P4 -I{} clang++ -std=c++20 -O1 -w -include all.h -Is1 -Isrc -c {} -o {}.o
clang++ src/*.o -o ref
for h in perfmgr/HintManager android-base/properties utils/Trace utils/Log log/log; do mkdir -p "s2/$(dirname $h)"; echo '#include "all.h"' >"s2/$h.h"; done
cp "$H/sentuh/all.h" s2/; cp "$H/sentuh/main.cc" "$A"/InteractionHandler.* s2/
sed -i 's#{"/sys/class/drm/card0/device/idle_state",#{getenv("IDLE"),#' s2/InteractionHandler.cpp
clang++ -std=c++20 -w -include all.h -Is2 s2/InteractionHandler.cpp s2/main.cc -o sentuh
echo "siap: $W/ref $W/sentuh"
