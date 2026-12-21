# STATE.md — Moodfish / Chess Reviewer (One-Page Status)

Updated: 2026-12-21 (Job 5c OnePlus 13 complete; push held pending `run_check_suite.py` `A4b`/`A6b` & Xiaomi 17).

## Done
- **Jobs 1–2 (`REPORT.md`, `REVIEW.md`, `FEASIBILITY.md`):** Verified `Harshvdev/chess-guide` `v1.0` (`82ce863`) claims/bugs; picked bundled native ARM64 (`android-engine-v3.3`).
- **Job 3 (`MOODFISH-SWAP.md`, pushed `3f2cc6d`):** Swapped `overlay-reviewer/` to Moodfish v3.3 (Hint mode only, 11 levels + Custom + Full power + Calm/Persistent, ML Kit clock/result OCR + Game Log, offline only, 16 KB aligned, A5 = `0 GC / 0 LOS`). Heat runs: CPU unpinned `+2.6 °C / -4%`, CPU pinned `3f` `+2.2 °C / -4%` (pinning kept OFF: `1 late` move `2612 ms`).
- **Job 4 (`NPU.md`, `repo-v3.3` branch `npu-maia`, pushed `abdfda6`):** Hexagon NPU (`qnn-htp-fp32/fp16`) **FAILED** Maia-3 23M 500-pos gate (`497–498/500`, forced FP16, `86–103 ms`). Adreno GPU (`qnn-gpu`, FP32, `maia3-23m-noeinsum.graph`) **PASSED** (`500/500`, `max_diff=9e-06`, `9.58 ms` median, heat `+2.4 °C / -4%`); wired behind `"AI chip"` switch (**OFF by default**).
- **Job 5 (`CHECK.md` High & Medium fixes, pushed `2df06f6`):** Fixed A1–A10, B comment, E affinity logging, direct `SIGKILL` (`KILL_ROOT_SIGKILL`), and `newGame()` teardown before restart; added `verification/run_check_suite.py` (`17/17 PASS` on OnePlus 13).
- **Job 5b & `v1.0.0` release (Xiaomi 17 `31434eac`, `25113PN0EI`, `SM8850`, Android 17 / HyperOS `OS3.0`, `1220x2656` @ `520 dpi`):**
  - App version set to **`1.0.0`** (`versionCode 3`), tagged **`v1.0.0`** on private `main`.
  - **Arrows are now the default indication** (`BoardHighlightView.kt` shaft + arrowhead + dark contrast border + `3dp` outlines), masked pixel-by-pixel via `OverlayArrowMask` (`BoardVisionEngine.kt`, `OverlayService.kt`; `4 s` White / `3.5 s` Black idle: `0` `TRANSIENT_DIFF`, `0` `NEEDS_NEW_GAME`).
  - Added Chess.com-style legal-move dot filter (`fgFrac < 0.32f && lumaRange < 30f && maxFgDist < 180`), `MAX_UNRECOGNIZED_SCANS = 8` (`~1.6 s` extra grace window covering brief popups, animations, and drag-and-hold), verified in-memory stash recovery (`STASHED_FOR_RECOVERY` / `RESUMED_FROM_STASH`, exact match or 1 legal move, no `ucinewgame`), and Xiaomi pre-restart low-clock guard (`RETRY_SKIPPED_LOW_CLOCK stage=before_restart`).
  - Phantom-process killer disabled via `settings put global settings_enable_monitor_phantom_procs false` and **confirmed across `adb reboot`** (`/proc/uptime=153.68 s`; `device_config sync_disabled_for_tests=none`, `max_phantom_processes=null`). `POST_NOTIFICATIONS` (`true`) and `SYSTEM_ALERT_WINDOW` (`allow`) also persisted across reboot (`adb install -r` resets `SYSTEM_ALERT_WINDOW` to `ignore` on HyperOS 3).
  - `levels_game.py` (`levels_xiaomi.json`): **`9/9 ALL OK, 0 late`** (human med `399–541 ms`, `engine mode` med `2556 ms`, max `2560 ms`).
  - `run_check_suite.py`: **`17/17 PASS`** pre-arrow on Xiaomi (`check_suite_xiaomi_appflow.json`); on **`v1.0.0`**: `A3` passed **`50/50`** (`1.84–3.25 s`, `med=2.89 s`, `0` leftovers) and app-flow passed **`16/17`** (`A6b` read an older `598000` via `l_lk - 2000` and `A3b` hit `ok_go=False` / `ok_rec=True` because the new `~1.6 s` grace window absorbed `reset_to_mid_then_url`'s `1.2 s` `?mid=1` blip).
  - `SWAP.diff` regenerated (`14,109` lines, `700,262` bytes, zero binaries, includes `MaiaQnnServer.kt`).
  - Xiaomi `screen_off_timeout` restored to `60000` ms, `adb reverse` and `/sdcard/ui.xml` removed, port-8765 HTTP server stopped, `0` leftover engine procs.
  - **OnePlus 13 (`192.168.0.70:45559`): skipped for `1.0`** — reachable over wireless adb, still locked (`isKeyguardShowing=true`) so `1.0` could not be installed/re-tested (Job 5 `17/17 PASS` stands in `check_suite_results.json`).
  - Updated `verification/test_arrows_and_dots.py` test `[3]` into `[3a]` (short blip `< 1.6 s` + 6 legal-move dots keeps the game going, no `NEEDS_NEW_GAME` / no `NEW_GAME`) and `[3b]` (long `3.5 s` mid-game triggers `NEEDS_NEW_GAME` / `STASHED_FOR_RECOVERY`, then returning to startpos with 6 dots starts a fresh `NEW_GAME` + `SHOW_MOVE`). Syntax-checked only (`py_compile`); live re-run pending next Xiaomi connect.

## Running
- Nothing running; both phones clean (`screen_off_timeout`: Xiaomi `60000` ms, OnePlus `1800000` ms, `settings_enable_monitor_phantom_procs=false`). **Warning (2026-12-21 11:31 IST): OnePlus 13 battery is `11%` (`532 mAh`, `3564 mV`, `status=3` discharging, `AC/USB/Wireless=false`) — check its charger!** App stays at `v1.0.0` (`23M` + `AI chip OFF` default).
- Reports branch **`report/job5c`** pushed (owner-approved exception before check suite passes, for planning chat); `main` stays untouched at `6d6b8fe`.

## Next (in owner order — see `jobs/job5c-maia79m-npu.md`)
1. **Finish Job 5c (`jobs/job5c-maia79m-npu.md`, `NPU.md` §8):**
   - **Done on OnePlus 13 (`SM8750`):** `split-nopow.graph` (`Split` replacing 8× 5D `Transpose_2` + `Mul` replacing 16× `Pow(x,2)`): **23M HTP `5.52 ms` (`499/500`, `1` tie, `0` non-tie, `max_diff=0.005349`, `128 MB` PSS)** and **79M HTP `11.67–11.86 ms` (`498/500`, `2` ties, `0` non-tie, `max_diff=0.008189`, `233 MB` PSS)** — both **PASS `tie_rule`** (`strict=true`). **79M GPU `qnn-gpu`: `18.77 ms` (`500/500`, `max_diff=1.5e-05`, `428 MB` PSS — STRICT PASS)** vs CPU `1t` `135.4 ms` (`457 MB` PSS). Human levels `400..3000` **`0 late`** on 79M CPU/GPU/HTP (`engine mode` `2573 ms` / `2 late` wireless-adb jitter).
   - **A6b/A4b (`CODE`):** `l_lk` was already moved after `reset_to_mid()` and before `open_url()` before the `15/17` run; `ScreenBoardTracker.kt` clears `pendingBoardSignature = null` every even frame, doubling `MAX_UNRECOGNIZED_SCANS = 8` to `~16` scans (`~3.2 s` + Firefox render) — sitting on `reset_to_mid(3.2)`'s knife-edge. Next run saves `moodfish_uci.log` after `A4b` and each `A6b` case (before `A2` clears it).
   - **When `"OnePlus ready"` (USB):** Accept USB debugging via wireless adb if prompted; run `A4b` + `A6b`, full `run_check_suite.py`, and `engine mode` `levels_game.py` **3×** (stop and report if still late over USB).
   - **When `"Xiaomi ready"` (USB):** Run 23M/79M CPU/GPU/NPU (500-pos), `test_arrows_and_dots.py` `[3a]/[3b]`, `levels_game.py`, and full `run_check_suite.py`.
   - **Then:** One table per phone for 79M (CPU/GPU/NPU: exact/500, every mismatch + top-2 gap, `max_diff`, time/move, RAM). Do NOT build `1.1.0`, pick a chip, or drop `23M` until owner decides.
2. **Job 6 (Efficiency, `HARDWARE-PLAN.md` / `SILICON-MAP.md`):** Defer energy runs here (`>= 5 min` per cell on a charged, unplugged phone, alternating repeats + idle/overlay-off control).

## Open Questions
- OnePlus 13 reboot persistence of `settings_enable_monitor_phantom_procs=false` (still pending manual reboot check).
- Confirm `levels_gpu.json` `engine mode` `1 late` (`2619 ms`) was wireless-adb jitter vs `MainActivity` hosting `MaiaQnnServer`.
- Note v3.3 uses `MemorySession` (`moodfish_engine.py:645-658`); session count cannot survive engine/app kill without modifying Moodfish engine code.
- Real game test on DroidFish with book arrows disabled still pending (live games against humans prohibited by `AGENTS.md`).
