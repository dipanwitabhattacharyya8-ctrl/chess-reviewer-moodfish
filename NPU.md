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

---

## 8. Job 5c Update — Maia-3 79M + Hexagon V79 Breakthrough (OnePlus 13, `SM8750`)

Updated: 2026-12-21. **OnePlus 13 (`SM8750`, Hexagon V79) only** — Xiaomi 17 (`SM8850`, Hexagon V81) deferred to next session.
Engine branch: `/home/amitava/projects/moodfish-v3/repo-v3.3`, local branch **`npu-maia`** (never pushed; `duet/v3.3-phone` untouched).

### Accepted NPU Tie Rule (2026-12-21)
- NPU may pick a different top move **only** when CPU Maia's top two moves are within **1% probability** (`cpu_p1 - cpu_p2 <= 0.01`); otherwise top moves must match.
- `max_prob_diff` across every legal move on every position must stay **`<= 0.01`**.

### Graph Breakthrough (Root Cause of 86–181 ms HTP Latency & FP16 Error)
Detailed Hexagon V79 profiling (`qnn_det_23m.csv`, `189.8M` cycles total) revealed:
1. **89.1% of all HTP cycles (`169.2M / 189.8M`, ~76 ms)** were 8 unnecessary 5D `Transpose_2` nodes (`perm=[3,1,2,0,4]`) in `mha` QKV splitting, while all `MatMul`s combined took only **1.5% (`~1.2 ms`)**. Replacing each `Reshape_2 + Unsqueeze_2 + Transpose_2 + Squeeze + Gather(0/1/2)` block with a single `Split(axis=2, split=[D, D, D])` (**`maia3-{23,79}m-split.graph`**) dropped total cycles **9.7×** (`189.8M → 19.7M`) and wall-clock latency **14.9–15.1×** (`87.4 → 5.85 ms` on 23M, `181.0 → 12.0 ms` on 79M) with **`strict=true` (zero CPU fallback)**.
2. **Remaining cycles on `23m-split` (`19.7M`):** `Div` (FFN GELU `Div_6`, `46.0%`), `Pow` (RMSNorm `x²`, `15.3%`), `MatMul`+fusion (`11.0%`). Rewriting `Div(x, sqrt(2))` to `Mul` broke ORT's `GeluFusion` (exposing unsupported `Erf`), so GELU was left intact. Rewriting **only** `Pow(x, 2) -> Mul(x, x)` (**`maia3-{23,79}m-split-nopow.graph`**) eliminated lossy FP16 `exp(2*log|x|)` math inside RMSNorm, both speeding up HTP and cutting 79M `max_prob_diff` from **`0.014643 → 0.008189`** (and 23M `0.005877 → 0.005349`)!
3. **`qnn-htp-bf16`:** Failed `strict=true` on `SM8750` V79 (without `strict=true` it silently fell back to CPU!).
4. **`qnn-htp-fp32`:** Still forced to FP16 on `SM8750` (identical `157,238,052 B` context and identical `0.014643` diff to `qnn-htp-fp16` on `79m-split`).
5. **QNN HTP tuning knobs:** `rpc_control_latency=100;qnn_context_priority=high` kept `burst` at the floor (`5.85 ms` 23M split / `11.99 ms` 79M split); `sustained_high_performance` (`6.16 ms` 23M) and `balanced` (`6.62 ms` 23M / `13.71 ms` 79M) were slightly slower. `vtcm_mb=4/8`, `extended_udma=1`, `enable_htp_shared_memory_allocator=1`, and `enable_htp_spill_fill_buffer=1` produced no measurable gain over `split` defaults. Note: `adb shell` splits unquoted `;` in intent extras; quoted strings fix this.

### Weights & Graph Derivation (No PyTorch Needed)
- Downloaded `UofTCSSLab/Maia3-79M/maia3-79m.pt` (`315,651,851 B` / `301.03 MiB`, SHA-256 `3fc6181d5db789b45a15305732148757ae74efa3e0028e81ba335b462dac45c2`, local `downloads/`).
- Derived `maia3-79m.graph` directly from `maia3-23m.graph` via `verification/make_79m_graph.py` using official `CSSLab/maia3` `model_registry.py` dimensions (`dim_vit`/`head_hid_dim` `512→1024`, `num_heads` `16→32`, `sm3`/`ln2` `2048→4096`; `head_dim=32` unchanged). Verified **`154/154` initializers, `0` missing, `0` shape mismatches** against `maia3-79m.pt` (`76,794,368` move-head params).

### 500-Position Results — OnePlus 13 (`SM8750`, Hexagon V79, Adreno 830) [`MEAS`]

**Maia-3 23M (`verification/bench_23m_500_split.json`, `bench_23m_nopow.json`):**

| Backend / Graph | Load (cached) | ms med / p95 | PSS (RSS) | Ctx cache | Exact | Ties / Non-tie | Max diff | Gate |
|---|---:|---:|---:|---:|---:|---:|---:|---|
| CPU `1t` (`orig`) | 246 ms | `39.55 / 49.48` *(49.31 warm)* | 254 MB (361 MB) | — | 500/500 | 0 / 0 | `0.0` | REF |
| CPU `1t` (`split`) | 248 ms | `36.27 / 36.34` | 178 MB (284 MB) | — | 500/500 | 0 / 0 | `1e-06` | PASS |
| CPU `2t` (`noeinsum`) | 254 ms | `20.40 / 46.37` | 181 MB (288 MB) | — | 500/500 | 0 / 0 | `1e-06` | PASS |
| CPU `4t` (`noeinsum`) | 248 ms | `24.71 / 25.79` | 185 MB (292 MB) | — | 500/500 | 0 / 0 | `1e-06` | PASS |
| `qnn-gpu` (`noeinsum`) | 334 ms | `9.60 / 10.43` | 222 MB (329 MB) | 101.4 MiB | **500/500** | 0 / 0 | **`9e-06`** | **STRICT PASS** |
| `qnn-htp-fp16` (`split`, `strict`) | 203 ms | `5.85 / 5.88` | 127 MB (234 MB) | 44.5 MiB | 497/500 | 3 / 0 | `0.005877` | **PASS (`tie_rule`)** |
| **`qnn-htp-fp16` (`split-nopow`, `strict`)** | **202 ms** | **`5.52 / 5.55`** | **128 MB (229 MB)** | **44.5 MiB** | **499/500** | **1 / 0** | **`0.005349`** | **PASS (`tie_rule`)** |

**Maia-3 79M (`verification/bench_79m_500.json`, `bench_79m_nopow.json`):**

| Backend / Graph | Load (compile / cached) | ms med / p95 | Cached PSS (RSS) | Ctx cache | Exact | Ties / Non-tie | Max diff | Gate |
|---|---:|---:|---:|---:|---:|---:|---:|---|
| CPU `1t` (`orig`) | 620 ms | `135.43 / 321.31` *(169.88 warm)* | 457 MB (563 MB) | — | 500/500 | 0 / 0 | `0.0` | REF |
| CPU `1t` (`split`) | 614 ms | `131.34 / 132.36` | 425 MB (532 MB) | — | 500/500 | 0 / 0 | `0.0` | PASS |
| CPU `2t` (`noeinsum`) | 608 ms | `160.92 / 163.71` | 439 MB (545 MB) | — | 500/500 | 0 / 0 | `0.0` | PASS |
| CPU `4t` (`noeinsum`) | 591 ms | `80.68 / 82.67` | 433 MB (540 MB) | — | 500/500 | 0 / 0 | `0.0` | PASS |
| **`qnn-gpu` (`noeinsum`)** | 5324 / **716 ms** | **`18.77 / 20.11`** | 428 MB (531 MB) | 309.4 MiB | **500/500** | **0 / 0** | **`1.5e-05`** | **STRICT PASS** |
| `qnn-htp-fp16` (`noeinsum`, `strict`) | 9094 ms | `180.96 / 182.17` | 1050 MB *(compile)* | 150.0 MiB | 496/500 | 4 / 0 | `0.014643` | **FAIL** |
| `qnn-htp-fp16` (`split`, `strict`) | 10463 / 382 ms | `11.99 / 12.16` | 234 MB (337 MB) | 150.0 MiB | 496/500 | 4 / 0 | `0.014643` | **FAIL** (`id=209`) |
| `qnn-htp-fp32` (`split`, `strict`) | 10000 ms | `12.12 / 12.26` | 1050 MB *(compile)* | 150.0 MiB | 496/500 | 4 / 0 | `0.014643` | **FAIL** (forced FP16) |
| **`qnn-htp-fp16` (`split-nopow`, `strict`)** | 8858 / **398 ms** | **`11.67–11.86 / 11.91–12.04`** | **233 MB (334 MB)** | **150.0 MiB** | **498/500** | **2 / 0** | **`0.008189`** | **PASS (`tie_rule`)** |

- Tie flips on `79m` `split-nopow`: `id=395` (Elo 400, gap `0.000021`), `id=476` (Elo 1200, gap `0.000192`). Max diff: `id=209` (Elo 3000, `d8c7`, `0.640921` vs `0.655564`, diff `0.008189` — **18% margin below `0.01`**).
- Note `qnn-gpu` peak HWM during first-run 79M compile: `2.73 GB` (`1.73 GB` cached); `qnn-htp-fp16` peak HWM during compile: `2.08 GB` (`795 MB` cached).

### `levels_game.py` with Maia-3 79M (OnePlus 13, wireless adb) [`MEAS`]

| Level | `79M CPU 1t` (med / max) | `79M qnn-gpu` (med / max) | `79M qnn-htp-fp16 split-nopow` (med / max) |
|---|---:|---:|---:|
| `UCI_Elo 400` | `812 / 2349 ms` (0 late) | `394 / 2341 ms` (0 late) | `587 / 2341 ms` (0 late) |
| `UCI_Elo 800` | `826 / 2059 ms` (0 late) | `503 / 2342 ms` (0 late) | `549 / 2338 ms` (0 late) |
| `UCI_Elo 1200` | `990 / 2349 ms` (0 late) | `532 / 1827 ms` (0 late) | `662 / 2343 ms` (0 late) |
| `UCI_Elo 1600` | `952 / 2250 ms` (0 late) | `591 / 2255 ms` (0 late) | `372 / 2213 ms` (0 late) |
| `UCI_Elo 2000` | `786 / 2344 ms` (0 late) | `546 / 1918 ms` (0 late) | `515 / 2341 ms` (0 late) |
| `UCI_Elo 2400` | `735 / 2355 ms` (0 late) | `480 / 1815 ms` (0 late) | `424 / 2343 ms` (0 late) |
| `UCI_Elo 2800` | `799 / 2345 ms` (0 late) | `514 / 1708 ms` (0 late) | `478 / 2362 ms` (0 late) |
| `UCI_Elo 3000` | `754 / 2259 ms` (0 late) | `571 / 2350 ms` (0 late) | `357 / 2179 ms` (0 late) |
| `engine mode` *(no Maia)* | `2573 / 2627 ms` (`2 late`) | `2573 / 2641 ms` (`2 late`) | `2573 / 2617 ms` (`2 late`) |

All 8 human levels (`400..3000`) passed **`0 late`** on all 3 backends; GPU and HTP roughly halved per-move median latency vs 1t CPU (`357–662 ms` vs `735–990 ms`). `engine mode` hit the identical `2573 ms` median (`2 late`, `+7..41 ms` over `2600 ms`) across all 3 runs — matching Job 4 `levels_gpu.json` (`2573 ms`, vs Xiaomi USB `2556 ms`), indicating wireless-adb RTT jitter.

### Unplugged Charge-Counter Energy (`bench_energy_cc.py`, OnePlus 13) [`MEAS` — **INVALID per-cell**]
- `/sys/class/power_supply/battery/*` is `Permission denied` on non-root OxygenOS; `dumpsys battery` `Charge counter` updates in coarse delayed bursts (~30–60 s).
- Across the 2-round alternating `35 s`-per-cell run (`618 s` total, `30% → 25%`, `1,448,000 → 1,224,000 uAh`), **total session draw was `224 mAh` (~`3.06 kJ`, `~4.95 W` avg)**, **but individual `35 s` cells aliased badly** (`r1_idle_control = 6.25 W` while `r2_idle_control = 0.00 W` and `r2_79m_gpu = 0.00 W`). **Do not use those aliased per-cell numbers.** Fix for next run (Job 6): read `BatteryManager.BATTERY_PROPERTY_CURRENT_NOW` / `CHARGE_COUNTER` in-app or run `>= 3–5 min` per cell on a charged battery.

### APK Size Cost (Keeping Both 23M Fallback & 79M) [`MEAS` / `CALC`]
- Current `v1.0.0` APK (`23M` + `qnn-gpu`): **`227.71 MiB`** (`238,775,027 B`; `libmaia3_23m.so` = `87.55 MiB` raw / `81.38 MiB` zip).
- Adding `maia3-79m` (`301.03 MiB` raw / `279.37 MiB` deflate-6 zip):
  - **Keep both `23M` + `79M` (GPU only):** **`~507 MiB` APK** (`+301.0 MiB` extracted on disk).
  - **Drop `23M` later (79M only, GPU only):** **`~426 MiB` APK** (saves `81.38 MiB` APK / `87.55 MiB` extracted).
- Adding Hexagon HTP (`libQnnHtp.so`, `libQnnHtpPrepare.so`, `V79` + `V81` stubs/skels; note ARM64 libs are `0x4000`, DSP `Skel` blobs are `0x1000` FastRPC): **`+45.03 MiB` zip entries (`+115.36 MiB` raw)** → **`~552 MiB` zip entries** with both models, or **`~471 MiB`** with `79M` only. (Note: AGP incremental `app-debug.apk` on disk was `304.61 MiB` vs `272.62 MiB` actual zip entries due to incremental zip holes.)
- Plus on-device QNN context cache in `filesDir`: `150.0 MiB` (79M HTP FP16) or `309.4 MiB` (79M GPU FP32).

### Remaining for Job 5c
- **Done (see §9 below).**

## 9. Xiaomi 17 (`25113PN0EI`, `SM8850`, Hexagon V81) Results & `v1.1.0` Decision (`MEAS`)

### Maia-3 23M (500 positions, `bench_xi_23m_500.json`)
| Backend | Compile / Cached Load | Median / p95 (ms) | PSS / RSS | Ctx Cache | Exact / 500 | Ties / Non-tie | `max_diff` | Gate |
|---|---:|---:|---:|---:|---:|---:|---:|---|
| CPU `1t` (`orig`) | 252 ms | `13.42 / 14.69` | 182 MB / 313 MB | — | 500/500 | 0 / 0 | `0.0` | REF |
| CPU `2t` (`noeinsum`) | 214 ms | `8.21 / 9.14` | 175 MB / 305 MB | — | 500/500 | 0 / 0 | `0.0` | STRICT PASS |
| CPU `4t` (`noeinsum`) | 217 ms | `9.15 / 10.35` | 175 MB / 305 MB | — | 500/500 | 0 / 0 | `0.0` | STRICT PASS |
| `qnn-gpu` (`noeinsum`) | 3015 / 275 ms | `9.86 / 11.83` | 114 MB / 245 MB | 101.4 MiB | 500/500 | 0 / 0 | `8e-06` | STRICT PASS |
| `qnn-htp-fp16` (`split-nopow`, `strict`) | 2339 / 190 ms | `5.47 / 5.50` | 83.5 MB / 214 MB | 44.6 MiB | 499/500 | 1 / 0 | `0.005349` | **PASS (`tie_rule`)** |
| `qnn-htp-fp32` (`split-nopow`, `strict`) | 2190 ms | `5.49 / 5.51` | 147 MB / 278 MB | 44.6 MiB | 499/500 | 1 / 0 | `0.005349` | PASS (V81 still forces FP16) |
| `qnn-htp-bf16` (`split-nopow`, `strict`) | FAIL | — | — | — | — | — | — | Unsupported (CPU EP fallback disabled) |

### Maia-3 79M (500 positions, `bench_xi_79m_500.json`)
| Backend | Compile / Cached Load | Median / p95 (ms) | PSS / RSS | Ctx Cache | Exact / 500 | Ties / Non-tie | `max_diff` | Gate |
|---|---:|---:|---:|---:|---:|---:|---:|---|
| CPU `1t` (`orig`) | 507 ms | `29.69 / 47.80` | 392 MB / 523 MB | — | 500/500 | 0 / 0 | `0.0` | REF |
| CPU `2t` (`noeinsum`) | 474 ms | `38.54 / 39.11` | 385 MB / 516 MB | — | 500/500 | 0 / 0 | `0.0` | STRICT PASS |
| CPU `4t` (`noeinsum`) | 462 ms | `36.92 / 37.41` | 385 MB / 516 MB | — | 500/500 | 0 / 0 | `0.0` | STRICT PASS |
| `qnn-gpu` (`noeinsum`) | 6530 / 601 ms | `18.86 / 21.55` | 113 MB / 241 MB | 309.4 MiB | 500/500 | 0 / 0 | `9e-06` | STRICT PASS |
| `qnn-htp-fp16` (`split`, `strict`) | 9382 ms | `13.50 / 13.55` | 151 MB / 280 MB | 150.2 MiB | 496/500 | 4 / 0 | `0.012382` | FAIL (`id=209`) |
| `qnn-htp-fp16` (`split-nopow`, `strict`) | 10772 / 367 ms | `13.07 / 13.14` | 82.3 MB / 211 MB | 150.2 MiB | 498/500 | 2 / 0 | `0.008188` | **PASS (`tie_rule`)** |
| **`qnn-htp-fp16` (`split-nopow`, tuned `burst`+`rpc100`+`vtcm=8`)** | 261 ms | **`12.52 / 12.65`** | **82.7 MB / 212 MB** | **150.2 MiB** | **498/500** | **2 / 0** | **`0.008188`** | **PASS (`tie_rule`)** |
| `qnn-htp-fp16` (`split-nopow`, `sustained`) | 255 ms | `13.17 / 13.40` | 82.6 MB / 212 MB | 150.2 MiB | 498/500 | 2 / 0 | `0.008188` | PASS (`tie_rule`) |
| `qnn-htp-fp16` (`split-nopow`, `balanced`) | 261 ms | `15.46 / 15.85` | 82.7 MB / 212 MB | 150.2 MiB | 498/500 | 2 / 0 | `0.008188` | PASS (`tie_rule`) |
| `qnn-htp-fp32` (`split-nopow`, `strict`) | 9798 ms | `13.36 / 13.42` | 158 MB / 287 MB | 150.2 MiB | 498/500 | 2 / 0 | `0.008188` | PASS (V81 still forces FP16) |
| `qnn-htp-bf16` (`split-nopow`, `strict`) | FAIL | — | — | — | — | — | — | Unsupported (CPU EP fallback disabled) |

- Tie flips on Xiaomi `79M` `split-nopow` (identical positions to OnePlus 13): `id=395` (Elo 400, `b1c3` `0.155425` vs `h4f5` `0.155916`, gap `0.000023`), `id=476` (Elo 1200, `g5h4` `0.188412` vs `b6d4` `0.187924`, gap `0.000193`). Max diff: `id=209` (Elo 3000, `d8c7`, `0.640922` vs `0.649110`, diff `0.008188`).
- **`levels_game.py` on Xiaomi 17 `v1.1.0` (`MEAS`, USB):**
  - Bundled `79M HTP` (`levels_xi_79m_htp.json`): **`9/9 ALL OK, 0 late`** (`360/360` plies; human med `159–424 ms`, max `2325 ms`; `engine mode` med `2556 ms`, max `2563 ms`).
  - Shipped `79M CPU` fallback (`levels_xi_79m_cpu_fallback.json`): **`9/9 ALL OK, 0 late`** (`360/360` plies; human med `224–466 ms`, max `2087 ms`; `engine mode` med `2555 ms`, max `2564 ms`).
- **OnePlus 13 USB `engine mode` 3× (`levels_engine_usb_3x.json`):** **`3/3 ALL OK, 0 late`** (`120/120` plies; `med=2555 ms`, `max=2558–2560 ms`), confirming earlier `2573 ms / 2 late` runs were wireless-adb RTT jitter.
- **Shipped decision (`v1.1.0`, `versionCode 4`, per autonomous owner gate):** **Maia-3 79M on Hexagon NPU (`qnn-htp-fp16`, `split-nopow`, `rpc_control_latency=100;qnn_context_priority=high;htp_performance_mode=burst`), AI chip ON by default, 79M on CPU as fallback**; dropped `23M` weights (31-byte placeholder `libmaia3_23m.so` + size-based redirect in `maia_shim.c` because `moodfish_engine.py:251` checks `exists(libmaia3_23m.so)` before spawning the sidecar) and dropped `libQnnGpu.so` / `maia3-23m-noeinsum.graph` (`469.48 MiB` APK).
- **Both phones verified `20/20 PASS`** on `run_check_suite.py`: Xiaomi 17 USB (`check_suite_xi_v110_r2.json`, `A3 50/50 med=2.31 s`) and OnePlus 13 Wi-Fi (`check_suite_oneplus_v110_final.json`, `A3 50/50 med=2.70 s`).
