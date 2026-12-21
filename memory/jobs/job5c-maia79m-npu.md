# Job 5c — Maia-3 79M Swap + NPU Retest (In Progress — Charging / Plan Saved)

- **Goal:** Evaluate swapping Maia-3 23M to **Maia-3 79M** and retest Hexagon NPU (`qnn-htp-fp32` / `fp16` / `bf16`) and Adreno GPU (`qnn-gpu`) on both OnePlus 13 (`SM8750`, Hexagon V79) and Xiaomi 17 (`SM8850`, Hexagon V81).
- **Status:** OnePlus 13 initial benchmarks done (`NPU.md` §8); both phones currently charging/resting (note: at 2026-12-21 11:31 IST OnePlus 13 reported `11%`, `status=3` discharging, `AC=false`/`USB=false`/`Wireless=false` — **check cable!**).

## Approved Plan (Survives Compaction)

### NOW (both phones charging — DO NOT run tests on them)
1. [x] Save this plan in `memory/jobs/job5c-maia79m-npu.md`.
2. [ ] Push `NPU.md`, `memory/`, and verification JSON files to a new branch **`report/job5c`** (NEVER `main`). Owner explicitly allowed this one push before `run_check_suite.py` passes (reports only for planning chat).
3. [x] **A6b check (`CODE`):** `l_lk = len(dev.read_log())` was **already** moved to run after `dev.reset_to_mid()` and before `dev.open_url(...)` prior to the `15/17` run ([run_check_suite.py](../../verification/run_check_suite.py#L676-L680)), with no change to what the test checks. Therefore the `chunk_tail=''` failures on `0:01.5` and `0:02.8` (`0:02.0` passed) were **not** caused by `l_lk` being taken after `open_url`. **Real `CODE` suspect found:** in `ScreenBoardTracker.kt` lines 626–631 and 742–748, `pendingBoardSignature = null` clears the debounce on every even frame, so `MAX_UNRECOGNIZED_SCANS = 8` requires **`~16` scans (`~3.2 s` minimum)** — *plus* Firefox render time — to trigger `NEEDS_NEW_GAME`. That sits right on the knife-edge of `reset_to_mid(3.2)`.
4. [x] **A4b root-cause check:** No saved `moodfish_uci.log` exists locally or on device for `A4b` (because `A2` runs `dev.clear_log()` after `A4b`/`A6b`). Same `pendingBoardSignature` doubling (`~3.2 s` grace + render vs `reset_to_mid(3.2)`) could leave `A4b` out of sync. **Capture on next run:** save `moodfish_uci.log` right after `A4b` and after each `A6b` case (before `A2` clears it), plus UI/screenshot or `NEEDS_NEW_GAME`/`STASHED_FOR_RECOVERY`/`RESUMED_FROM_STASH`/`CLOCK_OCR`/`MOVE_USER`/`MOVE_OPP` lines and elapsed ms for `reset_to_mid`.
5. [ ] Watch OnePlus 13 battery over wireless adb (`192.168.0.70:45559`) and notify owner when `level > 60%`.

### WHEN OWNER SAYS "OnePlus ready" (on USB)
6. [ ] If USB debugging prompt appears, accept it through wireless adb (`192.168.0.70:45559`), since OnePlus 13's screen is broken.
7. [ ] Run `A4b` and `A6b` (saving `moodfish_uci.log` after each), then the **full** `run_check_suite.py`, then `engine mode` `levels_game.py` **3 times** over USB to check whether the `2608–2641 ms` late moves came from wireless adb. **If still late over USB, stop and tell owner.**

### WHEN OWNER SAYS "Xiaomi ready" (on USB)
8. [ ] On Xiaomi 17 (`SM8850`, Hexagon V81), run accuracy (500-pos, accepted 1% tie rule + `max_diff <= 0.01`) and speed (plus PSS/RSS, load/compile ms, ctx cache size) for **23M** and **79M** on CPU, GPU, and NPU (check whether V81 still forces FP16).
9. [ ] Run `test_arrows_and_dots.py` `[3a]` and `[3b]`, `levels_game.py`, and the **full** `run_check_suite.py`.

### THEN (Final Report & Decisions)
10. [ ] Produce **one table per phone** for **79M** on CPU, GPU, and NPU: top-move matches out of 500, **every** mismatch with CPU top-1/top-2 gap, `max_diff`, time per move, and RAM (PSS/RSS).
11. [ ] **Do NOT build `1.1.0`, pick a chip, or drop `23M`** yet — owner decides from the tables.
12. [ ] **Defer energy runs to Job 6:** runs of **>= 5 minutes** each on a charged, unplugged phone (with alternating repeats and idle/overlay-off control).

## Completed So Far (OnePlus 13, `SM8750`, Hexagon V79)
- [x] Local branch `npu-maia` of `repo-v3.3` (`duet/v3.3-phone` untouched; never pushed).
- [x] Downloaded `maia3-79m.pt` (`315,651,851 B`, SHA-256 verified) and derived `maia3-79m.graph` (`154/154` initializers, `0` missing/mismatches).
- [x] `split-nopow.graph` (`Split` replacing 8× 5D `Transpose_2` + `Mul` replacing 16× `Pow(x,2)`, keeping GELU intact):
  - **23M HTP:** `5.52 ms` med (`128 MB` PSS), `499/500`, `1` tie flip (`gap=0.20%`), `0` non-tie, `max_diff=0.005349` — PASS (`tie_rule`).
  - **79M HTP:** `11.67–11.86 ms` med (`233 MB` PSS), `498/500`, `2` tie flips (`gap=0.002%`, `0.02%`), `0` non-tie, `max_diff=0.008189` — PASS (`tie_rule`).
  - **79M GPU (`noeinsum`):** `18.77 ms` med (`428 MB` PSS), `500/500`, `max_diff=1.5e-05` — STRICT PASS.
  - **79M CPU `1t` (`orig` / `split`):** `135.43` (`169.88` warm) / `131.34 ms` med (`457` / `425 MB` PSS).
- [x] `levels_game.py` on 79M over wireless adb: all 8 human levels (`400..3000`) **`0 late`** on CPU (`735–990 ms`), GPU (`394–591 ms`), and HTP (`357–662 ms`); `engine mode` hit `2573 ms` med / `2 late` across all 3 runs.
- [x] APK size cost measured (`v1.0.0` `227.71 MiB`; `+279.37 MiB` deflate-6 for 79M; `+45.03 MiB` zip entries for HTP `V79+V81`).
- [x] `run_check_suite.py` OnePlus 13: `15/17 PASS`, `2 FAIL` (`A4b`, `A6b`).
- [x] `bench_energy_cc.py`: per-cell `35 s` `dumpsys battery` `Charge counter` aliased (invalid per-cell; total `224 mAh` / `~3.06 kJ` / `~4.95 W` over `618 s`). Deferred to Job 6 (`>= 5 min` runs).
