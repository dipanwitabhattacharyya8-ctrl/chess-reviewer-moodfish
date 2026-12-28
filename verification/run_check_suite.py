#!/usr/bin/env python3
"""Repeatable regression check suite for CHECK.md High & Medium findings.

Runs on Android device over adb against com.chess.overlay (debug build) and
verification/clock_test.html (not in git) served locally on 127.0.0.1:8765 (adb reverse).

Safety rules:
- Uses only local clock_test.html (never live sites, never signs in).
- Never runs `logcat -c`; reads logs with `-d -T "<timestamp>"`.
- Reads the app's events over adb (app_events.py) with its debug mode on, and turns that off again; writes no move to a file.
- Runs bundled engine binaries only via `run-as com.chess.overlay`.
- Every timed test aborts if Moodfish makes 0 moves / hangs past 180 seconds.
- Do not modify assertions silently to make a failing test pass.
"""
from __future__ import annotations

import argparse
import io
import json
import os
import re
import shutil
import subprocess
import sys
import time
import zipfile
from pathlib import Path
from typing import Dict, List, Optional, Set, Tuple

from app_events import AppEvents, old_files_left, without_moves

STARTPOS_WHITE_MOVES = frozenset({
    "a2a3", "a2a4", "b2b3", "b2b4", "c2c3", "c2c4", "d2d3", "d2d4",
    "e2e3", "e2e4", "f2f3", "f2f4", "g2g3", "g2g4", "h2h3", "h2h4",
    "b1a3", "b1c3", "g1f3", "g1h3",
})

ROOT = Path("/home/amitava/projects/moodfish-v3")
# A second build beside the usual one (1.6 while 1.5.0 is still tested): APP_REPO and APP_BUILD name its two folders.
REPO = Path(os.environ.get("APP_REPO") or ROOT / "chess-reviewer-moodfish")
CHESS_GUIDE = Path(os.environ.get("APP_BUILD") or ROOT / "chess-guide")
MERGED_MANIFEST = (
    CHESS_GUIDE
    / "overlay-reviewer/app/build/intermediates/merged_manifests/debug"
    / "processDebugManifest/AndroidManifest.xml"
)
BASE_URL = "http://127.0.0.1:8765/clock_test.html"
PKG = "com.chess.overlay"
MAX_WAIT_PER_TEST_S = 180.0
ENGINE_PROC_PATTERNS = (
    "libstockfish.so",
    "libmaia_sidecar",
    "libsf19_dotprod",
    "libsf19_armv8",
    "liballie_sidecar",
)


def find_adb() -> str:
    for cand in (
        str(ROOT / ".build-tools/android-sdk/platform-tools/adb"),
        shutil.which("adb") or "",
        "/home/amitava/platform-tools/adb",
    ):
        if cand and Path(cand).exists():
            return cand
    raise RuntimeError("adb binary not found")


class Device:
    def __init__(self, adb: str, serial: str):
        self.adb = adb
        self.serial = serial
        self.base = [adb, "-s", serial]
        self.screen_w = 1440
        self.screen_h = 3168
        self.board_top = 1173
        self.sq = 180.0
        self.events = AppEvents(self.command)

    def command(self, command: str, timeout: float = 30.0) -> str:
        return self.sh(command, timeout=timeout).stdout

    def sh(self, *args: str, check: bool = False, timeout: float = 30.0) -> subprocess.CompletedProcess:
        return subprocess.run(
            self.base + ["shell"] + list(args),
            text=True,
            errors="replace",
            capture_output=True,
            check=check,
            timeout=timeout,
        )

    def tap(self, x: int, y: int, wait: float = 0.25) -> None:
        self.sh("input", "tap", str(int(x)), str(int(y)))
        if wait:
            time.sleep(wait)

    def sq_center(self, sq: str) -> Tuple[int, int]:
        f = ord(sq[0]) - ord("a")
        r = int(sq[1]) - 1
        return int((f + 0.5) * self.sq), int(self.board_top + (7 - r + 0.5) * self.sq)

    def play(self, uci: str, wait: float = 0.9) -> None:
        x1, y1 = self.sq_center(uci[:2])
        x2, y2 = self.sq_center(uci[2:4])
        self.tap(x1, y1, 0.22)
        self.tap(x2, y2, wait)

    def open_url(self, url: str, wait: float = 2.2) -> None:
        self.sh("am", "start", "-a", "android.intent.action.VIEW", "-d", f"'{url}'", "org.mozilla.firefox")
        time.sleep(wait)

    def read_log(self) -> str:
        return self.events.read()

    def clear_log(self) -> None:
        self.events.forget()

    def now_logcat_ts(self) -> str:
        return self.sh("date", "+'%m-%d %H:%M:%S.000'").stdout.strip()

    def logcat_since(self, ts: str) -> str:
        return subprocess.run(
            self.base + ["logcat", "-d", "-T", ts],
            text=True,
            errors="replace",
            capture_output=True,
            timeout=20.0,
        ).stdout

    def engine_pids(self) -> List[Tuple[int, str]]:
        # ps -A shows all processes; filter only app-sandbox engine binaries
        out = self.sh("ps", "-A", "-o", "PID,NAME,ARGS").stdout
        hits: List[Tuple[int, str]] = []
        for line in out.splitlines()[1:]:
            if any(p in line for p in ENGINE_PROC_PATTERNS):
                parts = line.strip().split(None, 2)
                if parts and parts[0].isdigit():
                    hits.append((int(parts[0]), line.strip()))
        return hits

    def launcher_pids(self) -> List[int]:
        out = self.sh("ps", "-A", "-o", "PID,NAME,ARGS").stdout
        pids = []
        for line in out.splitlines()[1:]:
            if "libstockfish.so" in line and "taskset" not in line and "sh -c" not in line:
                parts = line.strip().split(None, 2)
                if parts and parts[0].isdigit():
                    pids.append(int(parts[0]))
        return pids

    def reset_to_mid(self, mid_wait: float = 5.0) -> None:
        self.open_url(f"{BASE_URL}?mid=1&ts={int(time.time() * 1000)}", mid_wait)

    def reset_to_mid_then_url(self, url: str, wait: float = 2.0, mid_wait: float = 5.0) -> None:
        self.reset_to_mid(mid_wait)
        self.open_url(url, wait)

    def find_button_center(self, label: str, max_swipes: int = 4) -> Optional[Tuple[int, int]]:
        pat = rf'text="{re.escape(label)}"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"'
        y_min = int(self.screen_h * 0.10)
        y_max = int(self.screen_h * 0.90)
        def usable_match(xml_text: str) -> Optional[Tuple[int, int]]:
            m = re.search(pat, xml_text)
            if m:
                y1, y2 = int(m.group(2)), int(m.group(4))
                if y1 >= y_min and y2 <= y_max:
                    return (int(m.group(1)) + int(m.group(3))) // 2, (y1 + y2) // 2
            return None
        hit = usable_match(self.dump_xml())
        if hit:
            return hit
        # Swipe gently (~30% of display height) so tall buttons never skip past the safe 10%-90% band
        sx = self.screen_w // 2
        y_hi = int(self.screen_h * 0.68)
        y_lo = int(self.screen_h * 0.38)
        for direction in ("down", "up"):
            for _ in range(max_swipes * 2):
                if direction == "down":
                    self.sh("input", "swipe", str(sx), str(y_hi), str(sx), str(y_lo), "260")
                else:
                    self.sh("input", "swipe", str(sx), str(y_lo), str(sx), str(y_hi), "260")
                time.sleep(0.35)
                hit = usable_match(self.dump_xml())
                if hit:
                    return hit
        return None

    def bring_main_to_front(self) -> None:
        for _ in range(4):
            self.sh("am", "start", "-n", f"{PKG}/.MainActivity")
            time.sleep(0.8)
            xml = self.dump_xml()
            if f'package="{PKG}"' in xml:
                return
            time.sleep(0.5)

    def stop_overlay(self) -> float:
        # OverlayService is android:exported="false", so stop it via MainActivity's real button
        # (which exercises OverlayService.onDestroy() -> stopEngineAsync() on the main thread).
        self.bring_main_to_front()
        btn = self.find_button_center("Stop overlay")
        if btn is None:
            raise RuntimeError("Stop overlay button not found in MainActivity")
        self.events.debug(False)  # can't be reached once the overlay has stopped
        t0 = time.monotonic()
        self.tap(btn[0], btn[1], 0.4)
        # Verify button flips back to Start overlay quickly (proves main thread didn't hang)
        xml = self.dump_xml()
        dt = time.monotonic() - t0
        if 'text="Start overlay"' not in xml:
            time.sleep(0.4)
            xml2 = self.dump_xml()
            dt = time.monotonic() - t0
            if 'text="Start overlay"' not in xml2:
                raise RuntimeError("Stop overlay did not return to Start state")
        return dt

    def wait_for_log(self, substr: str, since_len: int, timeout: float) -> Tuple[bool, str]:
        cap = min(timeout, MAX_WAIT_PER_TEST_S)
        t0 = time.monotonic()
        while time.monotonic() - t0 < cap:
            chunk = self.read_log()[since_len:]
            if substr in chunk:
                return True, chunk
            time.sleep(0.35)
        return False, self.read_log()[since_len:]

    def wait_for_any_log(self, substrs: Tuple[str, ...], since_len: int, timeout: float) -> Tuple[bool, str]:
        cap = min(timeout, MAX_WAIT_PER_TEST_S)
        t0 = time.monotonic()
        while time.monotonic() - t0 < cap:
            chunk = self.read_log()[since_len:]
            if any(s in chunk for s in substrs):
                return True, chunk
            time.sleep(0.25)
        return False, self.read_log()[since_len:]

    def play_opp_until_go(self, uci: str, moves: str, since_len: int) -> Dict[str, bool]:
        """Play the opponent's move and pass once the app kept the game (CHECK-1.3.md T1).

        Kept = `MOVE_OPP <uci>` within 5 s, then `position startpos moves <all moves>` and a `go` after it.
        Moodfish's thinking time is random and can exceed 20 s, so the arrow is not part of this verdict.
        A missing MOVE_OPP is reported as a missed tap and the move is played again once.
        """
        missed = False
        self.play(uci, 0.6)
        seen, _ = self.wait_for_log(f"MOVE_OPP {uci}", since_len, 5.0)
        if not seen:
            missed = True
            self.play(uci, 0.6)
            seen, _ = self.wait_for_log(f"MOVE_OPP {uci}", since_len, 5.0)
        pat = re.compile(
            rf"MOVE_OPP {uci}\b.*?>>> position startpos moves {re.escape(moves)}[ \t]*\r?\n.*?>>> go ", re.S
        )
        went = False
        t0 = time.monotonic()
        while seen and not went and time.monotonic() - t0 < 10.0:
            went = pat.search(self.read_log()[since_len:]) is not None
            if not went:
                time.sleep(0.35)
        return {"kept": seen and went, "move_opp": seen, "position_go": went, "missed_tap": missed}

    def dump_xml(self) -> str:
        self.sh("uiautomator", "dump", "/sdcard/ui.xml")
        return self.sh("cat", "/sdcard/ui.xml").stdout

    def start_overlay(self, level_label: Optional[str] = None, wait_ready: bool = True, reopen_firefox: bool = True) -> None:
        self.bring_main_to_front()
        if level_label:
            lvl = self.find_button_center(level_label)
            if lvl:
                self.tap(lvl[0], lvl[1], 0.35)
        btn = self.find_button_center("Start overlay")
        if btn is None:
            raise RuntimeError("Start overlay button not found")
        self.tap(btn[0], btn[1], 0.9)
        xml = self.dump_xml()
        m = re.search(r'text="(?:Cast|Share screen|Start now)"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', xml)
        if not m:
            raise RuntimeError("Cast / Share screen button not found")
        self.tap((int(m.group(1)) + int(m.group(3))) // 2, (int(m.group(2)) + int(m.group(4))) // 2, 0.4)
        self.events.debug(True)  # before the engine is up, so no move is missed
        if reopen_firefox:
            self.sh("am", "start", "-n", "org.mozilla.firefox/.App")
            time.sleep(0.8)
        if wait_ready:
            ok, _ = self.wait_for_log("READY Moodfish initialized", 0, 120.0)
            if not ok:
                raise RuntimeError("Moodfish did not reach READY within 120 s")

    def calibrate_board_geometry(self, board_top_override: Optional[int] = None, sq_override: Optional[float] = None) -> None:
        # Derive display size and board top/sq from physical screen size (or explicit overrides)
        out = self.sh("wm", "size").stdout
        m = re.search(r"(\d+)x(\d+)", out)
        if m:
            w, h = int(m.group(1)), int(m.group(2))
            self.screen_w, self.screen_h = w, h
            if w != 1440:
                dens_m = re.search(r"(\d+)", self.sh("wm", "density").stdout)
                dpi = int(dens_m.group(1)) if dens_m else 480
                scale = dpi / 160.0
                self.sq = w / 8.0
                # Firefox toolbar height varies slightly across devices; prefer --board-top override
                self.board_top = int(round((164 + 60) * scale))
        if board_top_override is not None:
            self.board_top = board_top_override
        if sq_override is not None:
            self.sq = sq_override

    def new_brain_installed(self) -> bool:
        """1.6: the app has Allie's helper and its weights are in place (tools/push_brain.py)."""
        p = self.sh("pm", "path", PKG).stdout.strip()
        if not p:
            return False
        native_dir = p.splitlines()[0].removeprefix("package:").rsplit("/", 1)[0] + "/lib/arm64"
        helper = self.sh("test", "-f", f"{native_dir}/liballie_sidecar.so", "&&", "echo", "YES").stdout
        weights = self.sh("run-as", PKG, "test", "-f", "files/allie/model.safetensors", "&&", "echo", "YES").stdout
        return "YES" in helper and "YES" in weights

    def new_brain_on(self) -> bool:
        """1.6: what the app itself said at its latest engine start."""
        said = re.findall(r"ENGINE_STARTED [^\n]*brain=(\w+)", self.read_log())
        if said:
            self.brain_said = said[-1]   # the log is forgotten between tests, what the engine said holds
        return getattr(self, "brain_said", "") == "OK"

    def expected_tree_size(self) -> int:
        # The new brain (1.6): launcher + liballie_sidecar.so + 2x sf19, no Maia.
        if self.new_brain_on():
            return 4
        # 4 = launcher + 79M move sidecar + 2x sf19; 5 adds libmaia_ponder.so (maia3-23m-ponder CPU fallback).
        p = self.sh("pm", "path", PKG).stdout.strip()
        if not p:
            return 4
        native_dir = p.splitlines()[0].removeprefix("package:").rsplit("/", 1)[0] + "/lib/arm64"
        chk = self.sh("test", "-f", f"{native_dir}/libmaia_ponder.so", "&&", "test", "-f", f"{native_dir}/libmaia3_23m_ponder.so", "&&", "echo", "YES").stdout
        return 5 if "YES" in chk else 4

    def wait_zero_engine_procs(self, timeout: float = 8.0) -> Tuple[bool, List[Tuple[int, str]]]:
        t0 = time.monotonic()
        while time.monotonic() - t0 < timeout:
            procs = self.engine_pids()
            if not procs:
                return True, []
            time.sleep(0.35)
        return False, self.engine_pids()

    def _read_build_json(self, zip_bytes: bytes) -> Optional[Dict]:
        try:
            with zipfile.ZipFile(io.BytesIO(zip_bytes), "r") as zf:
                b = json.loads(zf.read("BUILD.json"))
            if isinstance(b.get("commit"), str) and isinstance(b.get("at"), int) and isinstance(b.get("native"), str):
                return b
        except Exception:
            pass
        return None

    def own_engine_build(self) -> Optional[Dict]:
        p = self.sh("pm", "path", PKG).stdout.strip()
        if not p:
            return None
        own_zip = p.splitlines()[0].removeprefix("package:").rsplit("/", 1)[0] + "/lib/arm64/libmfpy_engine.so"
        raw = subprocess.run(self.base + ["exec-out", f"cat {own_zip}"], capture_output=True, timeout=30.0).stdout
        return self._read_build_json(raw)

    def trial_engine_in_use(self) -> Optional[Tuple[str, str]]:
        """Matches EngineUpdate.inUse(): (device_zip_path, commit) if a usable newer zip sits in files/engine/engine.zip."""
        own = self.own_engine_build()
        if own is None:
            return None
        chk = self.sh("run-as", PKG, "test", "-f", "files/engine/engine.zip", "&&", "echo", "YES").stdout
        if "YES" not in chk:
            return None
        raw = subprocess.run(
            self.base + ["exec-out", f"run-as {PKG} cat files/engine/engine.zip"],
            capture_output=True,
            timeout=30.0,
        ).stdout
        upd = self._read_build_json(raw)
        if upd and upd["native"] == own["native"] and upd["at"] > own["at"]:
            return f"/data/user/0/{PKG}/files/engine/engine.zip", upd["commit"]
        return None

    def engine_strikes(self) -> int:
        s = self.sh("run-as", PKG, "cat", "files/engine/strikes").stdout.strip()
        return max(0, int(s)) if s.isdigit() else 0


def compute_reported_clock_ms(my_clock_ms: int) -> int:
    if my_clock_ms <= 1:
        return 1
    if my_clock_ms >= 2500:
        return max(500, my_clock_ms - 2000)
    margin = max(50, min(500, my_clock_ms // 5))
    return max(1, my_clock_ms - margin)


def test_static_contracts() -> Dict:
    details = []
    ok = True

    # Offline manifest check + no vibration + QS tile
    if MERGED_MANIFEST.exists():
        xml = MERGED_MANIFEST.read_text(encoding="utf-8", errors="replace")
        has_internet = "android.permission.INTERNET" in xml
        has_netstate = "android.permission.ACCESS_NETWORK_STATE" in xml
        has_vibrate = "android.permission.VIBRATE" in xml
        has_qs_tile = "OverlayTileService" in xml and "BIND_QUICK_SETTINGS_TILE" in xml
        if has_internet or has_netstate or has_vibrate or not has_qs_tile:
            ok = False
        details.append(f"merged_manifest INTERNET={has_internet} ACCESS_NETWORK_STATE={has_netstate} VIBRATE={has_vibrate} QS_TILE={has_qs_tile}")
    else:
        details.append("merged_manifest missing (build APK first)")
        ok = False

    # Source contract checks matching CHECK.md
    ce_path = CHESS_GUIDE / "overlay-reviewer/app/src/main/java/com/chess/overlay/ChessEngine.kt"
    ce = ce_path.read_text(encoding="utf-8")
    checks = [
        ("A1_stopEngineAsync", "fun stopEngineAsync()" in ce),
        ("A1_kill_before_close", ce.find("AndroidProcess.sendSignal(pid, 9)") < ce.find("inp?.close()")),
        ("A2_async_readUntilToken", "engineScope.async" in ce and "readUntilTokenLocked(" in ce),
        ("A3_bfs_before_kill", ce.find("collectDescendantPids(rootPid)") < ce.find("proc.destroy()")),
        ("A3_kill_tree_skipped_log", "KILL_TREE_SKIPPED" in ce),
        ("A5_retry_clock_adjust", "RETRY_SKIPPED_LOW_CLOCK" in ce and "remainingAfterElapsed" in ce),
        ("A7_post_bestmove_drain", "drainReadyOkLocked(w, r, READY_TIMEOUT_MS)" in ce),
        ("A10_score_mutual_reset", "mateIn = null" in ce and "scoreCp = null" in ce),
        ("E_taskset_affinity_log", "TASKSET_AFFINITY" in ce and "Cpus_allowed_list:" in ce),
    ]
    for name, passed in checks:
        details.append(f"{name}={passed}")
        if not passed:
            ok = False

    sbt_path = CHESS_GUIDE / "overlay-reviewer/app/src/main/java/com/chess/overlay/ScreenBoardTracker.kt"
    sbt = sbt_path.read_text(encoding="utf-8")
    for name, passed in [
        ("A1_tracker_calls_stopAsync", "engine.stopEngineAsync()" in sbt),
        ("A4_repetition_guard", "[repetition to startpos, same game]" in sbt and "NEW_GAME_CLOCK_RESET" in sbt),
        ("A8_newgame_join", "waitForNewGameJob?.join()" in sbt),
        ("A9_no_moves_ge2_gate", "movesSoFar.size >= 2" not in sbt),
        ("B_main_comment", "Must stay off Dispatchers.Main" in sbt),
        ("BUG1558_startpos_clock_guard", "STARTPOS_IGNORED_CLOCKS" in sbt and "STARTPOS_HOLDING_NO_CLOCK" in sbt),
        ("BUG1558_stash_on_new_game", "STASHED_ON_NEW_GAME" in sbt),
        ("BUG1558_arrow_hide_diff4", "ARROW_HIDDEN_DIFF" in sbt and "revDiffs >= 4" in sbt),
        ("BUG1558_reject_bad_arrow", "REJECT_BAD_ARROW" in sbt),
    ]:
        details.append(f"{name}={passed}")
        if not passed:
            ok = False

    fb_path = CHESS_GUIDE / "overlay-reviewer/app/src/main/java/com/chess/overlay/FloatingBubbleView.kt"
    fb = fb_path.read_text(encoding="utf-8")
    mq_path = CHESS_GUIDE / "overlay-reviewer/app/src/main/java/com/chess/overlay/MaiaQnnServer.kt"
    mq = mq_path.read_text(encoding="utf-8")
    pm_path = CHESS_GUIDE / "overlay-reviewer/app/src/main/java/com/chess/overlay/PreferencesManager.kt"
    pm = pm_path.read_text(encoding="utf-8")
    for name, passed in [
        ("UX110_bubble_static_4colors", "enum class BubbleColorState" in fb and "ValueAnimator" not in fb and "ObjectAnimator" not in fb),
        ("UX110_no_vibrator", "Vibrator" not in fb and "VibrationEffect" not in fb),
        ("PKG110_79m_npu_default", "maia3-79m" in mq and "qnn-htp-fp16" in mq and "maia3-79m-split-nopow.graph" in mq and "getBoolean(KEY_AI_CHIP, true)" in pm),
    ]:
        details.append(f"{name}={passed}")
        if not passed:
            ok = False

    cr_path = CHESS_GUIDE / "overlay-reviewer/app/src/main/java/com/chess/overlay/ClockReader.kt"
    cr = cr_path.read_text(encoding="utf-8")
    cr_ok = "LOW_CLOCK_THRESHOLD_MS = 2500L" in cr and "coerceAtLeast(1L)" in cr and "MIN_RETRY_REMAINING_MS = 3000L" in cr
    details.append(f"A6_A5_clock_reader={cr_ok}")
    if not cr_ok:
        ok = False

    # Verify reported clock > 0 for every edge case
    for ms in (0, 1, 100, 500, 1500, 2000, 2400, 2500, 2800, 10000):
        rep = compute_reported_clock_ms(ms)
        if rep <= 0 or (ms >= 500 and rep >= ms):
            ok = False
            details.append(f"FAIL computeReportedClockMs({ms})={rep}")

    return {"name": "static_contracts", "passed": ok, "details": details}


def test_repo_no_binaries() -> Dict:
    out = subprocess.run(
        ["git", "-C", str(REPO), "ls-files"],
        text=True,
        capture_output=True,
        check=True,
    ).stdout.splitlines()
    bad_ext = (".so", ".apk", ".aab", ".jar", ".onnx", ".nnue", ".pt", ".bin", ".pth", ".tflite", ".png", ".jpg", ".jpeg", ".webp", ".graph")
    bad = [f for f in out if f.lower().endswith(bad_ext)]
    return {
        "name": "repo_no_binaries",
        "passed": len(bad) == 0,
        "details": [f"tracked={len(out)}", f"forbidden={bad}"],
    }


def test_phantom_setting(dev: Device) -> Dict:
    g = dev.sh("settings", "get", "global", "settings_enable_monitor_phantom_procs").stdout.strip()
    sync = dev.sh("device_config", "get_sync_disabled_for_tests").stdout.strip()
    maxp = dev.sh("device_config", "get", "activity_manager", "max_phantom_processes").stdout.strip()
    return {
        "name": "phantom_process_setting",
        "passed": g == "false",
        "details": [
            f"settings_enable_monitor_phantom_procs={g}",
            f"device_config_sync_disabled={sync}",
            f"max_phantom_processes={maxp}",
        ],
    }


def run_sandbox_python_script(dev: Device, py_code: str, timeout: float = 180.0) -> subprocess.CompletedProcess:
    # Run small python harness inside run-as com.chess.overlay using bundled CPython libpython?
    # Note: we run via adb shell sh calling run-as com.chess.overlay on native launcher directly.
    return dev.sh("run-as", PKG, "sh", "-c", f"'{py_code}'", timeout=timeout)


def test_engine_low_clock_and_restarts(dev: Device, restarts: int, new_brain: bool = False) -> Tuple[Dict, Dict]:
    """Host-driven interactive stdin/stdout pipes into `run-as com.chess.overlay libstockfish.so`.

    Tests:
    - A6: real Moodfish response time for wtime/btime corresponding to 0:01.5, 0:02.0, 0:02.4, 0:02.5, 0:02.8
    - A3: `restarts` consecutive start+uci+isready+quit/kill cycles checking zero orphan processes
    `new_brain` (1.6): the same with MOODFISH_ALLIE_DIR set as the app sets it, so Allie plays; it must be running.
    """
    tag = "_new_brain" if new_brain else ""
    dev.sh("am", "force-stop", PKG)
    time.sleep(0.5)
    zero_pre, leftover_pre = dev.wait_zero_engine_procs(3.0)
    if not zero_pre:
        raise RuntimeError(f"Engine processes already running before sandbox test: {leftover_pre}")

    apk_path = dev.sh("pm", "path", PKG).stdout.strip().removeprefix("package:")
    pkg_dir = os.path.dirname(apk_path)
    native_dir = f"{pkg_dir}/lib/arm64"
    exe = f"{native_dir}/libstockfish.so"
    own_build = dev.own_engine_build()
    trial = dev.trial_engine_in_use()
    expected_commit = trial[1] if trial else (own_build["commit"] if own_build else None)

    def spawn_engine():
        import queue
        import threading
        home = f"/data/user/0/{PKG}/files/moodfish_home"
        brain = f"MOODFISH_ALLIE_DIR=/data/user/0/{PKG}/files/allie " if new_brain else ""
        upd_env = f"MOODFISH_ENGINE_ZIP={trial[0]} " if trial else ""
        remote_cmd = f"run-as {PKG} sh -c 'HOME={home} XDG_DATA_HOME={home}/data {upd_env}{brain}exec {exe}'"
        p = subprocess.Popen(
            dev.base + ["shell", remote_cmd],
            stdin=subprocess.PIPE,
            stdout=subprocess.PIPE,
            stderr=subprocess.STDOUT,
            text=True,
            errors="replace",
            bufsize=1,
        )
        q: "queue.Queue[Optional[str]]" = queue.Queue()

        def _reader():
            assert p.stdout is not None
            try:
                for line in p.stdout:
                    q.put(line)
            finally:
                q.put(None)

        threading.Thread(target=_reader, daemon=True).start()
        p._line_q = q  # type: ignore[attr-defined]
        return p

    def send(p, cmd: str) -> None:
        assert p.stdin is not None
        p.stdin.write(cmd + "\n")
        p.stdin.flush()

    def read_until(p, token: str, timeout: float) -> Tuple[bool, List[str]]:
        import queue
        q = p._line_q  # type: ignore[attr-defined]
        lines: List[str] = []
        t0 = time.monotonic()
        while time.monotonic() - t0 < timeout:
            rem = max(0.05, min(0.25, timeout - (time.monotonic() - t0)))
            try:
                line = q.get(timeout=rem)
            except queue.Empty:
                if p.poll() is not None:
                    return False, lines
                continue
            if line is None:
                return False, lines
            s = line.strip()
            lines.append(s)
            if s.startswith(token):
                return True, lines
        return False, lines

    def stop_proc(p) -> None:
        try:
            send(p, "quit")
        except Exception:
            pass
        try:
            p.wait(timeout=3.0)
        except Exception:
            p.kill()
            try:
                p.wait(timeout=2.0)
            except Exception:
                pass

    # --- A6: low clock (< 3 s) test ---
    a6_details = [f"engine_commit={expected_commit} trial_engine={trial is not None}"]
    a6_ok = True
    p = spawn_engine()
    try:
        send(p, "uci")
        ok, uci_lines = read_until(p, "uciok", 60.0)
        bline_a6 = next((l for l in uci_lines if l.startswith("info string build ")), "")
        if expected_commit and f"info string build {expected_commit} " not in bline_a6:
            a6_ok = False
            a6_details.append(f"build_mismatch want={expected_commit} got={bline_a6!r}")
        if not ok:
            a6_ok = False
            a6_details.append("uci handshake failed")
        else:
            send(p, "setoption name UCI_LimitStrength value true")
            send(p, "setoption name UCI_Elo value 1500")
            send(p, "setoption name Mode value Persistent")
            send(p, "isready")
            ok, ready_lines = read_until(p, "readyok", 120.0)
            maia_err = [l for l in ready_lines if "Maia model file not found" in l or "stand-in" in l]
            if new_brain:
                names = [line for _, line in dev.engine_pids()]
                allie = sum("liballie_sidecar" in n for n in names)
                maia = sum("libmaia" in n for n in names)
                a6_details.append(f"allie_procs={allie} maia_procs={maia}")
                if allie != 1 or maia:
                    a6_ok = False
            if maia_err:
                a6_ok = False
                a6_details.append(f"maia_cpu_fallback_error={maia_err[0][:140]}")
            if not ok:
                a6_ok = False
                a6_details.append("initial readyok failed")
            else:
                cases = [
                    ("w", 1500, "e2e4 e7e5"),
                    ("w", 2000, "e2e4 e7e5 g1f3 b8c6"),
                    ("w", 2400, "d2d4 d7d5 c2c4 e7e6"),   # White to move, or the short clock goes to the wrong side
                    ("w", 2500, "e2e4 c7c5 g1f3 d7d6"),
                    ("w", 2800, "e2e4 e7e5 f1c4 g8f6"),
                    ("b", 1500, "e2e4"),
                    ("b", 2000, "e2e4 e7e5 g1f3"),
                ]
                for side, real_ms, moves in cases:
                    rep = compute_reported_clock_ms(real_ms)
                    assert rep > 0
                    send(p, f"position startpos moves {moves}")
                    t0 = time.monotonic()
                    if side == "w":
                        send(p, f"go wtime {rep} btime 30000 winc 0 binc 0")
                    else:
                        send(p, f"go wtime 30000 btime {rep} winc 0 binc 0")
                    ok, lines = read_until(p, "bestmove ", 10.0)
                    dt_ms = (time.monotonic() - t0) * 1000.0
                    bm = lines[-1] if lines and lines[-1].startswith("bestmove ") else "NONE"
                    passed_case = ok and bm != "NONE" and dt_ms < 3000.0
                    if not passed_case:
                        a6_ok = False
                    a6_details.append(f"side={side} real={real_ms}ms reported={rep}ms dt={dt_ms:.0f}ms {bm} ok={passed_case}")
                    # Verify post-bestmove readyok drain too
                    send(p, "isready")
                    rok, _ = read_until(p, "readyok", 10.0)
                    if not rok:
                        a6_ok = False
                        a6_details.append(f"drain readyok failed after side={side} real={real_ms}")
    finally:
        stop_proc(p)

    z, rem = dev.wait_zero_engine_procs(5.0)
    a6_details.append(f"zero_leftover={z} rem={len(rem)}")
    if not z:
        a6_ok = False
    a6_res = {"name": f"A6_low_clock_engine{tag}", "passed": a6_ok, "details": a6_details}

    # --- A3: 50x restart stress test (clean uci+readyok+quit, checking zero leftovers after every kill and at end) ---
    r_ok = True
    r_times: List[float] = []
    r_details: List[str] = [f"engine_commit={expected_commit} trial_engine={trial is not None}"]
    for i in range(1, restarts + 1):
        t0 = time.monotonic()
        rp = spawn_engine()
        send(rp, "uci")
        ok1, uci_l = read_until(rp, "uciok", 60.0)
        bline_r = next((l for l in uci_l if l.startswith("info string build ")), "")
        build_ok = (not expected_commit) or (f"info string build {expected_commit} " in bline_r)
        ok2 = False
        if ok1:
            send(rp, "isready")
            ok2, _ = read_until(rp, "readyok", 120.0)
        stop_proc(rp)
        dt = time.monotonic() - t0
        r_times.append(dt)
        if not (ok1 and ok2 and build_ok):
            r_ok = False
            r_details.append(f"iter={i} FAIL uci={ok1} ready={ok2} build={bline_r!r} want={expected_commit} dt={dt:.2f}s")
            break
        if i % 10 == 0 or i == restarts:
            procs = dev.engine_pids()
            print(f"  [restart {i}/{restarts}] dt={dt:.2f}s live_engine_procs={len(procs)}", flush=True)
            if procs:
                r_ok = False
                r_details.append(f"iter={i} LEFTOVER={procs}")
                break

    z, rem = dev.wait_zero_engine_procs(8.0)
    if not z:
        r_ok = False
        r_details.append(f"end LEFTOVER={rem}")
    if r_times:
        r_details.append(f"completed={len(r_times)}/{restarts} min={min(r_times):.2f}s med={sorted(r_times)[len(r_times)//2]:.2f}s max={max(r_times):.2f}s")
    r_res = {"name": f"A3_restart_{restarts}x_no_orphans{tag}", "passed": r_ok, "details": r_details}
    return a6_res, r_res


def evaluate_a2_trial(
    killed_startup: List[int],
    killed_tree_pids: Set[int],
    ok_a2_err: bool,
    chunk_a2: str,
    strikes_before: int,
    own_commit: Optional[str],
    procs_after_ready: List[Tuple[int, str]],
    expected_tree: int,
    zero_after_stop: bool,
    rem_after_stop: List[Tuple[int, str]],
) -> Dict:
    """Exact A2 verdict when a trial engine zip was in use for the killed start."""
    expected_strikes = strikes_before + 1
    after_pids = {pid for pid, _ in procs_after_ready}
    survivors = sorted(killed_tree_pids & after_pids)
    m_tr = re.search(r"ENGINE_UPDATE_TROUBLE what=start strikes=(\d+)", chunk_a2)
    strike_seen = int(m_tr.group(1)) if m_tr else None
    rejected_seen = "ENGINE_UPDATE_REJECTED" in chunk_a2
    reject_ok = rejected_seen == (expected_strikes >= 3)
    trouble_ok = (strike_seen == expected_strikes) and reject_ok

    tail_after_tr = chunk_a2[m_tr.end():] if m_tr else ""
    idx_off = tail_after_tr.find("ENGINE_UPDATE on=false")
    tail_after_off = tail_after_tr[idx_off:] if idx_off >= 0 else ""
    idx_ready = tail_after_off.find("READY Moodfish initialized") if idx_off >= 0 else -1
    own_build_m = re.search(r"info string build (\S+)", tail_after_off[:idx_ready] if idx_ready >= 0 else tail_after_off)
    own_build_ok = (not own_commit) or (own_build_m is not None and own_build_m.group(1) == own_commit)
    own_ready_ok = idx_off >= 0 and idx_ready >= 0 and own_build_ok

    tail_after_ready = tail_after_off[idx_ready:] if idx_ready >= 0 else ""
    m_mv = re.search(r"SHOW_MOVE (\S+) plies=0\b", tail_after_ready)
    move_uci = m_mv.group(1) if m_mv else None
    move_legal = move_uci in STARTPOS_WHITE_MOVES if move_uci else False

    killed_gone = bool(killed_tree_pids) and not survivors
    fallback_tree_ok = len(procs_after_ready) == expected_tree and not survivors
    passed = (
        bool(killed_startup)
        and ok_a2_err
        and killed_gone
        and trouble_ok
        and own_ready_ok
        and move_legal
        and fallback_tree_ok
        and zero_after_stop
    )
    return {
        "name": "A2_kill_during_startup_no_hang",
        "passed": passed,
        "details": [
            f"trial_engine_fallback=True",
            f"killed_startup_pid={killed_startup}",
            f"killed_tree_pids={sorted(killed_tree_pids)}",
            f"killed_survivors={survivors}",
            f"error_logged={ok_a2_err}",
            f"strike_expected={expected_strikes} strike_seen={strike_seen} rejected_seen={rejected_seen} reject_ok={reject_ok}",
            f"own_ready={idx_ready >= 0} own_build={own_build_m.group(1) if own_build_m else None} want_own={own_commit}",
            f"own_move={move_uci} move_legal={move_legal}",
            f"fallback_procs={len(procs_after_ready)} expected_tree={expected_tree}",
            f"zero_after_stop={zero_after_stop} leftover_after_stop={len(rem_after_stop)}",
        ],
    }


def start_move(log: str) -> bool:
    """Was a move shown for the starting position (plies=0)? That was the fault fixed in 1.1.0: a look at the start position in mid-game brought a
    first move, then always c2c4. The new brain has other first moves too, and c2c4 later in a game (plies=6) is only a move."""
    return re.search(r"SHOW_MOVE \S+ plies=0\b", log) is not None


def test_app_flow(dev: Device) -> List[Dict]:
    results: List[Dict] = []

    # Clean start
    dev.sh("am", "force-stop", PKG)
    dev.clear_log()
    dev.open_url(f"{BASE_URL}?tc=10+0&ts={int(time.time())}", 2.2)

    # Start overlay (Level 6 / 1500)
    ts_start = dev.now_logcat_ts()
    dev.start_overlay(level_label=None, wait_ready=True, reopen_firefox=True)
    time.sleep(1.5)

    # --- A8: ucinewgame + readyok before first go (White) ---
    ok_ng, log_ng = dev.wait_for_log("SHOW_MOVE", 0, MAX_WAIT_PER_TEST_S)
    ng_lines = log_ng.splitlines()
    idx_ucn = next((i for i, l in enumerate(ng_lines) if ">>> ucinewgame" in l), -1)
    idx_go = next((i for i, l in enumerate(ng_lines) if ">>> go " in l), -1)
    idx_rok = next((i for i, l in enumerate(ng_lines) if i > idx_ucn and "<<< readyok" in l), -1) if idx_ucn >= 0 else -1
    a8_ok = ok_ng and idx_ucn >= 0 and idx_rok > idx_ucn and (idx_go == -1 or idx_go > idx_rok)
    npu_ok = ("AI_CHIP_INIT OK model=maia3-79m" in log_ng) and ("dev=qnn-htp-fp16" in log_ng)
    brain = dev.new_brain_on()
    if brain:   # 1.6: Allie plays on the processor, so the AI chip is not started; the engine must have been told so
        npu_ok = "AI_CHIP_INIT" not in log_ng and "setoption name Brain value Allie" in log_ng
    no_standin = ("Maia model file not found" not in log_ng) and ("playing with the stand-in" not in log_ng)
    a8_ok = a8_ok and npu_ok and no_standin
    results.append({
        "name": "A8_ucinewgame_before_first_go",
        "passed": a8_ok,
        "details": [f"ok_ng={ok_ng} idx_ucn={idx_ucn} idx_rok={idx_rok} idx_go={idx_go} npu_ok={npu_ok} no_standin={no_standin} new_brain={brain}"],
    })

    # --- A7: board change mid-search sends stop only while go in flight, discards, drains readyok ---
    l0 = len(dev.read_log())
    dev.play("g1f3", 0.9)
    dev.play("g8f6", 0.4)
    # Interrupt Moodfish quickly on ply 3 by playing f3g1 while it is thinking (or after move arrives)
    ok_go, _ = dev.wait_for_log(">>> go ", l0, 15.0)
    dev.play("f3g1", 0.8)
    # Wait for opponent move & A4 repetition back to startpos: 1. Nf3 Nf6 2. Ng1 Ng8
    l_rep = len(dev.read_log())
    dev.play("f6g8", 2.0)
    ok_rep, chunk_rep = dev.wait_for_log("SHOW_MOVE", l_rep, MAX_WAIT_PER_TEST_S)
    full_after_a4 = dev.read_log()
    ng_count_lines = [l for l in full_after_a4.splitlines() if "NEW_GAME count=" in l]
    ucn_lines = [l for l in full_after_a4.splitlines() if ">>> ucinewgame" in l]
    rep_tag = "[repetition to startpos, same game]" in full_after_a4
    pos4_ok = "position startpos moves g1f3 g8f6 f3g1 f6g8" in full_after_a4
    a4_ok = ok_rep and len(ng_count_lines) == 1 and len(ucn_lines) == 1 and rep_tag and pos4_ok
    results.append({
        "name": "A4_repetition_startpos_same_game",
        "passed": a4_ok,
        "details": [
            f"ok_rep={ok_rep}",
            f"new_game_count={len(ng_count_lines)}",
            f"ucinewgame_count={len(ucn_lines)}",
            f"rep_tag={rep_tag}",
            f"pos4_ok={pos4_ok}",
        ],
    })

    # Verify strict stop/readyok invariants across full log so far
    in_go = False
    stray_stops = 0
    stop_count = 0
    missing_drain = 0
    discard_count = 0
    all_lines = full_after_a4.splitlines()
    for i, line in enumerate(all_lines):
        if ">>> go " in line:
            in_go = True
        elif ">>> stop" in line:
            stop_count += 1
            if not in_go:
                stray_stops += 1
        elif "<<< bestmove " in line:
            in_go = False
            # Scan forward until the next >>> position / >>> go (in v3.5 clock games, isready->readyok is deferred
            # until right before the next position/go so opponent-turn preparing is not cancelled right after bestmove).
            # A trailing bestmove with no subsequent position/go yet is still pending its next turn's drain.
            saw_isready = False
            saw_readyok = False
            saw_next_pos = False
            for w in all_lines[i + 1 :]:
                if ">>> isready" in w:
                    saw_isready = True
                elif saw_isready and "<<< readyok" in w:
                    saw_readyok = True
                    break
                elif ">>> position " in w or ">>> go " in w:
                    saw_next_pos = True
                    break
            if saw_next_pos and not (saw_isready and saw_readyok):
                missing_drain += 1
        elif "DISCARD_STOPPED_BESTMOVE" in line:
            discard_count += 1
    results.append({
        "name": "A7_stop_in_flight_and_readyok_drain",
        "passed": stray_stops == 0 and missing_drain == 0,
        "details": [
            f"stop_count={stop_count}",
            f"stray_stops={stray_stops}",
            f"discard_count={discard_count}",
            f"missing_drain={missing_drain}",
        ],
    })

    # --- A4b: Clock reset after ply 3 SHOULD trigger NEW_GAME ---
    dev.reset_to_mid_then_url(f"{BASE_URL}?tc=10+0&ts={int(time.time() * 1000)}_a4b", 2.0)
    l_cr = len(dev.read_log())
    dev.play("g1f3", 0.9)
    dev.play("g8f6", 0.5)
    # Wait on White's turn so my clock (not just opp's) drops > 4 s below 10:00
    time.sleep(4.6)
    dev.play("f3g1", 0.8)
    dev.open_url(f"{BASE_URL}?tc=10+0&ts={int(time.time() * 1000)}_a4b_reset", 2.0)
    ok_cr, chunk_cr = dev.wait_for_log("NEW_GAME_CLOCK_RESET", l_cr, 15.0)
    reset_tag = "NEW_GAME_CLOCK_RESET" in chunk_cr
    if not (ok_cr and reset_tag):
        (ROOT / "verification/a4b_fail.log").write_text(without_moves(dev.read_log()), encoding="utf-8", errors="replace")
    results.append({
        "name": "A4b_clock_reset_triggers_new_game",
        "passed": ok_cr and reset_tag,
        "details": [f"ok_cr={ok_cr}", f"reset_tag={reset_tag}"],
    })

    # --- A6b: On-device OCR with low clocks (0:01.5, 0:02.0, 0:02.8) ---
    a6b_ok = True
    a6b_details = []
    for clk in ("0:01.5", "0:02.0", "0:02.8"):
        dev.reset_to_mid()
        l_lk = len(dev.read_log())
        dev.open_url(f"{BASE_URL}?tc=10+0&my={clk}&opp=0:30.0&ts={int(time.time() * 1000)}_{clk}", 1.2)
        # Give up to 25 s for NEW_GAME + OCR + go wtime (no negative lookback into prior tests)
        ok_go, chunk_go = dev.wait_for_log(">>> go wtime ", l_lk, 25.0)
        matches = re.findall(r">>> go wtime (\d+) btime (\d+)", chunk_go)
        if not ok_go or not matches:
            a6b_ok = False
            a6b_details.append(f"clk={clk} MISS go wtime (chunk_tail={chunk_go[-160:]!r})")
            continue
        wtime = int(matches[-1][0])
        t_go = time.monotonic()
        ok_mv, chunk_mv = dev.wait_for_log("SHOW_MOVE", l_lk, 15.0)
        m_mv = re.findall(r"SHOW_MOVE (\S+)", chunk_mv)
        dt = time.monotonic() - t_go
        ok_clk = wtime > 0 and ok_mv and dt < 3.0
        if not ok_clk:
            a6b_ok = False
        a6b_details.append(f"clk={clk} wtime={wtime} move={m_mv[-1] if m_mv else 'NONE'} wait_after_go={dt:.2f}s ok={ok_clk}")
    results.append({"name": "A6b_app_ocr_low_clock", "passed": a6b_ok, "details": a6b_details})

    # --- A3b: kill -9 launcher mid-search in REAL app -> BFS kills orphans + recovers to 1 tree (4 PIDs, 0 T/Z) ---
    dev.reset_to_mid_then_url(f"{BASE_URL}?tc=none&ts={int(time.time() * 1000)}_k9", 2.0)
    dev.play("e2e4", 0.9)
    # Pause launcher right before opp move so `go movetime 3000` is deterministically in flight
    l_k9 = len(dev.read_log())
    pids_before = dev.launcher_pids()
    if pids_before:
        dev.sh("run-as", PKG, "kill", "-STOP", str(pids_before[0]))
    dev.play("e7e5", 0.25)
    ok_go, _ = dev.wait_for_log(">>> go movetime 3000", l_k9, 15.0)
    if pids_before:
        dev.sh("run-as", PKG, "kill", "-9", str(pids_before[0]))
    ok_rec, chunk_rec = dev.wait_for_log("SHOW_MOVE", l_k9, MAX_WAIT_PER_TEST_S)
    time.sleep(1.0)
    procs_after = dev.engine_pids()
    kill_orphan_logged = "KILL_ORPHAN_CHILD" in chunk_rec
    retry_logged = "RESTART_RETRY" in chunk_rec
    # Note: external kill -9 immediately reparents children to init before destroyProcessTreeLocked() runs,
    # so children exit on pipe EOF rather than via KILL_ORPHAN_CHILD. A1b (SIGSTOP) separately asserts KILL_ORPHAN_CHILD.
    expected_tree = dev.expected_tree_size()
    a3b_ok = ok_go and bool(pids_before) and ok_rec and retry_logged and len(procs_after) == expected_tree
    results.append({
        "name": "A3b_app_kill9_launcher_midsearch",
        "passed": a3b_ok,
        "details": [
            f"ok_go={ok_go}",
            f"killed_pid={pids_before}",
            f"ok_rec={ok_rec}",
            f"kill_orphan_logged={kill_orphan_logged}",
            f"retry_logged={retry_logged}",
            f"engine_procs_after={len(procs_after)}",
            f"expected_tree={expected_tree}",
        ],
    })

    # --- A1b: SIGSTOP launcher mid-search (untimed, 30 s watchdog fires, SIGKILLs root + children, restarts, returns move) ---
    l_ss = len(dev.read_log())
    dev.play("d2d4", 0.9)
    pids_ss = dev.launcher_pids()
    if pids_ss:
        dev.sh("run-as", PKG, "kill", "-STOP", str(pids_ss[0]))
    dev.play("d7d5", 0.25)
    ok_go_ss, _ = dev.wait_for_log(">>> go movetime 3000", l_ss, 15.0)
    ok_ss_rec, chunk_ss = dev.wait_for_log("SHOW_MOVE", l_ss, MAX_WAIT_PER_TEST_S)
    timed_out = "TIMEOUT/EOF" in chunk_ss
    kill_orphan_ss = "KILL_ORPHAN_CHILD" in chunk_ss
    kill_root_ss = "KILL_ROOT_SIGKILL" in chunk_ss
    time.sleep(0.8)
    procs_ss_after = dev.engine_pids()
    a1b_ok = ok_go_ss and bool(pids_ss) and timed_out and kill_orphan_ss and ok_ss_rec and len(procs_ss_after) == expected_tree
    results.append({
        "name": "A1b_app_sigstop_launcher_watchdog",
        "passed": a1b_ok,
        "details": [
            f"ok_go={ok_go_ss}",
            f"stopped_pid={pids_ss}",
            f"timed_out={timed_out}",
            f"kill_root_sigkill={kill_root_ss}",
            f"kill_orphan_logged={kill_orphan_ss}",
            f"ok_rec={ok_ss_rec}",
            f"engine_procs_after={len(procs_ss_after)}",
            f"expected_tree={expected_tree}",
        ],
    })

    # --- A1a: Stop overlay mid-search (non-blocking, no ANR, zero leftover processes incl. T/Z) ---
    l_st = len(dev.read_log())
    dev.play("c2c4", 0.9)
    pids_st = dev.launcher_pids()
    if pids_st:
        dev.sh("run-as", PKG, "kill", "-STOP", str(pids_st[0]))
    dev.play("c7c5", 0.25)
    dev.wait_for_log(">>> go movetime 3000", l_st, 15.0)
    stop_dt = dev.stop_overlay()
    zero_after_stop, rem_stop = dev.wait_zero_engine_procs(8.0)
    lc = dev.logcat_since(ts_start)
    anr_hits = [l for l in lc.splitlines() if "ANR in com.chess.overlay" in l]
    a1a_ok = stop_dt < 4.0 and zero_after_stop and not anr_hits
    results.append({
        "name": "A1a_stop_overlay_midsearch_no_anr",
        "passed": a1a_ok,
        "details": [
            f"stop_call_s={stop_dt:.2f}",
            f"zero_procs={zero_after_stop}",
            f"leftover={len(rem_stop)}",
            f"anr_count={len(anr_hits)}",
        ],
    })

    # --- A2: Kill launcher during startup (initial isready -> readyok) -> immediate EOF error, zero leftovers ---
    # When a trial engine zip is in use, ChessEngine.startFailedLocked() logs ENGINE_UPDATE_TROUBLE and immediately
    # starts the app's own engine instead: verify every PID of the killed start is gone, the strike count is exact,
    # the app's own engine reaches READY and plays a legal move, and closing the overlay leaves 0 engine processes.
    dev.clear_log()
    strikes_before_a2 = dev.engine_strikes()
    own_build_a2 = dev.own_engine_build()
    own_commit_a2 = own_build_a2["commit"] if own_build_a2 else None
    dev.open_url(f"{BASE_URL}?tc=10+0&ts={int(time.time() * 1000)}_a2", 1.5)
    dev.start_overlay(wait_ready=False, reopen_firefox=False)
    t0 = time.monotonic()
    killed_startup = []
    killed_tree_pids: Set[int] = set()
    while time.monotonic() - t0 < 15.0:
        tree_now = dev.engine_pids()
        pids = dev.launcher_pids()
        log_now = dev.read_log()
        if pids and ">>> isready" in log_now and "READY Moodfish" not in log_now:
            killed_tree_pids = {pid for pid, _ in tree_now} | set(pids)
            dev.sh("run-as", PKG, "kill", "-9", str(pids[0]))
            killed_startup = pids
            break
        time.sleep(0.08)
    ok_a2_err, chunk_a2 = dev.wait_for_log("ERROR Moodfish", 0, 20.0)
    trial_in_a2 = bool(re.search(r"ENGINE_UPDATE on=true commit=", chunk_a2))
    if trial_in_a2:
        ok_a2_ready, chunk_a2 = dev.wait_for_log("READY Moodfish initialized", 0, 120.0)
        procs_after_ready = dev.engine_pids()
        if ok_a2_ready:
            dev.sh("am", "start", "-n", "org.mozilla.firefox/.App")
            _, chunk_a2 = dev.wait_for_log("SHOW_MOVE ", 0, 25.0)
        zero_after_stop, rem_after_stop = False, []
        dev.stop_overlay()
        zero_after_stop, rem_after_stop = dev.wait_zero_engine_procs(8.0)
        results.append(evaluate_a2_trial(
            killed_startup=killed_startup,
            killed_tree_pids=killed_tree_pids,
            ok_a2_err=ok_a2_err,
            chunk_a2=chunk_a2,
            strikes_before=strikes_before_a2,
            own_commit=own_commit_a2,
            procs_after_ready=procs_after_ready,
            expected_tree=expected_tree,
            zero_after_stop=zero_after_stop,
            rem_after_stop=rem_after_stop,
        ))
    else:
        # 2.0 tries the engine again when a start fails (LAST-APP.md section 4), so it comes up; 1.6 stayed down.
        ok_a2_ready, _ = dev.wait_for_log("READY Moodfish initialized", 0, 60.0)
        dev.stop_overlay()
        zero_a2, rem_a2 = dev.wait_zero_engine_procs(8.0)
        results.append({
            "name": "A2_kill_during_startup_no_hang",
            "passed": bool(killed_startup) and ok_a2_err and ok_a2_ready and zero_a2,
            "details": [
                f"killed_startup_pid={killed_startup}",
                f"error_logged={ok_a2_err}",
                f"started_again={ok_a2_ready}",
                f"zero_procs_after_stop={zero_a2}",
                f"leftover={len(rem_a2)}",
            ],
        })

    # --- A2b: SIGSTOP launcher before NEW_GAME -> newGame() 30 s timeout MUST kill tree and restart ---
    dev.clear_log()
    dev.open_url(f"{BASE_URL}?mid=1&ts={int(time.time() * 1000)}_a2bm", 1.2)
    dev.start_overlay(wait_ready=True, reopen_firefox=True)
    l_a2b = len(dev.read_log())
    pids_a2b = dev.launcher_pids()
    if pids_a2b:
        dev.sh("run-as", PKG, "kill", "-STOP", str(pids_a2b[0]))
    dev.open_url(f"{BASE_URL}?tc=10+0&my=0:12.0&opp=0:30.0&ts={int(time.time() * 1000)}_a2b", 1.0)
    ok_a2b, chunk_a2b = dev.wait_for_log("SHOW_MOVE", l_a2b, 75.0)
    ng_to = bool(re.search(r"ENGINE_ENDED what=hung [^\n]*at=newgame", chunk_a2b))
    ng_kill_root = "KILL_ROOT_SIGKILL" in chunk_a2b
    ng_launch = "LAUNCH " in chunk_a2b
    dev.stop_overlay()
    dev.wait_zero_engine_procs(6.0)
    results.append({
        "name": "A2b_newgame_timeout_kills_and_restarts",
        "passed": ok_a2b and ng_to and ng_kill_root and ng_launch,
        "details": [f"ok_show={ok_a2b}", f"ng_timeout={ng_to}", f"kill_root={ng_kill_root}", f"relaunched={ng_launch}"],
    })

    # --- A5: Retry clock adjustment on real app (my=0:12.0, after e2e4 -> SIGSTOP -> e7e5 -> kill -9 -> RETRY_CLOCK_ADJUSTED) ---
    dev.clear_log()
    dev.open_url(f"{BASE_URL}?tc=10+0&my=0:12.0&opp=0:30.0&ts={int(time.time() * 1000)}_a5", 1.5)
    dev.start_overlay(wait_ready=True, reopen_firefox=True)
    dev.wait_for_log("SHOW_MOVE", 0, 20.0)
    dev.play("e2e4", 0.9)
    l_a5 = len(dev.read_log())
    pids_a5 = dev.launcher_pids()
    if pids_a5:
        dev.sh("run-as", PKG, "kill", "-STOP", str(pids_a5[0]))
    dev.play("e7e5", 0.25)
    ok_g5, _ = dev.wait_for_any_log((">>> isready", ">>> go wtime "), l_a5, 20.0)
    if ok_g5 and pids_a5:
        time.sleep(1.5)
        dev.sh("run-as", PKG, "kill", "-9", str(pids_a5[0]))
    ok_adj, chunk_adj = dev.wait_for_log("RETRY_CLOCK_ADJUSTED", l_a5, 30.0)
    m_adj = re.search(r"RETRY_CLOCK_ADJUSTED elapsed=(\d+)ms newActual=(\d+)ms newReported=(\d+)ms", chunk_adj)
    dev.stop_overlay()
    dev.wait_zero_engine_procs(6.0)
    results.append({
        "name": "A5_retry_clock_adjusted",
        "passed": ok_g5 and ok_adj and m_adj is not None,
        "details": [f"ok_go={ok_g5}", f"ok_adj={ok_adj}", m_adj.group(0) if m_adj else "no RETRY_CLOCK_ADJUSTED"],
    })

    # --- A5b: Skip retry when < 3 s left (my=0:04.0, after e2e4 -> SIGSTOP -> e7e5 -> sleep 1.5 s -> kill -9 -> RETRY_SKIPPED_LOW_CLOCK) ---
    dev.clear_log()
    dev.open_url(f"{BASE_URL}?tc=10+0&my=0:04.0&opp=0:30.0&ts={int(time.time() * 1000)}_a5b", 1.5)
    dev.start_overlay(wait_ready=True, reopen_firefox=True)
    dev.wait_for_log("SHOW_MOVE", 0, 20.0)
    dev.play("e2e4", 0.9)
    l_a5b = len(dev.read_log())
    pids_a5b = dev.launcher_pids()
    if pids_a5b:
        dev.sh("run-as", PKG, "kill", "-STOP", str(pids_a5b[0]))
    dev.play("e7e5", 0.25)
    ok_g5b, _ = dev.wait_for_any_log((">>> isready", ">>> go wtime "), l_a5b, 20.0)
    if ok_g5b and pids_a5b:
        time.sleep(1.5)
        dev.sh("run-as", PKG, "kill", "-9", str(pids_a5b[0]))
    ok_skip, chunk_skip = dev.wait_for_log("RETRY_SKIPPED_LOW_CLOCK", l_a5b, 20.0)
    dev.stop_overlay()
    dev.wait_zero_engine_procs(6.0)
    results.append({
        "name": "A5b_retry_skipped_low_clock",
        "passed": ok_g5b and ok_skip,
        "details": [f"ok_go={ok_g5b}", f"ok_skip={ok_skip}"],
    })

    # --- Mid-game startpos guards (1 s, 6 s with clocks still running) + real new game ---
    dev.clear_log()
    dev.open_url(f"{BASE_URL}?tc=10+0&ts={int(time.time() * 1000)}_mg0", 1.8)
    dev.start_overlay(wait_ready=True, reopen_firefox=True)
    ok_mg0, _ = dev.wait_for_log("SHOW_MOVE", 0, 25.0)
    dev.play("e2e4", 0.7)
    dev.play("e7e5", 0.4)
    dev.wait_for_log("plies=2", 0, 20.0)
    dev.play("g1f3", 0.7)
    dev.play("b8c6", 0.4)
    ok_p4, _ = dev.wait_for_log("plies=4", 0, 20.0)

    # 1 s startpos blip with running clocks (9:40 / 9:35)
    l_1s = len(dev.read_log())
    dev.open_url(f"{BASE_URL}?tc=10+0&my=9:40.0&opp=9:35.0&ts={int(time.time() * 1000)}_mg1s", 1.0)
    dev.open_url(f"{BASE_URL}?tc=10+0&my=9:40.0&opp=9:35.0&moves=e2e4,e7e5,g1f3,b8c6&ts={int(time.time() * 1000)}_mg1sb", 2.0)
    dev.play("d2d3", 0.8)
    res_6 = dev.play_opp_until_go("d7d6", "e2e4 e7e5 g1f3 b8c6 d2d3 d7d6", l_1s)
    ok_p6 = res_6["kept"]
    # Setup for the next step, not a verdict: it needs an arrow on screen to be hidden.
    _, chunk_1s = dev.wait_for_log("plies=6 clock=", l_1s, 120.0)
    mg1s_ok = ok_mg0 and ok_p4 and ok_p6 and ("NEW_GAME count=" not in chunk_1s) and not start_move(chunk_1s)
    results.append({
        "name": "MG_startpos_1s_running_clocks_kept",
        "passed": mg1s_ok,
        "details": [
            f"ok_p4={ok_p4}",
            f"ok_p6={ok_p6} move_opp={res_6['move_opp']} position_go={res_6['position_go']} missed_tap={res_6['missed_tap']}",
            f"no_new_game={'NEW_GAME count=' not in chunk_1s}",
            f"no_start_move={not start_move(chunk_1s)}",
        ],
    })

    # 6 s startpos with running clocks (9:30 / 9:25)
    l_6s = len(dev.read_log())
    dev.open_url(f"{BASE_URL}?tc=10+0&my=9:30.0&opp=9:25.0&ts={int(time.time() * 1000)}_mg6s", 6.2)
    dev.open_url(f"{BASE_URL}?tc=10+0&my=9:30.0&opp=9:25.0&moves=e2e4,e7e5,g1f3,b8c6,d2d3,d7d6&ts={int(time.time() * 1000)}_mg6sb", 2.0)
    dev.play("b1c3", 0.8)
    res_8 = dev.play_opp_until_go("f8e7", "e2e4 e7e5 g1f3 b8c6 d2d3 d7d6 b1c3 f8e7", l_6s)
    ok_p8 = res_8["kept"]
    # Setup for the next step, not a verdict: this arrow must not land in the new game's log.
    _, chunk_6s = dev.wait_for_log("plies=8 clock=", l_6s, 120.0)
    saw_ignored = "STARTPOS_IGNORED_CLOCKS" in chunk_6s
    saw_hidden = ("ARROW_HIDDEN_DIFF" in chunk_6s) or ("ARROW_HIDDEN_STARTPOS_MIDGAME" in chunk_6s)
    mg6s_ok = ok_p6 and ok_p8 and saw_ignored and saw_hidden and ("NEW_GAME count=" not in chunk_6s) and not start_move(chunk_6s)
    results.append({
        "name": "MG_startpos_6s_running_clocks_kept",
        "passed": mg6s_ok,
        "details": [
            f"ok_p8={ok_p8} move_opp={res_8['move_opp']} position_go={res_8['position_go']} missed_tap={res_8['missed_tap']}",
            f"saw_ignored={saw_ignored}",
            f"saw_arrow_hidden={saw_hidden}",
            f"no_new_game={'NEW_GAME count=' not in chunk_6s}",
            f"no_start_move={not start_move(chunk_6s)}",
        ],
    })

    # Real new game (clocks back at full starting time 10:00 / 10:00)
    l_real = len(dev.read_log())
    dev.open_url(f"{BASE_URL}?tc=10+0&ts={int(time.time() * 1000)}_mgreal", 2.0)
    ok_rng, chunk_real = dev.wait_for_log("SHOW_MOVE", l_real, 20.0)
    saw_reset = "NEW_GAME_CLOCK_RESET" in chunk_real
    saw_stash = "STASHED_ON_NEW_GAME" in chunk_real
    saw_ply0 = bool(re.search(r"SHOW_MOVE \S+ plies=0", chunk_real))
    mgreal_ok = ok_rng and saw_reset and saw_stash and saw_ply0
    results.append({
        "name": "MG_real_new_game_starts_normally",
        "passed": mgreal_ok,
        "details": [
            f"ok_show={ok_rng}",
            f"saw_clock_reset={saw_reset}",
            f"saw_stashed={saw_stash}",
            f"saw_ply0={saw_ply0}",
        ],
    })

    # --- No game is stored: after all these games none of the old files is in the app's folder ---
    left = old_files_left(dev.command)
    results.append({"name": "NOFILES_no_moves_or_games_stored", "passed": not left, "details": [f"files_left={left}"]})

    dev.stop_overlay()
    dev.wait_zero_engine_procs(6.0)

    return results


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--serial", default="192.168.0.70:45559")
    ap.add_argument("--restarts", type=int, default=50)
    ap.add_argument("--board-top", type=int, default=None)
    ap.add_argument("--sq", type=float, default=None)
    ap.add_argument("--skip-device", action="store_true")
    ap.add_argument("--out", default=str(ROOT / "verification/check_suite_results.json"))
    args = ap.parse_args()

    all_results: List[Dict] = []
    err: Optional[str] = None
    dev: Optional[Device] = None
    try:
        all_results.append(test_static_contracts())
        all_results.append(test_repo_no_binaries())

        if not args.skip_device:
            adb = find_adb()
            dev = Device(adb, args.serial)
            dev.calibrate_board_geometry(board_top_override=args.board_top, sq_override=args.sq)
            all_results.append(test_phantom_setting(dev))
            a6_res, r_res = test_engine_low_clock_and_restarts(dev, args.restarts)
            all_results.append(a6_res)
            all_results.append(r_res)
            if dev.new_brain_installed():
                all_results.extend(test_engine_low_clock_and_restarts(dev, min(args.restarts, 20), new_brain=True))
            all_results.extend(test_app_flow(dev))
    except Exception as exc:
        err = f"{type(exc).__name__}: {exc}"
    finally:
        if dev:
            try:
                dev.events.debug_off_at_the_end()
            except Exception as exc:
                err = err or f"the debug mode may still be on: {type(exc).__name__}: {exc}"
        passed_all = (err is None) and bool(all_results) and all(r["passed"] for r in all_results)
        payload = {
            "serial": args.serial if not args.skip_device else None,
            "timestamp": time.strftime("%Y-%m-%dT%H:%M:%S%z"),
            "error": err,
            "passed_all": passed_all,
            "results": all_results,
        }
        Path(args.out).write_text(json.dumps(without_moves(payload), indent=2), encoding="utf-8")

        print("\n=== CHECK SUITE SUMMARY ===", flush=True)
        for r in all_results:
            status = "PASS" if r["passed"] else "FAIL"
            print(f"[{status}] {r['name']}", flush=True)
            for d in r["details"]:
                print(f"       {d}", flush=True)
        if err:
            print(f"[ERROR] {err}", flush=True)
        print(f"OVERALL: {'PASS' if passed_all else 'FAIL'} (saved to {args.out})", flush=True)
    return 0 if passed_all else 1


if __name__ == "__main__":
    sys.exit(main())
