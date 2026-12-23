# Job 6 — Hardware Efficiency & Per-Chip Profiles (Planned)
- **Goal:** Follow `memory/reports/HARDWARE-PLAN.md` (rev 3) and `memory/reports/SILICON-MAP.md` (rev 2) across OnePlus 13 (`SM8750`) and Xiaomi 17 (`SM8850`).
- **Status:** M6, C1, C9, C10, C2+C3 written on `duet/1.4-battery` (2026-12-23); phone steps in `job6-battery-1.4.md`. The rest is PLANNED.
- **Order:** M0–M2 meters -> P0 probe (`MFPROBE`) -> M5 baseline -> C1 drop 3-s full-screen OCR -> C2 zero-copy vision -> C3 native clock strips -> C9 buffered logging -> C10 highlight window sizing -> M7 game-start test (gates C4) -> C7/C8 profiles -> C5/C6/C13 experiments -> C11/C12 engine (G2).
- **Pass/Fail Checks:**
  - [ ] G1 (`libstockfish.so bench` = `2497913`), G2 (APP_SETTINGS), G3 (Maia), G4 (fixed-depth identical), G5 (`contract.py`), G6 (100% replay identity).
  - [ ] M7 passes 100% on a phone before enabling `idle_tick_ms=1000` there (D2).
  - [ ] `verification/run_check_suite.py` passes before push.
