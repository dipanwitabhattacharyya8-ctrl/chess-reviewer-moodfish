# STATE: Moodfish app 2.0.0, the last app (28 December 2026)

1. The app is finished and frozen: `FROZEN.md`. Everything new comes as an engine file: engine repo `moodfish`, branch `engine`, `ENGINE-UPDATE.md`, one command `tools/make_engine_file.py`.
2. APK 2.0.0 (versionCode 9), 532,658,213 bytes, SHA-256 `e77d1208a5d4ab00372c24083db0654bb3008519b4cc64e759dbb0926c2ea556`, certificate `812004c9...`, no INTERNET permission.
3. Its own engine: commit `2046d2b`, native id `906c5518b337f090`, `libmfpy_engine.so` SHA-256 `2f77072783ff6f1d38ec8b03c230b365f7ec6aec89ae1946453a67269683055b`. Native parts and versions: engine repo, `android/app-2.0.0.json`; the lines the app sends: `android/app-2.0.0.transcript`.
4. Engine file in use on the OnePlus: `moodfish-engine-2026-12-27-efa4014.zip`; brain file: `moodfish-brain-allie-2.2.zip` (799,686,425 bytes).
5. PC checks: 146 unit tests, 135 fix replays, 153 games with the same totals as before but for one late move that is now used (`--what random` without `--base` fails: 2.0 says other things than 1.3.0); engine suite 1,386 pass, 4 fail only from the test setup (no Stockfish or Maia in the folder, heavy lock held).
6. OnePlus: installing and going back (U1 to U12), repairs R1 to R10, check suite, brain, settings, levels, arrows, nothing kept: pass. `no_traces_check.py` failed there on the installed `engine.zip` itself (the engine's own books and python-chess hold moves); since repaired to leave that file out while unchanged, tried without a phone only.
7. Known and left: an increment is learned from the clocks and can be 1 s off for the first few moves. A clock misread at a game's first move is believed for that move (seen twice in 130 games). Without a clock, if the reply takes the piece just moved and he answers within about a second, the game can be lost (SC-5, the case known from R14).
8. Not built in: T3's optional engine patch for cheap phones (`fast_cores()` thread count by `cpu_capacity`; `cpus.rs` already falls back to it for pinning). It could come later as an engine file.
9. Backup with key and build parts: `~/Moodfish-app-2.0.0` on the PC, `RESTORE.md` inside; a build from it alone differs only by 8 bytes in `classes3.dex` (clean against step-by-step build).
10. Everything before: `memory/STATE-before-2.0.0.md`; the plan with all results: `LAST-APP.md`.
