# HARDWARE-PLAN.md — Chess Reviewer + Moodfish v3.3 on SM8750 / SM8850 (plan only, no code)

Reader: an AI that will implement and measure. Tags: [Sn] = source n (list at end). [CR file:line] = read in the user's real app, dipanwitabhattacharyya8-ctrl/chess-reviewer-moodfish @ 6db70cd, overlay-reviewer/app/src/main/java/com/chess/overlay/ unless a path is given. [CODE] = read in the moodfish repo or Stockfish source. [CALC] = arithmetic from sourced numbers. [MEAS] = unknown, measure as stated. [SPEC] = speculation. Nothing here has been run on either phone.

Revision 2 (Dec 20 2026): section 2 rewritten from the real app (was: the original chess-guide). Changed conclusions: (a) periodic full-screen OCR every 3 s is confirmed and is now rank 1; (b) per-frame allocations are already fixed in the real app, full-frame copies remain; (c) the app sends `go wtime/btime winc/binc`, so Moodfish really waits its think time and the engine only searches on its own turn — the engine share per game is likely larger than v1 assumed, so the on-device ceiling drops from ~5–40× to ~5–15× [SPEC]; (d) the real app forces full-display capture and removes the INTERNET permission; (e) a core-pinning switch already exists (R8 starts as a measurement, not a build). Ranks were renumbered.

Revision 3 (Dec 20 2026), owner decisions: the engine stays on the phone and the app stays offline → the other-machine (offload) option is removed everywhere. Whole-screen capture stays the default; app-only capture is one measured experiment in job 5 (§6 now numbers the work order as jobs). No estimate changed: offload was never counted in the on-device figures, and app-only capture only lowers the frame count, which is measured in job 5.

## 0. Ground rules and what "zero loss" means
- Z00. Fixed by the owner (Dec 20): the engine runs on the phone; the app stays offline (INTERNET removed [CR AndroidManifest.xml]); whole-screen capture is the default.
- Z0. Moodfish code, presets, data, Stockfish options (1 thread; Hash as packaged) and Maia runtime numerics stay as in duet/v3.3-phone 5f9615d (newest v3.3 branch; "v3.3" exists only as duet/v3.3 + duet/v3.3-phone) [CODE].
- Moves are NOT bit-reproducible under timed search: main search is `Limit(depth=phase_depth, time=0.75*think)` (moodfish/decide.py:483-485; depths 12/14/18, config.toml [phases.depth]) and v3.3 Persistent-mode extra searches are time-limited ("results vary run to run", docs/android-release/V3.3.md) [CODE]. TUNING.md item 11: "timed searches are never identical twice even with the same settings" [CODE]. So "zero loss" must be defined by the project's existing gates, not by bit identity:
  - G1 `libstockfish.so bench` = 2497913 nodes (android/stockfish/INTERFACE.md) [CODE].
  - G2 APP_SETTINGS method: 2,000 real positions with history, Seed fixed; vs "PC plain go": same move ≥ 99.9 %, human-match diff CI inside ±2.2 pp, mean-loss diff inside ±6.1 cp, searches shortened ("cut %") ≤ 5 %, "ran out of time" ≤ 1 % (docs/android-research/APP_SETTINGS.md) [CODE].
  - G3 Maia: 20,000-position comparison vs PyTorch reference: same top move 20,000/20,000, report max prob diff (today 3.75e-6, ORT 1.32.0) (docs/android-research/03-maia-runtimes.md) [CODE].
  - G4 fixed-depth same-games identical (TUNING.md item 11; V3.3.md "15/15 identical, 600 plies") [CODE].
  - G5 contract.py --quick --persistent all OK (PHONE-V3.3.md) [CODE].
  - G6 (new, for the app side) recognised position + clocks sent to the engine identical to the current pipeline on a recorded corpus (≥ 50 games, both apps/themes the user uses): 100 % FEN/move-list match, 100 % identical `go wtime/btime winc/binc` values and result events. Any vision error changes Moodfish's input and therefore its play.
- Consequence used everywhere below: anything that lowers Stockfish nodes/second during a move can turn depth-capped searches into time-capped ones (more "cut %") = play change. Anything that raises nps can only turn time-capped into depth-capped (closer to the designed depth). Engine energy can be cut only by lowering joules per node, or by not running searches that are not needed.

## 1. Hardware facts
| | OnePlus 13 — Snapdragon 8 Elite (SM8750) | Xiaomi 17 — Snapdragon 8 Elite Gen 5 (SM8850) |
|---|---|---|
| CPU | 2 Prime (Phoenix-L) 4.32 GHz + 6 Performance (Phoenix-M) 3.53 GHz; no small cores [S1][S3]; phone spec "Oryon @4.32GHz" [S9] | 2 Prime 4.6 GHz + 6 Performance 3.62 GHz on Xiaomi 17 [S10]; Qualcomm lists 4.74 GHz with a 4.6 GHz version [S2]; Oryon gen 3, TSMC N3P [S5][S6] |
| L1 | 192 KB/prime core, 128 KB/perf core [S3] | not published; "same cache hierarchy as previous Elite" [S4] |
| L2 / SLC | 12 MB L2 per cluster (24 MB total) [S3][S19]; SLC size: unconfirmed | L2 24 MiB, "L3" 8 MiB (Galaxy variant page) [S6]; per-cluster split and SLC: unconfirmed |
| ISA | dotprod (asimddp) confirmed on this phone (PHONE-V3.3.md "dotprod"; armv8-dotprod SF runs) [CODE]. Oryon (gen 1) in LLVM = Armv8.6-A + crypto, no SVE [S11] → i8mm and bf16 are mandatory in v8.6 → likely present: UNCONFIRMED for 8 Elite's gen-2 core; check `adb shell cat /proc/cpuinfo` Features for `i8mm bf16 sve sme` | Armv9 [S5]; SME = SME1, not SME2 [S4][S7]; non-streaming SVE/SVE2: UNCONFIRMED; check /proc/cpuinfo + getauxval(AT_HWCAP2) |
| Compiler target | GCC and LLVM accept -mcpu=oryon-1 (gen-1 tuning) [S12][S11]; no gen-2/gen-3 target found | same (no oryon-3 target found) |
| GPU | Adreno (8xx, sliced), up to 1.1 GHz, 12 MB dedicated memory [S3]; OpenGL ES 3.2, OpenCL 3.0 FP, Vulkan 1.3 [S1] | Adreno 840 [S6], 1.2 GHz [S7] (1.3 GHz Galaxy [S6]); 18 MB "Adreno HPM" [S2]; OpenCL 3.0 FP, Vulkan 1.3 [S2] |
| NPU | Hexagon V79 (QNN SoC model 69) [S13]; INT4/INT8/INT16/FP16, mixed INT8+INT16 [S1]; 8 scalar + 6 vector [S3] | Hexagon V81 (SoC model 87) [S13]; 12 scalar + 8 vector + 1 accelerator; INT2/INT4/INT8/INT16/FP8/FP16 [S2] |
| NPU numerics | HTP: "fp32 models can still be delegated, but the underlying math is in 16-bit precision" [S14] | same [S14] |
| Low-power AI | Sensing Hub: dual micro NPUs, INT4 [S1]; no public app API found (UNCONFIRMED) | Sensing Hub: dual micro NPUs INT4/8/16 [S2]; same |
| Memory | LPDDR5X up to 5.3 GHz [S1]; 12 GB; module speed on OnePlus 13 not published [S9] | LPDDR5X up to 5300 MHz [S2]; 64-bit, 84.8 GB/s [S6] (JPR says LPDDR5X-9600 [S5]: conflict, unconfirmed); 12 GB |
| Display/DPU | 1440×3168, 1–120 Hz [S9]; DPU on-device 4K@60, QHD+@240, VRR 1–240 Hz [S1] | 1220×2656, 1–120 Hz [S10]; DPU 4K+@120, QHD+@240 [S2] |
| Battery | 6000 mAh [S9] | 6330 mAh [S10] |
| CPU power | full multi-core ~17 W (Geekerwan via NBC) [S8] | full multi-core ~19 W [S8]; per-core W at given clocks: [MEAS] |

Key consequences:
- Neither chip has small cores; the efficient choice is a Performance core at moderate clock, not "LITTLE" [S1][S2][S3].
- Stockfish 19 has ARM targets armv8, armv8-dotprod, arm64-universal (runtime choice between those two only), apple-silicon; NNUE SIMD uses only NEON + `vdotq_s32` (USE_NEON_DOTPROD); no i8mm (SMMLA), SVE or SME path exists in sf_19 src/ [CODE: official-stockfish sf_19 Makefile lines 158-406, nnue/simd.h:404-409, universal/entry_arm64.cpp]. So "chip-specific" today = compiler tuning + PGO, not new instructions.
- NNUE is integer arithmetic → compiler/tuning changes keep evaluation exact; G1 catches mistakes.
- Maia on HTP runs in 16-bit math [S14] vs ORT fp32 on CPU (max prob diff 3.75e-6 today) → NPU breaks G3-level closeness by orders of magnitude [SPEC on exact size; MEAS].
- ORT's KleidiAI SME path targets SME2 and is auto-detected [S15] → Xiaomi 17 (SME1) does not get it; if a later ORT/phone did, Maia numerics would change silently (re-run G3 on every ORT bump/phone).

## 2. Current pipeline (read in the real app)
- P1 Capture [CR ScreenBoardTracker.kt:51,169-181,183-191,397-400]: `ImageReader.newInstance(screenW, screenH, RGBA_8888, 2)`, `createVirtualDisplay(..., VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR)` at full screen size; loop `delay(200)` → `acquireLatestImage()` (POLL_INTERVAL_MS = 200). Consent: on API 34+ the app calls `createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())` [CR MainActivity.kt:212-216] = whole display, single-app sharing deliberately opted out → own overlay windows are in the captured frames (original app's S1 finding; masked by `bubbleRect` exclusions [CR ScreenBoardTracker.kt:309-313]).
- P2 Copies per processed frame [CR ScreenBoardTracker.kt:796-832; BoardVisionEngine.kt:177-188]: buffers are now reused (no per-frame `IntArray`/Bitmap allocation; the original's 17.4 MiB/frame churn is fixed). Remaining full-frame passes: no row padding → `copyPixelsFromBuffer` into Bitmap, then `getPixels` into a reused `IntArray(w*h)`, then `findBoardBounds` scans all pixels; with row padding → copy into padded Bitmap, `getPixels` + `setPixels` into a cropped Bitmap, then the same `getPixels` + scan. Whether rows are padded is [MEAS] per phone (1440×4 = 5,760 B and 1220×4 = 4,880 B rows; padding depends on gralloc alignment [SPEC]).
- P3 Board find + classification on CPU in Kotlin over the full frame each processed poll [CR BoardVisionEngine.kt:177-200]; a frame exists only when the screen changed (`acquireLatestImage()` returns null otherwise [CR ScreenBoardTracker.kt:400]); during games the clocks change the screen every second, so in practice most polls process a frame (original app's A5 note: status-bar and clock updates keep it busy [CR REPORT.md A5]).
- P4a Result OCR [CR ScreenBoardTracker.kt:53,296-336,500-507; GameResultReader.kt:22-29]: while a game is in progress and the board is unchanged, every 3 s (RESULT_SCAN_INTERVAL_MS = 3000): `bitmap.copy()` of the whole frame (new 18.25 MB allocation on OnePlus 13 [CALC]), ML Kit text recognition on the whole screen, plus two clock-strip OCRs to detect 0:00 = 3 ML Kit runs per 3 s. Mate/stalemate are already detected from the board without OCR (`checkAndHandleTerminal` [CR ScreenBoardTracker.kt:366-394]); OCR is what catches resign, time-out, draws and aborts.
- P4b Clock OCR per own move [CR ClockReader.kt:47,57-77,98-145; ScreenBoardTracker.kt:932-1003]: two strips the full screen width × 80–260 px tall above/below the board, each cropped into a new Bitmap and run through ML Kit (bundled `com.google.mlkit:text-recognition:16.0.1` [CR app/build.gradle]). Result → `go wtime/btime winc/binc` with own clock minus 2,000 ms (MY_CLOCK_BUFFER_MS) and an increment inferred from successive readings [CR ClockReader.kt:247-304]. So clock readings are direct Moodfish inputs.
- P5 Overlay [CR OverlayService.kt:229-245, 256, 287-289, 375-377]: 4 `TYPE_APPLICATION_OVERLAY` windows — highlight window MATCH_PARENT × MATCH_PARENT translucent, plus bubble, status pill and result banner (WRAP_CONTENT); highlight fade uses a ValueAnimator [CR BoardHighlightView.kt:93-97].
- P6 Engine [CR ChessEngine.kt:117-175, 244-269, 362-405]: one Moodfish process tree (`<nativeLibraryDir>/libstockfish.so`, the v3.3 launcher), kept alive across games (`ucinewgame` per game, restart only on failure). Searches only on Moodfish's own turn (`SKIP_EVAL not my turn` [CR ScreenBoardTracker.kt:938-943]); a board change mid-search sends `stop` (`requestStop()`). `position startpos moves …` (history form, as APP_SETTINGS recommends [CODE]); `go wtime … btime … winc … binc …`; `go movetime 3000` only when no clock was read. Optional core pinning already exists: if the file `filesDir/pin_slower_cores` exists, the engine is started under `/system/bin/taskset` with a mask of every core whose `cpuinfo_max_freq` is below the fastest core's → the 6 Performance cores on both chips [CR ChessEngine.kt:145-150,244-269; S1][S2]. Off by default.
- P6 timing: in a timed game Moodfish's SimulateTime option is false unless set, so it "really takes its think time" (blocking wait, `stop.wait(...)`) and searches only within `Limit(depth, time=0.75·think)` [CODE moodfish/uci.py:74,610-614; android/engine/python/moodfish_engine.py:1986,2130; moodfish/decide.py:483-485]. The "at least 2.6 s per move" is this human wait; the CPU only works during the search part.
- P7 Logging [CR UciLogger.kt:13,24-36]: every UCI line (including every `info` line Moodfish streams at human levels [CODE docs/android-release/V3.1-ENGINE.md item 2]) → `Log.i` + open/append/close of `filesDir/moodfish_uci.log`; when > 5 MB, reads and rewrites the newest 2.5 MB.
- P8 Manifest [CR app/src/main/AndroidManifest.xml]: INTERNET and ACCESS_NETWORK_STATE removed ("Strictly offline"), REQUEST_IGNORE_BATTERY_OPTIMIZATIONS requested (MainActivity.kt:174-178), foreground service type mediaProjection. No wake locks found in the Kotlin sources.

Measured anchor (original app, not the real one) [CR REPORT.md A5]: OnePlus 13, static Chess.com analysis screen, 300.8 s: app CPU 3.34 % of one core (10.06 s) with overlay on vs 0.16 % off; 323 MB of large objects freed by GC vs 0.2 MB. App CPU only: SurfaceFlinger composition, GPU and DRAM energy were not measured, and battery drain was not measured (phone plugged in at 85 %).

Bytes per full frame [CALC]: OnePlus 13 1440×3168×4 = 18.25 MB; Xiaomi 17 1220×2656×4 = 12.96 MB; both exceed one 12 MB L2 cluster [S3]. Per processed frame (P1–P3): 1 composition write + 2 writes + 3 reads without padding = 6 frame-sized transfers → at 5/s ≈ 0.55 GB/s (OnePlus 13); with padding ≈ 10 transfers → ≈ 0.65 GB/s (Xiaomi 17) [CALC]. Result OCR adds a full-frame copy + full-screen ML Kit input (4.56 MP on OnePlus 13) every 3 s [CALC].

Engine cost per move (sourced, not yet on these phones):
- Host twin (x86, 1.14 Mnps SF bench): total CPU 0.093–0.357 s/move at movetime 100–1000; Maia ≈ 0.035 s/move, one inference 38–41 ms; Python 0.017–0.032 s; glancer 0.011–0.013 s (05-efficiency.md) [CODE].
- PC plain go: answer median 393 ms, p95 1,875 ms (APP_SETTINGS.md) [CODE] → main search usually depth-capped on a ~1.1 Mnps core.
- OnePlus 13, v3.3 engine alone, movetime 2600: per-copy median 534–1,029 ms, p95 ~2,334 ms; 441–483 MB PSS (PHONE-V3.3.md) [CODE]. Phone SF nps: [MEAS] `libstockfish.so bench`, 5 runs per phone.
- Startup ≈ 1.7 s CPU (05-efficiency.md) [CODE]; the real app pays it once per session [CR ChessEngine.kt:117-125].

## 3. Map: work → chip block → API (no root)
| Work | Right block | Why | API / library |
|---|---|---|---|
| Downscale screen | Display composition (HWC writeback if the vendor supports it for virtual displays, else GPU) | Already touches every pixel; since 12L the system scales content uniformly into the consumer surface [S17]; HWC may composite virtual displays via writeback/2D [S16] | Smaller `ImageReader` surface in `createVirtualDisplay` [S17]; which block does it is vendor-set [MEAS `dumpsys SurfaceFlinger`] |
| Clocks and result text need more pixels than the board | Same | ML Kit wants ≥ 16×16 px characters [S22] | Choose the surface width from the clock digit height (G6), or `VirtualDisplay.resize` to a larger size only when a read is needed [SPEC; API level UNVERIFIED] |
| Stop capture when not needed | Event | Zero work when no board | Whole-screen capture stays the default (owner decision; [CR MainActivity.kt:212-216]); detach the surface with `VirtualDisplay.setSurface(null)` after N s without a board and re-attach at a low sampling rate [SPEC]. App-only capture with `onCapturedContentVisibilityChanged` (API 34) [S17] is measured once as an experiment in job 5 |
| Frame arrival | Event | No 200 ms polling | `ImageReader.OnImageAvailableListener` / NDK `AImageReader` + `AImage_getHardwareBuffer` (levels from memory: UNVERIFIED) |
| Read pixels | 1 Performance core, NEON, low clock | Small frames fit in L2; GPU/NPU wake costs exceed the work [SPEC] | Native code on the Image plane's direct ByteBuffer / `AHardwareBuffer_lock`; no Bitmap, no `IntArray` |
| Square change detect | Same core | 64 squares × few samples [CALC order: µs] | NEON over the locked buffer, board rectangle cached per game |
| Piece classification | Same core | Only on a confirmed change | Existing matcher, native, at the chosen size (G6) |
| Clock digits | Same core | Fixed font, fixed position | Digit templates on the 2 clock boxes only (not full-width strips); ML Kit kept as validator in a test build |
| Game result | Board rules + event | Mate/stalemate already from rules [CR ScreenBoardTracker.kt:366]; clock 0:00 from the digit reader; resign/draw/abort banner = large signature change | One OCR on a crop only when the banner signature appears |
| Overlay | DPU overlay planes | HWC device composition avoids GPU [S16] | Board-sized highlight window, `View.GONE` when empty [MEAS composition type] |
| Stockfish / Maia / Python | Performance cores at efficient clock while searches stay depth-capped | Integer NNUE; Maia fp32 ORT; Prime cores only if needed | Existing `pin_slower_cores` taskset switch [CR ChessEngine.kt:145-150]; ADPF hint session + `setPreferPowerEfficiency` [S18] |
| Maia on NPU | — | HTP math is 16-bit [S14] → breaks G3 | not used |
| Thermal | — | Throttling lowers nps → play change | `PowerManager.getThermalHeadroom` / `OnThermalHeadroomChangedListener` (API 36) [S20] |
| Logging | Storage | Hundreds of tiny writes per move [SPEC count; MEAS] | One buffered writer; log bestmove and errors, not every `info` line |
| Power measurement | — | | Perfetto `android.power` battery counters at 250 ms [S21] (unplugged — the original app's A5 run was plugged in and could not measure drain [CR REPORT.md]); `/proc/<pid>/stat`; simpleperf on the debuggable app |

## 4. Working backwards from 100× (incremental phone energy, same game, app on minus app off)
E_now = E_vision + E_ocr + E_overlay + E_log + E_engine (joules per game). Target E_new ≤ E_now/100 with G1–G6.

What would have to be true:
- W1. E_engine_new ≥ E_engine_now / k_max; k_max = best joules-per-node gain at fixed nodes (core choice, clock, build) [MEAS], plausible 1.5–3 [SPEC]. Nodes are fixed by design (§0); the real app already avoids extra searches (own turn only, kept warm, `stop` on board change [CR]), so there is little engine waste to remove.
- W2. 100× on-device needs E_engine_now / E_now ≤ k_max/100 ≈ 1.5–3 % [CALC].
- W3. Rough CPU-seconds per 10-minute game with ~40 own moves [SPEC until M0]: vision 9–21 s (original app measured 20 s per 10 min at 3.34 % of a core on a static screen [CR REPORT.md A5]; the real app has no allocation churn); result OCR 200 scans × 3 ML Kit runs = [MEAS] (if a full-screen run costs 0.1–0.3 s CPU → 20–60 s [SPEC]); clock OCR 40 × 2 strips [MEAS]; engine 40 × 0.4–1.0 s = 16–40 s [CODE host figures scaled, SPEC]. Composition/GPU/DRAM energy not in these numbers [MEAS].
- W4. That puts the engine at roughly 15–45 % of app CPU [SPEC] → on-device ceiling 1/(share/2.5 + rest/200) ≈ 5.5× (45 %) to 15.6× (15 %) [CALC]. W2 looks unlikely to hold; M0 decides.
- W5. Everything else must drop ≥ 100×: fewer bytes (§5 R2), fewer frames processed (R4), no copies (R3), no periodic OCR (R1).

Radical options (all on the phone, offline):
- X1 Zero-pixel pipeline via an AccessibilityService reading the chess app's move list, clocks and result as text [SPEC: depends on what each app exposes; the original had dead AccessibilityService remnants, REPORT.md N14 [CR]]. Probe with `adb shell uiautomator dump` during a game. Removes vision+OCR; still bounded by the engine share.
- X2 Sampled capture: attach the surface for one frame every N ms, detach otherwise [SPEC; MEAS vs event-driven].

## 5. Ranked changes (rank = expected saving × confidence ÷ risk). Do M0 first.
M0 (prerequisite): baseline on both phones, unplugged (wireless adb), brightness fixed, airplane mode + Wi-Fi, 25 °C start, same recorded/replayed games. Runs: chess app alone; + real app with a stub engine; + full app. 3 × 10 min each. Record Perfetto android.power (250 ms) [S21], per-process CPU (/proc), count of ML Kit calls and their wall/CPU time (add timing around `recognizer.process` in a test build), `dumpsys SurfaceFlinger` virtual-display composition type and frame count, processed frames/s, whether ImageReader rows are padded, engine `info` lines (depth reached vs time; "searches shortened"). Output: E shares, k_max, and the W2 decision.

| # | Change | Expected saving (evidence) | Risk to Moodfish play | Effort | How to measure |
|---|---|---|---|---|---|
| R1 | Remove the every-3-s full-screen OCR [CR ScreenBoardTracker.kt:53,500-507]: keep board-rule results; read 0:00 from the clock reader; detect resign/draw/abort banners by a cheap frame signature (board area darkens/overlaid) and run one OCR on a crop only then; drop the full-frame `bitmap.copy()` [CR :304] | up to 200 full-screen + 400 strip ML Kit runs per 10 min → ~1 crop OCR per game [CALC]; plus 200 × 18.25 MB allocations (OnePlus 13) [CALC]. Likely the largest app-side item [SPEC; M0] | none if every result is still detected at the same time (G6 includes result events; a missed result could start a wrong next game) | M | ML Kit calls/game (target ≤ 2), result-detection latency vs current on the G6 corpus |
| R2 | Smaller capture surface sized by the clock digits: smallest width where board, clocks and result banner still pass G6, e.g. 360–540 px [SPEC]; system scales [S17] | OnePlus 13: 18.25 MB → 2.57 MB at 540×1188 (7.1×) or 1.14 MB at 360×792 (16×); Xiaomi 17: 12.96 MB → 2.54 MB at 540×1176 (5.1×) or 1.13 MB at 360×784 (11.5×) [CALC]. Board-only reading would allow 192–256 px (23–56×) if clocks are read another way (R6 option b) | indirect via misreads → G6 at each width | S | G6 corpus at 256/360/540/720 widths; Perfetto delta |
| R3 | Zero-copy native read [CR ScreenBoardTracker.kt:796-832; BoardVisionEngine.kt:182-188]: process the Image plane in place, no Bitmap/IntArray passes | 2 (no padding) to 4 (padding) full-frame copy passes per processed frame removed [CALC from CR] | none if G6 passes | S–M | simpleperf; MB/s from the CALC above |
| R4 | Event-driven vision: OnImageAvailable instead of `delay(200)` [CR :183-191]; board rectangle cached per game instead of `findBoardBounds` every frame; 64-square signature per frame; full classification after 2 equal changed signatures (same rule as now [CR :510-516]); after N s without a board detach the surface and sample at ~1 Hz [SPEC] | Full-frame scan → µs signature [CALC order]; frames processed ∝ screen changes [MEAS] | none if G6 passes | M | frames processed/s, CPU ms/frame |
| R5 | Overlay: highlight window sized to the board instead of MATCH_PARENT [CR OverlayService.kt:231-232], GONE when empty; keep 4 windows only while visible | Allows DPU overlay planes, fewer layers in the mirrored capture [S16] [MEAS] | none | S | `dumpsys SurfaceFlinger` DEVICE vs CLIENT composition |
| R6 | Clock reads: (a) crop only the two clock boxes (not full-width strips [CR ClockReader.kt:57-77]) and use digit templates, ML Kit only as validator; (b) [SPEC] derive clocks from move timestamps, resync by digits | Per own move: 2 ML Kit runs on ~1440×(80–260) px strips → template match on two small boxes [CALC sizes; MEAS time] | HIGH sensitivity: values feed `go wtime/btime` (minus 2,000 ms buffer) and the increment inference [CR ClockReader.kt:247-304] → G6 needs identical millisecond values sent; (b) changes inputs, only with proof | M | G6 clock values identical; identical UCI `go` lines on replay |
| R7 | Logging: one buffered writer flushed per move; log `go`, `bestmove`, errors; drop per-line `info` logging and `Log.i` per line [CR UciLogger.kt:24-36; ChessEngine.kt:507-509] | Removes an open/append/close per UCI line [SPEC count; MEAS lines/move] | none (logs only) | S | syscalls via simpleperf; log lines/move |
| R8 | Engine joules-per-node: first measure the existing `pin_slower_cores` switch [CR ChessEngine.kt:145-150] (Performance cores only), then ADPF `setPreferPowerEfficiency` [S18]; keep only if cut % and same-move % stay at baseline | k_max [MEAS], plausible 1.5–3× on the engine share [SPEC]. Slack exists: think times are long and the search stops at depth or 0.75·think [CODE] | MEDIUM: lower nps → more time-capped searches → G2 per phone | S (switch exists) | J/node with `bench` loops under each setting; then G2 |
| R9 | Chip-specific Stockfish 19 vs official armv8-dotprod: clang vs gcc (keep only if ≥ 2 % faster, TUNING.md item 3), `-mcpu=oryon-1` [S11][S12], PGO from on-device bench instead of qemu (android/stockfish/INTERFACE.md) [CODE] | nps +0–10 % [SPEC] | none if G1 = 2497913 and G4 identical; run G2 | S–M | 5× bench per variant per phone |
| R10 | Thermal policy: headroom listener throttles vision only, never engine nps | avoids play-changing slow-downs [SPEC] | lowers risk | S | cut % vs skin temp over 30 min |
| R11 | Shared read-only SF network across main + glancer (05-efficiency item 1) | −115 MB PSS, ≈ −1.0 s CPU per engine start [CODE]; the real app starts once per session [CR] → small energy gain | needs a Stockfish patch → owner decision | M | PSS, start CPU |
| R12 | i8mm (SMMLA) NNUE kernels | unknown; sf_19 has no such path [CODE] | Stockfish source change; G1 | L | bench nps |
| R13 | Maia on NPU (Hexagon V79/V81) [S13][S23] | small share (≈ 0.035 s CPU/move [CODE]) | HIGH: 16-bit math [S14] vs 3.75e-6 today → reject unless owner relaxes G3 | L | G3 |
| R14 | Maia via SME (Xiaomi 17) | ORT's KleidiAI SME kernels need SME2 [S15]; phone has SME1 [S4][S7] → no effect | would change numerics if it ever activated | — | re-run G3 after any ORT update |
| R15 | App-only capture experiment (job 5): same build, consent with `createScreenCaptureIntent()` without the default-display config, user picks the chess app; whole-screen stays the default [CR MainActivity.kt:212-216] | Frames from status bar, notifications and the app's own 4 overlay windows no longer reach the capture; overlay masking (`bubbleRect` exclusions) becomes unnecessary [S17]; original app on Android 17 confirmed the overlay is excluded in this mode [CR REPORT.md S2]. Saving = drop in frames processed/s and composition work [MEAS] | none if G6 passes; the app stops seeing other apps (that is why it is not the default) | S | A/B against whole-screen in job 5: frames/s, app CPU, Perfetto energy, G6 |

Not worth doing: GPU compute for vision (GPU wake > work) [SPEC]; NNAPI (deprecated in Android 15) [S24]; unbundled ML Kit (same compute, only APK size ~260 KB vs ~4 MB) [S22].

## 6. Honest estimate
- App side (vision + OCR + overlay + logging): 100–1000× is plausible from R1–R7 together (periodic OCR removed, bytes ÷5–16 with clocks kept in-frame or ÷23–56 without, copy passes ÷3–5, frames processed ÷≥10 [SPEC]); composition of the virtual display is the main unknown [MEAS].
- Engine: 1.0–3× at zero loss (R8, R9) [SPEC]. The real app already avoids wasted searches, so nothing large is left to cut without changing Moodfish's play.
- Total on-device: ≈ 5–15× [SPEC], lower than v1's 5–40× because the engine is likely 15–45 % of the app's CPU (W3–W4). 100× only if M0 shows the engine ≤ ~2–3 % (unlikely), alone or with X1. With the engine fixed on the phone there is no route around the engine share.
- Work order (jobs):
  - Job 1: M0 baseline on both phones.
  - Job 2: R1 remove the 3-s full-screen OCR.
  - Job 3: R7 logging.
  - Job 4: R5 overlay window sizing.
  - Job 5: capture rework: R3 zero-copy read, R4 event-driven vision, R2 smaller surface, plus the R15 app-only capture experiment (A/B against whole-screen, which stays the default).
  - Job 6: R6 clock reads (touches engine inputs, so after the vision work).
  - Job 7: re-measure (repeat M0).
  - Job 8: engine: R8 (existing `pin_slower_cores` switch first), R9, R10.
  - Job 9: owner decisions: R11 (Stockfish patch), X1 (accessibility probe).

## 7. Implementation notes for the acting AI
- Real app: dipanwitabhattacharyya8-ctrl/chess-reviewer-moodfish (read only for this plan). SWAP.diff in that repo is the full change set against chess-guide v1.0; REPORT.md/FEASIBILITY.md/REVIEW.md there describe the original app, not the real one.
- Do not change moodfish/, presets, data, Stockfish options or Maia runtime. Keep `position startpos moves …` and the `go wtime/btime winc/binc` values byte-identical (G6).
- Build G6 tooling before touching vision: record raw frames + current outputs (moves, clock values, `go` lines, results) from the real app; every new variant replays the same frames.
- Keep per-phone results separate (Oryon gen 2 vs gen 3) [S2][S3][S4].
- Repo rules for moodfish: no merges into milestone-1-core-engine/main; PR 42 untouched (moodfish-android/CONTRACT.md) [CODE].

## Sources
- S1 Qualcomm, Snapdragon 8 Elite Platform Product Brief: https://qualcomm.com/content/dam/qcomm-martech/dm-assets/documents/Snapdragon-8-Elite-Platform-Product-Brief.pdf
- S2 Qualcomm, Snapdragon 8 Elite Gen 5 product brief: https://www.qualcomm.com/content/dam/qcomm-martech/dm-assets/documents/Snapdragon-8-Elite-Gen-5-product-brief.pdf
- S3 Android Authority, Snapdragon 8 Elite deep dive: https://www.androidauthority.com/snapdragon-8-elite-deep-dive-3491526/
- S4 TechInsights, "Snapdragon 8 Gen 5 Duo Powered by Oryon with SME1": https://www.techinsights.com/ko/node/61041
- S5 Jon Peddie Research, Snapdragon 8 Elite Gen 5: https://www.jonpeddie.com/news/qualcomm-snapdragon-8-elite-gen-5/
- S6 Notebookcheck, 8 Elite Gen 5 for Galaxy specs: https://www.notebookcheck.net/Qualcomm-Snapdragon-8-Elite-Gen-5-for-Galaxy-Processor-Benchmarks-and-Specs.1271123.0.html
- S7 Android Authority, Snapdragon 8 Elite Gen 5: https://www.androidauthority.com/qualcomm-snapdragon-8-elite-gen-5-3599341
- S8 Notebookcheck (Geekerwan data), Gen 5 efficiency analysis: https://www.notebookcheck.net/Qualcomm-Snapdragon-8-Elite-Gen-5-vs-Dimensity-9500-and-Apple-A19-Pro-in-efficiency-analysis.1123883.0.html
- S9 OnePlus 13 specs: https://www.oneplus.com/global/13/specs
- S10 Xiaomi 17 specs: https://www.mi.com/global/product/xiaomi-17/specs/
- S11 LLVM commit "Add support for Qualcomm Oryon processor": https://lists.llvm.org/pipermail/cfe-commits/Week-of-Mon-20240603/585645.html
- S12 GCC AArch64 options (-mcpu/-mtune oryon-1): https://gcc.gnu.org/onlinedocs/gcc/AArch64-Options.html
- S13 QAIRT/QNN overview, supported SoCs (SM8750 V79, SM8850 V81): https://qairt-2-44-docs.pages.dev/QNN/general/overview
- S14 Qualcomm AI Engine Direct, acceleration support (HTP FP16; fp32 math in 16-bit): https://docs.qualcomm.com/bundle/publicresource/80-63442-10/topics/support.md
- S15 Arm Learning Path, KleidiAI in ORT MLAS (SME2, auto-detected): https://learn.arm.com/learning-paths/mobile-graphics-and-gaming/performance_onnxruntime_kleidiai_sme2/kleidiai_integration/
- S16 AOSP, Implement Hardware Composer HAL (virtual displays, composition per VSync on change): https://source.android.com/docs/core/graphics/implement-hwc?hl=en
- S17 Android Developers, Media projection: https://developer.android.com/media/grow/media-projection
- S18 Android Developers, ADPF Performance Hint API: https://developer.android.com/games/optimize/adpf/performance-hint-api ; NDK APerformanceHint (setPreferPowerEfficiency): https://developer.android.com/ndk/reference/group/a-performance-hint
- S19 Chips and Cheese, Hot Chips 2024 Oryon (12 MB L2, 15–20 cycles): https://chipsandcheese.com/p/hot-chips-2024-qualcomms-oryon-core
- S20 Android reference, PowerManager.OnThermalHeadroomChangedListener (API 36): https://developer.android.com/reference/android/os/PowerManager.OnThermalHeadroomChangedListener
- S21 Perfetto, Power data sources: https://perfetto.dev/docs/data-sources/battery-counters
- S22 ML Kit text recognition on Android (16×16 px chars, bundled ~4 MB vs ~260 KB): https://developers.google.com/ml-kit/vision/text-recognition/android
- S23 Google, LiteRT Qualcomm NPU (8 Elite SM8750 listed): https://developers.google.com/edge/litert/android/npu/qualcomm
- S24 Android NDK, NNAPI migration guide (deprecated in Android 15): https://developer.android.com/ndk/guides/neuralnetworks/migration-guide
- CODE: dipanwitabhattacharyya8-ctrl/moodfish @ duet/v3.3-phone 5f9615d (docs/android-research/05-efficiency.md, 03-maia-runtimes.md, APP_SETTINGS.md; docs/android-release/PHONE-V3.3.md, V3.3.md; docs/phone-port/TUNING.md; android/stockfish/INTERFACE.md; android/maia/native/sidecar.cpp; moodfish/decide.py; config.toml); Harshvdev/chess-guide overlay-reviewer @ 82ce863 (original app, v1 reference); official-stockfish/Stockfish tag sf_19.
- CR: dipanwitabhattacharyya8-ctrl/chess-reviewer-moodfish @ 6db70cd ("Initial source snapshot: Moodfish overlay swap"): Kotlin sources, app/build.gradle, AndroidManifest.xml read; REPORT.md A5/S1/S2/N14 used only as measurements of the original app.
