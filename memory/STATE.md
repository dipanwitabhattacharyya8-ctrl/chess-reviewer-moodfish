# STATE.md — Moodfish / Chess Reviewer (One-Page Status)

Updated: 2026-12-20 (after Job 5 completion). Test phone: OnePlus 13 (`CPH2649`, `SM8750`, Android 17 / SDK 37, wireless adb `192.168.0.70:45559`).

## Done
- **Job 1 (`REPORT.md`):** Verified review claims A1–A7, suspects S1–S4, new bugs N1–N15 on `Harshvdev/chess-guide` `v1.0` (`82ce863`). Second-checked by `REVIEW.md`.
- **Job 2 (`FEASIBILITY.md`):** Verdict *works with changes*, route (a) bundled native ARM64 (`android-engine-v3.3`).
- **Job 3 (`MOODFISH-SWAP.md`, `SWAP.diff`, pushed `3f2cc6d`):** Swapped `overlay-reviewer/` to Moodfish v3.3 (Hint mode only, 11 levels + Custom + Full power + Calm/Persistent, ML Kit clock/result OCR + Game Log, offline only, 16 KB aligned, A5 allocs = `0 GC / 0 LOS`). Two 30-min unplugged heat runs: CPU unpinned `+2.6 °C / -4%`, CPU pinned `3f` `+2.2 °C / -4%` (pinning kept OFF: `levels_pinned.json` had 1 late move `2612 ms`).
- **Job 4 (`NPU.md`, `repo-v3.3` branch `npu-maia`, pushed `abdfda6`):**
  - Hexagon NPU (`qnn-htp-fp32` / `fp16`) **FAILED** 500-pos gate (`498/500` orig, `497/500` no-`Einsum`) due to forced FP16 math (`45–46 MB` context) and ran `86–103 ms` vs `36–39 ms` CPU.
  - Adreno GPU (`qnn-gpu`, FP32, `maia3-23m-noeinsum.graph`) **PASSED** (`500/500`, `max_diff=9e-06` vs stock ORT 1.32.0 CPU, `9.58 ms` median, `4.1×` faster than CPU). Wired behind `"AI chip"` switch (**OFF by default**, `AF_UNIX` JNI server + 7.3 KB shim, zero `INTERNET`).
  - `levels_gpu.json`: 8/8 human levels `0 late`, `engine mode` `1 late` (`2619 ms`).
  - 30-min GPU heat run: `25.9 -> 28.3 °C` (`+2.4 °C`), `62% -> 58%` (`-4%`), skin `27.288 -> 31.184 °C`. Recommendation: keep `"AI chip"` OFF by default.
- **Job 5 (`CHECK.md` High & Medium fixes + `verification/run_check_suite.py`):**
  - Fixed A1–A10, B comment, E affinity logging in `ChessEngine.kt`, `ClockReader.kt`, `ScreenBoardTracker.kt`.
  - Fixed two extra real bugs found by the new suite: (1) Android `Process.destroyForcibly()` delivered only `SIGTERM` (`0x4000`) to a `SIGSTOP`ped launcher, so `ChessEngine.kt` now calls `AndroidProcess.sendSignal(rootPid, 9)` directly (`KILL_ROOT_SIGKILL`); (2) `newGame()` now calls `destroyProcessTreeLocked()` before restarting on timeout/error.
  - Updated `MOODFISH-SWAP.md` (corrected overstated `Fixed` claims for `A7`, `N13`, `M4`, `M5`, aligned ply-1 flag `A9`, dropped `set_sync_disabled_for_tests`, added HyperOS 3 / ColorOS notes and full undo commands, documented `gradle-wrapper.jar` gitignore).
  - Undid legacy `device_config` flags on OnePlus 13 (`set_sync_disabled_for_tests none`, deleted `max_phantom_processes`); kept `settings_enable_monitor_phantom_procs=false`.
  - `verification/run_check_suite.py --restarts 50`: **`17/17 PASS` (`OVERALL: PASS`)**, incl. `50/50` restarts (`2.66–2.85 s`, `0` leftovers), `A1b` `SIGSTOP` watchdog (`kill_root_sigkill=True`, `kill_orphan_logged=True`, `engine_procs_after=4`), `A1a` stop mid-search (`0` leftovers, `0` ANR), `A2`/`A2b`, `A4`/`A4b`, `A5`/`A5b`, `A6`/`A6b` (`0:01.5→wtime 1200`), `A7` (`stop_count=1`, `discard_count=1`, `missing_drain=0`), `A8`, `static_contracts`, `repo_no_binaries`.
  - `SWAP.diff` regenerated (`13,731` lines, `684,207` bytes, zero binary patches, includes `MaiaQnnServer.kt`).
- **Startup rules & memory:** `AGENTS.md` (auto-loaded at workspace root) and `memory/` (`RULES.md`, `DECISIONS.md`, `jobs/`, `reports/{HARDWARE-PLAN,SILICON-MAP,CHECK}.md`).

## Running
- Nothing pending; session cleanup restores `screen_off_timeout` (`1800000` ms), removes `/sdcard/ui.xml` and `adb reverse tcp:8765`, and stops the port-8765 HTTP server.
- Phone battery was `57%` unplugged; user was reminded all 3 heat runs finished and they can plug the OnePlus 13 back in.

## Next (in owner order)
1. **Manual reboot check (OnePlus 13):** Reboot phone when convenient and run `adb shell settings get global settings_enable_monitor_phantom_procs` to confirm it persists as `false` without `device_config`.
2. **Job 5b (Xiaomi 17, `SM8850`, HyperOS 3):** Manual toggles (Install via USB, USB debugging Security settings, Battery "No restrictions", Autostart), phantom-process killer check across reboot, `levels_game.py` + `run_check_suite.py` + real game test.
3. **Job 6 (Efficiency, `HARDWARE-PLAN.md` / `SILICON-MAP.md`):** Target 100× less screen-reading energy with zero change to Moodfish play; charge-counter energy with alternating repeats and overlay-off control on both phones.

## Open Questions
- Reboot persistence of `settings_enable_monitor_phantom_procs=false` on OnePlus 13 (not rebooted automatically so wireless adb wouldn't drop before unlock/cleanup).
- Confirm `levels_gpu.json` `engine mode` `1 late` (`2619 ms`) was wireless-adb jitter vs `MainActivity` staying open hosting `MaiaQnnServer`.
- Note v3.3 uses `MemorySession` (`moodfish_engine.py:645-658`); session count cannot survive engine/app kill without modifying Moodfish engine code.
- DroidFish 1.90 default book arrows block startpos detection (`fgFrac >= 0.10`); test with book arrows disabled on Xiaomi 17 / OnePlus 13.
- Owner go-ahead + manual toggles needed when Xiaomi 17 is ready.
