# Job 5d — Moodfish engine v3.5 in the app as 1.2.0 (Complete — `v1.2.0` Shipped)

- **Goal:** Ship Moodfish engine **v3.5** (`duet/v3.5`) in `com.chess.overlay` as version **1.2.0** (`versionCode 5`), keeping `1.1.0`'s Maia-3 79M Hexagon NPU setup (default ON, `split-nopow`, CPU fallback) and UX (static 4 bubble colours, Quick Settings tile, plain-word tappable fixes, no vibration).
- **Base brief:** `memory/jobs/job5d-engine-v3.4.md` (on branch `origin/docs/engine-v3.4`), with owner overrides applied.
- **Status:** **Complete (2026-12-22).** Both phones passed `run_check_suite.py` (`20/20 PASS`), `levels_game.py` HTP (`9/9 ALL OK, 0 late`), and full v3.5 checks (`0` stray lines, `0.0%` idle CPU, `obvious` PASS, `6/6` pace cells in range). Installed `v1.2.0` (`versionCode 5`) on both phones, pushed to `main`, tagged `v1.2.0`. Battery runs deferred to Job 6.

## Owner Overrides Applied
1. **Engine merge (`repo-v3.3`, local branch `npu-maia`):** Checkpointed `v1.1.0` Maia-3 79M NPU changes (`a9273b4`), merged `origin/duet/v3.5` cleanly with zero conflicts (`duet/v3.3-phone` untouched; never pushed `repo-v3.3`). Rebuilt `libmfpy_engine.so` (`1,746,387` B, `44` entries, `30` modules, `6` licenses) via Python 3.13 (`package.py`), keeping exact `chess/*.pyc` and all native `.so` files (including private `libmf_{book,style,think_time}.so`). Confirmed `moodfish/obvious.pyc` and `moodfish/tempo.pyc` present and `[tempo]` / `opp_time` / `prep` / `mate.finish_started` enabled.
2. **Board Delay (`2300 ms` on both phones, `MEAS`):** Measured from owner's own games in `verification/xiaomi_bug_1558/moodfish_uci.log` (excluding `L29` `clock_test.html`; zero new games on Xiaomi before install):
   - All 7 owner games (`n=119` matched `SHOW_MOVE` → `MOVE_USER`): `min=1226`, `q1=1818`, `med=2305`, `q3=3260`, `p90=5046`, `max=53848 ms` → **`2300 ms`** (rounded to nearest 50 ms).
   - 6 clock games only (`n=96`): `min=1331`, `q1=1883`, `med=2472`, `q3=3271`, `p90=4994`, `max=53848 ms` (`2450 ms`).
   - Verified end-to-end on both phones: `real_wait_mate_in_one_bd2300` waited `7942.9 ms` on OnePlus 13 vs `10274 - 2300 - 30 = 7944 ms` expected.
3. **Opponent clock forwarding & increment fix (`CODE` + `MEAS`):** Confirmed `ClockReader.buildGoArgs()` sends `oppClockMs.coerceAtLeast(1L)` unmodified (zero buffer) on every clock turn. Found 19 bogus `winc 1000`/`2000` commands out of 152 clock `go` lines in `xiaomi_bug_1558/moodfish_uci.log` (0 upward `my`-clock jumps; caused by 1 s `MM:SS` rounding + lag hitting `estimatedInc >= 800 ms`), which would skew v3.5's `_opp_think_ms`. Raised `elapsed`-based threshold in `ClockReader.inferIncrementMs()` from `800 ms` to `2500 ms` while keeping `rawGain >= 500 ms`.
4. **Preparing compatibility (`ChessEngine.kt`):** Deferred `isready -> readyok` on normal clock-game `bestmove`s until right before the next `position`+`go` so v3.5's opponent-turn preparing isn't cancelled immediately (`on_line_read()` stops preparing on any command, while `isready` keeps `_prep_*` results). Immediate drain kept when `stop` was sent, `shouldAbort()`, or non-clock `go`. Bounded pre-`go` drain timeout to `min(5000 ms, max(2000 ms, myClock/2))` on clock games so a hung engine fails fast and runs retry clock adjustment / low-clock skip.
5. **1-line/min `FRAME_STATS` heartbeat (`ScreenBoardTracker.kt`):** Logs `acquired`, `null`, `skipped_lock`, `bmp_null`, `no_board`, `board`, `err`, `hasBoard`, `boardNotFound`, `needsNewGame`, `plies`, and `state` every `60 s` via `UciLogger`.
6. **Battery runs skipped** (deferred to Job 6).

## Verification Results (`MEAS`)
- **APK:** `492,510,739` B (`469.70 MiB` rebuilt; `469.51 MiB` initial build), `versionCode 5`, `versionName 1.2.0`; `INTERNET=False`, `ACCESS_NETWORK_STATE=False`, `VIBRATE=False`, `QS_TILE=True`, `libmaia3_23m.so` = `31 B`, `libmaia3_79m.so` = `315,651,851 B`, `libQnnGpu.so` absent.
- **OnePlus 13 (`192.168.0.70:45559`, Wi-Fi):**
  - `check_suite_oneplus_v120_r2.json`: **`20/20 PASS`** (`A3 50/50 med=2.79 s`, `A7 stop=1 stray=0 discard=1 missing_drain=0`, `A5 RETRY_CLOCK_ADJUSTED elapsed=1910ms`, `A8 npu_ok=True no_standin=True`).
  - `v35_oneplus_full.json`: `Board Delay` OK, `opp_ms` (`12000`/`1000`) OK, `guess right` observed, **`0` stray lines**, **20 s idle CPU `0.0%` avg / `0.0%` max** (`5` procs), `obvious` PASS (`mate_in_one`, `free_major`, `recapture`), **`6/6` pace cells in range** (`600+0`: `10.50 / 10.46 / 12.19 s` vs `4.5–14.0 s`; `300+0`: `6.06 / 5.81 / 6.69 s` vs `3.3–9.0 s`; 2 games/cell on 79M CPU fallback because `MaiaQnnServer` accepts one client at a time, using local private `libmf_think_time.so`).
  - `FRAME_STATS`: `acquired=25 null=262 skipped_lock=0 bmp_null=0 no_board=1 board=24 err=0 hasBoard=true boardNotFound=false needsNewGame=false plies=0 state=READY`.
  - `levels_oneplus_v120_htp.json`: **`9/9 ALL OK, 0 late`** (`6m 05s`, engine mode `med=2570 ms, max=2594 ms`).
- **Xiaomi 17 (`31434eac`, USB):**
  - `check_suite_xi_v120_r4.json`: **`20/20 PASS`** (`A3 50/50 med=3.01 s`, `A7 stop=1 stray=0 discard=1 missing_drain=0`, `A5 RETRY_CLOCK_ADJUSTED elapsed=4640ms`, `A8 npu_ok=True no_standin=True`).
  - `v35_xiaomi_full.json`: `Board Delay` OK, `opp_ms` (`12000`/`1000`) OK, **`0` stray lines**, **20 s idle CPU `0.0%` avg / `0.0%` max**, `obvious` PASS (`mate_in_one`, `free_major`, `recapture`), **`6/6` pace cells in range** (`600+0`: `10.42 / 10.46 / 12.22 s`; `300+0`: `6.08 / 5.81 / 6.66 s`).
  - `FRAME_STATS`: `acquired=38 null=254 skipped_lock=0 bmp_null=0 no_board=1 board=37 err=0 hasBoard=true boardNotFound=false needsNewGame=false plies=0 state=READY`.
  - `levels_xi_v120_htp.json`: **`9/9 ALL OK, 0 late`** (`5m 06s`, engine mode `med=2556 ms, max=2560 ms`).

## Test Harness Updates (Reported Openly)
- `verification/run_check_suite.py`:
  1. `A7`: scans forward to the next `>>> position`/`>>> go` (instead of a 12-line window) and allows a trailing `bestmove` whose next `isready -> readyok` is deferred until the next turn.
  2. `A5` / `A5b`: waits concurrently for either `>>> isready` or `>>> go wtime ` (`wait_for_any_log`) before waiting `1.5 s` and sending `kill -9`.
  3. `find_button_center`: skips matches outside `10%–90%` screen height (HyperOS status/nav bar) and scrolls gently (`30%` height) so tall buttons aren't skipped over.

## Cleanup & Rollback
- Xiaomi 17 restored (`screen_off_timeout=60000`, `stayon false`, `SYSTEM_ALERT_WINDOW=allow`, `POST_NOTIFICATIONS=granted`, `adb reverse` and `/sdcard/ui.xml` removed, `0` leftover engine procs). Note: 4 test `2026-12-22 01:08–01:13` `time out` entries were appended to Xiaomi `game_log.json` during `A5`/`A5b` runs; all 5 original owner entries remain intact.
- OnePlus 13 clean (`screen_off_timeout=1800000`, `adb reverse` and `/sdcard/ui.xml` removed, `0` leftover engine procs).
- `verification/backup_v110.apk` retained locally for rollback if ever needed.
- Note: Duet's refitted `think_time.json` stays outside git (`V3.5.md`); local private `libmf_think_time.so` (`f3762b...`) from `release-v3.3` was used and still landed all 12/12 pace cells inside research 24's range.
