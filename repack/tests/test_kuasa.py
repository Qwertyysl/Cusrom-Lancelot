#!/usr/bin/env python3
"""kuasa.py pada rc sebenar lancelot: hanya binari berubah, dan bentuk asing ditolak."""
import sys
from pathlib import Path

H = Path(__file__).resolve().parent
sys.path.insert(0, str(H.parent))
from kuasa import SERVIS, tukar  # noqa: E402

rc = (H.parents[1] / "powerhal/rujukan/init/asal.rc").read_text()
out = tukar(rc, "/vendor/bin/hw/cusrom-power-service")
beza = [(a, b) for a, b in zip(rc.splitlines(), out.splitlines()) if a != b]
assert len(rc.splitlines()) == len(out.splitlines()) and len(beza) == 1, beza
assert beza[0][1] == f"service {SERVIS} /vendor/bin/hw/cusrom-power-service"
for buruk in ("", rc.replace(SERVIS, "power"), rc.replace("priority -20", "oneshot"), rc.replace("priority -20", "disabled"), rc + rc):
    try:
        tukar(buruk, "/x")
    except ValueError:
        continue
    sys.exit("rc asing diterima")
print("kuasa.py: LULUS")
