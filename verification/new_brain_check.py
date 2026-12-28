#!/usr/bin/env python3
"""The installed app's engine with the new human brain (Allie 2.2), checked on the phone itself, without the screen.

    PY verification/new_brain_check.py --serial S --out verification/results/new_brain_<phone>.json [--minutes 10] [--threads 4] [--installed]

Needs app 1.6 or later (debug build), the weights in place (tools/push_brain.py) and a Python with python-chess (Next Move's .venv-allie has it). The
overlay must be closed. Talks UCI to libstockfish.so as the app's own user, as the app does. Checks: the brain is there and alone (no Maia);
whole games at 800, 1500, 2300 and 3000 with only legal moves, all by the new brain; low clocks and `go movetime` in time; a killed helper costs
no move, is back in the next game, and the old brain that stood in is gone from memory; Brain Classic and an app without weights play as before; nothing is left running. Then --minutes of play
without pauses (far more than a real game asks): speed at the start and the end, battery temperature, memory."""
from __future__ import annotations

import argparse
import json
import queue
import re
import statistics as st
import subprocess
import threading
import time
from pathlib import Path

import chess

from app_events import without_moves

PKG = "com.chess.overlay"
PROCS = ("libstockfish.so", "liballie_sidecar", "libmaia_sidecar", "libmaia_ponder", "libsf19_", "/bin/start")


class Phone:
    def __init__(self, serial: str):
        self.adb = ["adb", "-s", serial]
        path = self.sh(f"pm path {PKG}").splitlines()[0].removeprefix("package:").strip()
        self.native = path.rsplit("/", 1)[0] + "/lib/arm64"

    def sh(self, command: str, timeout=60) -> str: return subprocess.run([*self.adb, "shell", "-T", command], stdin=subprocess.DEVNULL, capture_output=True, text=True, timeout=timeout).stdout

    def app(self, command: str, timeout=60) -> str: return self.sh(f"run-as {PKG} sh -c '{command}'", timeout)

    def procs(self) -> dict[int, str]:
        lines = self.sh("ps -A -o PID,ARGS").splitlines()
        if not lines or "PID" not in lines[0]:
            raise RuntimeError("ps returned no process list")
        out = {}
        for line in lines:
            m = re.match(r"\s*(\d+)\s+(.*)", line)
            if m and any(p in m[2] for p in PROCS) and "sh -c" not in m[2] and "run-as" not in m[2]: out[int(m[1])] = m[2]
        return out

    def heat(self) -> float | None: m = re.search(r"temperature: (\d+)", self.sh("dumpsys battery")); return int(m[1]) / 10 if m else None

    def memory(self) -> dict:
        """MB: what the engine's processes hold (a page shared by two counts half in each), what the phone still has to give."""
        pss = {name: 0. for name in PROCS}
        for pid, args in self.procs().items():
            m = re.search(r"^Pss:\s+(\d+)", self.app(f"cat /proc/{pid}/smaps_rollup"), re.M)
            if m: pss[next(n for n in PROCS if n in args)] += int(m[1]) / 1024
        free = re.search(r"MemAvailable:\s+(\d+)", self.sh("cat /proc/meminfo"))
        return dict({n: round(v) for n, v in pss.items() if v}, total=round(sum(pss.values())), available=int(free[1]) // 1024 if free else None)


INSTALLED = False


class Engine:
    def __init__(self, phone: Phone, weights=True, threads: int | None = None, env: str = ""):
        data = phone.app("pwd").strip()
        launch = f"{phone.native}/libstockfish.so"
        if INSTALLED:          # the engine installed with "Update engine", started as the app starts it
            current = phone.app("cat files/engine/current").strip()
            if current in ("", "own"): raise RuntimeError(f"--installed given, but files/engine/current is {current!r}")
            folder = f"{data}/files/engine/{current}"; env += f" MOODFISH_APP=1 MOODFISH_ENGINE_DIR={phone.native} MOODFISH_ENGINE_ZIP={folder}/engine.zip MOODFISH_UPDATE_DIR={folder}"
            if "YES" in phone.app(f"test -f {folder}/bin/start && echo YES"): launch = f"/system/bin/linker64 {folder}/bin/start"
        env += f" HOME={data}/files/moodfish_home XDG_DATA_HOME={data}/files/moodfish_home/data"
        if weights: env += f" MOODFISH_ALLIE_DIR={data}/files/allie" + (f" MOODFISH_ALLIE_THREADS={threads}" if threads else "")
        self.p = subprocess.Popen([*phone.adb, "shell", "-T", f"run-as {PKG} sh -c '{env} exec {launch}'"], stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, bufsize=1)
        self.q: queue.Queue = queue.Queue(); self.seen: list[str] = []; threading.Thread(target=self._read, daemon=True).start()

    def _read(self):
        for line in self.p.stdout: self.q.put(line.strip())
        self.q.put(None)

    def send(self, *lines):
        for line in lines: self.p.stdin.write(line + "\n")
        self.p.stdin.flush()

    def until(self, start: str, timeout=120.) -> list[str]:
        out, end = [], time.monotonic() + timeout
        while True:
            line = self.q.get(timeout=max(.01, end - time.monotonic()))
            if line is None: raise RuntimeError(f"the engine ended: {out[-5:]}")
            out.append(line); self.seen.append(line)
            if line.startswith(start): return out

    def begin(self, *options) -> tuple[list[str], float]:
        t = time.monotonic(); self.send("uci"); lines = self.until("uciok"); self.send("setoption name Debug value true", *(f"setoption name {o}" for o in options), "isready"); lines += self.until("readyok", 180); return lines, time.monotonic() - t

    def new_game(self): self.send("ucinewgame", "isready"); self.until("readyok", 60)

    def go(self, moves: list[str], command: str, timeout=60.) -> tuple[str, float, bool, int]:
        """(move, seconds, whether the new brain chose it, positions it searched)"""
        self.send("position startpos" + (" moves " + " ".join(moves) if moves else "")); t = time.monotonic(); self.send(command); lines = self.until("bestmove", timeout); took = time.monotonic() - t
        said = next((x for x in lines if x.startswith("info string moodfish allie")), ""); n = re.search(r"searched (\d+)", said); return lines[-1].split()[1], took, bool(said), int(n[1]) if n else 0

    def quit(self):
        try: self.send("quit"); self.p.wait(10)
        except Exception: self.p.kill()          # noqa: BLE001


def game(e: Engine, clock: tuple[int, int], plies: int, every=None) -> dict:
    """The engine against itself with made-up clocks and no waiting: what it needs for each move."""
    base, inc = clock; left = [base * 1000., base * 1000.]; b = chess.Board(); took, new, bad, searched = [], 0, [], []; e.new_game()
    while not b.is_game_over() and b.ply() < plies:
        move, s, mine, n = e.go([m.uci() for m in b.move_stack], f"go wtime {int(left[0])} btime {int(left[1])} winc {inc * 1000} binc {inc * 1000}")
        took.append(s); new += mine; searched.append(n)
        if chess.Move.from_uci(move) not in b.legal_moves: bad.append((b.fen(), move)); break
        left[b.ply() % 2] = max(1500., left[b.ply() % 2] - base * 1000 / 45 + inc * 1000); b.push_uci(move)
        if every: every(took)
    return dict(plies=b.ply(), new_brain=new, illegal=bad, ms_med=round(1000 * st.median(took)), ms_p95=round(1000 * sorted(took)[int(.95 * (len(took) - 1))]), ms_max=round(1000 * max(took)), searched=sum(searched))


def main() -> int:
    a = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter); a.add_argument("--serial", required=True); a.add_argument("--out", type=Path, required=True); a.add_argument("--minutes", type=float, default=10); a.add_argument("--threads", type=int); a.add_argument("--plies", type=int, default=80); a.add_argument("--installed", action="store_true", help="the engine now installed in files/engine, with its own bin/ if it brings one"); a = a.parse_args()
    global INSTALLED; INSTALLED = a.installed
    phone = Phone(a.serial); res: dict = {}; checks: dict[str, bool] = {}

    def check(name: str, ok, **details): checks[name] = bool(ok); res[name] = dict(ok=bool(ok), **details); print("PASS" if ok else "FAIL", name, json.dumps(details)[:600], flush=True)

    before = phone.procs(); check("closed_at_the_start", not before, found=list(before.values())); heat0, mem0 = phone.heat(), phone.memory()
    if before: print("close the overlay first"); return 1
    e = Engine(phone, threads=a.threads); lines, s = e.begin("UCI_LimitStrength value true", "UCI_Elo value 1500", "Mode value Persistent", "SimulateTime value true")
    names = list(phone.procs().values()); count = lambda x: sum(x in n for n in names)              # noqa: E731
    build_ok = True
    if INSTALLED:
        cur = phone.app("cat files/engine/current").strip()
        want = json.loads(phone.app(f"cat files/engine/{cur}/manifest.json"))["commit"]
        build_ok = bool(want) and any(f"info string build {want} " in x for x in lines)
    check("starts", build_ok and any(x.startswith("option name Brain ") for x in lines) and count("liballie_sidecar") == 1 and count("libmaia") == 0, seconds=round(s, 2), build_ok=build_ok, processes=len(names), names=[n.split("/")[-1][:40] for n in names])
    if INSTALLED and "liballie_sidecar" in phone.app("ls files/engine/" + phone.app("cat files/engine/current").strip() + "/bin 2>/dev/null; true"):
        own = [n for n in names if "/files/engine/" in n and "/bin/liballie_sidecar" in n]
        check("own_helper_through_linker", own and all(n.split()[0].endswith("linker64") for n in own), found=own)
    for level, clock in ((800, (300, 0)), (1500, (60, 0)), (2300, (180, 2)), (3000, (600, 0))):
        e.send(f"setoption name UCI_Elo value {level}"); g = game(e, clock, a.plies); check(f"game_{level}", g["plies"] >= 12 and not g["illegal"] and g["new_brain"] == g["plies"], clock=clock, **g)
    line = "e2e4 e7e5 g1f3 b8c6 f1c4 g8f6 d2d3 f8c5 c2c3 d7d6 e1g1 e8g8 f1e1 a7a6 a2a4 h7h6 h2h3 c5a7".split(); e.send("setoption name SimulateTime value false"); e.new_game(); late = []
    for ms in (3000, 1000, 300, 120): _, took, _, _ = e.go(line, f"go movetime {ms}"); late.append((ms, round(1000 * took)))
    for ms in (2000, 1200, 500, 150): _, took, _, _ = e.go(line[:-1], f"go wtime 30000 btime {ms} winc 0 binc 0"); late.append((ms, round(1000 * took)))
    check("in_time", all(t <= ms + 100 for ms, t in late), allowed_and_taken_ms=late)
    e.send("setoption name SimulateTime value true"); e.new_game(); e.go(line[:2], "go wtime 60000 btime 60000"); pid = next(p for p, n in phone.procs().items() if "liballie_sidecar" in n); phone.app(f"kill -9 {pid}")
    move, took, mine, _ = e.go(line[:4], "go wtime 58000 btime 58000"); legal = chess.Board(); [legal.push_uci(m) for m in line[:4]]; e.new_game(); _, _, back, _ = e.go([], "go wtime 60000 btime 60000"); t = time.monotonic()
    while True:          # Maia takes seconds to load on a phone and leaves once it is loaded
        names = list(phone.procs().values()); alone = count("libmaia") == 0 and count("liballie_sidecar") == 1; gone = round(time.monotonic() - t, 1)
        if alone or gone >= 20: break
        time.sleep(.5)
    check("killed_helper", chess.Move.from_uci(move) in legal.legal_moves and not mine and back and alone, seconds=round(took, 2), back_next_game=back, old_brain_gone_again=alone, old_brain_gone_after=gone)
    e.send("setoption name UCI_Elo value 2300"); speed: list[float] = []; heats = [phone.heat()]; t0 = time.monotonic(); games = 0; mem = phone.memory()
    while time.monotonic() - t0 < 60 * a.minutes: g = game(e, (600, 0), 120, every=lambda took: speed.append(took[-1])); games += 1; heats.append(phone.heat()); assert not g["illegal"], g
    k = max(1, len(speed) // 5); check("long_run", len(speed) > 0, minutes=a.minutes, games=games, moves=len(speed), ms_first_fifth=round(1000 * st.median(speed[:k])) if speed else None, ms_last_fifth=round(1000 * st.median(speed[-k:])) if speed else None, ms_max=round(1000 * max(speed, default=0)), battery_c=[heat0, *heats], memory_before=mem0, memory_playing=mem, memory_after=phone.memory())
    e.send("setoption name Brain value Classic", "setoption name UCI_Elo value 1500"); e.new_game(); names = list(phone.procs().values()); move, _, mine, _ = e.go(line[:2], "go movetime 3000")
    names = list(phone.procs().values()); check("classic", not mine and count("liballie_sidecar") == 0 and count("libmaia") >= 1, processes=len(names)); e.quit(); time.sleep(1.5); left = phone.procs(); check("nothing_left", not left, left=list(left.values()))
    e = Engine(phone, weights=False); lines, s = e.begin("UCI_LimitStrength value true", "UCI_Elo value 1500"); names = list(phone.procs().values()); move, took, mine, _ = e.go(line[:2], "go movetime 3000")
    check("without_weights", not any(x.startswith("option name Brain ") for x in lines) and not mine and count("libmaia") >= 1 and count("liballie") == 0, seconds=round(s, 2), processes=len(names)); e.quit(); time.sleep(1.5); left = phone.procs(); check("nothing_left_again", not left, left=list(left.values()))
    ok = all(checks.values()); a.out.parent.mkdir(parents=True, exist_ok=True); a.out.write_text(json.dumps(dict(serial=a.serial, passed_all=ok, at=time.strftime("%Y-%m-%dT%H:%M:%S%z"), threads=a.threads, checks=without_moves(res)), indent=1)); print("ALL PASS" if ok else f"FAILED: {[n for n, v in checks.items() if not v]}", a.out); return 0 if ok else 1


if __name__ == "__main__": raise SystemExit(main())
