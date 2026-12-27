#!/usr/bin/env python3
"""What went wrong in Moodfish on the phone, in at most 20 lines.

    python3 tools/collect_faults.py [--serial S]          asks the phone and keeps what it got in ~/moodfish-faults/<time>
    python3 tools/collect_faults.py --offline FOLDER      looks at such a folder again, or at one with only fault-N.jsonl files

Fetches the present state and events (dumpsys of the overlay), files/fault-N.jsonl and Android's own record of how the app ended. Moves are taken
out here too, also when the app's debug mode is on. Android's log is neither read nor kept. Needs only Python 3 and adb."""
from __future__ import annotations

import argparse
import json
import os
import re
import shutil
import subprocess
import sys
import time
from collections import Counter
from pathlib import Path

PKG = "com.chess.overlay"
SERVICE = f"{PKG}/.OverlayService"
MAX_LINES, WIDTH = 20, 230

# ---- without moves: the same rules as Events.scrub in the app, for events that were kept whole by its debug mode

FEN = re.compile(r"(?:[pnbrqkPNBRQK1-8]{1,8}/){7}[pnbrqkPNBRQK1-8]{1,8}(?: [wb] \S+ \S+(?: \d+ \d+)?)?")
MOVE = re.compile(r"(?<![A-Za-z0-9])(?:[a-h][1-8][a-h][1-8][qrbnQRBN]?|[a-h][1-8]|[KQRBN](?:[a-h][1-8]|[a-h1-8])?x?[a-h][1-8]|[a-h]x[a-h][1-8]|O-O(?:-O)?|(?<!-)0-0(?:-0)?(?!-))(?:=[QRBNqrbn])?(?![A-Za-z0-9])")
COUNTS = re.compile(r"\b(?:plies|trigger|count|ranOn)=\S+")
# The engine's own lines that are known. Anything else it might say could hold a name, which no pattern finds.
KNOWN_SAYS = re.compile(r"<<< info string (?:(?:build|app|moodfish) |error:|Allie:|resign\b|\*$).*")
ENDINGS = ("GAME_END_SEEN", "RESIGN_SHOWN", "CLOCK_ZERO_TIMEOUT", "TERMINAL_BOARD", "RESIGNATION_PLAYED_ON", "GAME_OVER_CLEARED")


def name_of(line: str) -> str:
    return " ".join(line.split(" ")[:2]) if line.startswith((">>> ", "<<< ")) else line.split(" ")[0]


def scrub(line: str) -> str:
    name = name_of(line)
    counts = "".join(" " + c for c in COUNTS.findall(line))
    if name == ">>> position":
        return line if re.fullmatch(r">>> position plies=\d+", line) else f">>> position plies={len(line.partition(' moves ')[2].split())}"
    if name == "<<< bestmove":
        return name
    if line.startswith("<<< info string ") and not KNOWN_SAYS.fullmatch(line):
        return "<<< info string *"
    if line.startswith("<<< info string resign"):
        return "GAME_END_SEEN"
    if name in ENDINGS:
        return "GAME_END_SEEN" + counts
    if name.startswith("RESULT_") and not name.startswith("RESULT_SCAN") or name.startswith("GAME_LOG_"):
        return name + counts
    return MOVE.sub("*", FEN.sub("*", re.sub(r"""'[^']*'|"[^"]*\"""", lambda m: m[0][0] + "*" + m[0][0], line)))


def scrubbed(x):
    if isinstance(x, str):
        return scrub(x)
    if isinstance(x, dict):
        return {k: scrubbed(v) for k, v in x.items()}
    return [scrubbed(v) for v in x] if isinstance(x, list) else x


# ---- fetching


class Phone:
    def __init__(self, adb: str, serial: str | None):
        self.adb, self.serial = adb, serial

    def run(self, *args: str, timeout: float = 15.0) -> str | None:
        """None when adb failed or took too long."""
        try:
            r = subprocess.run([self.adb, *(["-s", self.serial] if self.serial else []), *args], stdin=subprocess.DEVNULL,
                               stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, timeout=timeout)
            return r.stdout.decode("utf-8", "replace").replace("\r", "")
        except (subprocess.TimeoutExpired, OSError):
            return None

    def sh(self, command: str, timeout: float = 15.0) -> str | None:
        return self.run("shell", command, timeout=timeout)


def find_adb() -> str | None:
    return next((c for c in (shutil.which("adb"), str(Path.home() / "platform-tools/adb"), "/home/amitava/platform-tools/adb") if c and os.path.exists(c)), None)


def pick(phone: Phone) -> str | None:
    """Says what is wrong with the connection, or None and phone.serial is set."""
    listed = phone.run("devices")
    if listed is None:
        return "adb itself doesn't answer (try: adb kill-server)."
    seen = dict(line.split("\t")[:2] for line in listed.splitlines() if "\t" in line)
    ready = [s for s, how in seen.items() if how.strip() == "device"]
    if phone.serial is None:
        if len(ready) > 1:
            return f"{len(ready)} phones are connected. Choose one with --serial: {', '.join(ready)}"
        if not ready:
            return "no phone is connected over adb" + (f" ({', '.join(f'{s}: {h.strip()}' for s, h in seen.items())})." if seen else ".")
        phone.serial = ready[0]
    elif phone.serial not in ready:
        return f"the phone {phone.serial} is not connected over adb ({seen.get(phone.serial, 'not listed').strip()})."
    if "ok" not in (phone.sh("echo ok", 10) or ""):
        return f"the phone {phone.serial} is listed but doesn't answer. Unplug it and plug it in again, or use adb over Wi-Fi."
    return None


def service_lines(out: str | None) -> list[str] | None:
    """What the overlay printed, without dumpsys' heading and indent. None when it isn't running."""
    m = re.search(r"^\s*SERVICE \S+ .*\bpid=\d+.*\n(?:\s*Client:\n)?", out or "", re.M)
    return [line.strip() for line in out[m.end():].splitlines() if line.strip()] if m else None


def exits(text: str | None) -> list[dict]:
    """Android's records of how the app's processes ended, newest first. Only the numbers and kinds: its free text is left out."""
    out = []
    for block in re.split(r"ApplicationExitInfo #\d+:", text or "")[1:]:
        g = lambda pat: (re.search(pat, block) or [None, None])[1]  # noqa: E731
        if g(r"process=(\S+)") == PKG:
            out.append(dict(at=g(r"timestamp=(\d\S+ \S+)"), kind=g(r" reason=\d+ \(([^)]*)\)"), detail=g(r"subreason=\d+ \(([^)]*)\)"),
                            status=int(g(r"status=(-?\d+)") or 0), pss=g(r"pss=(\S+)")))
    return out


def fetch(phone: Phone) -> dict:
    got: dict = dict(serial=phone.serial, at=time.strftime("%Y-%m-%d %H:%M:%S"), notes=[])
    got["version"] = (re.search(r"versionName=(\S+)", phone.sh(f"dumpsys package {PKG}") or "") or [None, None])[1]
    if got["version"] is None:
        got["notes"].append("The app isn't installed on this phone.")
        return got
    raw = phone.sh(f"dumpsys activity service {SERVICE} json", 25)
    lines = service_lines(raw)
    got["running"], got["state"], got["events"], got["debug"] = lines is not None, None, [], False
    if raw is None or lines and any("while dumping" in x or "TimeoutException" in x or "IOException" in x for x in lines):
        got["notes"].append("The overlay didn't answer in time: its main thread hangs or the phone is very busy.")
    elif lines is not None:
        for x in lines:
            if x.startswith("{"):
                try:
                    got["state"] = scrubbed(json.loads(x))
                except ValueError:
                    pass
        if got["state"] is None:
            got["notes"].append(f"The installed app ({got['version']}) can't tell its state: it is older than the version with moods.")
        else:
            full = service_lines(phone.sh(f"dumpsys activity service {SERVICE}", 25)) or []
            got["debug"] = "debug: on" in full
            start = next((i for i, x in enumerate(full) if re.fullmatch(r"events: \d+", x)), len(full))
            got["events"] = [m[1] + " " + scrub(m[2]) for x in full[start + 1:] if (m := re.match(r"(\d{4}-\d\d-\d\d \S+) (.*)", x))]
    names = phone.sh(f"run-as {PKG} ls files 2>&1")
    got["faults"] = {}
    if names is None or "run-as:" in names:
        got["notes"].append("The fault files can't be read" + (": the phone didn't answer." if names is None else " (only a debug build lets adb in)."))
    else:
        for name in sorted(set(re.findall(r"^fault-\d+\.jsonl$", names, re.M)), key=number):
            text = phone.run("exec-out", f"run-as {PKG} cat files/{name}", timeout=30)
            if text is None:
                got["notes"].append(f"{name} could not be fetched.")
            else:
                got["faults"][name] = [scrubbed(j) for j in json_lines(text)]
    got["exits"] = exits(phone.sh(f"dumpsys activity exit-info {PKG}"))
    return got


def number(name: str) -> int:
    return int(re.search(r"\d+", name)[0])


def json_lines(text: str) -> list[dict]:
    out = []
    for line in text.splitlines():
        try:
            j = json.loads(line)
            if isinstance(j, dict):
                out.append(j)
        except ValueError:
            pass  # the app went down while it was writing this line
    return out


def save(got: dict, folder: Path) -> None:
    folder.mkdir(parents=True, exist_ok=True)
    for name, lines in got.get("faults", {}).items():
        (folder / name).write_text("".join(json.dumps(j, ensure_ascii=False) + "\n" for j in lines), encoding="utf-8")
    (folder / "events.txt").write_text("".join(e + "\n" for e in got.get("events", [])), encoding="utf-8")
    (folder / "phone.json").write_text(json.dumps({k: v for k, v in got.items() if k not in ("faults", "events")}, indent=1, ensure_ascii=False), encoding="utf-8")


def load(folder: Path) -> dict:
    got = dict(notes=[], events=[], exits=[], state=None, running=None, version=None)
    if (folder / "phone.json").exists():
        got.update(json.loads((folder / "phone.json").read_text(encoding="utf-8")))
    if (folder / "events.txt").exists():
        got["events"] = [x[:24] + scrub(x[24:]) for x in (folder / "events.txt").read_text(encoding="utf-8").splitlines()]
    files = sorted((p for p in folder.glob("fault-*.jsonl") if re.fullmatch(r"fault-\d+\.jsonl", p.name)), key=lambda p: number(p.name))
    got["faults"] = {p.name: [scrubbed(j) for j in json_lines(p.read_text(encoding="utf-8", errors="replace"))] for p in files}
    return got


# ---- in words

SIGNALS = {4: "illegal instruction", 6: "it aborted itself", 7: "bad memory access", 9: "killed, often by Android for memory", 11: "bad memory access", 15: "asked to stop"}
APP_ENDS = {"hung": "The app hung", "crashed": "The app crashed", "crashed_native": "The app crashed in native code", "used_too_much": "Android ended the app: it used too much",
            "failed_to_start": "The app failed to start", "low_memory": "Android ended the app for lack of memory", "killed_by_signal": "The app was killed",
            "exited_itself": "The app ended itself", "dependency_died": "The app ended because something it needed died"}
BAD_EXITS = {"ANR": "hung", "CRASH": "crashed", "APP CRASH(EXCEPTION)": "crashed", "APP CRASH(NATIVE)": "crashed_native", "CRASH_NATIVE": "crashed_native", "LOW_MEMORY": "low_memory", "LOW MEMORY": "low_memory",
             "SIGNALED": "killed_by_signal", "EXCESSIVE RESOURCE USAGE": "used_too_much", "EXCESSIVE_RESOURCE": "used_too_much", "INITIALIZATION FAILURE": "failed_to_start", "INITIALIZATION_FAILURE": "failed_to_start",
             "EXIT_SELF": "exited_itself", "EXIT SELF": "exited_itself", "DEPENDENCY DIED": "dependency_died", "DEPENDENCY_DIED": "dependency_died"}


def words(line: str) -> str:
    """One fault line of the app in plain words."""
    v = {k: (a if a is not None else b) for k, a, b in ((m[1], m[2], m[3]) for m in re.finditer(r"\b(\w+)=(?:\[([^\]]*)\]|(\S+))", line))}
    name, step = name_of(line), f" at the step \"{v['step']}\"" if v.get("step") else ""
    if name == "ENGINE_ENDED":
        code = v.get("exit_code", "?")
        sig = f", signal {v['signal']}: {SIGNALS.get(int(v['signal']), 'killed')}" if v.get("signal", "").isdigit() else ""
        what = {"died": f"The engine died (exit code {code}{sig})", "hung": "The engine hung: it ran but didn't answer in time", "never_started": "The engine never started"}.get(v.get("what", ""), "The engine ended")
        return what + step + (", with an engine update in use." if v.get("update") == "true" else ".")
    if name == "ENGINE_HELPER_FAILED":
        return f"The engine's helper {v.get('what', '?')} failed{step}; the engine played on without it."
    if name == "APP_DIED":
        return f"{APP_ENDS.get(v.get('why', ''), 'The app ended')} (exit code {v.get('exit_code', '?')}, {v.get('memory_mb', '?')} MB) on {v.get('at', '?').replace('_', ' ')}{step}."
    if name == "APP_CRASHED":
        return f"The app crashed{step}: {v.get('why', '?')}."
    if name == "APP_HUNG":
        return f"The app's main thread was silent for 5 s, in {v.get('at', '?')[:110]}."
    if name == "CAPTURE_ERROR":
        return f"Looking at the screen failed: {v.get('why', '?')}."
    if name == "GAME_LOST":
        why = {"engine_gave_no_move": "the engine gave no move", "board_changed_too_much": "the board changed too much at once"}.get(v.get("why", ""), v.get("why", "?"))
        return f"The app lost the game it was following after {v.get('plies', '?')} half-moves: {why}."
    if name == "MOVE_DOES_NOT_FIT":
        return f"The engine's move didn't fit the board after {v.get('plies', '?')} half-moves."
    if name == "USER_SAID_WRONG":
        return "\"That was wrong\" was tapped."
    return line


TROUBLE = {"ENGINE_ENDED": "engine died or hung", "ENGINE_HELPER_FAILED": "engine helper failed", "ENGINE_UPDATE_TROUBLE": "engine update failed", "ENGINE_UPDATE_REJECTED": "engine update given up",
           "ERROR": "error", "WARN": "warning", "TIMEOUT/EOF": "no answer from the engine", "NO_MOVE_FROM_ENGINE": "no move from the engine", "NEEDS_NEW_GAME": "game lost, needs a new one",
           "REJECT_BAD_ARROW": "move didn't fit the board", "RETRY_SKIPPED_LOW_CLOCK": "no second try, clock too low", "CAPTURE_ERROR": "screen look failed", "CLOCK_OCR_ERROR": "clock read failed",
           "RESULT_OCR_ERROR": "result read failed", "AI_CHIP_ERR": "AI chip error", "AI_CHIP_PONDER_ERR": "AI chip error", "AI_CHIP_FALLBACK_CPU": "AI chip gave way to the processor",
           "APP_HUNG": "main thread silent", "APP_DIED": "app died", "APP_CRASHED": "app crashed", "<<< info string error:": "engine reported an error"}


def troubles(events: list[str]) -> Counter:
    c: Counter = Counter()
    for e in events:
        name = "<<< info string error:" if e.startswith("<<< info string error:") else name_of(e)
        if name in TROUBLE:
            c[TROUBLE[name]] += 1
    return c


def report(got: dict, folder: Path | None) -> list[str]:
    out = []
    running = {True: "the overlay is running", False: "the overlay isn't running", None: "from saved files"}[got.get("running")]
    if got.get("version") or got.get("running") is None:
        out.append(f"Moodfish {got.get('version') or '(version unknown)'}: {running}{', debug mode ON' if got.get('debug') else ''}.")
    out += got["notes"]
    faults = got.get("faults") or {}
    heads = [(n, j[0]) for n, j in faults.items() if j and "fault" in j[0]]
    for n in faults.keys() - {n for n, _ in heads}:
        out.append(f"{n} is damaged: it has no first line.")
    ends = [(e, BAD_EXITS[(e.get("kind") or "").upper()]) for e in got.get("exits") or [] if (e.get("kind") or "").upper() in BAD_EXITS]
    if heads:
        out.append(f"Faults saved by the app, newest first ({len(heads)}):")
        out += [f"  {h.get('at', '?')[:19]}  {words(h['fault'])}" for _, h in reversed(heads[-5:])]
        last, state = heads[-1][1], heads[-1][1].get("state") or {}
        if state.get("arrow"):
            out.append(f"  At the newest one the arrow was {state['arrow']}; the engine was at \"{(state.get('engine') or {}).get('step', '?')}\".")
        if last.get("at"):
            before = [f"{j.get('name')}" for j in faults[heads[-1][0]][1:] if j.get("name")][-6:]
            if before:
                out.append(f"  Just before it: {', '.join(before)}.")
    elif got.get("version") or got.get("running") is None:
        out.append("The app has saved no faults.")
    if ends:
        out.append(f"Android's own record of how the app ended ({len(ends)} bad):")
        out += [f"  {(e.get('at') or '?')[:19]}  {APP_ENDS[k]} (exit code {e.get('status')}{', ' + e['detail'].lower() if e.get('detail') and e['detail'] != 'UNKNOWN' else ''})." for e, k in ends[:3]]
    state = got.get("state")
    if state:
        engine, board, clock, mem = (state.get(k) or {} for k in ("engine", "board", "clock", "memory"))
        out.append(f"Now: arrow {state.get('arrow', '?')}. Engine {engine.get('state', '?')}, step \"{engine.get('step', '?')}\" for {engine.get('step_s', '?')} s, {'alive' if engine.get('alive') else 'NOT alive'}.")
        out.append(f"Now: board {'seen' if board.get('seen') else 'NOT seen'}, {board.get('plies', '?')} half-moves, clocks {clock.get('reading') or 'not read'} ({clock.get('read_s_ago', '?')} s ago), app {mem.get('app_mb', '?')} MB, {len(state.get('processes') or {})} engine processes.")
    elif got.get("running") and not got["notes"]:
        out.append("The overlay runs but has no screen to look at yet.")
    where, seen = "since the overlay started", troubles([e[24:] for e in got.get("events") or []])
    if not seen and heads:
        where, seen = f"in {heads[-1][0]}", troubles([j.get("text", "") for j in faults[heads[-1][0]][1:]])
    if seen:
        out.append(f"Troubles {where}: " + ", ".join(f"{n}x {what}" for what, n in seen.most_common(7)) + ".")
    elif got.get("events"):
        out.append(f"No trouble among the last {len(got['events'])} events.")
    if not heads and not ends and not seen and not got["notes"]:
        out.append("Nothing went wrong that the app or Android noticed.")
    tail = [f"Saved in {folder}"] if folder else []
    return [x if len(x) <= WIDTH else x[:WIDTH - 1] + "…" for x in out[:MAX_LINES - len(tail)] + tail]


def main() -> int:
    a = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    a.add_argument("--serial", help="which phone, when several are connected")
    a.add_argument("--adb", default=find_adb())
    a.add_argument("--out", type=Path, default=Path.home() / "moodfish-faults", help="where the new folder goes (default: ~/moodfish-faults)")
    a.add_argument("--offline", type=Path, metavar="FOLDER", help="look at an earlier folder instead of the phone")
    a = a.parse_args()
    if a.offline:
        if not a.offline.is_dir():
            print(f"{a.offline} is not a folder.")
            return 2
        print("\n".join(report(load(a.offline), None)))
        return 0
    if not a.adb:
        print("adb was not found. Give its place with --adb.")
        return 2
    phone = Phone(a.adb, a.serial)
    if problem := pick(phone):
        print("Nothing fetched: " + problem)
        return 2
    got = fetch(phone)
    folder = a.out / time.strftime("%Y%m%d-%H%M%S")
    save(got, folder)
    print("\n".join(report(got, folder)))
    return 0


if __name__ == "__main__":
    sys.exit(main())
