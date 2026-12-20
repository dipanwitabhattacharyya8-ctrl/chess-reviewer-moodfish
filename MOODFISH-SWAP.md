# MOODFISH-SWAP.md — Chess Reviewer (`overlay-reviewer/`) Switched to Moodfish v3.3

Target repo: `/home/amitava/projects/moodfish-v3/chess-guide` (local branch `moodfish`, based on tag `v1.0` commit `82ce863`; **never pushed upstream**).
Engine repo (unchanged for Job 3): `/home/amitava/projects/moodfish-v3/repo-v3.3` branch `duet/v3.3-phone` (`5f9615d`).
Full text diff vs `v1.0` (no binaries): `/home/amitava/projects/moodfish-v3/SWAP.diff` (`13,267` lines, `668,667` bytes, 23 text files).
Test device: OnePlus 13 (`CPH2649`, Android 17 / SDK 37, `1440x3168`, `640 dpi`, wireless adb `192.168.0.70:45559`).

> [!IMPORTANT]
> **Private bundle warning (personal use only):** The installed APK bundles **85** `.so` files from `/home/amitava/private/moodfish-android-v3.3/` (replacing the original `libstockfish.so`). Three files (`libmf_book.so`, `libmf_style.so`, `libmf_think_time.so`) are private personal-use-only artifacts rather than the public 82-file release set. Zero `.so` files, APKs, weights, or Moodfish engine files are included in `SWAP.diff` or pushed to GitHub.

---

## 1. Files Changed (branch `moodfish` vs tag `v1.0`)

23 text files in `SWAP.diff` (plus `jniLibs/arm64-v8a/*.so`, excluded from `SWAP.diff` and GitHub):

- **Modified (12):**
  - `overlay-reviewer/app/build.gradle` — `versionCode 2`, `versionName '1.0-moodfish'`, `useLegacyPackaging = true`, `abiFilters 'arm64-v8a'`, added bundled `com.google.mlkit:text-recognition:16.0.1`.
  - `overlay-reviewer/app/src/main/AndroidManifest.xml` — `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`, explicit `tools:node="remove"` for `INTERNET` and `ACCESS_NETWORK_STATE`, `extractNativeLibs="true"`, registered `NoticesActivity`.
  - `overlay-reviewer/app/src/main/res/values/strings.xml` — app name `"Moodfish Overlay"`.
  - `overlay-reviewer/app/src/main/res/layout/activity_main.xml` — 11-level grid (`Level 1`–`Level 11`), Custom Elo slider (`400–3000`, step `50`), `Full power` toggle, `Calm`/`Persistent` switch, battery-exemption button, `Game Log` card, inline Licences card.
  - `.../BoardHighlightView.kt` — rounded rectangle outlines (`drawRoundRect`, `3f * density` stroke), green for Moodfish's move, red on resign.
  - `.../BoardVisionEngine.kt` — reusable `IntArray` pixel buffer (`L69, L183-186`), `mirrorHorizontal` replacing `reversedArray` (`L130`), 2-move promotion classification via `classifyPiece` (`L729`).
  - `.../ChessBoardState.kt` — `enPassantTargetAfter` (`L269, L642, L652`), move/snapshot tracking helpers.
  - `.../ChessEngine.kt` — Moodfish v3.3 native process launcher (`libstockfish.so` launcher + `libmaia_sidecar.so` + 2 `libsf19_dotprod.so`), single-process-tree teardown (`stop\nquit\n` + `destroy` + `destroyForcibly` + `killDescendantsByPpid`, `L582-635`), advertised-option filtering (never touches `Skill Level`), `INITIAL_READY_TIMEOUT_MS = 120_000`, `NO_CLOCK_MOVETIME_MS = 3000`, `MIN_MOVETIME_MS = 2600`, `MIN_STUCK_TIMEOUT_MS = 30_000`, `requestStop()` (`L94`), `HOME`/`XDG_DATA_HOME` set to `filesDir/moodfish_home` & `.../data`, opt-in slower-core `taskset` pinning via `files/pin_slower_cores` (**OFF by default**; `0x` prefix removed at `L264` for Android toybox `taskset`).
  - `.../FloatingBubbleView.kt` — shows state (`loading…`, `ready`, `thinking`, `restarting`, `not running`), clamped drag bounds (`L183-184`).
  - `.../MainActivity.kt` — `MediaProjectionConfig.createConfigForDefaultDisplay()` (`L213`), 11-level picker + Custom slider + Full power + Mode switch (pending until next game), battery-opt button (`L176`), `NoticesActivity` (`L186`), `Game Log` card, inline licences.
  - `.../OverlayService.kt` — Hint mode only (Review mode removed), bubble parked at `0.895 * screenH` clear of bottom clock (`L264`), result banner with inline `Fix` choices (`Moodfish / Draw / Opponent / ×`), `clearReview` / `hideResultBanner`, full teardown on destroy.
  - `.../PreferencesManager.kt` — `EngineConfig`, `MoodfishMode`, pending/active config separation, saved game move list persistence (`active_game.json`), `game_log.json`.
  - `.../ScreenBoardTracker.kt` — full-game `position startpos moves ...`, `ucinewgame` once per real new game (`L443`, never on restart/resume), `stop` + discard stale bestmove mid-search, crash-resume with 5-frame grace (`L474-489`), mid-game attach → `"Needs a new game"` (`L494`), `FLAG` on `0:00` clock (including ply 1), fixed false `+3s` increment on `10:00+0`, terminal board detection (mate/stalemate), M3 calibration-wipe guard (`L758`), M5 single-move detection before Undo (`L519, L567`), `scanMutex` synchronization in `stop()` (`L196-210`), reusable bitmaps (`L204-208`).
- **Added (11):** `ClockReader.kt`, `GameResultReader.kt`, `NoticesActivity.kt`, `UciLogger.kt`, `assets/licenses/{Python-LICENSE.txt,Stockfish-GPL-3.0.txt,THIRD_PARTY_NOTICES.md,maia3-AGPL-3.0.txt,onnxruntime-LICENSE.txt,onnxruntime-ThirdPartyNotices.txt}`.
- **Native bundle (untracked, excluded from diff/GitHub):** 85 `.so` files in `overlay-reviewer/app/src/main/jniLibs/arm64-v8a/`, all 16 KB aligned (`pageSizeCompat=0`). Merged APK (`214.64 MiB` before the 1-line `taskset` edit; same footprint after) has **no `INTERNET`** and **no `ACCESS_NETWORK_STATE`** permission.

---

## 2. How to Start on the Phone + One-Time ADB Commands for Other Phones

1. Install the debug APK (`adb install -r overlay-reviewer/app/build/outputs/apk/debug/app-debug.apk`).
2. Run these **one-time adb commands** on each Android 12+ phone (prevents Android's phantom-process killer from killing Moodfish's child `libmaia_sidecar.so` / `libsf19_dotprod.so` processes, and exempts the app from Doze):
   ```sh
   adb shell device_config set_sync_disabled_for_tests persistent
   adb shell device_config put activity_manager max_phantom_processes 2147483647
   adb shell settings put global settings_enable_monitor_phantom_procs false
   adb shell dumpsys deviceidle whitelist +com.chess.overlay
   ```
   Verified on OnePlus 13: `max_phantom_processes=2147483647` and UI reports `Battery optimisation: Exempt`.
3. Open **Moodfish Overlay** → grant **Display over other apps** and **Notifications** → tap **Exempt** (if not done via adb) → pick Level (`Level 1`–`Level 11`, Custom slider `400–3000`, or `Full power`) and Mode (`Calm` default or `Persistent`) → tap **Start Overlay Service** → tap **Cast** (default full-display capture).
4. Optional experimental core-pinning flag (kept **OFF** by default; see §4):
   ```sh
   adb shell run-as com.chess.overlay touch files/pin_slower_cores   # enable (dynamic slower-core mask)
   adb shell run-as com.chess.overlay rm -f files/pin_slower_cores   # disable (default)
   ```

---

## 3. Test Results (OnePlus 13, Exact Numbers)

### 3.1 `levels_game.py` Timing Checks (`movetime=2600`, `plies=40`, inside `run-as com.chess.overlay`)

| Level | Pre-integration (`levels_pre.json`) | Post-integration (`levels_post.json`) | Pinned `taskset 3f` (`levels_pinned.json`) |
|---|---|---|---|
| `UCI_Elo 400` | OK, 40p, med 337 ms, max 1574 ms, late 0 | OK, 40p, med 393 ms, max 2104 ms, late 0 | OK, 40p, med 298 ms, max 2380 ms, late 0 |
| `UCI_Elo 800` | OK, 40p, med 442 ms, max 2324 ms, late 0 | OK, 40p, med 343 ms, max 2103 ms, late 0 | OK, 40p, med 434 ms, max 2338 ms, late 0 |
| `UCI_Elo 1200` | OK, 40p, med 371 ms, max 2324 ms, late 0 | OK, 37p (`1-0`), med 297 ms, max 2324 ms, late 0 | OK, 40p, med 459 ms, max 2348 ms, late 0 |
| `UCI_Elo 1600` | OK, 40p, med 317 ms, max 2326 ms, late 0 | OK, 40p, med 329 ms, max 2325 ms, late 0 | OK, 40p, med 669 ms, max 2352 ms, late 0 |
| `UCI_Elo 2000` | OK, 40p, med 432 ms, max 2325 ms, late 0 | OK, 40p, med 353 ms, max 1793 ms, late 0 | OK, 40p, med 703 ms, max 2371 ms, late 0 |
| `UCI_Elo 2400` | OK, 40p, med 363 ms, max 2101 ms, late 0 | OK, 40p, med 344 ms, max 959 ms, late 0 | OK, 40p, med 617 ms, max 1732 ms, late 0 |
| `UCI_Elo 2800` | OK, 40p, med 427 ms, max 2324 ms, late 0 | OK, 40p, med 297 ms, max 1903 ms, late 0 | OK, 40p, med 670 ms, max 1729 ms, late 0 |
| `UCI_Elo 3000` | OK, 40p, med 377 ms, max 2324 ms, late 0 | OK, 40p, med 356 ms, max 1823 ms, late 0 | OK, 40p, med 564 ms, max 2171 ms, late 0 |
| `engine mode` | OK, 40p, med 2554 ms, max 2566 ms, late 0 | OK, 40p, med 2553 ms, max 2556 ms, late 0 | **FAILED**, 40p, med 2569 ms, max **2612 ms**, **late 1** (`ply 20: answered after 2612 ms`) |
| **Overall** | **ALL OK, 0 late** | **ALL OK, 0 late** | **SOME FAILED (1 late)** |

### 3.2 A5 5-Minute Allocation & CPU Check

| Metric | v1.0 baseline (`verification/a5_on_5min.json`) | Moodfish build (`verification/job3_a5_5min.json`) |
|---|---|---|
| PID / Duration | `27626` / `300.81 s` | `31733` / `300.1 s` |
| App CPU (1 core) | `3.34%` (static screen) | `3.772%` (DOM clock ticking every 100 ms) |
| PSS (start → end) | `140,265 → 103,853 KB` | `231,919 → 248,622 KB` (226.5 → 242.8 MiB) |
| RSS (start → end) | `259,992 → 223,232 KB` | `382,154 → 399,618 KB` |
| `GC freed` events | `11` | **`0`** |
| `LOS objects` freed | `19` (`323.0 MB`) | **`0` (`0.0 MB`)** |

Process tree footprint (single tree, 4 processes: 1 `libstockfish.so` launcher + 1 `libmaia_sidecar.so` + 2 `libsf19_dotprod.so`): **520.6 MiB PSS / 552.7 MiB RSS** (app process `180.5 MiB PSS / 308.9 MiB RSS` at idle). Zero leftover engine processes after `am force-stop`.

### 3.3 30-Minute Heat & Battery Runs (Unplugged, Level 6 / 1500, `Mode=Persistent`, `5+5` clock)

OnePlus 13 CPU clusters: `cpu0–cpu5` max `3,532,800 kHz` (toybox mask `3f`), `cpu6–cpu7` max `4,320,000 kHz`. Both runs stayed `ac_powered=false`, `battery_status=3`, `engine_proc_count=4` across all 61 samples, at `screen_brightness=547`. Run 2 cooled while dimmed (`547 → 10`) with Home foregrounded until `battery=25.9 °C`, then restored `screen_brightness=547`; all 4 Moodfish processes confirmed `Cpus_allowed_list=0-5`.

| Metric | Unpinned (`heat_unpinned.json`) | Pinned `cpu0–cpu5` (`heat_pinned.json`) |
|---|---|---|
| Duration / windows with moves | `1801.3 s` / `61/61` | `1801.5 s` / `61/61` |
| Games / total plies / Moodfish moves | `12` / `405` / `213` | `12` / `401` / `209` |
| Move latency (med / avg / max) | `6374.0` / `6228.4` / `11279.0 ms` | `6495.0` / `6378.1` / `10925.0 ms` |
| Battery temp (start → end, max) | `25.8 → 28.4 °C`, max `28.4 °C` (**`+2.6 °C`**) | `25.9 → 28.1 °C`, max `28.2 °C` (**`+2.2 °C`** end, `+2.3 °C` max) |
| Battery level (drain) | `83% → 79%` (**`−4%`**) | `75% → 71%` (**`−4%`**) |
| CPU max temp (avg / peak) | `33.91 °C` / `40.1 °C` | `33.94 °C` / `39.0 °C` |
| Skin temp (`thermalservice`) | `35.354 °C` constant *(bug: matched Cached block, not HAL block)* | `26.913 → 30.86 °C` (live HAL block) |
| Max thermal status | `0` | `0` |

**Pinning decision: KEEP OFF by default.** Although pinning reduced battery rise by `0.4 °C` (`+2.2` vs `+2.6 °C`) and peak CPU temp by `1.1 °C` (`39.0` vs `40.1 °C`) with identical `4%` battery drain, `levels_pinned.json` **failed** with `1 late` move in `engine mode` (`2612 ms > 2600 ms`) and roughly doubled human-level search medians (`434–703 ms` vs `297–356 ms`). Per the rule ("keep only if cooler AND 0 late"), `files/pin_slower_cores` is removed and stays off by default. (Note: the bug where `ChessEngine.kt:264` passed `0x3f` instead of `3f` to toybox `taskset` was caught and fixed during Run 2 prep.)

### 3.4 Functional Verification Highlights (`verification/job3_shots/`)

- **Startup & UCI options:** Advertised `[Threads, Hash, Clear Hash, Ponder, MultiPV, Preset, UCI_LimitStrength, UCI_Elo, Skill Level, UCI_ShowWDL, Mode, BaseElo, Seed, Move Overhead, Player, SimulateTime, Debug]`. App sends only `UCI_LimitStrength`, `UCI_Elo`, `Mode` (never `Skill Level`). First `readyok` arrived in ~2.2–3.4 s with `info string Maia ready`. `Mode=Persistent` confirmed on init and `NEW_GAME`.
- **Clock OCR + 2 s buffer:** `9:59 → 597000`, `0:14.5 → 12500`, `0:13.4`, `0:11.4`, `0:08.2`, `0:05.2`, `0:02.0`, `0:00`. `10:00+0` kept `winc 0 binc 0` across 3 moves (false `+3s` fixed). Untimed fell back to `go movetime 3000`. Bubble clear of bottom clock (`20_clean_start.png`).
- **Mid-search `stop` & discard:** `>>> stop (board changed mid-search)` → `<<< bestmove e1f2` → `DISCARD_STOPPED_BESTMOVE e1f2`.
- **Crash recovery (`kill -9` launcher):** Auto-restarted, resent config + full `position startpos moves e2e4 e7e5 d2d4 b8c6` (no `ucinewgame`), returned `g1f3`.
- **App kill & resume (`am force-stop` mid-game while pending config switched to `Level 6`):** `SAVED_GAME_LOADED plies=4 config=Level 1 (400)` → `RESUMED_GAME reason=[exact match] plies=4 config=Level 1 (400) mode=Calm [no ucinewgame]` → full move list (`21_resumed_clean.png`). Transient 3-frame dim/inversion on app switch handled by 5-frame grace.
- **Results & Game Log:** **9/9** result banners passed (`R-W`, `R-B`, `T-W`, `T-B`, `M-W`, `M-B`, `D-A`, `YW-R`, `YL-T`), Fool's mate (`TERMINAL_BOARD outcome=BLACK_CHECKMATE`), `FLAG me` (`0:00` vs `0:13.4`), `FLAG opp` on ply 1 (`0:00` vs `0:15.0`, `30_flag_opp_fixed.png`), `Fix → Draw` updated `game_log.json` (`31_main_gamelog.png`).
- **Consecutive games:** `NEW_GAME count=1..10` sent `>>> ucinewgame` once per real new game; all 10 entries recorded in `game_log.json`.
- **M1 bubble-tap guard:** Tap on opponent's turn emitted 0 eval/show lines.
- **Mid-game attach:** Shows `"Needs a new game"` and suggests nothing (`25_midgame.png`).

---

## 4. `REVIEW.md` Disposition Table

| ID | Summary | Status | Notes / `file:line` |
|---|---|---|---|
| A1 | Exact-match Stockfish verdict (450 ms, 2T) | **Skipped (removed)** | Review mode and Stockfish verdicts removed; Moodfish plays in Hint mode only. |
| A2 | Mid-game attach assumes user's turn | **Fixed (by design)** | Mid-game attach without saved game refuses to play and shows `"Needs a new game"` (`ScreenBoardTracker.kt:494`). |
| A3 | Mid-game attach requires Neo/Classic | **Fixed (by design)** | Mid-game attach disabled without saved move list; full games calibrate from move 1. |
| A4 | Castling rights guessed from piece position | **Fixed (by design)** | Never sends guessed FENs; always tracks from move 1 and sends `position startpos moves ...`. |
| A5 | Per-frame full-screen pixel/bitmap allocations | **Fixed (allocs)** | Reusable `IntArray` (`BoardVisionEngine.kt:69,183-186`) + reusable bitmaps/row copy (`ScreenBoardTracker.kt:204-208`). 0 GC / 0 LOS freed in 5 min (vs 19 LOS / 323.0 MB). Active-play CPU was `3.772%` of 1 core (DOM clock ticking every 100 ms). |
| A6 | Rotation not handled (fixed capture size) | **Not fixed** | App/board flow assumes portrait (`MainActivity` locked portrait); dynamic DisplayListener/recreation not added. See §5. |
| A7 | No timeout/watchdog on engine | **Fixed** | `withTimeoutOrNull` on `uci` (`60 s`), initial `readyok` (`120 s`), subsequent `readyok` (`30 s`), and `go` (`max(30 s, myRemainingClock + 10 s)`), plus auto-restart (`ChessEngine.kt`). |
| S1 | Self-highlight inside capture | **Mitigated** | Replaced thick filled/arc overlay with thin `3dp` rounded-rect outline (`BoardHighlightView.kt:19,126-133`), clear of corner samples (`0.08*sq`). Not explicitly masked in `detectBoard`. |
| S2 | Bare `createScreenCaptureIntent()` | **Fixed** | Uses `MediaProjectionConfig.createConfigForDefaultDisplay()` on API 34+ (`MainActivity.kt:213`). |
| S3 | Promotion string (`q` hardcoded on 2-move) | **Fixed** | 2-move promotions classified via `classifyPiece` (`BoardVisionEngine.kt:729`). |
| S4 | Mid-animation / premove highlight capture | **Mitigated / unchanged** | 2-frame signature debounce retained; live premove/mid-animation still untested on Chess.com live sites (per Moodfish rule). |
| N1 | 16 KB ELF page alignment | **Fixed** | All 86 bundled `.so` files (including 85 Moodfish + ML Kit) are 16 KB aligned; `pageSizeCompat=0`. |
| N2 | Duplicate engine processes | **Fixed** | Single engine instance owned by `OverlayService`/`ScreenBoardTracker`; `destroyProcessTreeLocked()` guarantees one process tree (`4` PIDs). |
| N3 | `reversedArray()` template mirroring (180° flip) | **Fixed** | Replaced with `mirrorHorizontal(...)` (`BoardVisionEngine.kt:130`). |
| N4 | Mean-row orientation rule | **Unchanged** | Retained; only move-1 full-board calibration runs in Hint mode. |
| N5 | No UCI `stop` on stale search | **Fixed** | `requestStop()` sends `stop` immediately on board change, waits for & discards `bestmove` before next `go` (`ChessEngine.kt:94`). |
| N6 | `matchesObservedColors` misses 1-square removal | **Mitigated** | Unrecognized changes fail cleanly instead of silently advancing bogus history. |
| N7 | Counters only advance on new frames | **Unchanged** | Low impact with `noBoard` guard (`ScreenBoardTracker.kt:758`). |
| N8 | Colors-only board detection | **Unchanged** | Low priority per `REVIEW.md`. |
| N9 | Missing `enPassantTarget` | **Fixed** | `enPassantTargetAfter` tracked and carried on snapshots (`ChessBoardState.kt:269,642,652`, `ScreenBoardTracker.kt:892,898`). |
| N10 | `position fen` with `fullmove=1`, `halfmove=0` | **Fixed (by design)** | Always sends `position startpos moves <all moves>`. |
| N11 | `stop()` race recycling bitmaps before poll stops | **Fixed** | `stop()` cancels `pollJob` and acquires `scanMutex.withLock` before releasing/closing/recycling (`ScreenBoardTracker.kt:196-210`). |
| N12 | Grab-bag cosmetic/bounds issues | **Mostly fixed / N/A** | Bubble drag clamped (`FloatingBubbleView.kt:183-184`), thin outline (`BoardHighlightView.kt:19`), clean layout insets (`MainActivity.kt:76`). |
| N13 | No `quit` / `destroyForcibly` | **Fixed** | Sends `stop\nquit\n`, waits 400 ms, `destroy()`, waits 400 ms, `destroyForcibly()`, then `killDescendantsByPpid` (`ChessEngine.kt:599-620`). |
| N14 | Dead helpers & copy | **Partly cleaned / low** | Copy updated to Moodfish; harmless unused `ChessBoardState` helpers remain low priority. |
| N15 | Template oscillation | **Skipped** | Per `REVIEW.md`, not a defect. |
| M1 | Bubble-tap eval ignores side to move | **Fixed** | Only evaluates/shows Moodfish's move on user's turn; verified 0 eval/show lines on opponent's turn. |
| M2 | Draggable bubble occluding squares → dropped pieces | **Mitigated** | Default bubble parked at `0.895 * screenH` clear of board & clocks (`OverlayService.kt:264`). User can still drag bubble over the board (not blocked). |
| M3 | 15 no-board frames wipe calibration mid-game | **Fixed** | `resetCalibration()` gated on `currentSnapshot == null && pendingSavedGame == null` (`ScreenBoardTracker.kt:758`). |
| M4 | Illegal FEN / EOF leaves `isEngineReady=true` | **Fixed** | Full move-list tracking from move 1 eliminates arbitrary FENs; `destroyProcessTreeLocked()` resets `isEngineReady = false` on EOF/error (`ChessEngine.kt:583`) and kills leaks before restart. |
| M5 | Undo runs before move detection (breaks repetitions) | **Fixed** | Single-move detection runs BEFORE Undo (`ScreenBoardTracker.kt:519,567`). |
| Suspected | Stale eval leaves bubble stuck on "thinking" | **Mitigated** | `requestStop()` discards stopped move and next eval/status update clears thinking state cleanly. |

---

## 5. Known Gaps / Items Not Done & Why

1. **Session count persistence across kills (`MemorySession`):** Spec asked to check where v3.3 writes its session file and verify count survives an app restart. In `repo-v3.3/android/engine/python/moodfish_engine.py` (`L645-658`, `L1942-1944`, `L2071-2072`), v3.3 replaces `uci.SessionManager` with in-memory **`MemorySession`** (`_kept`), returns `Path("moodfish-session-in-memory")`, and drops `ConfigFile`/`LogFile`/`SessionFile`. The app creates and passes `HOME=filesDir/moodfish_home` and `XDG_DATA_HOME=filesDir/moodfish_home/data` and never sends `ucinewgame` on restart/resume, so session counts increment in-process across consecutive games — **but cannot persist across engine/app kills without modifying Moodfish engine code** (forbidden for Job 3).
2. **`info string resign` live banner on screen:** Verified headlessly in Job 2 (`seed=5`, Q+R-down endgame, 2nd consecutive move); not reproduced end-to-end from move 1 via live screen taps in Job 3 because reaching the threshold through random play is slow. Code path wires `resigned=true` to red highlight + `"Moodfish resigns"`.
3. **Full game in DroidFish:** DroidFish 1.90 (`org.petero.droidfish_100.apk`) draws blue/green book arrows on ranks 2–5 by default (`32_droidfish_open.png`), which pushes `fgFrac >= 0.10` and causes `detectStartingOrientation` to reject startpos as `"Needs a new game"`. All full-game, clock, recovery, and heat tests used `verification/clock_test.html` served locally over `adb reverse tcp:8765`. Disabling DroidFish book arrows was not run in Job 3.
4. **A6 rotation handling / M2 dragging occlusion:** Not implemented; portrait-only layout retained, and bubble defaults clear of board/clocks.
5. **Run 1 `skin_temp_c` parsing bug:** `run_heat_test.py` matched the first (`Cached temperatures`) block of `dumpsys thermalservice` in Run 1 (`35.354 °C` constant), fixed for Run 2 to parse `Current temperatures from HAL:` (`26.913 → 30.86 °C`). Battery temps (`dumpsys battery`) and CPU temps (HAL dict overwrite) are valid in both runs.
