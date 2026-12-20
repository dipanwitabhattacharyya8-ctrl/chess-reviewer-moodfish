# Moodfish Feasibility Check for `Harshvdev/chess-guide` (`overlay-reviewer/`, tag `v1.0`)

## Verdict: **works with changes**

Moodfish's native `arm64-v8a` Android port (`android-engine-v3.3`) drops straight into `overlay-reviewer/`'s existing `jniLibs/arm64-v8a/lib*.so` + `ProcessBuilder` architecture **and builds and runs with zero Kotlin/Gradle changes** (`192 MiB` debug APK, `pageSizeCompat=0`, `1.23 s` startup in `ChessEngine.kt`). However, running Moodfish **as designed** (human-like play, accurate levels, book/repertoire/resign/mood tracking, safe memory) **breaks several assumptions in `overlay-reviewer` v1.0**, so app-side changes are required. No changes are required in Moodfish itself.

- **Moodfish repo / commit:** fresh clone of `git@github.com:dipanwitabhattacharyya8-ctrl/moodfish.git` default branch (`main`) at `/home/amitava/projects/moodfish-v3/moodfish-latest`, local branch `feasibility-check`, commit `636a89e98bd660c93eba399bed834cf11e11e83f` (tagged `android-engine-v3`, `v3.1`, `v3.2`, `v3.3`). Full source tree used for inspection: `/home/amitava/projects/moodfish-v3/repo-v3.3` (`duet/v3.3-phone`, commit `5f9615d05416ec800a7b7732de539ca14a90606d`). Never pushed.
- **Note on GitHub release URL:** `https://api.github.com/repos/dipanwitabhattacharyya8-ctrl/moodfish/releases/tags/android-engine-v3.3` returns HTTP 404 without auth (private repo/release). Local staged packages exist on disk:
  - Public (`82` `lib*.so`, `259,792,644` B / `247.8 MiB`, all verified OK via `sha256sum -c SHA256SUMS`): `/home/amitava/handoff/moodfish-android-v3.3/`
  - Private (`85` `lib*.so`, identical binaries + `libmf_book.so` `43,595,271` B, `libmf_style.so` `772` B, `libmf_think_time.so` `60,999` B): `/home/amitava/private/moodfish-android-v3.3/`
- **Job 2 test build & code:** `/home/amitava/projects/moodfish-v3/overlay-reviewer-feasibility/` (copy of `overlay-reviewer/` with the 82 public `lib*.so` files swapped in; zero Kotlin/Gradle edits).
  - APK: `/home/amitava/projects/moodfish-v3/overlay-reviewer-feasibility/app/build/outputs/apk/debug/app-debug.apk` (**`192 MiB` / `200,498,687` B** vs `84 MB` Stockfish APK).
  - Left installed on OnePlus 13 (`com.chess.overlay`, per instructions).

## 1. What `overlay-reviewer/` Needs from an Engine

From `ChessEngine.kt` and callers (`MainActivity.kt`, `ScreenBoardTracker.kt`):
- **Execution:** Runs `<nativeLibraryDir>/libstockfish.so` via `ProcessBuilder` with no arguments and no env vars (`arm64-v8a` only, `useLegacyPackaging = true`, `extractNativeLibs = true`).
- **UCI commands sent:**
  - Startup: `uci` (waits for `uciok`), `setoption name Threads value 2`, `setoption name Hash value 16`, `isready` (waits for `readyok`).
  - Game reset: `ucinewgame`, `isready` (waits for `readyok`).
  - Search: `position fen <fen>` (NEVER `position startpos moves ...`), `go movetime 450` (`ScreenBoardTracker.kt:38`; `350 ms` on `MainActivity` test button).
  - Shutdown: closes streams + `proc.destroy()` (no `stop`/`quit`, no `destroyForcibly()`).
- **Output parsed:** `info ... cp <int>`, `info ... mate <int>` (both unused in UI), `bestmove <uci>` (ignores `(none)` and ignores `info string resign`).
- **Other caller assumptions:**
  - `ScreenBoardTracker.kt:522` checks `userMove.uci.equals(result.bestMoveUci, ignoreCase = true)` for Review mode.
  - `MainActivity.kt:55` AND `ScreenBoardTracker.kt:45` each instantiate a separate `ChessEngine` (bug N2 in `REPORT.md`).
  - `ChessEngine.kt` has no read timeout / restart logic (bug A7 in `REPORT.md`).

## 2. What Moodfish (`android-engine-v3.3`) Offers

- **Architecture:** Native `arm64-v8a` flat bundle of `82` (public) or `85` (private) `lib*.so` files — all 16 KB aligned, every file `< 100 MB`, **zero disk writes**, no runtime unpacking needed, no internet permission.
  - `libstockfish.so` (`11,928` B): C PIE launcher (`android/engine/launcher/mf_engine.c`) that `dlopen`s `libpython3.13.so` (CPython 3.13.18), runs `moodfish_engine.py` from zip `libmfpy_engine.so` (`1.69 MB`) + stdlib zip `libmfpy_stdlib.so` (`10.0 MB`), and spawns:
    - `libsf19_dotprod.so` (`1.30 MB`) or `libsf19_armv8.so` (`1.29 MB`) + NNUE `libsf19_net.so` (`98.5 MB`) — **2 Stockfish helper processes** observed live (`15657`, `15661`).
    - `libmaia_sidecar.so` (`1.26 MB`) + `libonnxruntime.so` (`36.3 MB`) + Maia-3 23M weights `libmaia3_23m.so` (`91.8 MB`).
    - Data files opened directly from `nativeLibraryDir`: `libmf_sample_book.so` (`8 KB`, public fallback); private adds `libmf_book.so` (`43.6 MB`), `libmf_style.so` (`772 B`), `libmf_think_time.so` (`61 KB`).
  - Dependencies: Python 3.13, `python-chess 1.11.2`, ONNX Runtime `1.32.0`, Stockfish 19, Maia-3 23M. All bundled.
- **Protocol:** Standard UCI on stdin/stdout. Advertised options on device (`verification/job2_engine_bench.json`):
  - `Threads` (default `2`), `Hash` (default `16`), `Clear Hash`, `Ponder` (false), `MultiPV` (1..256),
  - `Preset` combo: `blended-strong` (default), `blended`, `blended-master`, `blended-beginner`, `strong`, `beginner`, `default`,
  - `UCI_LimitStrength` (true), `UCI_Elo` (default `2500`, `400..3000`), `Skill Level` (default `20`, `0..20` — last sent between `UCI_Elo` and `Skill Level` wins), `BaseElo` (`0..3000`),
  - `Mode` combo: `Calm` (default), `Persistent`,
  - `UCI_ShowWDL`, `Seed`, `Move Overhead` (default `30`), `Player`, `SimulateTime`, `Debug`.
  - Does **not** advertise `ConfigFile`, `LogFile`, `SessionFile` (writes nothing to disk).
  - Supports `go movetime N` (forces `SimulateTime=true`, no human think wait), `go wtime/btime/winc/binc`, `go infinite` / `stop` (`<= 0.5 s`), `info depth ... score cp|mate ... pv ...`, `info string resign`.
  - Optional full-strength SF19 mode: `UCI_LimitStrength false` + `Skill Level 20`.
- **Android 17 compatibility:** `dumpsys package` reports **`pageSizeCompat=0`** (no 16 KB warning dialog, unlike `overlay-reviewer` v1.0's Stockfish binary which had `pageSizeCompat=4`).

## 3. Route Comparison

| Route | Pros | Cons | Verdict |
|---|---|---|---|
| **(a) Bundle native `arm64-v8a` `lib*.so` in `jniLibs/` (as Stockfish is now)** | Zero extra app, zero Termux/bridge, zero `INTERNET` permission, zero asset unpacking, zero code changes in Moodfish, drop-in `libstockfish.so` launcher, 16 KB aligned, proven in `DEVICE_REPORT-v3.3.md` and this test build. | APK grows `84 MB → 192 MiB` (public 82 `.so`) or `~230 MiB` (private 85 `.so`); `~484 MB PSS` per engine tree; requires displaying `THIRD_PARTY_NOTICES.md`/licenses. | **CHOSEN** |
| (b) Separate engine app (Open Exchange Engine / OEX) | Keeps overlay APK small; shared engine updates. | Adds IPC complexity, second app to install/manage, no standard way to expose Moodfish-specific `Preset`/`Mode`/`resign` semantics cleanly, still same `~484 MB PSS` on device, OEX still runs `arm64` native executable. | Rejected |
| (c) Run on PC over Wi-Fi | Tiny APK, minimal phone RAM/CPU. | Requires `INTERNET` permission + cleartext/TLS LAN protocol + running PC server + breaks offline use; fails outside home Wi-Fi; adds network latency/drop failure modes. | Rejected |

## 4. Measured Numbers (OnePlus 13 `CPH2649`, Android 17, SDK 37)

Scripts/data: `verification/run_job2_bench.py` → `job2_engine_bench.json`; `verification/run_job2_deep.py` → `job2_deep.json`; `verification/run_job2_5min.py` → `job2_5min.json`.

- **APK size:** `200,498,687` B (`192 MiB`) debug APK (`82` public `.so` files, `247.8 MiB` uncompressed). Stockfish baseline APK was `84 MB`.
- **Cold start:**
  - Headless `run-as`: `uciok = 239.9 ms`, `readyok = 659.4 ms` (`899 ms` total).
  - Inside `MainActivity` (`ChessEngine.kt`): `1.23 s` (`11:20:56.981 → 11:20:58.207`).
- **Move time vs `450 ms` budget** (`Preset=blended`, `UCI_Elo=1700`, `Threads=2`, `Hash=16`, 10 balanced middlegames from `a1_balanced_positions.json`):
  - `go movetime 450`: **`270.9–391.1 ms`**, avg **`334.7 ms`**, **`0/10` over `450 ms`** (`5/10` chose a move != `top_pv`).
  - `go movetime 2600`: **`242.4–855.8 ms`**, avg **`460.9 ms`** (`6/10` chose a move != `top_pv`).
  - Deep endgame (`4k3/pp3ppp/8/8/8/8/PP3PPP/R2Q2K1 b - - 0 25` @ `movetime 2600`): **`1804.3 ms`** (`depth 18`). (Truncated/stronger play risk below `2600 ms`, per `ENGINE_NOTE.md`.)
- **Level mapping check** (`position startpos moves ...`, `Seed=42`, `movetime 2600`):
  - `blended-beginner` / `1100` → `608.2 ms`, `elo 1145`
  - `blended` / `1700` → `505.4 ms`, `elo 1749`
  - `blended` / `2000` → `498.7 ms`, `elo 2011`
  - `blended-strong` / `2300` → `552.5 ms`, `elo 2359`
  - `blended-strong` / `2500` → `503.4 ms`, `elo 2503`
- **`info string resign`:** Fired on `6k1/pp3ppp/2n1p3/3p4/3P4/2N1PN2/PPPQ1PPP/R3R1K1 b - - 0 15` (`blended-beginner`, `1100`, `seed=5`, 2nd move `g8h8`, mate-free).
- **RAM (`smaps_rollup` PSS / `ps` RSS, 1 engine tree + `MainActivity`):**
  - `libstockfish.so` (launcher): `27.4 MB PSS` / `29.9 MB RSS`
  - `libmaia_sidecar.so`: `151.4 MB PSS` / `171.9 MB RSS`
  - `libsf19_dotprod.so` (#1): `159.7 MB PSS` / `163.0 MB RSS`
  - `libsf19_dotprod.so` (#2): `145.2 MB PSS` / `148.4 MB RSS`
  - **Engine tree subtotal:** **`483.6 MB PSS` / `513.2 MB RSS`**
  - App + 1 idle engine tree (`job2_5min.json`, 300.8 s): **`548,263 → 548,250 KB PSS` (`535.4 MiB`)**, **`714,692 KB RSS` (`697.9 MiB`)**.
  - **Unpatched risk:** Because `overlay-reviewer` v1.0 starts a 2nd engine in `OverlayService` (bug N2), running the unpatched drop-in APK with overlay active would allocate **`~967 MB PSS` (`~1.03 GB RSS`)** just for engines.
- **CPU over 5 min (`job2_5min.json`, 300.8 s, screen locked / idle):** **`0.0%`** across all 5 processes. (Active search peak per `DEVICE_REPORT-v3.3.md`: `1.73` cores.)
- **Not tested on screen in Job 2:** The phone screen locked (`keyguard showing=true`) overnight between `02:08` and `11:20` (after the 8 h timeout expired). On-screen overlay hint/review taps over `chess.com/analysis` and `lichess.org/analysis` and active overlay CPU were therefore not executed in Job 2. (Do not bypass lock screen; test once unlocked in Job 3.)

## 5. Behaviours That Break `overlay-reviewer` v1.0 Logic

1. **`position fen` resets games and kills book/repertoire/mood/resign:** Every FEN jump without continuing history starts a new Moodfish game and increments session fatigue (`game 7, fatigue 48 cp` → `game 8, fatigue 56 cp` in `job2_engine_bench.json`). Book (`info string moodfish book`) only fired with `position startpos moves ...`.
2. **Exact best-move match breaks Review mode:** Moodfish intentionally picks moves different from `top_pv` (`5/10` at `450 ms`, `6/10` at `2600 ms`, plus `b7b6`/`f7f5` vs `e8e7` in `-M7`). Review mode's `userMove.uci == bestMoveUci` would mark strong moves wrong and dubious/human moves "best".
3. **`movetime 450` violates Moodfish's calibration:** `ENGINE_NOTE.md` requires `>= 2600 ms` on a OnePlus 13-class phone (shorter plays stronger than the set level); deep endgames took `1804 ms` even with `2600 ms` budget.
4. **No `info string resign` handling:** `ChessEngine.kt` ignores it completely.
5. **Duplicate engine spawn (N2):** `MainActivity` + `OverlayService` would run two `~484 MB PSS` Moodfish trees simultaneously.
6. **No timeout / restart / `stop` / `destroyForcibly()` (A7, N5, N13):** A hung helper or phantom-process kill permanently breaks evaluations.
7. **Mid-game attach & lost move order (A2, A4):** Incompatible with Moodfish's whole-game state.
8. **Run-to-run variance:** Moodfish uses entropy seeding by default (`seed entropy`), so moves intentionally vary between runs unless `Seed` is fixed.

## 6. Changes Needed (File by File)

**In Moodfish:** **None.** `android-engine-v3.3` already meets every requirement natively.

**In `overlay-reviewer/`:**
- `app/src/main/jniLibs/arm64-v8a/`: replace v1.0 `libstockfish.so` with the 82 public (or 85 private) Moodfish v3.3 `lib*.so` files.
- `app/build.gradle`: keep `useLegacyPackaging = true`; add `com.google.mlkit:text-recognition:16.0.1` (if adding clock OCR, Job 3); verify no `INTERNET` permission in merged manifest.
- `app/src/main/AndroidManifest.xml`: add `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` if exempting; remove `INTERNET` if merged by any dependency.
- `app/src/main/java/com/chess/overlay/ChessEngine.kt`: advertise-gated option setting (`Preset`, `UCI_Elo`, etc. only if listed in `uciok`), `ucinewgame` + `position startpos moves ...`, `go wtime/btime/winc/binc` & `go movetime 3000`/`2600`, parse `info string resign`, stuck watchdog + clean kill-tree + restart + state resend.
- `app/src/main/java/com/chess/overlay/MainActivity.kt`: remove the duplicate `ChessEngine` instance (N2); add level picker (`1100`, `1700` default, `2000`, `2300`, `2500`); hide Review mode; update copy to `"Moodfish's move"`; add Open-Source Notices screen showing `THIRD_PARTY_NOTICES.md` + license texts; battery-optimization exemption prompt.
- `app/src/main/java/com/chess/overlay/OverlayService.kt` & `FloatingBubbleView.kt`: auto-show Moodfish's move; show bubble states (`ready`, `thinking`, `restarting`, `not running`); surface `"Needs a new game"` and `"Moodfish resigns"`; `dp`/`sp` sizing.
- `app/src/main/java/com/chess/overlay/ScreenBoardTracker.kt` & `BoardVisionEngine.kt`: whole-game tracking from move 1 with persisted move list (`filesDir`) and crash-resume; reject mid-game attach / lost order with `"Needs a new game"`; fix A5 per-frame `IntArray` & `Bitmap` allocations; fix `stop()` bitmap recycle race (N11); fix 2-move underpromotion hardcoding (S3); optional ML Kit clock reader strip extraction.
- `app/src/main/java/com/chess/overlay/PreferencesManager.kt`: store pending level, active game level, saved move list.
- `app/src/main/res/layout/activity_main.xml` & `strings.xml` & `assets/licenses/`: level picker, remove Review mode, Notices button, license texts.

## 7. Licensing

- **`Harshvdev/chess-guide`:** **No LICENSE file** (all rights reserved). Personal local use only; **cannot legally redistribute** modified APKs.
- **Moodfish `android-engine-v3.3`:** Bundles **Stockfish 19 (GPL-3.0)**, **python-chess 1.11.2 (GPL-3.0+)**, **Maia-3 23M code & weights (AGPL-3.0)**, **ONNX Runtime 1.32.0 (MIT)**, **CPython 3.13.18 (PSF)**.
- **Implication:** Running Moodfish via `ProcessBuilder` keeps a process boundary, but any *distributed* app bundling these binaries must display `THIRD_PARTY_NOTICES.md` + license texts and offer full corresponding source for the engine (GPL-3.0 / AGPL-3.0). Combined with `chess-guide` having no license, this build is strictly **private personal use only**.

## 8. Risks & Rough Effort

- **Risks:**
  - High RAM (`~484 MB PSS` engine + app); Android's phantom-process killer (`max_phantom_processes=32` by default) or OEM LMK can kill child helpers on lower-RAM phones.
  - Battery draw during extended play (2× Stockfish + Maia ONNX + screen capture).
  - Non-Neo/Classic themes still need move 1 calibration (A3), which matches Moodfish's whole-game rule anyway.
  - `overlay-reviewer` v1.0 rotation bug (A6) breaks landscape unless handled.
- **Rough effort (MVP swap + Job 3 requirements):** ~1–2 focused sessions for Kotlin refactor (single engine, level picker, whole-game persistence, watchdog/restart, A5 allocation fix, ML Kit clock OCR, notices UI, bubble states) + device testing once phone is unlocked.
