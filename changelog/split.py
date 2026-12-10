"""Asingkan changelog setiap release ROM: hanya baris BAHARU berbanding release sebelumnya.

changelog/release.json terkumpul dari satu release ke release seterusnya, jadi nota lama
mengulang semua perubahan terdahulu. Skrip ini kira baris baharu bagi setiap tag rom-*,
tulis semula bahagian "### Perubahan" nota GitHub Release, dan kemas kini changelog feed
OTA (lancelot.changelog.json, cawangan ota) untuk release terkini.
Guna: python3 changelog/split.py [--dry-run]
"""
import json
import os
import subprocess
import sys

REPO = os.environ.get("GITHUB_REPOSITORY", "Qwertyysl/Cusrom-Lancelot")
DRY = "--dry-run" in sys.argv
# Baris yang tidak tepat untuk release tertentu (diulang dari release lama atau tidak berkesan)
DROP = {
    "rom-20261209-38": ("Kernel:", "Pusat Kawalan: leretan laju"),
}


def sh(*a, check=True):
    return subprocess.run(a, capture_output=True, text=True, check=check).stdout


def load(tag):
    r = subprocess.run(["git", "show", f"{tag}:changelog/release.json"], capture_output=True, text=True)
    if r.returncode:
        return []
    d = json.loads(r.stdout)
    return list(zip(d["en"], d["ms"]))


def split():
    tags = sh("git", "tag", "-l", "rom-*", "--sort=creatordate").split()
    prev, out = [], {}
    for t in tags:
        cur = load(t)
        pen, pms = {e for e, _ in prev}, {m for _, m in prev}
        new = [(e, m) for e, m in cur if e not in pen and m not in pms]
        drop = DROP.get(t, ())
        out[t] = [(e, m) for e, m in new if not m.startswith(drop)] if drop else new
        if cur:
            prev = cur
    return tags, out


def main():
    tags, out = split()
    for t in tags:
        v = out[t]
        if not v:
            continue
        rel = json.loads(sh("gh", "api", f"repos/{REPO}/releases/tags/{t}", check=False) or "{}")
        body = rel.get("body") or ""
        i = body.find("### Perubahan")
        if not rel.get("id") or i < 0:
            print(f"{t}: tiada release / seksyen Perubahan, dilangkau")
            continue
        nb = body[:i] + "### Perubahan\n" + "\n".join(f"- {m}" for _, m in v)
        print(f"{t}: {len(v)} baris")
        if not DRY and nb != body:
            sh("gh", "api", "-X", "PATCH", f"repos/{REPO}/releases/{rel['id']}", "-f", f"body={nb}")
    # feed OTA: release terkini sahaja
    last = next((t for t in reversed(tags) if out[t]), None)
    if last and os.path.isdir("ota") and os.path.exists("ota/lancelot.changelog.json"):
        cl = json.load(open("ota/lancelot.changelog.json"))
        if cl.get("tag") == last:
            cl["changelog"] = [e for e, _ in out[last]]
            cl["changelog_ms"] = [m for _, m in out[last]]
            for h in cl.get("history", []):   # Assistant baharu baca history (ota_history.py)
                if h.get("tag") == last:
                    h["changelog"], h["changelog_ms"] = cl["changelog"], cl["changelog_ms"]
            json.dump(cl, open("ota/lancelot.changelog.json", "w"), indent=2)
            print(f"feed OTA {last}: {len(out[last])} baris")


if __name__ == "__main__":
    main()
