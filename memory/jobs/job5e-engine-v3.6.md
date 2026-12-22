# Job 5e — Moodfish engine v3.6 in the app as 1.3.0 (Complete — `v1.3.0` Shipped)

- **Goal:** Ship Moodfish engine **v3.6** (`duet/v3.6`, thinking-time Maia `UofTCSSLab/Maia3-23M-ponder`) in `com.chess.overlay` as version **1.3.0** (`versionCode 6`), keeping `1.2.0`'s `maia3-79m` Hexagon NPU (`split-nopow`, default ON), Board Delay (`2300 ms`), deferred `readyok`, and offline permissions. Battery runs deferred to `1.4`.
- **Status:** **Complete (2026-12-23).** Shipped `maia3-23m-ponder` on **CPU `1t` FP32** (Hexagon HTP FP16 failed the 500-pos gate on Xiaomi 17) and `maia3-79m` on Hexagon NPU (`split-nopow`). Both phones verified, restored, and installed with `v1.3.0` (`versionCode 6`, SHA-256 `36e1f8729b3bbfbd131427d45cede620a548e27608448101a26cc2017bc4d2c4`).

## Engine & App Changes
- **`repo-v3.3` local branch `v3.6-ponder`** (off `npu-maia` `a6d16cb`; `duet/v3.3-phone` untouched; never pushed):
  - `7dc02a8`: merged `origin/duet/v3.6` cleanly (zero conflicts).
  - `d3e6fcb`: embedded `maia3-23m-ponder.graph` in `libmaia_sidecar_cpu.so` (`graphs.S.in`), added `maia_ponder_shim` -> `libmaia_ponder.so` (`CMakeLists.txt`, `maia_shim.c`), added `maia3-23m-ponder` (`TOKEN_DIM_PONDER=100`, `PONDER_CLASSES=30`, `ponder_logits()`, thread-local buffers) + 2-slot `QnnSrvSlot` JNI server (`sidecar.cpp`).
- **Weights & packaging (`531,377,087` B / `506.76 MiB` APK, `INTERNET=False`, `ACCESS_NETWORK_STATE=False`, `VIBRATE=False`):**
  - `libmaia3_23m_ponder.so`: `108,644,919` B raw / `38,901,631` B compressed, SHA-256 `0ac9fb74256f9be7d74808404364b90130c4d193f999c45b01e9b5ef64281bd1`.
  - `libmfpy_engine.so`: rebuilt with Python 3.13 (`1,771,331` B, `mf=20, chess=9, presets=7, lic=6`, `[tempo.ponder] enabled=True`).
  - Stripped 16 KB-aligned arm64 libs: `libmaia_sidecar.so` (`8,904` B), `libmaia_sidecar_cpu.so` (`1,999,384` B), `libmaia_ponder.so` (`7,672` B), `libmaia_qnn_jni.so` (`2,677,248` B). Local private `libmf_{book,style,think_time}.so` kept.
- **App edits (`overlay-reviewer/`):** `build.gradle` (`versionCode 6`, `versionName '1.3.0'`), `MaiaQnnServer.kt` (slot-1 ponder JNI), `ChessEngine.kt` (leaves `MOODFISH_PONDER_SOCK` unset -> CPU `1t` FP32 after HTP FP16 failed gate), `MainActivity.kt` (`bench_ponder_server` intent extras).

## Verification Results (`MEAS`)
- **Host `tests/test_v36.py`:** `13 passed, 1 skipped in 0.81s`.
- **Xiaomi 17 (`31434eac`, USB):**
  - **500-pos ponder gate (`ponder_500_xiaomi.json`):**
    - CPU `1t` (`ORT 1.32.0`, FP32): **PASS** `val_max=0.000033`, `val_med=0.000005`, `logit_max=0.000078`, `ms_med=24.03`, `ms_p95=26.67`, `load_ms=443`.
    - Hexagon HTP FP16 (`split-nopow`, dual-slot): **FAIL** `val_max=0.139325`, `val_med=0.010098`, `logit_max=0.121591`, `ms_med=5.52`, `ms_p95=5.55`, `load_ms=2742` (`79M` unaffected; `noeinsum` `88.48 ms` `val_max=0.168148` `8/500 > 0.05`; `fp32` forced FP16 & `opt=1` identical `val_max=0.139325` `9/500 > 0.05`).
  - **Behavior, idle CPU, stray, PSS, pace (`v36_xiaomi_full.json`):** **PASS** (`stray=0`, idle CPU `0.0%`, combined PSS `782.1 MB`: engine `528.6 MB` incl. ponder CPU `156.7 MB` + app `253.5 MB`; **`6/6` pace cells in range, `0` fallbacks**: `600+0` `8.67/6.21/11.66 s` med `5.38/4.49/6.54 s`; `300+0` `6.38/3.77/4.92 s` med `4.26/2.81/3.05 s`).
  - **Fallbacks:** broken sidecar (`v36_xiaomi_fallback_and_mate.json`) **PASS** (`r1=ordinary`, `r2=opp`, `ponder_procs=[]`); missing `libmaia_ponder.so` APK (`v36_xiaomi_missing_ponder_fallback.json`) **PASS** (`tree_count=4`).
  - **`levels_game.py` (`levels_xi_v130_htp.json`):** **`9/9 ALL OK, 0 late`** (`engine mode: med=2555, max=2559 ms`).
  - **`run_check_suite.py` (`check_suite_xi_v130_r4.json`):** `19/20 PASS` (`A3b`/`A1b` PASS `5==5`, `A7` PASS `stop=1 discard=1 missing_drain=0`, `A3 50/50 med=2.35s`) + standalone `MG_startpos_6s` re-run **`PASS=True`** (`ok6=True ok8=True saw_ign=True saw_hid=True no_ng=True no_c2=True`; `f8e7` tap missed in `r4`).
- **OnePlus 13 (`CPH2649`, Wi-Fi adb):**
  - **500-pos ponder gate (`ponder_500_oneplus_cpu.json`, NPU skipped per owner):** CPU `1t` **PASS** `val_max=0.000054`, `val_med=0.000005`, `logit_max=0.000080`, `ms_med=56.6` first 200 / `126.8` overall 500-pos sustained burst, `ms_p95=138.2`, `load_ms=699`.
  - **Behavior, idle CPU, stray, PSS, fallback, pace (`v36_oneplus_full.json`):** **PASS** (`stray=0`, idle CPU `0.0%`, combined PSS `797.7 MB`, broken-sidecar fallback **PASS**, **`6/6` pace cells in range, `0` fallbacks**: `600+0` `6.96/6.17/11.71 s` med `4.61/4.21/6.42 s`; `300+0` `6.38/3.74/4.92 s` med `4.26/2.74/3.05 s`).
  - **Missing-`libmaia_ponder.so` fallback (`v36_oneplus_missing_ponder_fallback.json`):** **PASS** (`tree_count=4`).
  - **`levels_game.py` (`levels_oneplus_v130_htp.json`):** `8/8` human levels **`0 late`** (`med 244–560 ms`, `max 1927–2344 ms`); `engine mode` over Wi-Fi adb `med=2575, max=2636, late=3` (`2606, 2636, 2600 ms`); 40-ply on-device check (`engine_mode_oneplus_v130_40ply.json`): **`sf_med=2544, sf_max=2549, late_sf=0`** vs `host_med=2576.1, host_max=2608.8, late_host=2`.
  - **`run_check_suite.py` (`check_suite_oneplus_v130.json`):** **`20/20 PASS`** (`expected_tree=5`, `A3 50/50 med=3.11s`, `A8 npu_ok=True`, `A5 RETRY_CLOCK_ADJUSTED elapsed=2013ms`).

## Test Harness Change
- `verification/run_check_suite.py`: `A3b`/`A1b` changed hardcoded `== 4` to `Device.expected_tree_size()` (`5` with `libmaia_ponder.so` + `libmaia3_23m_ponder.so`, `4` without).

## Cleanup
- Both phones restored (`0` leftover engine procs, `adb reverse` and `/sdcard/ui*.xml` removed, HTTP server stopped). Xiaomi `screen_off_timeout=60000`, `stayon=0`, `SYSTEM_ALERT_WINDOW=allow`. OnePlus `screen_off_timeout=1800000`, `stayon=0`, `base.apk` SHA-256 `36e1f872...` verified.
