# Job 2 — Moodfish Feasibility (`FEASIBILITY.md`)
- **Goal:** Verify whether `overlay-reviewer/` can run Moodfish v3.3 (`android-engine-v3.3`) in place of bundled Stockfish.
- **Status:** DONE. Verdict: *works with changes*, route (a) bundled native ARM64.
- **Pass/Fail Checks:**
  - [x] UCI interface, weights/sizes, licenses (GPL/AGPL/MIT/PSF) inspected.
  - [x] Integration routes (a/b/c) compared and chosen.
  - [x] On-device test build measured (APK size, RAM, timing vs 450 ms budget, 5-min run).
  - [x] `FEASIBILITY.md` written.
