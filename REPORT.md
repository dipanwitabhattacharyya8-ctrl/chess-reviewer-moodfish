# Bug Review Verification Report: `Harshvdev/chess-guide` (`overlay-reviewer/`, tag `v1.0`)

- **Target repo / commit:** `https://github.com/Harshvdev/chess-guide`, tag `v1.0`, commit `82ce8638bf5a085fe735d2acca248cedcd15e4c5`, subdir `overlay-reviewer/` (`server.ts`, `public/`, `stockfish/` ignored; x86 Stockfish binary never run).
- **Clone path:** `/home/amitava/projects/moodfish-v3/chess-guide` (detached HEAD at `82ce8638bf5a085fe735d2acca248cedcd15e4c5`).
- **Source changes in clone:** None (`git status` clean). Only gitignored `overlay-reviewer/local.properties` created (`sdk.dir=/home/amitava/projects/moodfish-v3/.build-tools/android-sdk`).
- **Gradle wrapper check:** `overlay-reviewer/gradle/wrapper/gradle-wrapper.jar` SHA-256 = `2db75c40782f5e8ba1fc278a5574bab070adccb2d21ca5a6e5ed840888448046`, matches official `https://services.gradle.org/distributions/gradle-8.11.1-wrapper.jar.sha256` byte-for-byte.
- **Test artifacts:** `/home/amitava/projects/moodfish-v3/verification/` (`run_a1.py`, `run_a1_balanced.py`, `recheck_and_a4.py`, `run_a3_midgame.py`, `run_a5.py`, `run_a7.py`, `verify_logic.py`, `verify_suspects.py`, `check_s1_pixels.py`, `check_s1_and_a6_math.py`, JSON logs, GC logs, screenshots in `verification/shots/`).
- **Live-game / login rule:** Only analysis boards (`com.chess` standalone analysis via `chess.com/analysis?fen=...` and `lichess.org/analysis/...` in Firefox) used; no live games, no sign-ins.
- **Cleanup:** `com.chess.overlay` uninstalled (`Success`), `/sdcard/ui.xml` deleted, `user_rotation=0`, `accelerometer_rotation=0`. Per queued Job 2/3 instructions, `screen_off_timeout` left at `28800000` ms (8 h); original value `1800000` ms saved in `verification/original_screen_off_timeout.txt` and will be restored after Job 3.

## Environment

- **Device:** OnePlus 13 (`CPH2649` / `CPH2649IN`, device `OP5D55L1`, `SM8750`) over wireless adb (`192.168.0.70:45559`).
- **Android:** Android `17`, SDK `37`, build `CPH2649_17.0.1.202(EX01)`, display `1440x3168` @ `640 dpi`, `arm64-v8a`.
- **Build:** Debug APK built locally (`overlay-reviewer/app/build/outputs/apk/debug/app-debug.apk`, `84 MB`) with OpenJDK `21.0.13.1`, Gradle `8.11.1`, Android SDK `platforms;android-35` + `build-tools;35.0.0` (AGP auto-fetched `build-tools;34.0.0`, `platform-tools;37.0.3`).
- **Bundled engine:** `app/src/main/jniLibs/arm64-v8a/libstockfish.so`, `99886832` bytes, SHA-256 `4fcda7bde0cb999b42e0f9d2922edad762992ab963d8244f7f8ec1d5b88bc83b`, UCI `id name Stockfish 19`. Executed only via `adb shell run-as com.chess.overlay <legacyNativeLibraryDir>/arm64/libstockfish.so`.
- **Permissions granted:** ColorOS blocked `appops set` and `pm grant` from shell (`SecurityException`, uid 2000). All permissions were granted through system UI dialogs via `adb shell input tap`: `SYSTEM_ALERT_WINDOW` (Settings toggle), `POST_NOTIFICATIONS` (runtime dialog), `MediaProjection` (`Entire screen` for A2–A7; `A single app` → `com.chess` for S2).
- **Browser note:** `com.android.chrome` is disabled (`pm list packages -d`) on this device. `https://www.chess.com/analysis?fen=...` VIEW intents resolved to the installed Chess.com app (`com.chess/.features.analysis.standalonev2.StandaloneAnalysisActivityV2`); Lichess URLs were opened explicitly in Firefox (`org.mozilla.firefox/org.mozilla.fenix.IntentReceiverActivity`).
- **Power state during A5:** Device plugged in / capped at `85%` (`charge_counter_uah=4226000` unchanged throughout both 5-min runs), so battery drain could not be measured.

## Core Claims (A1–A7)

### A1
- **Claim:** "Best move" verdict is an exact match with one 450 ms, 2-thread search (`ScreenBoardTracker.kt` ~L516–534), so equally good moves get flagged and verdicts vary between runs.
- **Verdict:** **CONFIRMED**
- **Severity:** High (product accuracy)
- **Evidence:**
  - Code: `ScreenBoardTracker.kt:38` (`ENGINE_MOVETIME_MS = 450`), `ChessEngine.kt:79-80` (`Threads value 2`, `Hash value 16`), `ScreenBoardTracker.kt:522` (`val isBestMove = userMove.uci.equals(result.bestMoveUci, ignoreCase = true)`). No cp-loss tolerance; `scoreCp` / `mateIn` are parsed (`ChessEngine.kt:148-159`) and logged but never used in verdict or UI.
  - Device benchmark (`verification/run_a1_balanced.py` + `verification/recheck_and_a4.py`): 20 legal mainline middlegames (ply 18–24, `|eval| <= 93 cp`, `verification/a1_balanced_positions.json`), bundled `Stockfish 19` inside `run-as com.chess.overlay`. Reference: `5000 ms` `MultiPV 3` `Hash 64` (16 positions at `Threads 4`, 4 positions with overlapping MultiPV lines under `Threads 4` re-checked cleanly at `Threads 1` in `verification/a1_recheck_t1.json`). Test: 10 runs each at `Threads 2, Hash 16, MultiPV 1, movetime 450` with `ucinewgame` between runs.
  - Results (balanced 20-position set):
    - Positions whose best move changed across 10 runs: **`9/20` (45%)**
    - Positions with a 2nd move within 20 cp in the 5 s MultiPV 3 search: **`15/20` (75%)**
    - Positions with both: **`9/20` (45%)**
    - Runs disagreeing with 5 s MultiPV 3 PV1: **`46/200` (23%)**
    - Runs choosing a non-PV1 move within 20 cp of PV1: **`34/200` (17%)**
    - Notable examples:
      - `nimzo_huebner`: gap `6 cp`, **6 distinct best moves in 10 runs** (`f3d2: 3, h2h3: 3, f3h4: 1, c1e3: 1, a1b1: 1, a2a4: 1`).
      - `sicilian_kan`: gap `11 cp`, 4 distinct (`c1b2: 5, c1e3: 2, d1e2: 2, c3a4: 1`).
      - `italian_giuoco`: gap `1 cp`, 3 distinct (`b2b4: 6, d2f1: 3, d1b3: 1`), `9/10` disagreed with 5 s PV1.
      - `french_classical`: 5 s PV1 `d4c5 (+27)` vs PV2 `e1c1 (+11)` (gap `16 cp`), yet `9/10` 450 ms runs picked `e1c1`.
      - `qgd_tartakower`: gap `0 cp` (`f1d3 +8`, `b2b3 +8`), 2 distinct (`f1d3: 8, b2b3: 2`).
      - `ruy_zaitsev`: gap `4 cp`, 2 distinct (`b3a2: 6, b3c2: 4`).
      - `english_symmetrical`: gap `6 cp`, 3 distinct (`e2e4: 6, c1a3: 2, f3g5: 2`).
  - Secondary run (`verification/a1_results.json`, initial 20 hand-typed FENs, 12 of which were lopsided `|cp| >= 600`): `13/20` changed best move, `14/20` had alt within 20 cp (not used as primary because positions were unrepresentative; kept for completeness).
  - Live incidental confirmation: in S3 (`g7g8q`), the same FEN returned `mate=10` before Undo (`01:43:09.284`) and `mate=9` after Undo (`01:44:12.936`).

### A2
- **Claim:** On mid-game attach, it reads side-to-move from Chess.com's last-move highlight and otherwise assumes it is the user's turn (`BoardVisionEngine.kt:454`).
- **Verdict:** **CONFIRMED**
- **Severity:** High (silently evaluates wrong side to move)
- **Evidence:**
  - Code: `BoardVisionEngine.kt:454` (`val sideToMoveIsWhite = inferSideToMoveFromHighlights(detected, userIsWhite) ?: userIsWhite`); `inferSideToMoveFromHighlights` at `L462-487` looks for top 2 color-shifted squares (`colorDist > 25`) with one `EMPTY` and one occupied.
  - Device test (`verification/shots/04_browser.png`, `05_a2_highlight.png`): Opened `https://www.chess.com/analysis?fen=r1bq1rk1/ppp2ppp/2n2n2/3pp3/1bPP4/2N2N2/PP2PPPP/R1BQKB1R%20b%20KQ%20-%200%206` (Black to move, no last-move highlight; Chess.com shows `-7.21 6... exd4`).
  - Logcat:
    - `00:47:48.041 I ScreenBoardTracker: Mid-game board reconstructed (theme=classic, score=0.978, userIsWhite=true, sideToMove=w)`
    - `00:47:48.497 I ChessEngine: Engine result: bestmove=f3e5 (from f3 to e5), cp=-88, mate=null`
    - `00:48:20.230 I OverlayService: BEFORE_TURN: Showing move from=f3 to=e5`
  - Visual: `05_a2_highlight.png` draws green outlines on White's `f3` and `e5` while Black is to move.

### A3
- **Claim:** Attaching mid-game only works with Chess.com Neo/Classic pieces; other piece sets need a game started from move 1.
- **Verdict:** **CONFIRMED**
- **Severity:** Medium (contradicts UI copy in `activity_main.xml:241`)
- **Evidence:**
  - Code: `BoardVisionEngine.kt:54` (`MIN_MIDGAME_THEME_SCORE = 0.78f`), `L71-78` (only loads `neo` PNGs and `classic_templates.txt`), `L360-384` (rejects below `0.78f`). `OverlayService.kt:271` displays `"Custom theme: start a new game from move 1 to calibrate"`.
  - Device test (`verification/run_a3_midgame.py`, `shots/10_a3_lichess_midgame.png`, `11_a3_midgame_toast.png`, `12_a3_lichess_startpos.png`, `12b_a3_startpos_hl.png`):
    - **Mid-game on Lichess default (Cburnett) pieces** (`https://lichess.org/analysis/r1bq1rk1/ppp2ppp/2n2n2/3pp3/1bPP4/2N2N2/PP2PPPP/R1BQKB1R_w_KQ_-_0_6`, after resetting Chess.com calibration):
      - `01:36:26.307 D BoardVisionEngine: Mid-game reconstruction confidence too low (0.5562511 on classic)` (repeated at `01:36:28.247`, `01:36:36.434`).
      - Tapping the bubble showed toast: `"Custom theme: start a new game from move 1 to calibrate"` (`11_a3_midgame_toast.png`).
    - **From move 1 on Lichess default (Cburnett) pieces** (`https://lichess.org/analysis/standard`):
      - `01:38:36.166 I ScreenBoardTracker: Starting position calibrated (userIsWhite=true)`
      - `01:38:36.618 I ChessEngine: Engine result: bestmove=e2e4 (from e2 to e4), cp=33, mate=null`
      - Green highlight drawn cleanly on `e2` and `e4` (`12b_a3_startpos_hl.png`).

### A4
- **Claim:** Castling rights are guessed from where pieces stand (`ChessBoardState.kt:58-67`), so it can suggest illegal castling.
- **Verdict:** **CONFIRMED**
- **Severity:** High (recommends illegal moves on mid-game attach)
- **Evidence:**
  - Code: `ChessBoardState.kt:58-67` (`CastlingRights.fromBoard`: `whiteKingside = board["e1"] == 'K' && board["h1"] == 'R'`, etc.). Called in `ScreenBoardTracker.kt:461` on every `resetGameState`, including mid-game attach.
  - Device test (`shots/07_a4.png`, `07_a4_highlight.png`): Opened `https://www.chess.com/analysis?fen=3r1k2/pp3ppp/8/5q2/8/8/PP3PPP/4K2R%20w%20-%20-%200%2020` (castling rights `-`, illegal; Chess.com shows `-M2`: `20. a3 Qe4+ 21. Kf1 Rd1#`).
  - Logcat:
    - `00:49:28.125 I ScreenBoardTracker: Mid-game board reconstructed (theme=neo, score=0.978, userIsWhite=true, sideToMove=w)`
    - `00:49:28.583 I ChessEngine: Engine result: bestmove=e1g1 (from e1 to g1), cp=-1021, mate=null`
  - Visual: `07_a4_highlight.png` outlines `e1` and `g1` in bright green (`isBest=true`) directly contradicting Chess.com's `-M2`.

### A5
- **Claim:** Heavy CPU and battery use: full-screen capture every 200 ms with new full-size pixel arrays each frame (`ScreenBoardTracker.kt:37,405-431`, `BoardVisionEngine.kt` `detectBoard`).
- **Verdict:** **CONFIRMED** for CPU & GC/LOS allocation churn; **UNTESTED** for battery drain (phone was charging/capped at 85%).
- **Severity:** Medium–High
- **Evidence:**
  - Code: `ScreenBoardTracker.kt:37` (`POLL_INTERVAL_MS = 200L`), `BoardVisionEngine.kt:162` (`val pixels = IntArray(w * h)` allocated every call = `1440*3168*4 = 18,247,680 B = 17.40 MiB/frame`, or `87.01 MiB/s` at 5 fps). `ScreenBoardTracker.kt:427` additionally allocates+recycles a full-screen cropped `Bitmap` every frame when `rowPadding > 0` (potentially `174.02 MiB/s` combined).
  - Probe (`verification/a5_probe_on.json`, `a5_probe_on_gc.log`, 15 s, overlay ON, `dumpsys meminfo` every 5 s): `app_cpu = 4.93%` of 1 core; 4 `GC freed` lines (plus 1 wait line), including `Explicit concurrent mark compact GC freed ... 2(34MB) LOS objects` and `1(17MB) LOS objects` (`102 MB` LOS freed in 15 s); `TOTAL PSS` swung `122.2 -> 140.2 -> 122.2 MB`.
  - 5-minute paired comparison (`verification/run_a5.py`, `a5_on_5min.json`, `a5_off_5min.json`, same static Chess.com analysis screen, `dumpsys meminfo` every 30 s, `clk_tck=100`, `pid=27626`):
    | Metric (300.8 s) | Overlay ON | Overlay OFF | Delta / Ratio |
    |---|---:|---:|---:|
    | App CPU (1-core equiv.) | `3.34%` (`10.06 s`) | `0.16%` (`0.49 s`) | **20.9× higher** |
    | Child `libstockfish.so` CPU | `0.0%` (2 procs: 281+211 MB RSS) | `0.0%` (1 orphaned proc: 211 MB RSS) | — |
    | App `TOTAL PSS` | `120.5–140.6 MB` (sawtooth, end `103.9 MB` post-GC) | `66.6 MB` (flat) | **+53.9 to +74.0 MB** |
    | App `Java Heap` | `25.1–45.2 MB` (end `8.5 MB` post-GC) | `8.1 MB` (flat) | +17 to +37 MB |
    | App `Native Heap` | `46.0 MB` | `9.7 MB` | +36.3 MB |
    | `GC freed` events (see caveat) | `11` | `11` | — |
    | **LOS objects freed** | **`19` (`323.0 MB`)** | **`10` (`0.2 MB`)** | **1,615× more MB** |
    | `AllocSpace` freed | `9.30 MB` | `2.11 MB` | 4.4× |
    | Sum of GC total times | `406.02 ms` | `229.62 ms` | +176.4 ms |
    | Battery (`level` / `charge_counter_uah` / `temp`) | `85→85%` / `4226000→4226000` / `24.5→24.1°C` | `85→85%` / `4226000→4226000` / `24.0→23.8°C` | Plugged in; drain unmeasurable |
  - **Caveat (important):** All 11 GC events in both 5-min logs were `Explicit concurrent mark compact GC` triggered every ~30.8 s by `run_a5.py`'s `dumpsys meminfo` polling (exact timestamps align with samples). The `323.0 MB` vs `0.2 MB` LOS difference proves `BoardVisionEngine` was continuously creating and discarding `~17 MB` `IntArray` LOS objects even on a static screen (woken by status-bar `KB/s` & clock updates). Natural (non-`dumpsys`) GC rate under active animation/clock updates was not isolated.

### A6
- **Claim:** Rotation isn't handled because capture size is fixed at start, so landscape misplaces the highlights.
- **Verdict:** **CONFIRMED (effect differs from claim: board disappears instead of misplaced highlights)**
- **Severity:** High (feature stops working completely in landscape)
- **Evidence:**
  - Code: `OverlayService.kt:129-135` calls `getScreenMetrics()` once when starting `ScreenBoardTracker`; `ScreenBoardTracker.kt:95-106` creates fixed `ImageReader`/`VirtualDisplay` at `1440x3168` with no `onConfigurationChanged` or `DisplayListener`.
  - Geometry (`verification/check_s1_and_a6_math.py`): Rotating `3168x1440` into a `1440x3168` `VirtualDisplay` letterboxes the screen to `1440 x 654.5 px`, capping any square at `81.8 px`, below `BoardVisionEngine.kt:842` (`minSq = w * 0.075f = 108.0 px`). So detection fails outright instead of drawing misplaced rectangles.
  - Device test (`shots/06_a6_landscape.png`): With `user_rotation=1`, Chess.com's board remained fully visible on screen in landscape, yet `ScreenBoardTracker` logged:
    `00:48:47.673 I ScreenBoardTracker: Chess board no longer visible; hiding overlay`
    and hid both the bubble and the `f3->e5` highlight.

### A7
- **Claim:** `ChessEngine` has no timeout, so a stuck engine blocks every evaluation.
- **Verdict:** **CONFIRMED**
- **Severity:** High (permanent silent stall until restart)
- **Evidence:**
  - Code: `ChessEngine.kt:71,83,115,144` call blocking `BufferedReader.readLine()` under `ioMutex.withLock` with no timeout, watchdog, or `stop` command.
  - Device test (`verification/run_a7.py`, `shots/08_a7_frozen.png`, `09_a7_resumed.png`):
    - Identified live `OverlayService` engine PID `29152` (`utime=192`, distinct from idle `MainActivity` PID `27682` `utime=13`).
    - `01:33:31`: `run-as com.chess.overlay kill -STOP 29152` (`state=T`).
    - `01:33:32.934`: Loaded Position 1 (French Winawer) → queued `gen=8` eval.
    - `01:33:36`: Tapped floating bubble; ring remained amber (`08_a7_frozen.png`).
    - `01:33:48.189`: Loaded Position 2 (Sicilian Najdorf) → queued `gen=9` eval behind `ioMutex`.
    - Held frozen for **`62.0 s`**: **0** engine results, no timeout, no restart, no error. (Capture/vision loop kept running on separate `scanMutex`, so `Board reset` and `Mid-game board reconstructed` still logged.)
    - `01:34:33`: `run-as com.chess.overlay kill -CONT 29152` (`state=S`).
    - `01:34:33.664`: **Stale Position 1 (`gen=8`) STILL ran to completion** (450 ms wasted) and was discarded (`Discarding stale live evaluation (gen=8)`).
    - `01:34:34.118`: Position 2 finally returned `bestmove=f1e2` (`454 ms` later; `09_a7_resumed.png`).

## Suspects (S1–S4)

### S1 — App's own highlight showing up in screen captures
- **Verdict:** **CONFIRMED (captured in stream); LIKELY (corrupts background sampling on ~720 px boards, benign on 1440 px)**
- **Severity:** Low on 1440 px, Medium on smaller boards
- **Evidence:**
  - Code: `BoardHighlightView` window (`OverlayService.kt:190-209`) has no `FLAG_SECURE` and is never hidden before `acquireLatestImage()`.
  - Measured on `verification/shots/07_a4_highlight.png` (`verification/check_s1_pixels.py`, `check_s1_and_a6_math.py`):
    - Green highlight (`0xFF00E676`) rendered at **~80% opacity** (`(48, 232, 136)` over Neo light `(238, 238, 210)` and `(24, 214, 111)` over Neo dark `(118, 150, 86)` — consistent with Android/ColorOS untrusted-overlay `0.8` alpha cap).
    - Stroke spans `[-5, +4]` px across square edges and diagonal `[1.74, 8.81]` px (measured `2..8` px) at corners (`strokeWidth=10f`, `cornerRadius=18f`).
    - On 1440 px (`sq=180`), `sampleSquareBackground` (`0.08 * sq = 14 px`) clears the stroke by 6 px. On 720 px (`sq=90`), `0.08 * sq = 7 px` lands **inside the green corner arc** (`[1.74, 8.81]` px). Note: on `1440 px` at `0.8` alpha, `gridJumps` colorDist between highlighted light and dark edges is `66 > 35` (survives), whereas at `1.0` alpha it would be `0` (breaks jump check).

### S2 — `createScreenCaptureIntent()` without full-display config
- **Verdict:** **CONFIRMED**
- **Severity:** Medium (UX / breaks multi-app workflow promised in `activity_main.xml:241`)
- **Evidence:**
  - Code: `MainActivity.kt:132` calls `mpm.createScreenCaptureIntent()` without `MediaProjectionConfig.createConfigForDefaultDisplay()`.
  - Device test (`shots/03_projection_picker.png`, `16_s2_single_app_list.png`, `18_s2_firefox_ignored.png`): On Android 17, the consent dialog **defaults to `"A single app"`**, leading to `"Choose app to share"`. Choosing `com.chess` locked capture exclusively to Chess.com: opening `lichess.org/analysis/standard` in Firefox produced zero board detection logs and no bubble (`18_s2_firefox_ignored.png`); returning to `com.chess` immediately resumed detection (`02:00:16.279`). (Note: single-app sharing incidentally excludes the app's own overlay window from capture.)

### S3 — Promotion move strings not matching Stockfish's
- **Verdict:** **DISPUTED** for single-move promotions (both `q` and `n` match Stockfish UCI); **CONFIRMED (exact code path)** for 2-move poll intervals (`'q'` hardcoded).
- **Severity:** Medium (underpromotion in fast-reply 2-move interval corrupts game state)
- **Evidence:**
  - Device test (single-move, Chess.com analysis `8/6P1/5k2/8/8/8/8/1K6 w - - 0 40`, `shots/14_s3_promo_picker.png`, `15_s3_underpromo_n.png`):
    - Engine returned `bestmove=g7g8q` (`01:43:09.284`).
    - Promoting to Queen logged `User move detected: g7g8q (piece: P)` (`01:43:45.492`) — matches `equals(..., ignoreCase = true)`.
    - After clean Undo (`01:44:12.486`) and underpromoting to Knight, logged `User move detected: g7g8n (piece: P)` (`01:44:15.641`) — 5-char lowercase UCI format matches Stockfish.
    - While the Chess.com promotion picker popup stayed open (`14_s3_promo_picker.png`), 4 squares turned white-occupied and were safely ignored (no false commit).
  - Exact bug in 2-move path: `BoardVisionEngine.kt:678-679` hardcodes `val firstUci = if (isPromo) "$from${to}q" else "$from$to"`. An underpromotion (`n`/`b`/`r`) paired with an opponent reply inside one 200 ms poll interval emits `"..q"` and places a Queen on `midBoard`, diverging from Stockfish and corrupting subsequent state.

### S4 — Frames captured mid-animation or with premove highlights
- **Verdict:** Mid-animation: **DISPUTED** for slow single moves (2-frame debounce prevented commit in `Rd1-d8+`); **CONFIRMED (offline exact logic)** for red check/premove highlights breaking `inferSideToMoveFromHighlights`. **UNTESTED** live for red premove/check highlights (Chess.com standalone analysis did not draw a red check square on `20. Rd8+`).
- **Severity:** Medium
- **Evidence:**
  - Live `20. Rd1-d8+` (`shots/19_s4_check.png`): committed cleanly once as `User move detected: d1d8 (piece: R)` (`02:00:47.125`); no mid-animation false commit.
  - Offline port (`verification/verify_suspects.py`): `inferSideToMoveFromHighlights` (`BoardVisionEngine.kt:462-487`) takes the top 2 squares by `colorDist(bg, med)`. On Chess.com Neo, red check/premove light square `dist = 220` exceeds yellow last-move highlight `dist = 163` (dark) / `121` (light). In Case 4 (White moved, Black king in red check), top 2 became `[('BLACK', dist=220), ('WHITE', dist=163)]`, neither `EMPTY`, returning `null` → falls back to `userIsWhite` (wrong side to move). Note also a pure White piece fill on Neo light square has `colorDist` > 36 against yellow (`147`).

## New Bugs Found

### N1 — Bundled `libstockfish.so` is not 16 KB page-size aligned
- **Verdict:** **CONFIRMED**
- **Severity:** High (triggers compatibility warning on Android 17; blocks Play/future 16 KB-only kernels)
- **Evidence:** `readelf -l chess-guide/overlay-reviewer/app/src/main/jniLibs/arm64-v8a/libstockfish.so` shows all 4 `LOAD` segments have `Align = 0x1000` (4 KB) instead of `0x4000` (16 KB). Device displays `"Android app compatibility — This app isn't 16 KB-compatible ... lib/arm64-v8a/libstockfish.so : LOAD segment not aligned"` on launch (`shots/01_main.png`); `dumpsys package` shows `pageSizeCompat=4`.

### N2 — Two simultaneous `libstockfish.so` processes (~492 MB RSS combined)
- **Verdict:** **CONFIRMED**
- **Severity:** High (wastes ~211 MB RSS persistently; OOM risk on tighter devices)
- **Evidence:** `MainActivity.kt:55,199-211` starts a `ChessEngine` and stops it only in `onDestroy()`, never `onStop()`. `ScreenBoardTracker.kt:45` starts a second instance. Live `run-as com.chess.overlay ps -A` showed both alive simultaneously:
  - PID `27682` (`libstockfish.so`): `RSS = 211,252 KB`, `utime=13, stime=11` (completely idle after overlay starts, remained alive even after `OverlayService` stopped).
  - PID `29152` (`libstockfish.so`): `RSS = 281,284 KB`, `utime=192, stime=15` (active tracker engine).

### N3 — `reversedArray()` does 180° rotation instead of horizontal mirror flip
- **Verdict:** **CONFIRMED**
- **Severity:** Low–Medium (corrupts flipped templates, may misclassify promotions/mid-game)
- **Evidence:** `BoardVisionEngine.kt:106,134,318` store `patch.diffVec.reversedArray()` / `gradVec.reversedArray()` for a flattened 20×20 patch. `verification/verify_logic.py` over `assets/pieces/classic_templates.txt` (20 templates): `40–120` of `400` pixels differ from true horizontal flip for every piece type; `6` reversed templates score higher against a different upright piece (`N↔Q`, `n↔q`, e.g. `reversed(n)` scores `0.5861` vs `q` and `0.5334` vs `n`).

### N4 — Mid-game `userIsWhite` heuristic flips orientation in crossed pawn-race endgames
- **Verdict:** **CONFIRMED (offline exact logic)**
- **Severity:** Low–Medium
- **Evidence:** `BoardVisionEngine.kt:358` picks `userIsWhite` via `mean(whiteRows) >= mean(blackRows)`. In `8/4P3/3K4/8/8/3k4/4p3/8 w - - 0 60` (`verification/verify_suspects.py` Case 6, White at bottom), `w_avg=1.50, b_avg=5.50` → returns `userIsWhite=false` (inverted board).

### N5 — No search cancellation: stale searches run sequentially on `ioMutex`
- **Verdict:** **CONFIRMED**
- **Severity:** Medium (wasted CPU, delayed fresh results)
- **Evidence:** `ScreenBoardTracker.kt:505-555` checks `gen != evaluationGeneration.get()` only *after* `engine.findBestMove()` returns; `ChessEngine` never sends UCI `stop`. Confirmed in A7: after `SIGCONT`, stale `gen=8` ran for 450 ms (`01:34:33.664`) before `gen=9` started (`01:34:34.118`).

### N6 — `matchesObservedColors` ignores piece identity and `countColorDiffs <= 4` ignores small board edits
- **Verdict:** **CONFIRMED**
- **Severity:** Medium
- **Evidence:** `ScreenBoardTracker.kt:238` checks only `EMPTY`/`WHITE`/`BLACK`. Rapidly replacing `g8=Q` with `g8=N` inside the 400 ms undo debounce left the tracker stuck on `g7g8q` (logcat after `15_s3_underpromo_n.png` showed no undo/new move until a 2 s Undo pause was inserted). Separately, `ScreenBoardTracker.kt:337` requires `countColorDiffs > 4` for reset: switching from `4k3/P7/8/8/8/8/8/4K2R` to `4k3/P7/8/8/8/8/8/4K3` (1 square removed) emitted zero logs and stayed stuck on the old snapshot.

### N7 — `onNoBoardDetected` 30-second reset never fires on a static non-board screen
- **Verdict:** **CONFIRMED**
- **Severity:** Low
- **Evidence:** `ScreenBoardTracker.kt:180` returns early when `reader.acquireLatestImage()` is `null`. Leaving the phone on static Home for `36 s` (`verification/run_a3_midgame.py`) logged `hiding overlay` at `01:35:28` but never logged `Away from board >30s`.

### N8 — `detectStartingOrientation` checks occupancy colors only, not piece types
- **Verdict:** **CONFIRMED (code)**
- **Severity:** Low (affects Chess960 / custom back-rank setups)
- **Evidence:** `BoardVisionEngine.kt:238-281` returns `true`/`false` if ranks 0–1 / 6–7 are occupied by matching colors and ranks 2–5 are empty, without verifying piece shapes; `ScreenBoardTracker.kt:197-205` then builds standard `RNBQKBNR`.

### N9 — En passant detection does not verify `enPassantTarget`
- **Verdict:** **CONFIRMED (code)**
- **Severity:** Low
- **Evidence:** `BoardVisionEngine.kt:574-592` and `ChessBoardState.kt:361-383` accept any en-passant-shaped 3-square change on ranks 4/5 without checking whether the enemy pawn actually double-pushed on the previous ply.

### N10 — `fullmoveNumber` resets to 1, halfmove clock hardcoded to `0`, no repetition tracking
- **Verdict:** **CONFIRMED (code)**
- **Severity:** Low–Medium (misses 50-move and threefold-repetition draws)
- **Evidence:** `ScreenBoardTracker.kt:463` sets `fullmoveNumber = 1` on mid-game attach; `ChessBoardState.kt:238` appends `" 0 "` for halfmove clock; `ChessEngine.kt:132` always sends `position fen $fen` with no move history.

### N11 — `ScreenBoardTracker.stop()` recycles bitmaps without holding `scanMutex` or awaiting `pollJob`
- **Verdict:** **LIKELY (race condition by code inspection)**
- **Severity:** Medium (crash risk on service stop)
- **Evidence:** `ScreenBoardTracker.kt:129-145` cancels `pollJob`/`trackerJob` asynchronously and immediately calls `reusableBitmap?.recycle()` and `reusablePaddedBitmap?.recycle()` while `captureAndProcess()` may be inside `vision.detectBoard(bitmap, ...)` on `Dispatchers.Default`.

### N12 — Raw-pixel UI sizing, window-bounds clamping, and optimistic start toast
- **Verdict:** **CONFIRMED (code + visual)**
- **Severity:** Low
- **Evidence:**
  - `FloatingBubbleView.kt:41`: `textSize = 34f` raw px → knight glyph appears tiny at `640 dpi` (`shots/04_browser.png`, `08_a7_frozen.png`). `L126`: clamps drag using `resources.displayMetrics` rather than window bounds/insets. `OverlayService.kt:249`: `pad = 8` px vs `elevation = 16f` shadow.
  - `BoardHighlightView.kt:18,125`: `strokeWidth = 10f`, `cornerRadius = 18f` raw px.
  - `ScreenBoardTracker.kt:59`: hardcoded initial `boardBounds = Rect(0, 733, screenWidth, 733 + screenWidth)`.
  - `MainActivity.kt:43-44`: updates button to running and toasts `"Overlay started!"` before `OverlayService.onCreate()` confirms overlay permission / `addView()` succeeded.
  - `ChessBoardState.kt:85-86`: integer truncation `(boardRight - boardLeft) / 8` loses up to `7 px` across 8 squares when `boardSize % 8 != 0`.
  - `BoardVisionEngine.kt:159` + `extractSquarePatch`: allows right-edge clip up to `0.6` square (`left + 7.4f * sqSize <= w`), clamping `fx` to `w - 1` and duplicating edge pixels.

### N13 — `ChessEngine.destroyProcess()` skips `stop`/`quit` and `destroyForcibly()`
- **Verdict:** **CONFIRMED (code)**
- **Severity:** Low
- **Evidence:** `ChessEngine.kt:190-209` closes streams and calls `proc?.destroy()` (SIGTERM) with no graceful UCI `stop`/`quit` and no forced kill fallback if unresponsive (relevant if engine is stuck/ignoring SIGTERM).

### N14 — Dead `AccessibilityService` remnants and misleading UI copy
- **Verdict:** **CONFIRMED (code + device)**
- **Severity:** Low
- **Evidence:** Unused `ChessBoardState.parseSquare()` (`L107-146`), unused `ChessBoardState.isBoardResetOrNewGame()` (`L608-619`), leftover `res/values/strings.xml:3` (`accessibility_service_desc`), and `activity_main.xml:241` claiming *"Open any chess app (Chess.com, Lichess, browser, etc.) and play"* without mentioning A3's mid-game theme limit.

### N15 — `classic_templates.txt` vs `neo` ambiguity on Chess.com's board
- **Verdict:** **CONFIRMED (live observation)**
- **Severity:** Low (both worked on Chess.com, but theme selection oscillated)
- **Evidence:** On the same `com.chess` Neo theme board, logs oscillated between `theme=classic, score=0.978` (A2), `theme=neo, score=0.978` (A4), `theme=classic, score=0.977` (A7 pos 1), `theme=neo, score=0.978` (A7 pos 2), `theme=classic, score=0.972` (S3 rook pos), `theme=neo, score=0.965` (S3 K+P pos). `classic_templates.txt` has 20 templates (`r,n,b,p,P,R,N,B ×2`, `q,k,Q,K ×1`).

## Untested Items

- **A5 battery drain (`mAh` / `%` over 5 min):** Phone stayed plugged in / capped at `85%` (`charge_counter_uah=4226000` flat during both runs).
- **A5 natural (non-`dumpsys`) GC rate & active-game 5 fps CPU:** `run_a5.py` ran `dumpsys meminfo` every 30 s, which triggered `Explicit concurrent mark compact GC`. Static screen + status-bar ticks still proved 20.9× CPU and 323 MB vs 0.2 MB LOS garbage.
- **S1 live on a 720 px-wide board:** Confirmed by exact stroke/arc geometry against 1440 px pixel measurements; not tested on a 720 px physical device.
- **S4 live red premove / red check highlight:** Chess.com standalone analysis board didn't paint a red check square on `20. Rd8+`; confirmed via exact-logic offline port (`verify_suspects.py`).
- **S3 live 2-move underpromotion race:** Confirmed by exact code path (`BoardVisionEngine.kt:679`); not raced live inside a single 200 ms poll interval.
- **N11 `stop()` bitmap recycle race:** Code inspection only; not stress-tested to crash.
- **Release APK behavior:** Debug build succeeded cleanly locally, so the v1.0 release APK was not installed or tested. (Note: `pageSizeCompat=4` / 4 KB ELF alignment affects the same `libstockfish.so` binary in both builds, though Android 17 suppresses the popup for non-debuggable apps.)
- **Chrome specifically:** `com.android.chrome` is disabled on the test device; Chess.com analysis ran in the `com.chess` app and Lichess analysis ran in Firefox (`org.mozilla.firefox`).
