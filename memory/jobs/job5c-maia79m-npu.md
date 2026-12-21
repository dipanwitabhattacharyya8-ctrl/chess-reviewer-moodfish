# Job 5c — Maia-3 79M Swap + NPU Retest (Complete — `v1.1.0` Shipped)

- **Goal:** Evaluate swapping Maia-3 23M to **Maia-3 79M** and retest Hexagon NPU (`qnn-htp-fp32` / `fp16` / `bf16`) and Adreno GPU (`qnn-gpu`) on both OnePlus 13 (`SM8750`, Hexagon V79) and Xiaomi 17 (`SM8850`, Hexagon V81).
- **Status:** **Complete (2026-12-21).** Both phones passed `tie_rule`, `0 late`, and `20/20 PASS` on `run_check_suite.py`; `v1.1.0` (`versionCode 4`) installed on both phones, pushed to `main`, tagged `v1.1.0`. Energy runs deferred to Job 6 (`>= 5 min` cells).

## Completion Checklist
- [x] OnePlus 13 (`SM8750`, V79): 23M & 79M 500-pos CPU/GPU/HTP (`NPU.md` §8), `levels_79m_{cpu,gpu,htp}.json` (`0 late` human), `levels_engine_usb_3x.json` (`3/3 0 late`), `check_suite_oneplus_usb.json` (`17/17 PASS`).
- [x] Xiaomi 17 (`SM8850`, V81): 15:30–16:02 logs pulled first, 23M & 79M 500-pos CPU/GPU/HTP (`bench_xi_{23m,79m}_500.json`, `NPU.md` §9), `test_arrows_and_dots.py` `[1..5]` **PASS**, `levels_xi_79m_htp.json` **`9/9 0 late`**, `levels_xi_79m_cpu_fallback.json` **`9/9 0 late`**.
- [x] Endgame `c2c4` bug fix (#2–#6) + `startBoard` stash-hijack fix (`A4b`) + `myEstPrev` fix (`elapsed - clockIncMs`) + 3 new `MG_*` tests.
- [x] `v1.1.0` UX additions (static 4 bubble colours, `OverlayTileService`, plain-word tappable fixes; NO vibration / NO `VIBRATE`).
- [x] `v1.1.0` packaging (`469.48 MiB` APK): 79M Hexagon NPU default ON, 79M CPU fallback (31-byte `libmaia3_23m.so` placeholder + `maia_shim.c` redirect), `23M` weights & GPU dropped.
- [x] Final `20/20 PASS` on BOTH phones: `check_suite_xi_v110_r2.json` (Xiaomi USB) and `check_suite_oneplus_v110_final.json` (OnePlus Wi-Fi).
- [x] Cleanup: `screen_off_timeout` restored (`60000` Xiaomi, `1800000` OnePlus), `stayon false` Xiaomi, `adb reverse` and `/sdcard/ui.xml` removed, `0` leftover procs, HTTP server stopped.
- [ ] **Next (deferred):** Job 5d (`docs/engine-v3.4`, `1.2.0`) waits for Duet engine v3.5 and owner approval before reusing Xiaomi; Job 6 energy runs (`>= 5 min` cells on charged unplugged phone).
