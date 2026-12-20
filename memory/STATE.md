# STATE.md — Moodfish / Chess Reviewer (One-Page Status)

Updated: 2026-12-20 (after Job 4 completion). Test phone: OnePlus 13 (`CPH2649`, `SM8750`, Android 17 / SDK 37, wireless adb `192.168.0.70:45559`).

## Done
- **Job 1 (`REPORT.md`):** Verified review claims A1–A7, suspects S1–S4, new bugs N1–N15 on `Harshvdev/chess-guide` `v1.0` (`82ce863`). Second-checked by `REVIEW.md`.
- **Job 2 (`FEASIBILITY.md`):** Verdict *works with changes*, route (a) bundled native ARM64 (`android-engine-v3.3`).
- **Job 3 (`MOODFISH-SWAP.md`, `SWAP.diff`, pushed `3f2cc6d`):** Swapped `overlay-reviewer/` to Moodfish v3.3 (Hint mode only, 11 levels + Custom + Full power + Calm/Persistent, ML Kit clock/result OCR + Game Log, offline only, 16 KB aligned, A5 allocs = `0 GC / 0 LOS`). Two 30-min unplugged heat runs: CPU unpinned `+2.6 °C / -4%`, CPU pinned `3f` `+2.2 °C / -4%` (pinning kept OFF: `levels_pinned.json` had 1 late move `2612 ms`).
- **Job 4 (`NPU.md`, `repo-v3.3` branch `npu-maia`):**
  - Hexagon NPU (`qnn-htp-fp32` / `fp16`) **FAILED** 500-pos gate (`498/500` orig, `497/500` no-`Einsum`) due to forced FP16 math (`45–46 MB` context) and ran `86–103 ms` vs `36–39 ms` CPU.
  - Adreno GPU (`qnn-gpu`, FP32, `maia3-23m-noeinsum.graph`) **PASSED** (`500/500`, `max_diff=9e-06` vs stock ORT 1.32.0 CPU, `9.58 ms` median, `4.1×` faster than CPU). Wired behind `"AI chip"` switch (**OFF by default**, `AF_UNIX` JNI server + 7.3 KB shim, zero `INTERNET`).
  - `levels_gpu.json`: 8/8 human levels `0 late`, `engine mode` `1 late` (`2619 ms`).
  - 30-min GPU heat run: `25.9 -> 28.3 °C` (`+2.4 °C`), `62% -> 58%` (`-4%`), skin `27.288 -> 31.184 °C`. Recommendation: keep `"AI chip"` OFF by default.
- **Startup rules & memory:** Created `AGENTS.md` (auto-loaded at workspace root) and `memory/` (`RULES.md`, `DECISIONS.md`, `jobs/`, `reports/{HARDWARE-PLAN,SILICON-MAP,CHECK}.md`).

## Running
- Loopback HTTP server (`task-1894`, `127.0.0.1:8765`, `adb reverse tcp:8765 tcp:8765`).
- Phone is **unplugged** (~`58%`) — user told to plug back in now that all 3 heat runs are finished. `screen_off_timeout` is still `28800000` (original `1800000` ms; restore at session end).

## Next (in owner order)
1. **Job 5 (`review/check-job3` -> `main`):** Fix all High & Medium findings in `memory/reports/CHECK.md` (A1–A7 + owner refinements: never send `wtime 0`, start-pos repetition guard, strict `stop` + `readyok` drain, `settings_enable_monitor_phantom_procs false` + reboot check + undo commands, fix overstated `Fixed` / ply-1 flag claims in `MOODFISH-SWAP.md`). Build & run `verification/run_check_suite.py` (stop mid-search, 50× restart, kill during startup, zero orphans, clocks, repetitions). Push to `main`.
2. **Job 5b (Xiaomi 17, `SM8850`, HyperOS 3):** Manual toggles (Install via USB, USB debugging Security settings, Battery "No restrictions"), phantom-process killer check across reboot, `levels_game.py` + `run_check_suite.py` + real game test.
3. **Job 6 (Efficiency, `HARDWARE-PLAN.md` / `SILICON-MAP.md`):** Target 100× less screen-reading energy with zero change to Moodfish play; charge-counter energy with alternating repeats and overlay-off control on both phones.
4. **Session end:** Restore `screen_off_timeout` to `1800000` ms, remove `/sdcard/ui.xml`, cancel port-8765 server.

## Open Questions
- Confirm `levels_gpu.json` `engine mode` `1 late` (`2619 ms`) was wireless-adb jitter vs `MainActivity` staying open hosting `MaiaQnnServer`.
- Note v3.3 uses `MemorySession` (`moodfish_engine.py:645-658`); session count cannot survive engine/app kill without modifying Moodfish engine code.
- DroidFish 1.90 default book arrows block startpos detection (`fgFrac >= 0.10`); test with book arrows disabled on Xiaomi 17 / OnePlus 13.
- Owner go-ahead + manual toggles needed when Xiaomi 17 is ready.
