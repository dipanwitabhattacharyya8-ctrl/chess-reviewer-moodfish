# Job 5c — Maia-3 79M Swap + NPU Retest (Next)
- **Goal:** Evaluate swapping Maia-3 23M to **Maia-3 79M** and retest Hexagon NPU (`qnn-htp-fp32` / `fp16`) and Adreno GPU (`qnn-gpu`) on both OnePlus 13 (`SM8750`) and Xiaomi 17 (`SM8850`), before Job 6 (efficiency benchmarking).
- **Status:** PLANNED (next job after `v1.0.0`).
- **Pass/Fail Checks:**
  - [ ] Work on a separate local branch of `repo-v3.3` (never touch `duet/v3.3-phone`; never push `repo-v3.3` upstream).
  - [ ] Measure APK size, RAM/PSS, cold load time, and CPU latency of Maia-3 79M vs 23M.
  - [ ] Run 500-pos accuracy gate (top move `500/500`, `max_diff <= 0.01` vs CPU) on NPU (`qnn-htp`) and GPU (`qnn-gpu`) on both `SM8750` and `SM8850` (check whether `SM8850` HTP still forces FP16 or supports true FP32).
  - [ ] Verify `levels_game.py` (`0 late`) and `verification/run_check_suite.py` (with `reset_to_mid_then_url` wait updated > `2.5 s` and `A6b` lookback removed).
  - [ ] Document results honestly in `NPU.md` (or `MAIA79M-NPU.md`) and update `STATE.md` / `DECISIONS.md` in the same push.
