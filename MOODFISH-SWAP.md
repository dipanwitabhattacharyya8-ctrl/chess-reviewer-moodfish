# MOODFISH-SWAP.md — Chess Reviewer (`overlay-reviewer/`) Switched to Moodfish v3.3

Target repo: `/home/amitava/projects/moodfish-v3/chess-guide` (local branch `moodfish`, based on tag `v1.0` commit `82ce863`; **never pushed upstream**).
Engine repo (unchanged for Job 3): `/home/amitava/projects/moodfish-v3/repo-v3.3` branch `duet/v3.3-phone` (`5f9615d`).
Full text diff vs `v1.0` (no binaries): `/home/amitava/projects/moodfish-v3/SWAP.diff` (`14,109` lines, `700,262` bytes, includes Jobs 3–5b, `MaiaQnnServer.kt`, and `v1.0.0` fixes).
Test device: OnePlus 13 (`CPH2649`, Android 17 / SDK 37, `1440x3168`, `640 dpi`, wireless adb `192.168.0.70:45559`).

> [!IMPORTANT]
> **Private bundle warning (personal use only):** The installed APK bundles **85** `.so` files from `/home/amitava/private/moodfish-android-v3.3/` (replacing the original `libstockfish.so`). Three files (`libmf_book.so`, `libmf_style.so`, `libmf_think_time.so`) are private personal-use-only artifacts rather than the public 82-file release set. Zero `.so` files, APKs, weights, or Moodfish engine files are included in `SWAP.diff` or pushed to GitHub.

---

## 1. Files Changed (branch `moodfish` vs tag `v1.0`)

23 text files in `SWAP.diff` (plus `jniLibs/arm64-v8a/*.so`, excluded from `SWAP.diff` and GitHub):

- **Modified (12):**
  - `overlay-reviewer/app/build.gradle` — `versionCode 3`, `versionName '1.0.0'`, `useLegacyPackaging = true`, `abiFilters 'arm64-v8a'`, added bundled `com.google.mlkit:text-recognition:16.0.1`.
  - `overlay-reviewer/app/src/main/AndroidManifest.xml` — `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`, explicit `tools:node="remove"` for `INTERNET` and `ACCESS_NETWORK_STATE`, `extractNativeLibs="true"`, registered `NoticesActivity`.
  - `overlay-reviewer/app/src/main/res/values/strings.xml` — app name `"Moodfish Overlay"`.
  - `overlay-reviewer/app/src/main/res/layout/activity_main.xml` — 11-level grid (`Level 1`–`Level 11`), Custom Elo slider (`400–3000`, step `50`), `Full power` toggle, `Calm`/`Persistent` switch, battery-exemption button, `Game Log` card, inline Licences card.
  - `.../BoardHighlightView.kt` — **default indication: arrows** (semi-transparent shaft + triangular arrowhead with dark contrast border, green for Moodfish's move, red on resign) paired with `3dp` rounded-rectangle outlines, plus pure-float `OverlayArrowMask` shared with `BoardVisionEngine.kt` (`S1`).
  - `.../BoardVisionEngine.kt` — reusable `IntArray` pixel buffer (`L69, L183-186`), `mirrorHorizontal` replacing `reversedArray` (`L130`), 2-move promotion classification via `classifyPiece` (`L729`).
  - `.../ChessBoardState.kt` — `enPassantTargetAfter` (`L269, L642, L652`), move/snapshot tracking helpers.
  - `.../ChessEngine.kt` — Moodfish v3.3 native process launcher (`libstockfish.so` launcher + `libmaia_sidecar.so` + 2 `libsf19_dotprod.so`), single-process-tree teardown (`stop\nquit\n` + `destroy` + `destroyForcibly` + `killDescendantsByPpid`, `L582-635`), advertised-option filtering (never touches `Skill Level`), `INITIAL_READY_TIMEOUT_MS = 120_000`, `NO_CLOCK_MOVETIME_MS = 3000`, `MIN_MOVETIME_MS = 2600`, `MIN_STUCK_TIMEOUT_MS = 30_000`, `requestStop()` (`L94`), `HOME`/`XDG_DATA_HOME` set to `filesDir/moodfish_home` & `.../data`, opt-in slower-core `taskset` pinning via `files/pin_slower_cores` (**OFF by default**; `0x` prefix removed at `L264` for Android toybox `taskset`).
  - `.../FloatingBubbleView.kt` — shows state (`loading…`, `ready`, `thinking`, `restarting`, `not running`), clamped drag bounds (`L183-184`).
  - `.../MainActivity.kt` — `MediaProjectionConfig.createConfigForDefaultDisplay()` (`L213`), 11-level picker + Custom slider + Full power + Mode switch (pending until next game), battery-opt button (`L176`), `NoticesActivity` (`L186`), `Game Log` card, inline licences.
  - `.../OverlayService.kt` — Hint mode only (Review mode removed), bubble parked at `0.895 * screenH` clear of bottom clock (`L264`), result banner with inline `Fix` choices (`Moodfish / Draw / Opponent / ×`), `clearReview` / `hideResultBanner`, full teardown on destroy.
  - `.../PreferencesManager.kt` — `EngineConfig`, `MoodfishMode`, pending/active config separation, saved game move list persistence (`active_game.json`), `game_log.json`.
  - `.../ScreenBoardTracker.kt` — full-game `position startpos moves ...`, `ucinewgame` once per real new game (`resetGameState` in `captureAndProcess`, never on restart/resume), `stop` + discard stale bestmove mid-search, crash-resume with 5-frame grace, mid-game attach → `"Needs a new game"`, `FLAG` on `0:00` clock (in `3f2cc6d` `triggerScreenResultScan` allowed ply-1 flags while `evaluateCurrentTurnAsync` still had `hasClock || movesSoFar.size >= 2`; aligned in Job 5), fixed false `+3s` increment on `10:00+0`, terminal board detection (mate/stalemate), M3 calibration-wipe guard, M5 single-move detection before Undo (Job 5 adds repetition-to-startpos check with clock-reset guard), `scanMutex` synchronization in `stop()` (must stay on `Dispatchers.Default`), reusable bitmaps.
- **Added (11):** `ClockReader.kt`, `GameResultReader.kt`, `NoticesActivity.kt`, `UciLogger.kt`, `assets/licenses/{Python-LICENSE.txt,Stockfish-GPL-3.0.txt,THIRD_PARTY_NOTICES.md,maia3-AGPL-3.0.txt,onnxruntime-LICENSE.txt,onnxruntime-ThirdPartyNotices.txt}`. *(Job 4 added `MaiaQnnServer.kt` + `"AI chip"` switch, OFF by default.)*
- **Native bundle (untracked, excluded from diff/GitHub):** 85 `.so` files in `overlay-reviewer/app/src/main/jniLibs/arm64-v8a/`, all 16 KB aligned (`pageSizeCompat=0`). Merged APK (`214.64 MiB` in Job 3; `291.5 MiB` after Job 4 QNN libs) has **no `INTERNET`** and **no `ACCESS_NETWORK_STATE`** permission.
- **Fresh-clone build note:** `.gitignore` excludes `*.jar`, which also ignores `gradle/wrapper/gradle-wrapper.jar`; `./gradlew` therefore fails on a fresh clone unless you run a locally installed Gradle 8.11.1 (or copy/un-ignore that single wrapper jar).

---

## 2. How to Start on the Phone + One-Time ADB Commands for Other Phones

1. Install the debug APK (`adb install -r overlay-reviewer/app/build/outputs/apk/debug/app-debug.apk`).
2. Run these **one-time adb commands** on each Android 14+ phone (prevents Android's phantom-process killer from killing Moodfish's child `libmaia_sidecar.so` / `libsf19_dotprod.so` processes, and exempts the app from Doze):
   ```sh
   adb shell settings put global settings_enable_monitor_phantom_procs false
   adb shell dumpsys deviceidle whitelist +com.chess.overlay
   ```
   **Why we dropped `device_config set_sync_disabled_for_tests persistent`:** that command freezes *all* server-pushed feature flags phone-wide, not just phantom-process limits. On Android 14+, `settings_enable_monitor_phantom_procs false` alone suffices (equivalent to Developer options → **"Disable child process restrictions"**).
   **Vendor UI steps (cannot be set reliably via adb):**
   - **OnePlus 13 (ColorOS):** App info → Battery → **"Allow background activity"**.
   - **Xiaomi 17 (HyperOS 3):** Developer options → enable **"Install via USB"** and **"USB debugging (Security settings)"** (Mi account sign-in required for `settings put`); App info → Battery saver → **"No restrictions"**; enable **Autostart** (verify on device).
3. Open **Moodfish Overlay** → grant **Display over other apps** and **Notifications** → tap **Exempt** (if not done via adb) → pick Level (`Level 1`–`Level 11`, Custom slider `400–3000`, or `Full power`) and Mode (`Calm` default or `Persistent`) → tap **Start Overlay Service** → tap **Cast** (default full-display capture).
4. Optional experimental flags (both kept **OFF** by default):
   ```sh
   adb shell run-as com.chess.overlay touch files/pin_slower_cores   # enable dynamic slower-core pinning
   adb shell run-as com.chess.overlay rm -f files/pin_slower_cores   # disable (default)
   adb shell run-as com.chess.overlay touch files/enable_ai_chip     # force Job 4 Adreno GPU Maia backend
   adb shell run-as com.chess.overlay rm -f files/enable_ai_chip     # disable (default)
   ```
5. **Undo commands (every device setting modified during setup or testing):**
   ```sh
   adb shell settings delete global settings_enable_monitor_phantom_procs
   adb shell device_config delete activity_manager max_phantom_processes   # if set by older Job 3 instructions
   adb shell device_config set_sync_disabled_for_tests none               # if set by older Job 3 instructions
   adb shell dumpsys deviceidle whitelist -com.chess.overlay
   adb shell run-as com.chess.overlay rm -f files/pin_slower_cores
   adb shell run-as com.chess.overlay rm -f files/enable_ai_chip
   adb shell settings put system screen_off_timeout 1800000               # restore original 30-min screen timeout
   ```

---

## 3. Test Results (OnePlus 13, Exact Numbers — Job 3 raw evidence held locally)

> [!NOTE]
> Raw Job 3 artifacts (`verification/*.json`, `verification/job3_shots/`, `levels_game.py`, `run_heat_test.py`) are held locally on the workstation rather than committed to GitHub. Job 5's repeatable regression script (`verification/run_check_suite.py`) is committed in this repo.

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
- **Results & Game Log:** **9/9** result banners passed (`R-W`, `R-B`, `T-W`, `T-B`, `M-W`, `M-B`, `D-A`, `YW-R`, `YL-T`), Fool's mate (`TERMINAL_BOARD outcome=BLACK_CHECKMATE`), `FLAG me` (`0:00` vs `0:13.4`), `FLAG opp` on ply 1 (`0:00` vs `0:15.0`, detected via `triggerScreenResultScan` — note `evaluateCurrentTurnAsync` in `3f2cc6d` still had `hasClock || movesSoFar.size >= 2`, aligned in Job 5), `Fix → Draw` updated `game_log.json` (`31_main_gamelog.png`).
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
| A5 | Per-frame full-screen pixel/bitmap allocations | **Fixed (allocs; local evidence)** | Reusable `IntArray` (`BoardVisionEngine.kt:69,183-186`) + reusable bitmaps/row copy (`ScreenBoardTracker.kt:204-208`). 0 GC / 0 LOS freed in 5 min (vs 19 LOS / 323.0 MB) in local `job3_a5_5min.json`. Active-play CPU was `3.772%` of 1 core (DOM clock ticking every 100 ms). |
| A6 | Rotation not handled (fixed capture size) | **Not fixed** | App/board flow assumes portrait (`MainActivity` locked portrait); dynamic DisplayListener/recreation not added. See §5. |
| A7 | No timeout/watchdog on engine | **Partial in `3f2cc6d` → Fixed in Job 5** | In `3f2cc6d`, `withTimeoutOrNull` wrapped blocking `readLine()` directly for `uci`/`readyok`/config/`newGame`, so only `go` actually timed out (`CHECK.md` A2). Job 5 wraps every handshake/config/drain read in `engineScope.async` (`readUntilTokenLocked`). |
| S1 | Self-highlight inside capture | **Mitigated** | Replaced thick filled/arc overlay with thin `3dp` rounded-rect outline (`BoardHighlightView.kt:19,126-133`), clear of corner samples (`0.08*sq`). Not explicitly masked in `detectBoard`. |
| S2 | Bare `createScreenCaptureIntent()` | **Fixed** | Uses `MediaProjectionConfig.createConfigForDefaultDisplay()` on API 34+ (`MainActivity.kt:213`). |
| S3 | Promotion string (`q` hardcoded on 2-move) | **Fixed** | 2-move promotions classified via `classifyPiece` (`BoardVisionEngine.kt:729`). |
| S4 | Mid-animation / premove highlight capture | **Mitigated / unchanged** | 2-frame signature debounce retained; live premove/mid-animation still untested on Chess.com live sites (per Moodfish rule). |
| N1 | 16 KB ELF page alignment | **Fixed (local binaries)** | All 86 bundled `.so` files (85 Moodfish + ML Kit) verified 16 KB aligned locally (`pageSizeCompat=0`); binaries excluded from repo. |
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
| N13 | No `quit` / `destroyForcibly` | **Partial in `3f2cc6d` → Fixed in Job 5** | In `3f2cc6d`, `destroyProcessTreeLocked()` closed streams before killing the process (deadlock risk on hung engine, main-thread ANR risk) and scanned `/proc` after root died (`CHECK.md` A1, A3). Job 5 collects BFS descendants first, kills tree before closing streams, adds `Process.toString()` fallback + `KILL_TREE_SKIPPED`, and calls `stopEngineAsync()` off the main thread. |
| N14 | Dead helpers & copy | **Partly cleaned / low** | Copy updated to Moodfish; harmless unused `ChessBoardState` helpers remain low priority. |
| N15 | Template oscillation | **Skipped** | Per `REVIEW.md`, not a defect. |
| M1 | Bubble-tap eval ignores side to move | **Fixed** | Only evaluates/shows Moodfish's move on user's turn; verified 0 eval/show lines on opponent's turn. |
| M2 | Draggable bubble occluding squares → dropped pieces | **Mitigated** | Default bubble parked at `0.895 * screenH` clear of board & clocks (`OverlayService.kt:264`). User can still drag bubble over the board (not blocked). |
| M3 | 15 no-board frames wipe calibration mid-game | **Fixed** | `resetCalibration()` gated on `currentSnapshot == null && pendingSavedGame == null` (`ScreenBoardTracker.kt:758`). |
| M4 | Illegal FEN / EOF leaves `isEngineReady=true` | **Partial in `3f2cc6d` → Fixed in Job 5** | Full move-list tracking eliminates arbitrary FENs and resets `isEngineReady = false` on EOF/error; Job 5 fixes the teardown deadlock & orphan-reparenting leak (`CHECK.md` A1, A3). |
| M5 | Undo runs before move detection (breaks repetitions) | **Partial in `3f2cc6d` → Fixed in Job 5** | `3f2cc6d` fixed Undo-before-move, but repetitions back to startpos (`1. Nf3 Nf6 2. Ng1 Ng8`) still triggered `NEW_GAME` (`CHECK.md` A4). Job 5 checks single-move repetition before starting a new game and resets only on game end or clock reset. |
| Suspected | Stale eval leaves bubble stuck on "thinking" | **Mitigated** | `requestStop()` discards stopped move and next eval/status update clears thinking state cleanly. |

---

## 5. Known Gaps / Items Not Done & Why

1. **Session count persistence across kills (`MemorySession`):** Spec asked to check where v3.3 writes its session file and verify count survives an app restart. In `repo-v3.3/android/engine/python/moodfish_engine.py` (`L645-658`, `L1942-1944`, `L2071-2072`), v3.3 replaces `uci.SessionManager` with in-memory **`MemorySession`** (`_kept`), returns `Path("moodfish-session-in-memory")`, and drops `ConfigFile`/`LogFile`/`SessionFile`. The app creates and passes `HOME=filesDir/moodfish_home` and `XDG_DATA_HOME=filesDir/moodfish_home/data` and never sends `ucinewgame` on restart/resume, so session counts increment in-process across consecutive games — **but cannot persist across engine/app kills without modifying Moodfish engine code** (forbidden for Job 3).
2. **`info string resign` live banner on screen:** Verified headlessly in Job 2 (`seed=5`, Q+R-down endgame, 2nd consecutive move); not reproduced end-to-end from move 1 via live screen taps in Job 3 because reaching the threshold through random play is slow. Code path wires `resigned=true` to red highlight + `"Moodfish resigns"`.
3. **Full game in DroidFish:** DroidFish 1.90 (`org.petero.droidfish_100.apk`) draws blue/green book arrows on ranks 2–5 by default (`32_droidfish_open.png`), which pushes `fgFrac >= 0.10` and causes `detectStartingOrientation` to reject startpos as `"Needs a new game"`. All full-game, clock, recovery, and heat tests used `verification/clock_test.html` served locally over `adb reverse tcp:8765`. Disabling DroidFish book arrows was not run in Job 3.
4. **A6 rotation handling / M2 dragging occlusion:** Not implemented; portrait-only layout retained, and bubble defaults clear of board/clocks.
5. **Run 1 `skin_temp_c` parsing bug:** `run_heat_test.py` matched the first (`Cached temperatures`) block of `dumpsys thermalservice` in Run 1 (`35.354 °C` constant), fixed for Run 2 to parse `Current temperatures from HAL:` (`26.913 → 30.86 °C`). Battery temps (`dumpsys battery`) and CPU temps (HAL dict overwrite) are valid in both runs.

---

## 6. Job 5 (`CHECK.md` High & Medium Fixes + `verification/run_check_suite.py`)

Branch: `review/check-job3` → merged into `main`. All High & Medium findings in `memory/reports/CHECK.md` fixed, plus two additional real bugs uncovered while running the new regression suite:

- **Extra bug #1 caught by `run_check_suite.py` (`A1b`):** On this OnePlus 13 (Android 17), `Process.destroyForcibly()` delivered only `SIGTERM` (`ShdPnd=0x4000`), leaving a `SIGSTOP`ped `libstockfish.so` launcher alive (`T`, `71 MB` RSS) with 3 zombie children (`Z`). Fixed in `ChessEngine.kt` by calling `AndroidProcess.sendSignal(rootPid, 9)` directly before `proc.waitFor(500, MILLISECONDS)` and killing descendants (`KILL_ROOT_SIGKILL` + `KILL_ORPHAN_CHILD`).
- **Extra bug #2 caught by `run_check_suite.py` (`A5b` / `A2b`):** After `newGame()` timed out at 30 s, it called `startEngineLocked(config)` without first calling `destroyProcessTreeLocked()`; when `lastAppliedConfig == config`, `startEngineLocked` returned `true` without restarting the hung engine. Fixed by calling `destroyProcessTreeLocked()` before `startEngineLocked(config)` in both error paths of `newGame()`.
- **Summary of `CHECK.md` fixes:**
  - **A1 (High):** Collect BFS descendants, kill tree (`SIGKILL` root + children) **before** closing streams; atomic handle snapshot under `writeLock`; `ScreenBoardTracker.stop()` calls `engine.stopEngineAsync()` off the main thread.
  - **A2 (High):** `readUntilTokenLocked()` reads on `engineScope.async` inside `withTimeoutOrNull` for `uci`, initial `readyok`, config, `newGame`, and post-`bestmove` drain; `newGame()` tears down hung process before restarting.
  - **A3 (High):** BFS `/proc/*/stat` collects descendant PIDs **before** killing root; `extractPid()` falls back to `Regex("pid=(\\d+)")` on `Process.toString()` and logs `KILL_TREE_SKIPPED` if null.
  - **A4 (Med-High):** In `ScreenBoardTracker` startpos handling, active tracked games first check `inferNextBoardForSingleMove` and keep legal repetitions (`1. Nf3 Nf6 2. Ng1 Ng8`) in the same game unless clocks reset (`NEW_GAME_CLOCK_RESET`, accounting for `lastMyClockElapsedMs` on non-increment games) or game ended.
  - **A5 (Med):** `ClockGoArgs.remainingAfterElapsed(elapsedMs)` subtracts wall time on retry and skips retry if `< 3000 ms` remains (`RETRY_SKIPPED_LOW_CLOCK` / `RETRY_CLOCK_ADJUSTED`).
  - **A6 (Med):** `ClockReader.computeReportedClockMs(myClockMs)` never returns `0` (`>= 2500 ms`: `-2000 ms` floored at `500`; `< 2500 ms`: `-(myClockMs/5)` clamped `50..500 ms`, floored at `1 ms`; `oppClockMs` floored at `1 ms`).
  - **A7 (Med-Low):** `requestStop()` sends `stop` only while `isGoInFlight && !stopSentForCurrentGo`; `searchMove()` drains `isready` → `readyok` after every `bestmove` before releasing `ioMutex`.
  - **A8 / A9 / A10 / B / E:** `evaluateCurrentTurnAsync` awaits `lastNewGameJob?.join()` before first `go`; ply-1 `0:00` flag check aligned with `triggerScreenResultScan`; `cp`/`mate` mutually reset; `Dispatchers.Default` comment added on `trackerScope`; `logProcessAffinities()` logs `Cpus_allowed_list` when `pin_slower_cores` is active.
- **Phantom-process killer state on OnePlus 13:** Legacy `device_config set_sync_disabled_for_tests` reset to `none` and `max_phantom_processes` deleted; `settings put global settings_enable_monitor_phantom_procs false` remains set. **Reboot persistence:** **PENDING manual reboot verification** (not run automatically because `adb reboot` drops wireless adb until unlock; after rebooting, verify `adb shell settings get global settings_enable_monitor_phantom_procs` still returns `false`).
- **`verification/run_check_suite.py` final run (`OnePlus 13`, `--restarts 50`, `OVERALL: PASS`, `17/17`):**
  - `static_contracts`: **PASS** (`INTERNET=False`, `ACCESS_NETWORK_STATE=False`, all A1–A10/B/E code contracts `True`)
  - `repo_no_binaries`: **PASS** (`tracked=57`, `forbidden=[]`)
  - `phantom_process_setting`: **PASS** (`settings_enable_monitor_phantom_procs=false`)
  - `A6_low_clock_engine`: **PASS** (7/7 White & Black, `1500..2800 ms` → `wtime/btime 500..1920 ms`, `138–193 ms` latency, `0` leftovers)
  - `A3_restart_50x_no_orphans`: **PASS** (`50/50`, `min=2.66s`, `med=2.76s`, `max=2.85s`, `live_engine_procs=0`)
  - `A8_ucinewgame_before_first_go`: **PASS** (`idx_ucn=36`, `idx_rok=38`, `idx_go=41`)
  - `A4_repetition_startpos_same_game`: **PASS** (`new_game_count=1`, `ucinewgame_count=1`, `rep_tag=True`, `pos4_ok=True`)
  - `A7_stop_in_flight_and_readyok_drain`: **PASS** (`stop_count=1`, `stray_stops=0`, `discard_count=1`, `missing_drain=0`)
  - `A4b_clock_reset_triggers_new_game`: **PASS** (`ok_cr=True`, `reset_tag=True`)
  - `A6b_app_ocr_low_clock`: **PASS** (`0:01.5→wtime 1200 (0.04s)`, `0:02.0→wtime 1600 (0.04s)`, `0:02.8→wtime 800 (0.06s)`)
  - `A3b_app_kill9_launcher_midsearch`: **PASS** (`ok_rec=True`, `retry_logged=True`, `engine_procs_after=4`; `kill_orphan_logged=False` expected because external `kill -9` reparents children before app teardown, and children self-exit on pipe EOF)
  - `A1b_app_sigstop_launcher_watchdog`: **PASS** (`timed_out=True`, `kill_root_sigkill=True`, `kill_orphan_logged=True`, `ok_rec=True`, `engine_procs_after=4`)
  - `A1a_stop_overlay_midsearch_no_anr`: **PASS** (`stop_call_s=2.68` incl. `uiautomator dump`, `zero_procs=True`, `leftover=0`, `anr_count=0`)
  - `A2_kill_during_startup_no_hang`: **PASS** (`error_logged=True`, `zero_procs=True`, `leftover=0`)
  - `A2b_newgame_timeout_kills_and_restarts`: **PASS** (`ok_show=True`, `ng_timeout=True`, `kill_root=True`, `relaunched=True`)
  - `A5_retry_clock_adjusted`: **PASS** (`RETRY_CLOCK_ADJUSTED elapsed=4264ms newActual=6736ms newReported=4736ms`)
  - `A5b_retry_skipped_low_clock`: **PASS** (`ok_go=True`, `ok_skip=True`)

---

## 7. Job 5b & `v1.0.0` Release (Xiaomi 17 `SM8850`, HyperOS `OS3.0`, Arrows & Chess.com-Style Stability)

App version bumped to **`1.0.0`** (`versionCode 3`) and tagged **`v1.0.0`** on private `main`.

### 7.1 `v1.0.0` Fixes & Features
- **Default indication arrows (`BoardHighlightView.kt`, `BoardVisionEngine.kt`, `OverlayService.kt`):** Arrows (green shaft + arrowhead with dark contrast border; red on resign) plus `3dp` rounded-rect outlines are now the default indication. `OverlayArrowMask` masks arrow pixels directly out of `sampleSquareBackground` and `extractSquarePatch` with zero per-pixel allocations (`S1` verified: `4 s` White / `3.5 s` Black idle with arrow on screen → `0` `TRANSIENT_DIFF`, `0` `NEEDS_NEW_GAME`).
- **Chess.com-style legal-move dot filter (`BoardVisionEngine.kt`):** `CALC` on bundled Neo (`fgFrac 0.453–0.818`, `lumaRange 78.9–186.1`) and Classic (`0.455–0.825`) assets vs simulated `14%`–`22%` translucent black dots (`fgFrac ~0.215`, `lumaRange 0.0`, `maxDist 50–153`). Squares matching `fgFrac < 0.32f && lumaRange < 30f && maxFgDist < 180` are treated as `EMPTY`. Verified on `clock_test.html` with 6 dots on `c3–e4`: stayed locked on `startpos` showing `e2→e4` (`0` `NEEDS_NEW_GAME`).
- **Transient-mismatch grace window + drag-and-hold handling (`ScreenBoardTracker.kt`):** `MAX_UNRECOGNIZED_SCANS = 8` (`~1.6 s` extra after the `2`-frame `400 ms` debounce ≈ `2.0 s` total) absorbs brief popups, animations, and drag-and-hold states before calling `markNeedsNewGame(...)`, and logs exact differing squares (`diffs.take(12)`) when it does fire.
- **Verified stash recovery (`ScreenBoardTracker.kt`):** If a longer popup or drag-and-hold (> `2 s`) triggers `markNeedsNewGame` during an active tracked game, the last verified in-memory snapshot is saved (`STASHED_FOR_RECOVERY`) and automatically resumed (`RESUMED_FROM_STASH [no ucinewgame]`) *only* on exact match or 1 legal move — never guessing history. Cleared on `NEW_GAME` and `checkAndHandleTerminal`. Verified on `clock_test.html` after `3.5 s` `?mid=1` popup: `STASHED_FOR_RECOVERY plies=1` → `RESUMED_FROM_STASH plies=1 [no ucinewgame]` → re-evaluated `e7e5`.
- **Xiaomi low-clock pre-restart guard (`ChessEngine.kt`):** Caught on Xiaomi's faster USB `kill -9`: when `attempt == 1` died with `< 3 s` remaining, it wasted `4.4 s` restarting Moodfish before checking `remainingAfterElapsed`, letting the clock hit `0:00`. Now checks remaining clock *before* restarting (`RETRY_SKIPPED_LOW_CLOCK elapsed=1703ms origActual=3800ms stage=before_restart`).
- **HyperOS 3 note:** `adb install -r` resets `SYSTEM_ALERT_WINDOW` back to `ignore` on Xiaomi HyperOS `OS3.0`; re-grant via UI or `adb shell appops set com.chess.overlay SYSTEM_ALERT_WINDOW allow` after updates. Screen-capture dialog button reads `"Share screen"` (scope `"Share entire screen"`).

### 7.2 Xiaomi 17 (`31434eac`, `25113PN0EI`, `SM8850`, Android 17 / HyperOS `OS3.0`, `1220x2656` @ `520 dpi`) Verification
- **CPU clusters:** `cpu0–cpu5` max `3,628,800 kHz` (`3f`), `cpu6–cpu7` max `4,608,000 kHz`. Kernel page size `4096`; APK `pageSizeCompat=0`; zero `INTERNET` / `ACCESS_NETWORK_STATE`.
- **Phantom-process reboot persistence:** `settings put global settings_enable_monitor_phantom_procs false` verified **`false`** after `adb reboot` (`/proc/uptime=153.68 s`), with `device_config sync_disabled_for_tests=none` and `max_phantom_processes=null`. `POST_NOTIFICATIONS` (`true`) and `SYSTEM_ALERT_WINDOW` (`allow`) also persisted across reboot.
- **`levels_game.py` (`levels_xiaomi.json`, `movetime=2600`, `plies=40`):** **`9/9 ALL OK, 0 late`** (human levels `400..3000`: med `399–541 ms`, max `1265–2327 ms`; `engine mode`: med `2556 ms`, max `2560 ms`, `late 0`).
- **`run_check_suite.py` (pre-arrow, with `A5b` pre-restart guard, `check_suite_xiaomi_appflow.json`):** **`17/17 PASS` (`OVERALL: PASS`)**; `A3` passed `50/50` in 3 separate runs (`4.56–4.79 s`, `4.59–4.88 s`, `3.02–6.24 s`, `0` leftovers) and `5/5` in the app-flow pass (`A1b` confirmed `kill_root_sigkill=True` on HyperOS 3 too).
- **`run_check_suite.py` on `v1.0.0` (`check_suite_xiaomi_v100.json` + `check_suite_xiaomi_v100_appflow.json`):** `A3` **`50/50 PASS`** (`1.84–3.25 s`, `med=2.89 s`, `0` leftovers); app-flow pass **`16/17 PASS`** (`A1a`, `A1b`, `A2`, `A2b`, `A4`, `A4b`, `A5`, `A5b`, `A6`, `A7`, `A8` all PASS). Honest harness follow-up: `A6b` read an older `wtime 598000` from its `l_lk - 2000` lookback window and `A3b` saw `ok_go=False` (`ok_rec=True`, `engine_procs_after=4`) because the new `~1.6 s` grace window absorbed `reset_to_mid_then_url`'s `1.2 s` `?mid=1` blip; harness waits need updating past `2.5 s` in the next pass.
- **OnePlus 13 (`192.168.0.70:45559`):** Reachable over wireless adb, locked (`isKeyguardShowing=true`) during `v1.0.0` wrap-up — skipped `v1.0.0` on-device re-run (Job 5 `17/17 PASS` stands in local `check_suite_results.json`).
- **Portability helpers added to `verification/run_check_suite.py` (zero assertion changes):** `--board-top`, `--sq`, screen-relative swipes, `Cast|Share screen|Start now` matching, and `bring_main_to_front()`.

