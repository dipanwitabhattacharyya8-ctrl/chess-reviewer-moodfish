#!/usr/bin/env python3
"""Puts a newer engine zip (libmfpy_engine.so from the engine repo's android/engine/package.py) into the app's own storage on a phone, over
adb, so an engine update doesn't need the app installed again.

    PY tools/push_engine.py --serial S --zip FILE [--check | --remove]

It is sent only if it is newer than the app's own engine and made for the same native parts, and is tried on the phone before it is put in
place. Needs the debug build (run-as) and a Python with python-chess (Next Move's .venv-allie has it). Close the overlay first. --check only
looks; --remove takes it off again (no --zip needed)."""
from __future__ import annotations

import argparse
import hashlib
import io
import json
import subprocess
import sys
import time
import zipfile
from pathlib import Path

PKG, DEST = "com.chess.overlay", "files/engine/engine.zip"


class NoUpdate(Exception):
    pass


def build_of(data: bytes, name: str) -> dict:
    try:
        with zipfile.ZipFile(io.BytesIO(data)) as z:
            b = json.loads(z.read("BUILD.json"))
        if isinstance(b["commit"], str) and isinstance(b["at"], int) and isinstance(b["native"], str):
            return b
    except Exception:          # noqa: BLE001 - not a zip, damaged, or without a whole BUILD.json
        pass
    raise NoUpdate(f"{name} has no readable BUILD.json")


def try_engine(phone, commit: str) -> None:
    """The .part file as the app would start it: the new engine answers, plays a legal move and leaves nothing running."""
    import chess
    from new_brain_check import Engine
    if phone.procs():
        raise NoUpdate("an engine is running on the phone: close the overlay first")
    data = phone.app("pwd").strip()
    weights = "there" in phone.app("test -f files/allie/model.safetensors && echo there")
    e = Engine(phone, weights=weights, env=f"MOODFISH_ENGINE_ZIP={data}/{DEST}.part")
    try:
        e.send("uci")
        lines = e.until("uciok")
        if not any(x.startswith(f"info string build {commit} ") for x in lines):
            said = [x for x in lines if "moodfish:" in x or x.startswith("info string build ")]
            raise NoUpdate("the phone didn't start it: " + "; ".join(said))
        e.send("isready")
        e.until("readyok", 180)
        move = e.go(["e2e4"], "go movetime 1000")[0]
        board = chess.Board()
        board.push_uci("e2e4")
        if move not in [m.uci() for m in board.legal_moves]:
            raise NoUpdate(f"it answered e2e4 with {move}, which is no legal move")
    finally:
        e.quit()
    time.sleep(1.5)
    if left := phone.procs():
        raise NoUpdate(f"it left something running: {list(left.values())}")


def main() -> int:
    a = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    a.add_argument("--serial", required=True)
    a.add_argument("--zip", type=Path)
    a.add_argument("--check", action="store_true")
    a.add_argument("--remove", action="store_true")
    a = a.parse_args()
    adb = ["adb", "-s", a.serial]

    def app(command: str, stdin=None) -> subprocess.CompletedProcess:
        """A shell command as the app's own user, in its data folder."""
        return subprocess.run([*adb, "shell", "-T", f"run-as {PKG} sh -c '{command}'"], stdin=stdin or subprocess.DEVNULL, capture_output=True, text=True, timeout=300)

    who = app("id -un && pwd")
    if who.returncode or "/" not in who.stdout:
        print("can't act as the app:", (who.stdout + who.stderr).strip()[:300])
        return 1
    if a.remove:
        r = app(f"rm -f {DEST} {DEST}.part {DEST}.bad files/engine/strikes && echo gone")
        if r.returncode or "gone" not in r.stdout:
            print("couldn't remove it:", (r.stdout + r.stderr).strip()[:300])
            return 1
        print("removed: the phone plays with the app's own engine from the next start of the overlay")
        return 0
    if a.zip is None:
        print("--zip is needed")
        return 2
    try:
        data = a.zip.read_bytes()
        new = build_of(data, str(a.zip))
        path = subprocess.run([*adb, "shell", "-T", f"pm path {PKG}"], stdin=subprocess.DEVNULL, capture_output=True, text=True, timeout=60).stdout.split()
        if not path:
            raise NoUpdate("the app isn't installed")
        own_zip = path[0].removeprefix("package:").rsplit("/", 1)[0] + "/lib/arm64/libmfpy_engine.so"
        own = build_of(subprocess.run([*adb, "exec-out", f"cat {own_zip}"], stdin=subprocess.DEVNULL, capture_output=True, timeout=300).stdout, "the app's own engine")
        print(f"app's own: {own['commit']}, this file: {new['commit']}", flush=True)
        if new["at"] <= own["at"]:
            print(f"nothing newer: the app already has engine {own['commit']}, which is not older than {new['commit']}")
            return 0
        if new["native"] != own["native"]:
            print(f"engine {new['commit']} needs the new app first: it was made for other native parts than the installed app's")
            return 1
        want = hashlib.sha256(data).hexdigest()
        there = lambda f: app(f"sha256sum {f} 2>/dev/null").stdout.split(" ")[0].strip()      # noqa: E731
        if there(DEST) == want:
            print(f"already there: the phone plays with engine {new['commit']} from the next start of the overlay")
            return 0
        if a.check:
            print(f"to send: engine {new['commit']} is newer and fits the installed app")
            return 1
        app("mkdir -p files/engine")
        try:
            with open(a.zip, "rb") as s:
                r = app(f"cat > {DEST}.part", stdin=s)
            if r.returncode or there(DEST + ".part") != want:
                raise NoUpdate(f"it arrived damaged {r.stderr[:300]}")
            sys.path.insert(0, str(Path(__file__).resolve().parent.parent / "verification"))
            sys.dont_write_bytecode = True
            from new_brain_check import Phone     # needs python-chess too
            try_engine(Phone(a.serial), new["commit"])
            r = app(f"chmod 600 {DEST}.part && mv {DEST}.part {DEST} && rm -f {DEST}.bad files/engine/strikes")
            if r.returncode:
                raise NoUpdate(f"couldn't put it in place {r.stderr[:300]}")
        finally:
            app(f"rm -f {DEST}.part")
    except Exception as e:          # noqa: BLE001 - whatever went wrong, say it in one line
        print(f"not installed, the phone keeps the engine it had: {e}")
        return 1
    print(f"the phone plays with engine {new['commit']} from the next start of the overlay")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
