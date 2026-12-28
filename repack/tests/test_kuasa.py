#!/usr/bin/env python3
"""kuasa.py pada rc sebenar lancelot: setiap perkara asal kekal, dan bentuk asing ditolak."""
import re
import sys
from pathlib import Path

H = Path(__file__).resolve().parent
sys.path.insert(0, str(H.parent))
from kuasa import ASAL, RUST, tukar  # noqa: E402

rc = (H.parents[1] / "powerhal/rujukan/init/asal.rc").read_text()
out = tukar(rc, "/vendor/bin/hw/cusrom-power-service")
svc = dict(re.findall(r"^service (\S+) (\S+)", out, re.M))
assert svc == {RUST: "/vendor/bin/hw/cusrom-power-service", ASAL: re.search(r"^service \S+ (\S+)", rc, re.M)[1]}
blok = {m[1]: m[0] for m in re.finditer(r"^service (\S+) .*\n(?:[ \t]+\S.*\n)+", out, re.M)}
for p in ("class hal", "user root", "group system readproc", "priority -20"):
    assert all(p in b for b in blok.values()), p
assert "oneshot" in blok[RUST] and "disabled" in blok[ASAL]
# semua pencetus dan tindakan asal selain "restart" masih ada, mengikut susunan
asal = [x for x in rc.split("on late-fs", 1)[1].splitlines() if x.strip() and "restart vendor" not in x]
i = 0
for x in out.splitlines():
    i += i < len(asal) and x == asal[i]
assert i == len(asal), asal[i]
for buruk in ("", rc.replace(RUST, "power"), rc.replace("priority -20", "oneshot"), rc.replace("    restart", "    start"), rc + rc, out):
    try:
        tukar(buruk, "/x")
    except ValueError:
        continue
    sys.exit("rc asing diterima")
print("kuasa.py: LULUS")
