# Job 11 — the new human brain on the phone (1.6.0)

The job itself, kept current by Claude, is `android/allie/PHONE-JOB.md` on branch `claude/allie-phone` of the engine repo (`moodfish`). This file only says what belongs to this repo.

- Code: branch `claude/1.6-new-brain`, from `release/1.5.0` `b8b59c3`. `NewBrain.kt` (is it installed, is it on), `ChessEngine.kt` (`MOODFISH_ALLIE_DIR`, option `Brain`, log line `NEW_BRAIN on=... installed=...`, no AI chip while it's on), `PreferencesManager.kt` (`moodfish_new_brain`, default on), `MainActivity.kt` + `activity_main.xml` (the switch), `NewBrainTest.kt`. Written without an Android SDK: the unit tests ran, the screen code was never compiled.
- Native files: `libmfpy_engine.so` rebuilt from the engine branch, `liballie_sidecar.so` new. Everything else as in 1.5.0.
- Tools: `tools/push_brain.py` (weights onto the phone), `verification/new_brain_check.py` (the engine with the new brain, on the phone, without the screen), `verification/run_check_suite.py` (knows both brains).
- Work on `release/1.6.0`, made from this branch. Results in `verification/results/`, then `memory/STATE.md`.
