# SILICON-MAP.md — Chess Reviewer + Moodfish on Snapdragon 8 Elite (OnePlus 13) and 8 Elite Gen 5 (Xiaomi 17)

Reader: an AI that will implement, measure and build per-chip profiles. Companion to HARDWARE-PLAN.md (same branch, rev 3); where they differ, this file is newer. Plan only: nothing here has been run on either phone.

Tags: [Sn] = source n (list at end). [CR file:line] = read in the real app, dipanwitabhattacharyya8-ctrl/chess-reviewer-moodfish @ main 6db70cd, path overlay-reviewer/app/src/main/java/com/chess/overlay/ unless given. [CODE] = moodfish repo or Stockfish source, as cited in HARDWARE-PLAN.md. [CALC] = arithmetic from sourced or read numbers. [GUESS] = my estimate, not sourced. [TO MEASURE] = unknown; §3 says how agy measures it.

Revision 2 (Dec 20 2026), owner decisions: D1 earlier detection accepted. D2 1-second idle checks accepted only if agy's game-start test M7 passes on both phones; otherwise idle keeps today's 200 ms ticks (the cheap per-tick reading from C2 still applies).

Fixed by the owner (still standing): the engine runs on the phone; the app stays offline (INTERNET removed [CR AndroidManifest.xml:12-13]); whole-screen capture is the default; app-only capture is one measured experiment in job 5. Moodfish's moves and timing must not change; clock reads must give identical values.

---

## 0. What "identical" means here, and what that forbids

Read from the code, these facts decide which changes are safe:

- I1. The capture loop is `delay(200)` then `captureAndProcess()` [CR ScreenBoardTracker.kt:183-191]. The real period is 200 ms **plus** processing time, and each tick takes the newest composed frame (`acquireLatestImage()` [CR :400]).
- I2. A move counts only after two consecutive ticks give the same 64-square colour signature [CR :511-516, colorSignature :777-790].
- I3. The clock strips that become `go wtime/btime winc/binc` are cut from the **move-confirming frame** [CR :559, :590, :618 (`captureStrips` on the confirming frame), ClockReader.kt:57-98] and read by ML Kit [CR ClockReader.kt:141-145]. Own clock minus 2,000 ms is sent [CR ClockReader.kt:245, 274-303].
- I4. `lastMyClockElapsedMs` is wall time between `evaluateCurrentTurnAsync` and the tick that detects the own move [CR :533, :953]; it feeds `inferIncrementMs` [CR :985-990; ClockReader.kt:251-272]. So **when** a move is detected can change the inferred increment, and so the `winc/binc` sent.
- I5. The board finder `detectBoard` is a pure function of the pixels it reads, `bubbleRect` and calibration state [CR BoardVisionEngine.kt:177-253]. It reads a sparse set: 64 squares × (20×20 patch samples + 4 background samples) [CR BoardVisionEngine.kt:48, 1047-1135] plus the sparse bounds search [CR :808-1000]. It never needs the whole frame.
- I6. With whole-screen capture, the app's own highlight overlay is in the captured frame over the board [CR OverlayService.kt:229-245; BoardHighlightView.kt:93-97]. Any change to what is drawn over the board changes vision input.

Identity rules used everywhere below:

- R-ID1 (bit identity). For any captured frame, every value derived from it (DetectedBoard, signature, clock strip bytes, ML Kit text, `go` line, result event) must be bit-identical to today's pipeline on the same frame. Proven on a replay corpus (G6 in HARDWARE-PLAN.md §0) and, where possible, by construction.
- R-ID2 (frame selection). In any state where a board is visible, keep the tick rule (sleep 200 ms, take newest frame, two-tick confirm). No event-driven processing, no refresh-rate caps, no capture-resolution switches mid-game.
- R-ID3 (overlay). Pixels drawn over the board stay exactly as today.
- R-ID4 (engine). No change to Moodfish, presets, Stockfish options or Maia numerics; no setting that lowers nodes per second during a search unless G2 passes per phone (HARDWARE-PLAN.md §0).

Decision D1 (owner, Dec 20 2026: accepted, option a). Because of I1, making `captureAndProcess` faster shortens the real tick period from 200 + t to about 200 ms. Today t already varies frame to frame, so live clock reads are not reproducible run to run even now; but the average detection moment moves earlier by the time saved (likely tens of ms on OnePlus 13 [GUESS; TO MEASURE: tick period before/after]). Likewise removing OCR work can send `go` earlier. Moodfish's own think time and the values read from any given frame stay identical. Options: (a) accept (my suggestion: earlier detection only gives Moodfish more of its own clock, and it stays inside today's jitter); (b) pad each tick to the old per-phone mean period, which keeps average timing but wastes nothing but wall time. Owner chose (a); the tick period before/after is still measured and reported (M5 MFPROBE).

---

## 1. Silicon map

### 1.1 Blocks, with sourced numbers

| Block | OnePlus 13 — Snapdragon 8 Elite (SM8750) | Xiaomi 17 — Snapdragon 8 Elite Gen 5 (SM8850) |
|---|---|---|
| Prime cores | 2 × Oryon (gen 2) up to 4.32 GHz [S1][S3][S9] | 2 × Oryon gen 3, 4.6 GHz on Xiaomi 17 [S10] (Qualcomm lists 4.74 GHz, 4.6 GHz variant [S2]); TSMC N3P [S5][S6] |
| Performance cores | 6 up to 3.53 GHz [S3] | 6 up to 3.62 GHz [S10] |
| Small cores | none [S1][S3] | none [S2] |
| Single-core energy (Geekerwan, SPEC CPU 2026 interpolated) | Prime peak (float): 8.34 W for score 8.31; Mid core at 1 W (int): score 2.16 [S25] | Prime peak (float): 9.59 W for score 9.13; Mid core at 1 W (int): score 2.45 [S25] |
| Whole-CPU peak | ~17 W multi-core [S8] | ~19 W multi-core [S8] |
| L1 | 192 KB per prime core, 128 KB per performance core [S3] | not published; "same cache hierarchy as previous Elite" [S4] |
| L2 | 12 MB per cluster, 24 MB total [S3][S19]; 15–20 cycles (gen 1 Oryon) [S19] | 24 MiB total, "L3" 8 MiB on the Galaxy variant [S6]; split per cluster not published |
| System-level cache | 8 MB (rumour, Digital Chat Station via Wccftech, rated 55 % plausible) [S26] | 8 MiB "L3" on Galaxy variant [S6]; Xiaomi part: unconfirmed |
| ISA | dotprod confirmed on this phone [CODE]; i8mm/bf16/SVE/SME: unconfirmed, read `/proc/cpuinfo` (§3 M1) | Armv9 [S5]; SME1, not SME2 [S4][S7]; SVE/SVE2: unconfirmed |
| Memory | LPDDR5X up to 5.3 GHz [S1]; 12 GB; module speed not published [S9] | LPDDR5X up to 5300 MHz [S2]; 64-bit, 84.8 GB/s [S6] (JPR says 9600 MT/s [S5]: conflict); 12 GB |
| DRAM energy per byte | [TO MEASURE] (M4); no sourced pJ/bit found for these parts | same |
| GPU | Adreno 830 class, sliced, up to 1.1 GHz, 12 MB dedicated memory [S3]; Vulkan 1.3, OpenCL 3.0 [S1] | Adreno 840 [S6], 1.2 GHz [S7]; 18 MB "Adreno HPM" [S2] |
| NPU | Hexagon V79; INT4/8/16, FP16 [S1][S13] | Hexagon V81; adds INT2, FP8 [S2][S13] |
| NPU numerics | HTP runs fp32 models in 16-bit math [S14] | same [S14] |
| Low-power island | Sensing Hub, dual micro NPUs, INT4 [S1]; no public app API found | Sensing Hub, INT4/8/16 [S2]; same |
| Display | 1440×3168, 1–120 Hz [S9]; DPU up to QHD+@240 [S1] | 1220×2656, 1–120 Hz [S10]; DPU QHD+@240 [S2] |
| Battery | 6000 mAh [S9] | 6330 mAh [S10] |

Consequences:
- The cheap CPU place is a Performance core at moderate clock. At 1 W a Performance core scores 2.16 (8 Elite) / 2.45 (Gen 5) [S25], while a prime core at peak spends 8.3–9.6 W [S25]. Prime cores are 4–10× more energy per unit of work at the top of the curve [CALC from S25, assuming the int/float scores are comparable: GUESS].
- One full frame (OnePlus 13: 1440×3168×4 = 18.25 MB; Xiaomi 17: 1220×2656×4 = 12.96 MB [CALC]) is larger than one 12 MB L2 cluster [S3] and the 8 MB SLC [S26][S6]. Every full-frame pass goes to DRAM.
- NPU: Maia would run in 16-bit math [S14] and break G3. No job in this app belongs on the NPU.
- GPU: only worth waking for dense per-pixel work. The app's vision reads about 43k pixels per frame (§1.3), which is far too little to pay a GPU wake [GUESS].

### 1.2 The screen-capture path

App frame → SurfaceFlinger composes the physical display → because a `VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR` virtual display exists [CR ScreenBoardTracker.kt:172-181], SurfaceFlinger also composes a full-resolution copy into the ImageReader's gralloc buffer (RGBA_8888, 2 buffers [CR :169]) → app acquires it.

- Who composes the copy: GLES (GPU writes everything), MIXED, or HWC (display hardware writes the buffer, can use writeback or a 2D blitter) [S33]. If HWC can't do virtual displays, SurfaceFlinger uses the GPU [S33]. Which mode each phone uses: [TO MEASURE] (`dumpsys SurfaceFlinger`, M5).
- When: SurfaceFlinger composes on a VSync only when display content changed, and does so for all active displays in turn [S33]. During a game the clocks change every second (every tenth of a second under 20 s on Chess.com style clocks [GUESS]) so frames keep coming.
- Cost per composed frame: one full-size write (18.25 / 12.96 MB) plus reads of the layers [CALC]. Format: RGBA_8888 because the consumer needs CPU access [S33]; likely not compressed (UBWC) since the CPU reads it [GUESS].
- Android 14+: one `createVirtualDisplay()` per MediaProjection token; a second call throws [S17]. So "two capture streams at two resolutions" is not available; `resize`/`setSurface` on the one display are the only knobs [S17 lists resize use; exact API levels: unverified].
- Since Android 12L the system scales content uniformly into the surface size [S17]. A smaller surface means the composer writes fewer bytes.
- Android 15 QPR1+: projection stops when the screen locks [S17].

### 1.3 What the app actually reads per frame (from code)

[CALC from CR BoardVisionEngine.kt:48, 808-1000, 1047-1135]
- Patches: 64 × 400 = 25,600 samples; backgrounds 64 × 4 = 256.
- Bounds search, full-width fast path: candidate tops from 10 % to 90 % − width in 4 px steps: OnePlus 13 ≈ 274 candidates, Xiaomi 17 ≈ 226; each reads 64 samples and exits early unless board-like (+56 more) ≈ 17.5k / 14.5k reads. If no full-width board, the general path scans rows every 16 px, every 2nd pixel: ≈ 108k reads (OnePlus 13).
- Total ≈ 43k pixel reads per frame with a board, ≈ 150k without. In cache lines: patches ≈ 9k lines, bounds ≈ 17.5k → ≈ 1.7 MB per frame (OnePlus 13).
- Today before that, `imageToBitmap` + `getPixels` move the whole frame twice: `copyPixelsFromBuffer` (read + write 18.25 MB) and `getPixels` (read + write 18.25 MB) = 73 MB per frame; with row padding add `getPixels`+`setPixels` = 110 MB [CR ScreenBoardTracker.kt:794-830; BoardVisionEngine.kt:182-188].
- So the CPU moves about 43× (no padding) to 64× (padding) more memory than the vision function needs [CALC: 73/1.7, 110/1.7].

### 1.4 OS behaviour

| | OnePlus 13 | Xiaomi 17 |
|---|---|---|
| OS | OxygenOS 15 / Android 15 at launch [S27]; current build: [TO MEASURE] `getprop` | HyperOS 3 / Android 16 [S29] |
| Sustained CPU | CPU throttling test 60 % [S27]; 3DMark stress ~50 % drop, ~46 °C under load [S28] | heavy throttling, "constantly dipping to less than 40 % of maximum" in CPU stress [S29] |
| Background killing | among the strictest; battery-optimization setting can revert to "optimized", firmware updates reset settings; lock in Recents helps but not reliably [S30] | aggressive; needs "no restrictions" battery setting, autostart, app lock [S31] |
| Scheduler | Qualcomm WALT plus vendor boosts [GUESS]; check `/proc/sys/walt`, governors (M1) | same [GUESS] |
| Thermal APIs | `PowerManager.getThermalHeadroom` (API 30), `OnThermalHeadroomChangedListener` (API 36) [S20]; CPU/GPU headroom in `SystemHealthManager` (API 36) [S34] | same |
| Power meters | battery counters via Perfetto `android.power`; power rails only with ODPM hardware, "not yet on most production phones" [S21]; power stats HAL optional [S32] | same |

App-side facts that interact: the app already asks to ignore battery optimizations and runs a `mediaProjection` foreground service [CR AndroidManifest.xml:9, 44; MainActivity.kt:173-176]. compileSdk/targetSdk are 35 [CR app/build.gradle] → API 36 calls (thermal headroom listener, CPU headroom) need compileSdk 36 and a runtime `SDK_INT` guard. `Build.SOC_MODEL` is API 31; minSdk is 26 → guard it.

Heat matters to play: when a phone throttles, Stockfish nodes per second drop, depth-capped searches become time-capped, and Moodfish plays differently (HARDWARE-PLAN.md §0 consequence). Throttling to 40–60 % [S27][S29] is far beyond the margins G2 allows. So the energy plan doubles as a play-protection plan: heat that vision does not make is heat the engine can use.

---

## 2. Every recurring job → its cheapest block

| # | Job (today) | Today's block | Cheapest block | Why | Identity |
|---|---|---|---|---|---|
| J1 | Compose the mirrored frame [CR ScreenBoardTracker.kt:172-181] | GPU or HWC, set by vendor [S33]; full resolution | HWC/DPU writeback if the phone offers it (fixed-function, no shader cores) [S33]; else GPU. Fewer bytes only via a smaller surface (G6-gated) | Composition can't move to the CPU; the only levers are bytes per frame and frames per second | Full resolution keeps R-ID1 by construction. A smaller surface changes pixels → G6 per width per phone |
| J2 | Frame copies: `copyPixelsFromBuffer`, `getPixels` (+`setPixels` with padding) [CR :794-830; BoardVisionEngine.kt:188] | Kotlin/ART on whatever core the scheduler picks | **None.** Read the gralloc buffer in place: the Image plane's direct ByteBuffer, or `AImage_getHardwareBuffer` + `AHardwareBuffer_lock` in native code | 73–110 MB moved per frame for ~1.7 MB of reads (§1.3) | By construction if each pixel is converted exactly as `getPixels` does (see note N1) |
| J3 | Board bounds search [CR BoardVisionEngine.kt:808-1000] | ART, full-frame IntArray | One Performance core, native, sparse reads from the locked buffer | ~17.5k reads; fits L1/L2 work; prime core wastes 4–10× energy per unit [S25] | Same math in C++ with `-ffp-contract=off` and the same float expressions (N2); bit-compare on corpus |
| J4 | Square sampling + colour classification [CR :197-253, 1047-1135] | ART | Same Performance core, native | 25.9k reads | Same as J3 |
| J5 | Move confirm (signature, legal-move inference) [CR ScreenBoardTracker.kt:511-620; BoardVisionEngine.kt:551-676] | ART | Unchanged Kotlin (tiny, runs on 64-entry grids) | Already cheap | Untouched |
| J6 | Clock reading: two full-width strips per own move, ML Kit [CR ClockReader.kt:57-145] | ML Kit (bundled, 16.0.1 [CR app/build.gradle:93]) on CPU [GUESS: may use GPU delegate internally; TO MEASURE in M5 via GPU counters] | Keep ML Kit on **byte-identical strips**, cut natively from the buffer into a small Bitmap; thread on a Performance core | Clock values are engine input (I3); ML Kit's output is the reference by definition | By construction (same bytes → same ML Kit input). Clock-box crop or template reader only with G6 (C5, C14) |
| J7 | Result text: whole-screen ML Kit every 3 s while the board is unchanged, plus after every move; each scan also re-reads both clock strips for 0:00 [CR :298-336, 500-507, 545, 558, 616] | ML Kit on a 4.56 MP (OnePlus 13) / 3.24 MP (Xiaomi 17) input + full-frame `bitmap.copy` [CR :304] | Board rules for mate/stalemate (already [CR :366-394]); one ML Kit run on a crop only when the screen shows a possible end (board vanishes, board covered, no legal move explains the change); 0:00 from the own-move clock read | ≈ 280 whole-screen + 560 strip runs per 10-min game today vs a handful (C1) | Result events must match on G6 (100 %); result timing may move earlier, which does not feed Moodfish's moves |
| J8 | Stockfish search (main + glancer) [CR ChessEngine.kt:117-175] | All cores, scheduler's choice; optional Performance-only taskset switch, off by default [CR :145-150, 244-269] | The core type with the lowest joules per node **that keeps searches depth-capped**, per phone and per heat state (measured, M3 + G2) | Nodes are fixed by design; only J/node can fall (HARDWARE-PLAN.md §0) | R-ID4: any placement change must pass G2 per phone |
| J9 | Maia inference (ORT fp32 CPU) [CODE] | CPU | CPU, same core as J8 | NPU = 16-bit math [S14]; SME2 kernels don't apply to SME1 [S15][S4] | Untouched |
| J10 | Moodfish Python glue, UCI streaming [CODE] | CPU | Same core as J8 | Small | Untouched |
| J11 | Overlay: 4 windows, highlight MATCH_PARENT [CR OverlayService.kt:229-245] | RenderThread (GPU) + composition | DPU overlay planes (HWC DEVICE composition); highlight window sized to the board | Fewer full-screen layers to blend on both displays | R-ID3: pixels over the board must stay the same; only the transparent area outside the board shrinks |
| J12 | Logging every UCI line: `Log.i` + open/append/close [CR UciLogger.kt:24-36] | CPU + storage | One buffered writer, flushed per move | Syscalls per line | Logs only |
| J13 | Game persistence per own move [CR ScreenBoardTracker.kt:928-930] | SharedPreferences | Unchanged | Once per move | Untouched |

Notes:
- N1. `copyPixelsFromBuffer` copies raw bytes into an ARGB_8888 bitmap (memory order R,G,B,A) and `getPixels` returns 0xAARRGGBB ints. A direct reader must produce the same int per pixel. Bitmap colour-space conversion and premultiplication: the frame is opaque (alpha 255) [GUESS], so values pass unchanged; prove by comparing the IntArray from today's path with the direct reader on ≥ 1,000 recorded frames per phone (must be 100 % byte-equal).
- N2. Kotlin's `(top + (r + 0.08f) * s).toInt()` is IEEE float math with truncation. C++ gives the same result only without fused multiply-add contraction (`-ffp-contract=off`) and with the same operation order. A first step that needs none of this: keep the Kotlin code and read pixels through `ByteBuffer.asIntBuffer()` with a byte-swap; that alone removes all four full-frame passes.

---

## 3. Measurement plan for agy (adb, no root, unattended)

Ground rules for the run:
- These steps change settings on the user's phones (brightness, screen timeout, radios) and install a probe build. Run them only after the owner says yes, and restore every setting at the end (M0 saves originals).
- Phones unplugged during every energy run (battery counters are wrong while charging [S21]); adb over Wi-Fi.
- Every number goes to a CSV row: phone, build, scenario, repeat, start/end time, start/end skin temperature, battery %, energy (J), CPU s per process, counters.
- Accept a difference only if it is larger than 2 × the pooled standard deviation of the repeats.

### M0. Setup and restore (once per phone per session)
```
adb tcpip 5555                      # USB attached once
adb connect PHONE_IP:5555           # then unplug USB
for k in screen_brightness_mode screen_brightness screen_off_timeout; do echo "$k $(adb shell settings get system $k)"; done > orig_settings.txt
adb shell settings put system screen_brightness_mode 0
adb shell settings put system screen_brightness 100
adb shell settings put system screen_off_timeout 1800000
adb shell svc data disable          # keep Wi-Fi on for adb
adb shell cmd bluetooth_manager disable
# restore at the end: settings put from orig_settings.txt; svc data enable; cmd bluetooth_manager enable
```

### M1. Chip and OS facts (5 min)
```
adb shell getprop ro.product.model; adb shell getprop ro.soc.model; adb shell getprop ro.build.version.release; adb shell getprop ro.build.version.sdk; adb shell getprop ro.build.display.id
adb shell cat /proc/cpuinfo                                   # Features: asimddp i8mm bf16 sve sve2 sme ...
adb shell 'for c in /sys/devices/system/cpu/cpu[0-9]*; do echo "$c max=$(cat $c/cpufreq/cpuinfo_max_freq) gov=$(cat $c/cpufreq/scaling_governor) rel=$(cat $c/cpufreq/related_cpus)"; done'
adb shell 'cat /sys/devices/system/cpu/cpufreq/policy*/scaling_available_frequencies'
adb shell 'for c in 0 7; do for i in /sys/devices/system/cpu/cpu$c/cache/index*; do echo "cpu$c $(cat $i/level) $(cat $i/type) $(cat $i/size)"; done; done'
adb shell 'ls /proc/sys/walt 2>&1; ls /sys/class/kgsl/kgsl-3d0 2>&1'
adb shell dumpsys display | grep -iE "refresh|mode"
```
Output: prime and performance CPU masks (from `related_cpus` and max freq), ISA features, caches, governors. These fill the profile fields marked [TO MEASURE] in §4.

### M2. Which power meters exist (10 min) — decides everything after
```
adb shell dumpsys android.hardware.power.stats.IPowerStats/default      # rails / energy consumers, if implemented [S32]
adb shell dumpsys powerstats
adb shell cat /sys/class/power_supply/battery/current_now /sys/class/power_supply/battery/voltage_now /sys/class/power_supply/battery/charge_counter
adb shell dumpsys battery
adb shell dumpsys thermalservice
adb shell 'for z in /sys/class/thermal/thermal_zone*; do echo "$(cat $z/type) $(cat $z/temp)"; done'
adb shell 'cat /sys/class/kgsl/kgsl-3d0/gpubusy /sys/class/kgsl/kgsl-3d0/gpuclk' 2>&1
# fuel-gauge update rate and sign: 30 s at 100 ms
adb shell 'for i in $(seq 300); do cat /sys/class/power_supply/battery/current_now; sleep 0.1; done' > cur_rate.txt
```
Then a 30 s Perfetto trace with `collect_power_rails: true` (config in M5) and check whether rail tracks appear.

Decision:
- Rails present → use per-rail energy (CPU clusters, GPU, DDR, display) and 60 s runs.
- Only battery counters → whole-phone energy; runs of ≥ 10 min, ≥ 3 repeats; compute the update period from `cur_rate.txt` (distinct value changes per second) and the sign convention (discharge negative or positive).
- If `current_now` is unreadable from shell, use Perfetto battery counters only.
Record which of these each phone has; per-chip profiles store it.

### M3. Joules per node by core type (per phone, ~40 min)
No root means no frequency pinning; core type is the only knob [GUESS: governors stay as shipped].
```
LIBDIR=$(adb shell dumpsys package com.chess.overlay | grep -m1 legacyNativeLibraryDir | cut -d= -f2)
# check G1 first: must print 2497913 nodes
adb shell "$LIBDIR/arm64/libstockfish.so bench"
# 60 s loop on one core type; PRIME_MASK and PERF_MASK from M1 (likely c0 and 3f: TO MEASURE)
adb shell "end=\$((\$(date +%s)+60)); n=0; while [ \$(date +%s) -lt \$end ]; do taskset PRIME_MASK $LIBDIR/arm64/libstockfish.so bench >/dev/null 2>&1; n=\$((n+1)); done; echo runs=\$n"
```
- Same with PERF_MASK and with no taskset. Order prime, perf, none, repeated 5 times; 2 min cooldown, start each within 1 °C of the first run's skin temperature.
- Energy: battery counters integrated over the run minus a 60 s idle baseline (same static black screen) taken right before. J/node = energy / (runs × 2,497,913).
- Also a 10 min continuous loop per core type to get nodes per second over time (heat curve). This feeds the heat buckets in §4.
- If `bench` from shell fails (launcher needs its environment), use `run-as com.chess.overlay` on a debug build.

### M4. Memory traffic cost (per phone, ~20 min)
Build once on the Wyse with the NDK (offline), push to `/data/local/tmp`, run on a Performance core:
```c
// memcost.c — build: aarch64-linux-android26-clang -O2 memcost.c -o memcost
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
int main(int c, char** v) {
  size_t n = (size_t)atol(v[1]); int secs = atoi(v[2]); int mode = atoi(v[3]); // 0=memcpy 1=sparse
  unsigned char *a = malloc(n), *b = malloc(n); memset(a, 1, n); memset(b, 2, n);
  time_t end = time(0) + secs; unsigned long iters = 0, sink = 0;
  while (time(0) < end) {
    if (mode == 0) { memcpy(b, a, n); }
    else { for (size_t i = 0; i < 43000; i++) sink += a[(i * 2654435761u) % n]; }
    iters++;
  }
  printf("iters=%lu bytes=%lu sink=%lu\n", iters, mode == 0 ? iters * n * 2 : iters * 43000 * 64, sink);
  return 0;
}
```
```
adb push memcost /data/local/tmp/ && adb shell chmod 755 /data/local/tmp/memcost
adb shell taskset PERF_MASK /data/local/tmp/memcost 18247680 60 0     # full-frame copies, OnePlus 13 size
adb shell taskset PERF_MASK /data/local/tmp/memcost 18247680 60 1     # sparse 43k reads per "frame"
```
5 repeats each with idle baseline. Output: J per GB copied and J per sparse frame → converts §1.3 byte counts into joules.

### M5. Screen-reading energy (the 100× target), per build, per phone
Needs a probe build (P0) of the app with counters only, no behaviour change: frames processed, tick period, ms in `imageToBitmap`, `detectBoard`, each ML Kit call by kind (full, strip, crop) with input pixels and wall ms, written as one logcat line per minute (tag `MFPROBE`).

Repeatable screen content: a recorded game played full screen in a local video player (offline file), so every run sees the same frames. Live games are for realism checks only.

Scenarios, each 10 min × 3 repeats, interleaved S1,S2,S3,S1,S2,S3,…, cooldown to start temperature ±1 °C:
- S0 static home screen (baseline).
- S1 replay video, app not running.
- S2 replay video + app capturing with assistance off (`isAssistanceActive` false skips all engine calls [CR ScreenBoardTracker.kt:946]) = screen reading only.
- S3 replay video + app with assistance on.
Screen-reading energy = E(S2) − E(S1). Engine-side = E(S3) − E(S2).

Perfetto config (`mf.pbtx`):
```
buffers { size_kb: 65536 fill_policy: RING_BUFFER }
duration_ms: 600000
data_sources { config { name: "android.power" android_power_config {
  battery_poll_ms: 250
  battery_counters: BATTERY_COUNTER_CHARGE
  battery_counters: BATTERY_COUNTER_CURRENT
  battery_counters: BATTERY_COUNTER_VOLTAGE
  collect_power_rails: true } } }
data_sources { config { name: "linux.process_stats" process_stats_config { proc_stats_poll_ms: 1000 } } }
data_sources { config { name: "linux.ftrace" ftrace_config {
  ftrace_events: "power/cpu_frequency" ftrace_events: "power/cpu_idle"
  ftrace_events: "sched/sched_switch" ftrace_events: "power/gpu_frequency" } } }
data_sources { config { name: "android.surfaceflinger.frametimeline" } }
```
```
cat mf.pbtx | adb shell perfetto --txt -c - -o /data/misc/perfetto-traces/mf_RUN.pftrace
adb shell dumpsys SurfaceFlinger > sf_RUN.txt        # at minute 5: virtual display composition type (CLIENT/DEVICE), layer list
adb shell dumpsys gfxinfo com.chess.overlay > gfx_RUN.txt
adb shell 'cat /proc/$(pidof com.chess.overlay)/stat' > stat_start.txt   # and stat_end.txt
adb logcat -d -s MFPROBE > probe_RUN.txt
adb pull /data/misc/perfetto-traces/mf_RUN.pftrace
```
Analysis on the Wyse with Perfetto's trace processor: energy = Σ V·I·Δt over the battery counter samples (fix sign per M2); per-rail energy if rails exist; CPU time per process and per core type from `sched_switch`; SurfaceFlinger frames per second for the virtual display.

Builds to run through M5: B0 today; then one build per change in §5, in rank order; repeat B0 at the end of each day (drift check).

### M6. Identity (blocks every change)
- Frame corpus: a debug flag writes each processed frame (raw RGBA, tick index, timestamp, `bubbleRect`) and the pipeline's outputs (DetectedBoard fields, signature, strip bytes, ML Kit text, `go` line, result event) to app storage; `adb pull`. Dense for 5 games, decision frames only for ≥ 50 games, both themes, both phones [GUESS on storage: lossless compression needed].
- Replay: old and new code on the same frames (JVM test for Kotlin paths; on-device instrumentation for native and ML Kit). Pass = 100 % bit-equal for R-ID1 items. Any mismatch blocks the change.
- Engine: G1 and G2 from HARDWARE-PLAN.md §0 for any J8 change.

### M7. Game-start test for 1-second idle checks (pass/fail, gates C4 per phone)
Question: with idle checks at 1 s (K1), does a game still start cleanly when the opponent moves the instant the board appears?

Clean start, per trial (from the app's UCI log [CR UciLogger.kt]): one `NEW_GAME ... userIsWhite=<correct side>` line; no `Mid-game detected` line; the opponent's first move logged as `MOVE_OPP` at ply 1; Moodfish's first own move evaluated (a `go` line follows) with the same `go` form as the baseline build (clock form vs `movetime`).

Builds: B0 (today's ticks) and B-K1 (same build with K1 on). Both get identical trials.

Part A, deterministic (video replay, worst case):
- Make clips on the Wyse from recorded games: a menu screen, then the board in the starting position, then the opponent's first move appearing after a delay d. Sweep d = 0, 50, 100, 200, 300, 500, 700, 1000, 1500 ms; user as Black (opponent moves first). Also the same clips with the user as White (no opponent move until the user's).
- The board must appear after the app has been in IDLE for ≥ 15 s (so K1's surface detach is active).
- Each clip × 10 repeats × each build, played full screen in a local video player; agy starts each clip with `adb shell am start` on the file and waits for the clip's end; then reads `adb shell run-as com.chess.overlay cat files/moodfish_uci.log` (debug build) and truncates it between trials.

Part B, live (realism): the user's chess apps against their fastest bot, user as Black, 10 games per app per build per phone, started by agy with `adb shell input tap` on coordinates recorded once with `adb shell uiautomator dump`; agy resigns each game after Moodfish's first move.

Pass, per phone: in every trial where B0 starts cleanly, B-K1 also starts cleanly, across all of Part A and Part B (100 %, no exceptions). Also report the smallest d where each build starts cleanly; B0 itself may miss d below about 200 ms [GUESS], and that does not count against K1.
Fail on any trial → that phone's profile sets `idle_tick_ms` to 200 (today's behaviour while idle); C4 is dropped for that phone. A failure on one phone does not change the other phone's result.

This test plays bot games and installs debug builds on the user's phones, so like everything in §3 it runs only after the owner's yes.

Rough run time per phone: M0–M4 ≈ 1.5 h; M5 ≈ 2 h per build; M6 runs on the Wyse; M7 ≈ 2 h (Part A) + 1 h (Part B).

---

## 4. Sensing design: per-chip profiles + live heat and load sensing

### 4.1 Which chip am I on
1. `Build.SOC_MANUFACTURER` / `Build.SOC_MODEL` (API 31+): "SM8750" or "SM8850" [GUESS on the exact strings; M1 records them].
2. Else fingerprint from `/sys/devices/system/cpu`: number of clusters, `cpuinfo_max_freq` per cluster, `/proc/cpuinfo` features.
3. Look up `assets/silicon_profiles.json` (shipped in the APK; the app stays offline). No match → the default profile.

### 4.2 Profile format (filled only from agy's measurements)
```json
{
  "schema": 1,
  "id": "SM8750-oneplus13",
  "match": { "soc_model": "SM8750", "cpu_max_khz": [4320000, 3532800] },
  "cpu": { "prime_mask": "TO MEASURE (M1)", "perf_mask": "TO MEASURE (M1)" },
  "meters": { "power_rails": "TO MEASURE (M2)", "battery_current_readable": "TO MEASURE (M2)" },
  "vision": { "threads_on": "perf", "adpf_prefer_power_efficiency": true },
  "capture": { "width_px": 1440, "g6_passed_widths": [], "idle_tick_ms": "1000 only if M7 passed on this phone, else 200" },
  "engine": {
    "placement_by_heat": { "cool": "default", "warm": "TO MEASURE (M3 + G2)", "hot": "TO MEASURE (M3 + G2)" },
    "evidence": "run ids"
  },
  "thermal": { "warm_headroom": 0.6, "hot_headroom": 0.85 },
  "measured": { "j_per_mnode_prime": null, "j_per_mnode_perf": null, "j_per_gb_copy": null, "screen_reading_j_per_10min": null }
}
```
Rules: a field is set only from a run id in the CSV; thresholds 0.6 / 0.85 are placeholders [GUESS] until M3's heat curve gives the headroom at which nodes per second start to drop. `capture.width_px` changes from native resolution only if that width passed M6 on that phone.

Default profile (unknown chip): today's behaviour for everything that touches identity (native capture width, 200 ms tick, engine unpinned) plus the chip-independent savings that are identical by construction (C1–C3, C9, C10 in §5). C4 (1 s idle checks) is off on unknown chips: idle keeps 200 ms ticks because M7 has not run there. Vision threads on "not the fastest cluster" if clusters differ, else unpinned.

### 4.3 Live sensing
Inputs (sampled on a low-priority thread every 10 s in a game, 30 s otherwise, and on callbacks):
- `PowerManager.getCurrentThermalStatus()` and its listener (API 29); `getThermalHeadroom(10)` (API 30) [S20]; `OnThermalHeadroomChangedListener` (API 36) [S20].
- `SystemHealthManager.getCpuHeadroom` / `getGpuHeadroom` (API 36) [S34], respecting `getCpuHeadroomMinIntervalMillis()` [S34].
- Battery temperature and current from the sticky `ACTION_BATTERY_CHANGED` intent and `BatteryManager` [GUESS on per-phone availability; M2 tells].
- App state: IDLE (no board), GAME_WAIT (opponent's turn), GAME_SEARCH (Moodfish searching), RESULT.

Allowed knobs (do not change any output):
- K1 Idle capture: in IDLE after 10 s without a board, `VirtualDisplay.setSurface(null)`; re-attach for one tick each second; any board seen → full 200 ms ticks again before any game logic runs. Gain ∝ idle time. Owner decision D2 (Dec 20 2026): accepted **only if M7 passes on both phones**. Risk M7 tests: if the opponent's first move lands within the 1 s gap after the board appears, the app may never see the starting position, so it would not send `ucinewgame` [CR ScreenBoardTracker.kt:421-461] and would fall into "Mid-game detected without saved move list" [CR :494-496]. Fallback if M7 fails on a phone: that phone's profile sets `idle_tick_ms` to 200 (today's ticks, no surface detach); only the cheaper per-tick reading (C2) saves energy while idle.
- K2 Thread placement: vision, OCR and logging threads on Performance cores with an ADPF hint session and `setPreferPowerEfficiency(true)` [S18]. Outputs identical; latency effect per D1.
- K3 Heat shedding outside the engine: when headroom ≥ warm, flush logs only at game end, run idle sampling at 0.5 Hz, and defer anything optional. The engine is never slowed on purpose.
- K4 Engine placement by heat bucket: only the placements the profile lists for that bucket, each proven by G2 on that phone (M3 heat curve shows where prime cores lose their advantage once throttled [TO MEASURE]). Unknown chip: no change.

Forbidden knobs (R-ID2/3/4): tick period or frame-selection changes while a board is visible; capture-resolution changes during a game; any change to overlay drawing over the board; engine options, threads or hash; slowing the engine for battery.

Hysteresis: enter warm at headroom ≥ warm for 30 s, leave below warm − 0.1 for 60 s [GUESS]. Every state change logs one line so M5/M6 can audit it.

---

## 5. Ranked changes

Rank = expected saving on the 100× screen-reading target × confidence ÷ identity risk. "Screen reading" = E(S2) − E(S1) from M5. C-numbers map to HARDWARE-PLAN.md R-numbers where they overlap.

| # | Change | Expected gain | Identity | Proof (measurement) |
|---|---|---|---|---|
| C1 (R1) | Stop the whole-screen OCR: no 3-s scans, no whole-screen scans after moves, no `bitmap.copy`; result = board rules + one ML Kit run on a board-area crop when the board vanishes, is covered, or changes with no legal move; 0:00 from the own-move clock read | OCR input per 10-min game ≈ 1,468 MP → ≈ 28 MP on OnePlus 13 (≈ 50×) [CALC: 280 × 4.56 MP + 560 × 0.298 MP + 80 × 0.298 MP vs 80 × 0.298 MP + ~2 × 2.07 MP]; ML Kit calls ≈ 920 → ≈ 85; plus up to 280 × 18.25 MB allocations gone. Likely the largest item [GUESS] | Result events must match 100 % on M6; clock reads untouched | M5: ML Kit calls and ms per game from MFPROBE; E(S2) before/after; M6 result events |
| C2 (R3) | Zero-copy vision: read the Image plane in place (step 1: Kotlin over `asIntBuffer` with byte swap; step 2: native sparse reader) | CPU memory traffic per processed frame 73 → 1.7 MB (43×) without padding, 110 → 1.7 MB (64×) with padding [CALC §1.3]; CPU ms per frame [TO MEASURE], likely ≥ 20× lower [GUESS] | By construction (N1, N2); proven on ≥ 1,000 frames per phone | M6 bit-equal DetectedBoard; MFPROBE ms per frame; M4 J/GB × bytes saved; E(S2) |
| C3 | Clock strips cut natively from the buffer into small Bitmaps (same bytes); drop the full-frame Bitmap entirely | Removes the last full-frame Bitmap that C2 would otherwise keep alive [CALC]; small energy | By construction; M6 compares strip bytes | M6 strip byte-equality; heap size |
| C4 | Idle capture detach + 1 Hz sampling when no board (K1) | Composition and vision drop to ~1 frame/s or less while no board is visible; size depends on idle share [TO MEASURE] | Outside games only; kept per phone only if M7 passes (D2), else 200 ms idle ticks | M7 pass/fail first; then M5 with a scenario that alternates 5 min idle / 5 min game |
| C5 | Clock-box crop for ML Kit (only the clock digits, not the full-width strip) | Clock OCR pixels ÷ ~7 [GUESS on box size ~350×120 px] | Changes ML Kit input → must give identical text on M6 (100 % of ≥ 10,000 reads per phone) | M6; MFPROBE ms per clock read |
| C6 (R2) | Smaller capture surface (e.g. 720 px wide) | Composition bytes ÷ 4 at 720 px (OnePlus 13: 18.25 → 4.6 MB; Xiaomi 17: 12.96 → 4.5 MB at 720 × 1567) [CALC]; vision reads unchanged in count | Changes every pixel → M6 must show identical DetectedBoard **and** identical clock text at that width; per phone, per theme | M6 at 540 / 720 / 960; E(S2) |
| C7 | Vision/OCR threads on Performance cores with ADPF power-efficiency hint (K2) | Energy per unit of vision work ÷ up to 4–10× vs prime at peak [CALC from S25]; less heat for the engine | Outputs identical; D1 | M5 per-core CPU time from `sched_switch`; skin temperature after 30 min |
| C8 | Per-chip profiles + live sensing (§4) | Enables C7 and K4 safely; protects nodes per second under heat | Only allowed knobs | M3 heat curve; M5 30-min runs: "searches shortened" % vs skin temperature |
| C9 (R7) | Buffered logging, no per-line `Log.i` | Syscalls per UCI line removed [TO MEASURE lines per move] | Logs only | simpleperf syscall counts; E(S3) − E(S2) |
| C10 (R5) | Highlight window sized to the board, `GONE` when empty | Fewer full-screen blends; may let HWC use overlay planes [S33] | R-ID3: pixels over the board unchanged | `dumpsys SurfaceFlinger` composition type; E(S2) |
| C11 (R8) | Engine placement per heat bucket (K4), starting from the existing `pin_slower_cores` switch [CR ChessEngine.kt:145-150] | Engine J/node ÷ 1.5–3 [GUESS, HARDWARE-PLAN.md] | G2 per phone per bucket | M3 J/node; G2 |
| C12 (R9) | Stockfish build tuning (clang vs gcc, `-mcpu=oryon-1`, on-device PGO) | nodes per second +0–10 % [GUESS] | G1 = 2,497,913 and G4 | M3 bench nps × 5 per variant |
| C13 (R15) | App-only capture experiment (job 5), whole-screen stays default | Fewer composed frames (no status bar, notifications or own overlays) [S17] | Changes frames → M6 | M5 A/B: virtual-display frames/s, E(S2) |
| C14 | Digit-template clock reader in shadow mode (logs disagreements with ML Kit, never used) | Would remove ML Kit from the clock path | Can't be proven identical where ML Kit itself misreads; only with the owner's yes after 0 disagreements on ≥ 10,000 reads | M6 disagreement count |

Not worth doing: GPU or NPU for vision (43k sparse reads per frame; wake costs exceed the work [GUESS]); Maia on the NPU (16-bit math [S14]); Sensing Hub micro NPUs (no public app API found [S1][S2]); NNAPI (deprecated [S24]).

### Reaching 100× on screen reading
- Identical by construction (C1, C2, C3, C4, C7, C9, C10): app CPU work for screen reading should drop by roughly 30–60× [GUESS from the 43–64× traffic and ~50× OCR-pixel ratios]. What remains: the 80 clock-strip OCR runs per game (≈ 1.6 % of today's OCR pixels [CALC]) and the full-resolution composition of every changed frame (J1).
- End-to-end gain = 1 / (c + k + (1 − c − k)/g), where c = composition share and k = clock-OCR share of today's screen-reading energy, g ≈ 50 [CALC form]. Example: c = 2 %, k = 1.5 % → ≈ 18×; c = 0.5 %, k = 0.5 % → ≈ 33× [CALC].
- 100× therefore needs C5 (clock box, k ÷ 7) **and** C6 (720 px, c ÷ 4) to pass M6, plus a small composition share in M5. My honest estimate: 15–40× at strict identity; 60–150× if C5 and C6 pass the replay test on both phones and M5 shows composition is done by HWC rather than the GPU [GUESS].

Work order: M0–M2 on both phones → P0 probe build → M5 baseline (B0) → C1 → C2 → C3 → C9 → C10 → M7, then C4 only on phones that pass → C7/C8 → C5, C6, C13 experiments → C11, C12 (engine, G2) → M5 again.

---

## 6. What rooting the OnePlus 13 (test phone) would add

Adds:
- Frequency control: write `scaling_min_freq`/`scaling_max_freq` per policy → true energy-versus-clock curves per core type, and the clock at which each job is cheapest. Without root M3 only compares core types at the shipped governor.
- System-wide counters: unrestricted `simpleperf stat -a` (cache misses, DRAM traffic per job) and kernel tracing beyond Perfetto's allowed set.
- GPU detail: Adreno (kgsl) busy and frequency nodes if shell can't read them today (M2 shows), to see whether composition runs on the GPU.
- Possibly vendor power-rail nodes in debugfs [GUESS; depends on the kernel build].
- Ability to switch off vendor boosts temporarily to see their energy cost [GUESS].

Costs and limits:
- Unlocking the bootloader wipes the phone [GUESS for current OnePlus policy; check before]. Play Integrity fails; banking and some game apps may stop working; OTA updates get harder.
- Numbers from a rooted, re-tuned phone are not what users' phones do. Use root only for curves and counters; keep shipped thresholds and profiles from unrooted runs (M2–M5), and keep the Xiaomi 17 unrooted as the control.
- Nothing in §5 needs root. Root improves how precisely each gain is explained, not whether it is reachable.

---

## 7. Digest for another AI (< 200 words)

Chess Reviewer reads the screen by composing a full-resolution mirror (18.25 MB OnePlus 13, 12.96 MB Xiaomi 17), copying it twice into Kotlin arrays (73–110 MB per frame), then reading only ~43k pixels. It also runs whole-screen ML Kit every 3 s and after every move. Identity rules: keep the 200 ms tick, newest-frame, two-tick confirm while a board is visible; clock strips come from the confirming frame and feed `go wtime/btime winc/binc`; pixels over the board unchanged; engine untouched unless G2 passes. Cheapest blocks: composition on HWC if available; vision native on one Performance core reading the gralloc buffer in place; ML Kit only for clock strips (same bytes) and rare result crops; engine on the core type with lowest J/node that keeps searches depth-capped; nothing on NPU/GPU. Top: C1 drop whole-screen OCR (~50× fewer OCR pixels), C2 zero-copy vision (43–64× less traffic), C3 native strip crops. Expect 15–40× at strict identity; 100× needs clock-box crops and 720-px capture to pass replay identity. Measure first: M2 meters, M5 scenarios, M6 replay. Owner: earlier detection accepted; 1 s idle checks only where M7 game-start test passes, else 200 ms. Profiles keyed by SOC_MODEL.

---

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
- S13 QAIRT/QNN overview, supported SoCs: https://qairt-2-44-docs.pages.dev/QNN/general/overview
- S14 Qualcomm AI Engine Direct, HTP numerics: https://docs.qualcomm.com/bundle/publicresource/80-63442-10/topics/support.md
- S15 Arm Learning Path, KleidiAI in ORT MLAS (SME2): https://learn.arm.com/learning-paths/mobile-graphics-and-gaming/performance_onnxruntime_kleidiai_sme2/kleidiai_integration/
- S17 Android Developers, Media projection (token once per session, app sharing, scaling, lock stop): https://developer.android.com/media/grow/media-projection
- S18 Android Developers, ADPF Performance Hint API: https://developer.android.com/games/optimize/adpf/performance-hint-api ; NDK APerformanceHint: https://developer.android.com/ndk/reference/group/a-performance-hint
- S19 Chips and Cheese, Hot Chips 2024 Oryon: https://chipsandcheese.com/p/hot-chips-2024-qualcomms-oryon-core
- S20 Android reference, PowerManager.OnThermalHeadroomChangedListener: https://developer.android.com/reference/android/os/PowerManager.OnThermalHeadroomChangedListener
- S21 Perfetto, Power data sources (battery counters, ODPM rails, configs): https://perfetto.dev/docs/data-sources/battery-counters
- S24 Android NDK, NNAPI migration guide: https://developer.android.com/ndk/guides/neuralnetworks/migration-guide
- S25 Geekerwan Benchmark, Phone CPU single-core efficiency curves (SPEC CPU 2026, interpolated, updated 2026-11-09): https://geekerwanbenchmark.com/cpu-single-core-efficiency-curve/
- S26 Wccftech (Digital Chat Station rumour), 8 Elite 12 MB L2 per cluster, 8 MB SLC: https://wccftech.com/snapdragon-8-gen-5-vs-snapdragon-8-elite-cache-size-will-result-in-performance-difference/amp/
- S27 GSMArena, OnePlus 13 review, performance page: https://m.gsmarena.com/oneplus_13-review-2777p4.php
- S28 Notebookcheck, OnePlus 13 performance verdict: https://www.notebookcheck.net/Snapdragon-8-Elite-with-a-performance-handicap-Verdict-on-the-OnePlus-13.934317.0.html
- S29 GSMArena, Xiaomi 17 review, performance page: https://m.gsmarena.com/xiaomi_17-review-2934p4.php
- S30 Don't kill my app, OnePlus: https://dontkillmyapp.com/oneplus
- S31 Preventing apps from being killed on Xiaomi devices: https://kdroidfilter.github.io/blog/2024/prevent-app-from-being-killed-xiaomi
- S32 AOSP, Power stats HAL: https://source.android.com/docs/core/power/power-stats-hal
- S33 AOSP, Implement Hardware Composer HAL / virtual displays: https://source.android.com/devices/graphics/implement-vdisplays.html
- S34 Android API diff 35→36, SystemHealthManager (CPU/GPU headroom): https://developer.android.com/sdk/api_diff/36/changes/android.os.health.SystemHealthManager
- CR: dipanwitabhattacharyya8-ctrl/chess-reviewer-moodfish @ main 6db70cd (Kotlin sources, app/build.gradle, AndroidManifest.xml).
- CODE: as listed in HARDWARE-PLAN.md (moodfish @ duet/v3.3-phone 5f9615d; Stockfish sf_19).
