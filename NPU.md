# NPU.md — Maia-3 23M Hexagon NPU & Adreno GPU Evaluation (OnePlus 13, `SM8750`)

Engine branch: `/home/amitava/projects/moodfish-v3/repo-v3.3`, local branch **`npu-maia`** (branched off `duet/v3.3-phone` `5f9615d`; **never pushed**, `duet/v3.3-phone` untouched).
App branch: `/home/amitava/projects/moodfish-v3/chess-guide`, local branch `moodfish`.
Device: OnePlus 13 (`CPH2649`, `ro.soc.model=SM8750`, Android 17 / SDK 37, Hexagon V79 NPU, Adreno 830-class GPU).

## 1. Verdict — Does the NPU Path Work?

**No — the Hexagon NPU (`QNN HTP`) path does NOT pass the accuracy gate and is slower than CPU.**
- On the 500-position gate across `UCI_Elo` `400, 1200, 1700, 2200, 3000`, Hexagon HTP (`qnn-htp-fp32` and `qnn-htp-fp16`) matched **498/500** top moves on the original graph and **497/500** on the no-`Einsum` graph (gate requires **500/500** and `max_diff <= 0.01`).
- **Why NPU failed:**
  1. **Forced 16-bit floating-point math:** Even with `enable_htp_fp16_precision="0"`, ORT-QNN compiles `maia3-23m` into a **`45–46 MB`** HTP context (vs `87–101 MB` FP32 on GPU) — i.e., FP16 weights and math (matching Qualcomm's QNN HTP documentation). Both `qnn-htp-fp32` and `qnn-htp-fp16` produced **identical** flips and diffs (`max_diff=0.008257` orig, `0.005877` no-`Einsum`), including exact FP16 rounding ties (`id=312`, `0.170191` vs `0.170191`; `id=343`, `0.318600` vs `0.318600`).
  2. **Slower than 1-thread CPU:** At batch size 1 with 23M parameters, HTP took **`102.7–102.96 ms`** median on the original graph and **`86.13–87.33 ms`** median on the no-`Einsum` graph (even with `strict=true` proving **100% of nodes ran on HTP with zero CPU fallback**), compared to **`36.4–39.5 ms`** median on 1-thread CPU (`2.4–2.6×` slower than CPU).
- **Fallback — Adreno GPU (`QNN GPU`, OpenCL, FP32) PASSED cleanly:**
  - After rewriting the 9 `Einsum` nodes (`8× bhi,oi->bho`, `1× bid,bjd->bij`) to standard `Transpose` + `MatMul` (`maia3-23m-noeinsum.graph`), `qnn-gpu` hit **`500/500` top move match** and **`max_prob_diff = 0.000009` (`9e-06`)** vs untouched stock ORT 1.32.0 CPU — **1,000× tighter** than the `0.01` gate — at **`9.58 ms` median** (`4.1×` faster than CPU, `9.1×` faster than HTP).

---

## 2. Baseline Runtime & Downloaded Libraries

- **Current v3.3 CPU sidecar** (`android/maia/native/sidecar.cpp`): ONNX Runtime `1.32.0` C/C++ API (`dlopen`), **float32** (weight-free embedded graph + `libmaia3_23m.so` weights via `AddExternalInitializers`), **1 intra-op / 1 inter-op thread**, `ORT_SEQUENTIAL`, `DisableCpuMemArena`, `DisableMemPattern`, `allow_spinning=0`.
- **Maven Central downloads** (zero sign-in, total **`72.5 MB`** in `verification/qnn_libs/`, well under the 1 GB limit):
  - `com.microsoft.onnxruntime:onnxruntime-android-qnn:1.29.0` — **`9,419,194` bytes** (`9.4 MB`)
  - `com.qualcomm.qti:qnn-runtime:2.42.0` — **`63,074,692` bytes** (`63.1 MB`)
- **App APK bundling (GPU path only):** Added only `libonnxruntime_qnn.so` (`24.0 MB`), `libQnnGpu.so` (`6.4 MB`), `libQnnSystem.so` (`2.7 MB`), `libmaia_qnn_jni.so` (`1.9 MB`), `libmaia_sidecar.so` shim (`7.3 KB`), preserved untouched `libmaia_sidecar_cpu.so` (`1.3 MB`), and `assets/maia3-23m-noeinsum.graph` (`361 KB`). Omitted `libQnnHtpPrepare.so` (`83.7 MB`) and HTP skeleton blobs. All added/updated `.so` files are `0x4000` (16 KB) aligned. APK grew from `214.64 MiB` to **`291.5 MiB`** (`305,698,151` bytes).
- **Android namespace discovery:** Running QNN as a standalone executable via `ProcessBuilder`/`run-as` fails (`QNN_DEVICE_ERROR_INVALID_CONFIG` for HTP, `QNN_COMMON_ERROR_PLATFORM_NOT_SUPPORTED` for GPU) because vendor `libcdsprpc.so` and `libOpenCL.so` are blocked outside `<uses-native-library>`. Hosting ORT-QNN inside the app process via JNI (`MaiaQnnServer.kt` + `<uses-native-library android:name="libOpenCL.so" android:required="false" />`) solves this cleanly with **zero `INTERNET` permission** (local `AF_UNIX` stream socket at `filesDir/moodfish_home/maia_qnn.sock`, `chmod 0600`). First-run context compiles on-device (`maia_gpu_ctx.onnx`, `101 MB`, `1503 ms`; subsequent cached loads take **`340–418 ms`**).

---

## 3. 500-Position Accuracy Gate & Speed (`verification/npu_positions.json`)

Positions: 500 total (`100` each at `UCI_Elo` `400, 1200, 1700, 2200, 3000`; `250` from `levels_pre/post.pgn`, `243` generated, `7` curated tactical/EP/castling/promo).

| Backend / Graph | Context | Load (cached) | ms med / mean / p95 | Top match | Max prob diff | > 0.01 | Gate |
|---|---|---:|---:|---:|---:|---:|---|
| Stock CPU (`libmaia_sidecar.so`, ORT 1.32.0) | — | 570 ms | *(reference)* | 500/500 | `0.0` | 0 | REF |
| JNI CPU (ORT 1.29.0, orig graph) | — | 249 ms | `39.50 / 37.81 / 39.64` | 500/500 vs 1.32 | `0.0` | 0 | PASS |
| JNI CPU (ORT 1.29.0, no-`Einsum`) | — | 256 ms | `36.40 / 34.69 / 36.49` | — | — | — | REF |
| `qnn-htp-fp32` (orig graph) | 46 MB | 312 ms | `102.96 / 101.87 / 104.16` | **498/500** | `0.008257` | 0 | **FAIL** |
| `qnn-htp-fp16` (orig graph) | 46 MB | 296 ms | `102.70 / 101.25 / 103.82` | **498/500** | `0.008257` | 0 | **FAIL** |
| `qnn-gpu` (orig graph) | 87 MB | 292 ms | `44.80 / 39.99 / 46.08` | **500/500** vs 1.32 | `8e-06` | 0 | PASS |
| `qnn-htp-fp32` (no-`Einsum`, strict=OK) | 45 MB | 280 ms | `87.33 / 87.37 / 87.95` | **497/500** | `0.005877` | 0 | **FAIL** |
| `qnn-htp-fp16` (no-`Einsum`) | 45 MB | 280 ms | `86.13 / 86.15 / 86.72` | **497/500** | `0.005877` | 0 | **FAIL** |
| **`qnn-gpu` (no-`Einsum`)** | **101 MB** | **336 ms** | **`9.58 / 9.56 / 10.76`** | **500/500** vs 1.32 | **`9e-06`** | **0** | **PASS** |

- `qnn-htp-fp32` (no-`Einsum`) passed `strict=true` (zero CPU fallback, `89.31 ms` 1-pos check).
- `qnn-gpu` (no-`Einsum`) offloaded every node except the two tiny Elo input-clamp `Clip` nodes (`/Clip`, `/Clip_1`, `ReluMinMax` error `3110`).
- HTP mismatches (no-`Einsum`): `id=69` (Elo 3000, `d4e6` vs `e1g1`), `id=312` (Elo 1700, `d1c2` vs `c3b5`, exact FP16 tie `0.170191`), `id=343` (Elo 2200, `b7b6` vs `d8c7`, exact FP16 tie `0.318600`).
- Default `"AI chip"` OFF path verified: `libmaia_sidecar.so` shim immediately `execv`s untouched `libmaia_sidecar_cpu.so` (`torch: "none (native, onnxruntime 1.32.0)"`, `load_ms=756`).

---

## 4. `levels_game.py` Timing with `AI chip` ON (`verification/levels_gpu.json`)

| Level | CPU post (`levels_post.json`) | GPU (`levels_gpu.json`) |
|---|---|---|
| `UCI_Elo 400` | OK, med 393 ms, max 2104 ms, late 0 | OK, med **234 ms**, max 2347 ms, late 0 |
| `UCI_Elo 800` | OK, med 343 ms, max 2103 ms, late 0 | OK, med **281 ms**, max 2369 ms, late 0 |
| `UCI_Elo 1200` | OK, med 297 ms, max 2324 ms, late 0 | OK, med 321 ms, max 2374 ms, late 0 |
| `UCI_Elo 1600` | OK, med 329 ms, max 2325 ms, late 0 | OK, med 338 ms, max 2346 ms, late 0 |
| `UCI_Elo 2000` | OK, med 353 ms, max 1793 ms, late 0 | OK, med **284 ms**, max 2316 ms, late 0 |
| `UCI_Elo 2400` | OK, med 344 ms, max 959 ms, late 0 | OK, med 362 ms, max 935 ms, late 0 |
| `UCI_Elo 2800` | OK, med 297 ms, max 1903 ms, late 0 | OK, med 317 ms, max 1806 ms, late 0 |
| `UCI_Elo 3000` | OK, med 356 ms, max 1823 ms, late 0 | OK, med 409 ms, max 1399 ms, late 0 |
| `engine mode` | OK, med 2553 ms, max 2556 ms, late 0 | **FAILED**, med 2573 ms, max **2619 ms**, **late 1** (`ply 37`) |

All 8 human levels (which call Maia) passed with `0 late` and lower medians at 400/800/2000. `engine mode` (which does not use Maia) hit `1 late` (`+19 ms` over `2600 ms`, likely wireless-adb jitter or `MainActivity` staying open hosting `MaiaQnnServer`).

---

## 5. 30-Minute Unplugged Heat & Battery Comparison (Level 6 / 1500, `Mode=Persistent`, `5+5`)

| Metric | CPU Unpinned (`heat_unpinned.json`) | CPU Pinned `3f` (`heat_pinned.json`) | Adreno GPU (`heat_gpu.json`) |
|---|---|---|---|
| Start → End battery temp | `25.8 → 28.4 °C` (**`+2.6 °C`**) | `25.9 → 28.1 °C` (**`+2.2 °C`**) | `25.9 → 28.3 °C` (**`+2.4 °C`**) |
| Max battery temp | `28.4 °C` | `28.2 °C` | `28.3 °C` |
| Battery level (drain) | `83% → 79%` (**`−4%`**) | `75% → 71%` (**`−4%`**) | `62% → 58%` (**`−4%`**) |
| Skin temp (HAL) | *(cached bug: 35.354 °C)* | `26.913 → 30.86 °C` | `27.288 → 31.184 °C` |
| CPU max temp (avg / peak) | `33.91 / 40.1 °C` | `33.94 / 39.0 °C` | `33.80 / 41.8 °C` |
| Max thermal status | `0` | `0` | `0` |
| Moves / med / avg / max | `213 / 6374 / 6228.4 / 11279 ms` | `209 / 6495 / 6378.1 / 10925 ms` | `209 / 6844 / 6406.7 / 13161 ms` |

---

## 6. Files Changed

- **`repo-v3.3` (branch `npu-maia`, local only):**
  - `android/maia/native/sidecar.cpp` — optional QNN execution provider (`qnn-htp-fp32`, `qnn-htp-fp16`, `qnn-gpu`), context caching, custom graph override, JNI batch runner + `MaiaQnnServer` `AF_UNIX` JNI server.
  - `android/maia/native/maia_shim.c` — 7.3 KB transparent `AF_UNIX` relay / `execv(libmaia_sidecar_cpu.so)` fallback shim.
  - `android/maia/native/CMakeLists.txt` — `npubench_jni` and `maia_shim` Android targets.
  - `android/maia/model/maia3-23m-noeinsum.graph` — 9 `Einsum` ops rewritten to `Transpose` + `MatMul`.
- **`chess-guide` (branch `moodfish`):**
  - Added `MaiaQnnServer.kt`, `assets/maia3-23m-noeinsum.graph`, and (untracked binaries) `libmaia_qnn_jni.so`, `libonnxruntime_qnn.so`, `libQnnGpu.so`, `libQnnSystem.so`, `libmaia_sidecar_cpu.so`, `libmaia_sidecar.so` (shim).
  - Updated `AndroidManifest.xml` (`<uses-native-library libOpenCL.so / libcdsprpc.so required=false>`), `PreferencesManager.kt`, `activity_main.xml` (`"AI chip"` switch, default OFF, `textOn=""`/`textOff=""`/`showText="false"`), `MainActivity.kt`, `ChessEngine.kt`.
- **Verification scripts/results (local):** `verification/make_npu_positions.py`, `rewrite_noeinsum.py`, `run_jni_qnn.py`, `run_levels_gpu.py`, `npu_jni_500.json`, `npu_noeinsum_500.json`, `npu_noeinsum_strict1.json`, `levels_gpu.json`, `heat_gpu.json`.

---

## 7. Recommendation

**Keep `"AI chip"` OFF by default.** The Hexagon NPU path fails accuracy (`497/500`, FP16) and is slower than CPU (`86–103 ms` vs `36–39 ms`), so do not use it. The Adreno GPU path (`qnn-gpu`, FP32, no-`Einsum`) is genuinely impressive in isolation (**`9.58 ms`**, **`4.1×` faster**, **`500/500`**, **`max_diff=9e-06`**), so keeping it available behind an opt-in switch is fun and clean — however, in real timed games Stockfish and human think waits dominate, battery drain is identical (**`4%` / 30 min**), battery rise is essentially identical (**`+2.4 °C`** vs `+2.6 °C` unpinned / `+2.2 °C` pinned), APK size increases by `+77 MiB`, and `engine mode` logged 1 marginal late move (`2619 ms`). Note also that future energy work should use the battery **charge counter** (not `%`) with alternating runs and an overlay-off control.
