#!/usr/bin/env python3
"""Puts the new human brain's weights (Allie 2.2, 0.8 GB) into the app's own storage on a phone, over adb.

    python3 tools/push_brain.py --serial S --model <models/allie-2.2> [--check | --remove]

They stay there through app updates (adb install -r); uninstalling the app or clearing its data removes them, then run this again. Files that are
there and right aren't sent again. Needs the debug build (run-as). Close the overlay first. --check only looks; --remove takes them off again."""
from __future__ import annotations

import argparse
import hashlib
import subprocess
import sys
import time
from pathlib import Path

PKG, FILES = "com.chess.overlay", ("model.safetensors", "look.safetensors", "strength.json")


def main() -> int:
    a = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter); a.add_argument("--serial", required=True); a.add_argument("--model", type=Path); a.add_argument("--check", action="store_true"); a.add_argument("--remove", action="store_true"); a = a.parse_args()
    adb = ["adb", "-s", a.serial]

    def app(command: str, stdin=None, timeout=900) -> subprocess.CompletedProcess:
        """A shell command as the app's own user, in its data folder."""
        return subprocess.run([*adb, "shell", "-T", f"run-as {PKG} sh -c '{command}'"], stdin=stdin or subprocess.DEVNULL, capture_output=True, text=True, timeout=timeout)

    who = app("id -un && pwd")
    if who.returncode or "/" not in who.stdout: print("can't act as the app:", (who.stdout + who.stderr).strip()[:300]); return 1
    if a.remove: r = app("rm -rf files/allie && echo gone"); print(r.stdout.strip() or r.stderr); return r.returncode
    if a.model is None: print("--model is needed"); return 2
    want = {}
    for f in FILES:
        h = hashlib.sha256()
        with open(a.model / f, "rb") as s:
            while b := s.read(1 << 22): h.update(b)
        want[f] = h.hexdigest()
    there = lambda f: app(f"sha256sum files/allie/{f} 2>/dev/null").stdout.split(" ")[0].strip()      # noqa: E731
    missing = [f for f in FILES if there(f) != want[f]]; print("already right:", [f for f in FILES if f not in missing], "to send:", missing, flush=True)
    if a.check: return 1 if missing else 0
    need = sum((a.model / f).stat().st_size for f in missing); free = subprocess.run([*adb, "shell", "df -k /data | tail -1"], capture_output=True, text=True).stdout.split()
    if missing and len(free) >= 4 and int(free[3]) * 1024 < need + (1 << 30): print(f"too little free storage: {int(free[3]) // 1024} MB"); return 1
    app("mkdir -p files/allie && rm -f files/allie/*.part")
    for f in missing:
        t = time.time()
        with open(a.model / f, "rb") as s: r = app(f"cat > files/allie/{f}.part", stdin=s, timeout=3600)
        got = there(f + ".part")
        if r.returncode or got != want[f]: app(f"rm -f files/allie/{f}.part"); print(f, "arrived damaged:", got[:16], r.stderr[:300]); return 1
        app(f"mv files/allie/{f}.part files/allie/{f} && chmod 600 files/allie/{f}"); print(f, f"{(a.model / f).stat().st_size / 1e6:.0f} MB in {time.time() - t:.0f} s", flush=True)
    bad = [f for f in FILES if there(f) != want[f]]; print("all three files are right" if not bad else f"wrong: {bad}"); return 1 if bad else 0


if __name__ == "__main__": raise SystemExit(main())
