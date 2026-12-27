#!/usr/bin/env python3
"""Measures one battery switch on a phone: the same scripted game with the switch off (A) and on (B), in turn.

  python3 verification/battery_run.py --serial SERIAL --switch c1
  python3 verification/battery_run.py --serial SERIAL --switch c2c3 --board-top 1173

Uses run_check_suite.py's Device and its local clock_test.html (served and adb-reversed the same way). The phone must run
on battery, so connect adb over Wi-Fi. Every run plays the same 40 half-moves by taps, one every --step seconds, and gives:

  app_cpu_s   CPU seconds of the app itself. The engine runs in its own processes and is not in it. The steadiest number.
  mA          average battery current, from the phone's charge counter, read at the moment it changes.
  screen_reads, screen_skipped, clock_reads, clock_skipped   C1's own count.

There is no log file any more, so C9 (which batched its writes) has nothing left to save and log_writes is gone; the run checks that no such
file appears.

A run is thrown out, and the script stops, if a move was missed, a result was logged, or the switch was not as asked.
"""
import argparse
import json
import re
import statistics
import sys
import time

from app_events import old_files_left
from run_check_suite import BASE_URL, PKG, Device, find_adb

FILES = {"c1": ["battery_c1"], "c9": ["battery_c9"], "c10": ["battery_c10"], "c2c3": ["battery_c2c3"]}
FILES["all"] = [f for v in FILES.values() for f in v]
GAME = ("e2e4 e7e5 g1f3 b8c6 f1b5 a7a6 b5a4 g8f6 e1g1 f8e7 f1e1 b7b5 a4b3 d7d6 c2c3 e8g8 h2h3 c6a5 b3c2 c7c5 "
        "d2d4 d8c7 b1d2 c5d4 c3d4 a5c6 d2b3 a6a5 c1e3 a5a4 b3d2 c8d7 a1c1 c7b7 d2f1 f8e8 f1g3 h7h6 d4d5 c6b4").split()


def set_switches(dev, files):
    dev.sh("run-as", PKG, "rm", "-f", *("files/" + f for f in FILES["all"]))
    if files:
        dev.sh("run-as", PKG, "touch", *("files/" + f for f in files))
    have = dev.sh("run-as", PKG, "ls", "files").stdout
    if any((f in have.split()) != (f in files) for f in FILES["all"]):
        sys.exit(f"Could not set the switches to {files}: {have}")


def battery(dev):
    out = dev.sh("dumpsys", "battery").stdout
    if re.search(r"powered: true", out):
        sys.exit("The phone is charging. Unplug it and use adb over Wi-Fi.")
    return int(re.search(r"Charge counter: (-?\d+)", out)[1])


def charge_at_change(dev, limit=120):
    """(time, charge in uAh) at the moment the counter moves. It moves only every half minute or so on some phones."""
    first = battery(dev)
    end = time.monotonic() + limit
    while time.monotonic() < end:
        time.sleep(1)
        now = battery(dev)
        if now != first:
            return time.monotonic(), now
    sys.exit(f"The charge counter did not move in {limit} s.")


def app_cpu_s(dev):
    pid = dev.sh("pidof", PKG).stdout.split()[0]
    stat = dev.sh("cat", f"/proc/{pid}/stat").stdout.rsplit(")", 1)[1].split()
    return (int(stat[11]) + int(stat[12])) / 100.0  # user and system time, 100 ticks a second


def summary(log, files):
    """What the app's own log says about a run, or why the run doesn't count."""
    lines = [l[24:] for l in log.splitlines()]
    moves = [m for l in lines if l.startswith(("MOVE_USER ", "MOVE_OPP ", "MOVE_PAIR ")) for m in re.findall(r"\b[a-h][1-8][a-h][1-8]\b", l)]
    if moves != GAME:
        return None, f"moves read: {' '.join(moves)}"
    if any(l.startswith(("RESULT_OCR_READ", "CLOCK_ZERO_TIMEOUT", "NEEDS_NEW_GAME")) for l in lines):
        return None, "a result or a lost board was logged"
    if any(l.startswith("BATTERY_SWITCHES") for l in lines) != bool(files):
        return None, "the switch was not as asked"
    stats = [l for l in lines if l.startswith("RESULT_SCAN_STATS")]
    out = {k: int(v) for k, v in re.findall(r"(\w+)=(\d+)", stats[-1])} if stats else {}
    out["go_lines"] = sum(l.startswith(">>> go") for l in lines)
    return out, ""


def one_run(dev, files, step, page):
    set_switches(dev, files)
    dev.clear_log()
    dev.reset_to_mid_then_url(f"{page}?tc=10+0&ts={int(time.time() * 1000)}")
    dev.start_overlay()
    time.sleep(5)
    t0, c0 = charge_at_change(dev)
    cpu0 = app_cpu_s(dev)
    due = time.monotonic()
    for i, m in enumerate(GAME):
        dev.play(m, 0)
        if i % 4 == 3:
            dev.read_log()  # the app keeps its newest 2,000 events only; read as often with the switch on as off
        due += step
        time.sleep(max(0.0, due - time.monotonic()))
    cpu1 = app_cpu_s(dev)
    t1, c1 = charge_at_change(dev)
    time.sleep(61)  # the app writes C1's count once a minute
    log = dev.read_log()
    left = old_files_left(dev.command)
    dev.stop_overlay()
    if left:
        return None, f"moves or games in the app's files: {left}"
    out, why = summary(log, files)
    if out is None:
        return None, why
    out.update(app_cpu_s=round(cpu1 - cpu0, 1), mA=round((c0 - c1) / 1000 / ((t1 - t0) / 3600), 1), seconds=round(t1 - t0))
    return out, ""


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--serial", required=True)
    ap.add_argument("--switch", required=True, choices=list(FILES))
    ap.add_argument("--order", default="ABBAAB", help="A = off, B = on")
    ap.add_argument("--step", type=float, default=12.0, help="seconds per half-move")
    ap.add_argument("--page", default=BASE_URL)
    ap.add_argument("--board-top", type=int)
    ap.add_argument("--sq", type=float)
    ap.add_argument("--out")
    a = ap.parse_args()
    dev = Device(find_adb(), a.serial)
    dev.calibrate_board_geometry(a.board_top, a.sq)
    battery(dev)
    runs = []
    try:
        for i, which in enumerate(a.order):
            r, why = one_run(dev, FILES[a.switch] if which == "B" else [], a.step, a.page)
            if r is None:
                sys.exit(f"Run {i + 1} ({which}) doesn't count: {why}")
            runs.append({"run": i + 1, "switch": a.switch if which == "B" else "off", **r})
            print(json.dumps(runs[-1]), flush=True)
    finally:
        dev.events.debug_off_at_the_end()
        set_switches(dev, [])
        if a.out and runs:
            with open(a.out, "w") as f:
                json.dump(runs, f, indent=1)
    for k in ("app_cpu_s", "mA"):
        off = [r[k] for r in runs if r["switch"] == "off"]
        on = [r[k] for r in runs if r["switch"] != "off"]
        if off and on:
            mo, mn = statistics.median(off), statistics.median(on)
            print(f"{k:11} off {mo:g} ({min(off):g} to {max(off):g})   on {mn:g} ({min(on):g} to {max(on):g})   {(mn / mo - 1) * 100 if mo else 0:+.1f}%"
                  f"   {'every on-run is lower' if max(on) < min(off) else 'the runs overlap'}")


if __name__ == "__main__":
    main()
