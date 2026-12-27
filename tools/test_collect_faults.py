#!/usr/bin/env python3
"""python3 tools/test_collect_faults.py : collect_faults.py and the check scripts' event reader against a made-up adb. Needs no phone."""
import json
import os
import re
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path[:0] = [str(HERE), str(HERE.parent / "verification")]
import app_events  # noqa: E402
import collect_faults as cf  # noqa: E402

FAKE_ADB = r'''#!/usr/bin/env python3
import json, os, sys, time
a, how = sys.argv[1:], json.load(open(os.environ["FAKE"]))
open(os.environ["FAKE"] + ".calls", "a").write(json.dumps(a) + "\n")
if a[0] == "devices": print("List of devices attached\n" + how["devices"]); sys.exit()
if a[0] == "-s": a = a[2:]
for key, answer in how["answers"]:
    if key in a[-1]:
        if answer == "HANG": time.sleep(60)
        sys.stdout.write(answer); break
'''
HEAD = "SERVICE com.chess.overlay/.OverlayService 5f3 pid=4321\n  Client:\n"
STATE = {"engine": {"state": "THINKING", "step": "thinking, ply 12", "step_s": 3, "alive": True}, "processes": {"libstockfish.so:1": "50 MB"},
         "memory": {"app_mb": 210}, "board": {"seen": True, "plies": 12}, "clock": {"reading": "9:58 / 9:40", "read_s_ago": 1}, "arrow": "not shown: the engine is thinking (3 s)"}
EVENTS = ["2026-12-27 23:00:01.000 MOVE_OPP e2e4 (ply=1)", "2026-12-27 23:00:02.000 >>> position startpos moves e2e4 e7e5",
          "2026-12-27 23:00:03.000 ENGINE_ENDED what=died exit_code=137 signal=9 step=[thinking, ply 2] update=false (640 ms)",
          "2026-12-27 23:00:04.000 RESULT_OCR_READ trigger=x match='white won'", "2026-12-27 23:00:05.000 WARN newGame timed out/EOF; restarting"]
EXITS = """ACTIVITY MANAGER PROCESS EXIT INFO (dumpsys activity exit-info)
  package: com.chess.overlay
    Historical Process Exit for uid=10234
        ApplicationExitInfo #0:
          timestamp=2026-12-27 22:10:00.123 pid=99 realUid=1 packageUid=1 definingUid=1 user=0
          process=com.chess.overlay reason=6 (ANR) subreason=0 (UNKNOWN) status=0
          importance=100 pss=210MB rss=300MB description=secret text e2e4 state=empty trace=null
        ApplicationExitInfo #1:
          timestamp=2026-12-27 21:10:00.123 pid=98 realUid=1 packageUid=1 definingUid=1 user=0
          process=com.chess.overlay reason=10 (USER REQUESTED) subreason=21 (FORCE STOP) status=0
          importance=100 pss=0 rss=0 description=x state=empty trace=null
"""


def fault(reason, events=()):
    return "\n".join([json.dumps({"fault": reason, "at": "2026-12-27 23:00:03.100", "state": STATE})] + [json.dumps({"n": i, "name": e.split()[0], "text": e}) for i, e in enumerate(events)]) + "\n"


def indent(lines):
    return HEAD + "".join("    " + x + "\n" for x in lines)


class Collector(unittest.TestCase):
    def run_it(self, answers, devices="ONE\tdevice", args=(), offline=None):
        with tempfile.TemporaryDirectory() as d:
            d = Path(d)
            (d / "adb").write_text(FAKE_ADB)
            (d / "adb").chmod(0o755)
            (d / "fake.json").write_text(json.dumps(dict(devices=devices, answers=[("echo ok", "ok\n")] + answers)))
            r = subprocess.run([sys.executable, str(HERE / "collect_faults.py"), "--adb", str(d / "adb"), "--out", str(d / "out"), *args],
                               env={**os.environ, "FAKE": str(d / "fake.json")}, capture_output=True, text=True, timeout=60)
            self.assertEqual(r.stderr, "")
            self.assertLessEqual(len(r.stdout.splitlines()), 20)
            calls = (d / "fake.json.calls").read_text()
            self.assertNotIn("logcat", calls)
            files = {p.name: p.read_text() for p in (d / "out").rglob("*") if p.is_file()}
            for text in [r.stdout, *files.values()]:
                self.assertIsNone(re.search(r"\b[a-h][1-8][a-h][1-8]\b|white won|secret", text), text)
            if files:
                again = subprocess.run([sys.executable, str(HERE / "collect_faults.py"), "--offline", str(next((d / "out").iterdir()))], capture_output=True, text=True, timeout=30)
                self.assertEqual(again.stdout.splitlines(), r.stdout.splitlines()[:-1])
            return r.returncode, r.stdout, files

    def test_everything_at_once(self):
        faults = [("fault-%d.jsonl" % n, fault(why, [e[24:] for e in EVENTS])) for n, why in (
            (9, "ENGINE_ENDED what=died exit_code=137 signal=9 step=[thinking, ply 12] update=true"), (10, "ENGINE_ENDED what=hung step=[start: loading] update=false"),
            (11, "APP_DIED why=low_memory exit_code=0 at=2026-12-27_22:00:00.000 memory_mb=400 step=[engine: waiting]"), (12, "GAME_LOST why=board_changed_too_much plies=8"), (13, "USER_SAID_WRONG"))]
        code, out, files = self.run_it([("dumpsys package", "  versionName=1.6.0\n"), ("OverlayService json", indent([json.dumps(STATE)])),
                                        ("activity service", indent(["engine: state=X", "debug: on", "fault files: x", "events: 5", *EVENTS])),
                                        ("ls files", "allie\n" + "\n".join(n for n, _ in faults) + "\nother.json\n"), *((n, t) for n, t in faults), ("exit-info", EXITS)])
        self.assertEqual(code, 0)
        for part in ("debug mode ON", "died (exit code 137, signal 9", 'step "thinking, ply 12"', "update in use", "The engine hung", 'step "start: loading"', "lack of memory", "lost the game it was following after 8 half-moves",
                     '"That was wrong" was tapped', "The app hung (exit code 0)", "(1 bad)", "arrow not shown: the engine is thinking", "1x engine died or hung", "1x warning", "Saved in "):
            self.assertIn(part, out)
        self.assertEqual(set(files), {"phone.json", "events.txt", *(n for n, _ in faults)})
        self.assertIn("(640 ms)", files["events.txt"])
        self.assertIn(">>> position plies=2", files["events.txt"])

    def test_overlay_not_running_and_no_faults(self):
        code, out, _ = self.run_it([("dumpsys package", "versionName=1.6.0\n"), ("activity service", "No services match: com.chess.overlay/.OverlayService\nUse -h for help.\n"), ("ls files", "allie\n"), ("exit-info", "")])
        self.assertEqual(code, 0)
        self.assertIn("the overlay isn't running", out)
        self.assertIn("Nothing went wrong", out)

    def test_old_app(self):
        _, out, _ = self.run_it([("dumpsys package", "versionName=1.6.0\n"), ("activity service", indent(["nothing to dump"])), ("ls files", "active_game.json\n"), ("exit-info", "")])
        self.assertIn("older than the version with moods", out)

    def test_a_hanging_overlay(self):
        _, out, _ = self.run_it([("dumpsys package", "versionName=1.6.0\n"), ("activity service", HEAD + "Failure while dumping the service: java.io.IOException: Timeout\n"), ("ls files", "x\n"), ("exit-info", EXITS)])
        self.assertIn("main thread hangs", out)

    def test_release_build_and_not_installed(self):
        _, out, _ = self.run_it([("dumpsys package", "versionName=1.6.0\n"), ("ls files", "run-as: package not debuggable: com.chess.overlay\n")])
        self.assertIn("only a debug build", out)
        self.assertIn("isn't installed", self.run_it([])[1])

    def test_no_phone(self):
        for devices, args, part in (("", (), "no phone is connected"), ("ONE\tunauthorized", (), "unauthorized"), ("A\tdevice\nB\tdevice", (), "--serial: A, B"), ("A\tdevice", ("--serial", "B"), "not listed")):
            code, out, files = self.run_it([], devices, args)
            self.assertEqual((code, files), (2, {}))
            self.assertIn(part, out)

    def test_a_phone_that_hangs(self):
        p = cf.Phone(sys.executable, None)
        self.assertIsNone(p.run("-c", "import time; time.sleep(9)", timeout=0.3))

    def test_a_cut_off_file(self):
        text = fault("CAPTURE_ERROR why=X@A.kt:1")[:-1] + '\n{"n": 3, "na'
        _, out, _ = self.run_it([("dumpsys package", "versionName=1.6.0\n"), ("activity service", "No services match"), ("ls files", "fault-1.jsonl\nfault-2.jsonl\n"), ("fault-1.jsonl", text), ("fault-2.jsonl", ""), ("exit-info", "")])
        self.assertIn("Looking at the screen failed: X@A.kt:1", out)
        self.assertIn("fault-2.jsonl is damaged", out)

    def test_same_rules_as_the_app(self):
        """The pairs of the app's own test (EventsTest.kt)."""
        kt = (HERE.parent / "overlay-reviewer/app/src/test/java/com/chess/overlay/EventsTest.kt").read_text()
        block = kt[kt.index("private val private"):kt.index("@Test fun movesPositions")]
        pairs = re.findall(r'^\s*"(.*?)" to "(.*?)",$', block, re.M)
        self.assertGreater(len(pairs), 15)
        for line, left in pairs:
            self.assertEqual(cf.scrub(line), left)
            self.assertEqual(cf.scrub(left), left)


class App:
    """A made-up phone: the overlay's events and its debug mode."""

    def __init__(self):
        self.pid, self.seq, self.ring, self.on, self.running, self.stops = 100, 0, [], False, True, 0

    def say(self, *lines):
        for x in lines:
            self.seq += 1
            self.ring = (self.ring + [(self.seq, x)])[-2000:]

    def shell(self, command, timeout=0):
        if "force-stop" in command:
            self.stops += 1; self.running = False; return ""
        if not self.running:
            return "No services match: x\n"
        head = f"SERVICE com.chess.overlay/.OverlayService 5f3 pid={self.pid}\n  Client:\n"
        what = command.split("OverlayService ")[1].split()
        if what[0] == "debug":
            self.on = what[1] == "on"
            return head + f"    debug {what[1]}\n"
        return head + "".join(f"    {n}\t2026-12-27 23:00:00.000 {x}\n" for n, x in self.ring if n > int(what[1]))


class Reader(unittest.TestCase):
    def setUp(self):
        self.app = App()
        self.ev = app_events.AppEvents(self.app.shell)

    def texts(self): return [x[24:] for x in self.ev.read().splitlines()]

    def test_adds_up_without_twice(self):
        self.app.say("A"); self.assertEqual(self.texts(), ["A"])
        n = len(self.ev.read())
        self.app.say("B", "C"); self.assertEqual(self.ev.read()[n:].split()[2], "B"); self.assertEqual(self.texts(), ["A", "B", "C"])

    def test_overlay_stops_and_starts_in_the_same_process(self):
        self.app.say("A", "B"); self.ev.read()
        self.app.ring = []; self.app.running = False; self.assertEqual(self.texts(), ["A", "B"])
        self.ev.forget(); self.app.running = True; self.app.say("C"); self.assertEqual(self.texts(), ["C"])

    def test_a_new_process_counts_from_one(self):
        self.app.say(*"ABCDE"); self.ev.read(); self.ev.forget()
        self.app.pid, self.app.seq, self.app.ring = 200, 0, []
        self.app.say("X", "Y"); self.assertEqual(self.texts(), ["X", "Y"])

    def test_lost_events_are_an_error(self):
        self.app.say("A"); self.ev.read(); self.app.say(*("x" for _ in range(2500)))
        with self.assertRaises(RuntimeError): self.ev.read()

    def test_debug_mode(self):
        self.ev.debug(True); self.assertTrue(self.app.on)
        self.ev.debug_off_at_the_end(); self.assertFalse(self.app.on); self.assertEqual(self.app.stops, 0)
        self.ev.debug(True); self.app.running = False; self.ev.debug_off_at_the_end(); self.assertEqual(self.app.stops, 1)
        old = app_events.AppEvents(lambda c, t: "SERVICE com.chess.overlay/.OverlayService 5 pid=1\n  Client:\n    nothing to dump\n")
        with self.assertRaisesRegex(RuntimeError, "no debug mode"): old.debug(True, 0.1)

    def test_files_and_moves(self):
        self.assertEqual(app_events.old_files_left(lambda c, t: ".\n..\nallie\ngame_log.json.tmp\nactive_game.json\n"), ["game_log.json.tmp", "active_game.json"])
        with self.assertRaises(RuntimeError): app_events.old_files_left(lambda c, t: "run-as: unknown package")
        self.assertEqual(app_events.without_moves({"d": ["bestmove e7e8q ok=True", ("w", 1500)]}), {"d": ["bestmove * ok=True", ["w", 1500]]})

    def test_battery_summary(self):
        import battery_run as br
        log = "".join(f"2026-12-27 23:00:00.000 {x}\n" for x in [*(f"MOVE_{'OPP' if i % 2 else 'USER'} {m} (ply={i + 1})" for i, m in enumerate(br.GAME)), "RESULT_SCAN_STATS screen_reads=4 clock_reads=9", ">>> go wtime 1"])
        self.assertEqual(br.summary(log, []), ({"screen_reads": 4, "clock_reads": 9, "go_lines": 1}, ""))
        self.assertIsNone(br.summary(log.replace("MOVE_USER e2e4", "MOVE_USER * "), [])[0])


if __name__ == "__main__":
    unittest.main()
