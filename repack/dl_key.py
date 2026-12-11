#!/usr/bin/env python3
"""Kunci cache muat turun Repack (actions/cache): sha256 zip asas LineageOS yang akan digunakan
dan APK papan kekunci dalam rom.toml. Kunci sama = fail sama = tiada muat turun semula."""
import hashlib
import sys
import tomllib
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
import build_rom  # noqa: E402

cfg = tomllib.loads((HERE / "rom.toml").read_text())
_, z = build_rom.pick_build(cfg["base"]["device"], cfg["base"]["build"])
apps = cfg.get("apps", {})
parts = [z["sha256"]] + [str(apps[k]) for k in sorted(apps) if k.endswith("_sha256")]
print("dl-" + hashlib.sha256("|".join(parts).encode()).hexdigest()[:24])
