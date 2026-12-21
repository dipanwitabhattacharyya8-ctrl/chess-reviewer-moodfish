# STATE.md — Moodfish / Chess Reviewer (One-Page Status)

Updated: 2026-12-21 (`v1.1.0` shipped & tagged; Job 5c complete on both phones; `20/20 PASS` on Xiaomi 17 USB and OnePlus 13 Wi-Fi).

## Done
- **Jobs 1–2 (`REPORT.md`, `REVIEW.md`, `FEASIBILITY.md`):** Verified `Harshvdev/chess-guide` `v1.0` (`82ce863`) claims/bugs; picked bundled native ARM64 (`android-engine-v3.3`).
- **Job 3 (`MOODFISH-SWAP.md`, pushed `3f2cc6d`):** Swapped `overlay-reviewer/` to Moodfish v3.3 (Hint mode only, 11 levels + Custom + Full power + Calm/Persistent, ML Kit clock/result OCR + Game Log, offline only, 16 KB aligned, A5 = `0 GC / 0 LOS`). Heat runs: CPU unpinned `+2.6 °C / -4%`, CPU pinned `3f` `+2.2 °C / -4%` (pinning kept OFF: `1 late` move `2612 ms`).
- **Job 4 (`NPU.md`, `repo-v3.3` branch `npu-maia`, pushed `abdfda6`):** Initial Hexagon NPU (`noeinsum`) failed Maia-3 23M 500-pos gate (`497–498/500`, `86–103 ms`); Adreno GPU (`qnn-gpu`) passed (`500/500`, `9.58 ms`).
- **Job 5 (`CHECK.md` High & Medium fixes, pushed `2df06f6`):** Fixed A1–A10, B comment, E affinity logging, direct `SIGKILL`, and `newGame()` teardown; added `verification/run_check_suite.py`.
- **Job 5b & `v1.0.0` (Xiaomi 17 `31434eac`, `25113PN0EI`, `SM8850`, Android 17 / HyperOS `OS3.0`, `1220x2656` @ `520 dpi`):** Arrows default (`OverlayArrowMask`), dot filter, `MAX_UNRECOGNIZED_SCANS = 8` (`~3.2 s` effective grace kept per owner), stash recovery, pre-restart low-clock guard, phantom-process killer disabled & reboot-verified (`settings_enable_monitor_phantom_procs=false`).
- **Job 5c & `v1.1.0` (`versionCode 4`, tagged `v1.1.0` on `main`):**
  - **Hexagon NPU `split-nopow` PASSES `tie_rule` on BOTH phones (`NPU.md` §8–§9):**
    - OnePlus 13 (`SM8750`, V79): **79M HTP** `11.67–11.86 ms` med, `227.5 MB` PSS, `498/500` (`2` ties: `id=395` gap `0.000021`, `id=476` gap `0.000192`, `0` non-tie), `max_diff=0.008189` (`id=209`). GPU `18.77 ms` (`500/500`, `1.5e-05`). CPU `1t` `135.43 ms`.
    - Xiaomi 17 (`SM8850`, V81): **79M HTP** `13.07 ms` (`12.52 ms` tuned `burst`+`rpc100`+`vtcm=8`), `82.3–82.7 MB` PSS, `498/500` (`2` ties: `id=395` gap `0.000023`, `id=476` gap `0.000193`, `0` non-tie), `max_diff=0.008188` (`id=209`). V81 still forces FP16 and rejects BF16 under `strict=true`. GPU `18.86 ms` (`500/500`, `9e-06`). CPU `1t` `29.69 ms`.
  - **Shipped packaging (`469.48 MiB` APK):** **79M on Hexagon NPU (`qnn-htp-fp16`, `split-nopow`)**, **AI chip ON by default**, **79M CPU fallback**; dropped `23M` weights & GPU (`libQnnGpu.so`, `maia3-23m-noeinsum.graph`). Uses 31-byte placeholder `libmaia3_23m.so` + size-based redirect in `maia_shim.c` (`moodfish_engine.py:251` checks file existence before spawning sidecar). Zero changes to Moodfish engine code.
  - **Xiaomi 15:58 `c2c4` bug investigation & fix:** Pulled `moodfish_uci.log` (`15:30–16:02`) before reinstalling — all 19 `SHOW_MOVE c2c4` lines were `plies=0`, `15:50:55` logged `NEEDS_NEW_GAME` (`9` diffs), and no `NEW_GAME`/`SHOW_MOVE` appeared `15:50:55..16:02:54`. Confirmed `ScreenBoardTracker.kt` code bug (skipped clock check & wiped stash on mid-game startpos). Fixed: mid-game startpos triggers `NEW_GAME` only if clocks reset to a full starting time, game ended, or held `5 s` without clocks; stash old *non-startpos* game across `NEW_GAME` (skipping `startBoard` stashes so `1. Nf3` cannot hijack a new game — caught by `A4b`!); `myEstPrev` always uses `elapsed - clockIncMs`; hide arrow when `>= 4` squares stop matching snapshot; never draw arrow from empty/opponent square. Added `MG_startpos_1s_running_clocks_kept`, `MG_startpos_6s_running_clocks_kept`, `MG_real_new_game_starts_normally` to `run_check_suite.py`.
  - **`v1.1.0` UX additions (no vibration, no animation, `VIBRATE=False`):** Static 4 bubble colours (waiting blue, thinking amber, move ready green, problem red; paused grey), Quick Settings tile (`OverlayTileService`), plain-word tappable fixes (`MainActivity` `cardProblem` snapshotted on `onResume()`, overlay `"Needs a new game"` compact banner).
  - **Verification (`MEAS`):**
    - OnePlus 13 USB `engine mode` 3× (`levels_engine_usb_3x.json`): **`3/3 ALL OK, 0 late`** (`120/120` plies, `med=2555 ms`, `max=2558–2560 ms` — confirmed prior `2 late` were wireless-adb RTT jitter).
    - Xiaomi 17 `v1.1.0` USB: **`20/20 PASS`** (`check_suite_xi_v110_r2.json`, `A3 50/50 med=2.31 s`, `A8 npu_ok=True no_standin=True`), `test_arrows_and_dots.py` **PASS**, `79M HTP` **`9/9 0 late`** (`levels_xi_79m_htp.json`), `79M CPU fallback` **`9/9 0 late`** (`levels_xi_79m_cpu_fallback.json`).
    - OnePlus 13 `v1.1.0` Wi-Fi: **`20/20 PASS`** (`check_suite_oneplus_v110_final.json`, `A3 50/50 med=2.70 s`, `A8 npu_ok=True no_standin=True`).
  - **Cleanup:** Both phones clean (`0` leftover engine procs, `adb reverse` and `/sdcard/ui.xml` removed). Xiaomi `screen_off_timeout=60000`, `stayon false`, `SYSTEM_ALERT_WINDOW=allow`, `POST_NOTIFICATIONS=granted`, `game_log.json` intact. OnePlus `screen_off_timeout=1800000`. HTTP server stopped. `SWAP.diff` regenerated (`14,766` lines, `730,388 B`, zero binaries).

## Running
- Nothing running. Installed `v1.1.0` (`versionCode 4`) on both phones.
- *(Reminder: OnePlus 13 USB debugging was enabled with `settings put global adb_enabled 1`; undo: `adb shell settings put global adb_enabled 0`.)*

## Next
1. **Job 5d (`1.2.0`):** Brief on branch `docs/engine-v3.4` (`memory/jobs/job5d-engine-v3.5.md` there): engine v3.5 (`duet/v3.5`), owner's decision 21 Dec 2026. **Ask before using Xiaomi 17 again.**
2. **Job 5e (`1.3.0`, `jobs/job5e-engine-v3.6.md`, this branch):** engine v3.6 (`duet/v3.6`): thinking-time Maia (`Maia3-23M-ponder`) on the NPU as a second sidecar (`libmaia_ponder.so` + `libmaia3_23m_ponder.so`), 500-position accuracy gate, waits only. After Job 5d.
3. **Job 6 (Efficiency, `HARDWARE-PLAN.md` / `SILICON-MAP.md`):** Energy runs deferred here (`>= 5 min` per cell on a charged, unplugged phone, alternating repeats + idle/overlay-off control).

## Open Questions
- OnePlus 13 reboot persistence of `settings_enable_monitor_phantom_procs=false` still pending manual reboot check.
- Energy measurements deferred to Job 6 (`dumpsys battery` `Charge counter` aliased `35 s` cells on OnePlus 13).
- Real game test on DroidFish with book arrows disabled still pending (live games against humans prohibited by `AGENTS.md`).
