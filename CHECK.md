# CHECK.md: review of Job 3 (main `3f2cc6d`), static read only

Scope: MOODFISH-SWAP.md, REVIEW.md disposition, engine I/O, clocks, taskset, permissions/licences, adb steps. No build, no device. Paths are relative to `overlay-reviewer/app/src/main/java/com/chess/overlay/` unless noted. Most serious first. Format: **ID. Severity: file:line**, then why and fix.

## A. Bugs that change Moodfish's moves or timing

**A1. High: ChessEngine.kt:589-617 (teardown order deadlocks the watchdog).**
Why: `destroyProcessTreeLocked()` closes the `BufferedReader` (:604) *before* `proc.destroy()` (:606-617). `BufferedReader.close()` and `readLine()` take the same lock. When a search hits its timeout, the orphaned `readBestMoveBlocking` thread (:437-439) is still blocked in `readLine()` holding that lock, so `close()` blocks until the engine prints a line. A truly hung engine never prints, so the restart never happens and `ioMutex` stays held, and every later search waits forever. The same call runs from `stopEngine()` → `ScreenBoardTracker.stop()` (:228) → `OverlayService.onDestroy()` (OverlayService.kt:614) on the **main thread**: stopping the overlay during a search blocks the UI until `bestmove` (several seconds), or forever if the engine is hung (ANR).
Fix: send `stop\nquit\n`, `waitFor` → `destroy()` → `destroyForcibly()`, kill descendants, and only then close the reader and writer (killing the process gives EOF, which frees `readLine`). Also run `stopEngine()` off the main thread.

**A2. High: ChessEngine.kt:165-187, 201-211, 303-311, 327-335 (`uci`/`readyok` timeouts can't fire).**
Why: `withTimeoutOrNull { … inReader.readLine() … }` contains no suspension point, and a blocking `readLine()` ignores coroutine cancellation. If Moodfish goes silent during `uci`, the first `readyok` (Maia load), a config change or `ucinewgame`, the 60 s/120 s/30 s limits never trigger, and the call hangs while holding `ioMutex`. Only the `go` wait (:437-442, `async`+`await`) is really bounded. MOODFISH-SWAP §4 A7 "Fixed" is therefore only partly true.
Fix: read on `engineScope.async { … }` and `withTimeoutOrNull { deferred.await() }` exactly as `searchMove` does, and on timeout kill the process (A1 order) so the reader thread unblocks.

**A3. High: ChessEngine.kt:596, 606-621, 624-633 (child processes survive a restart).**
Why: `killDescendantsByPpid(rootPid)` scans `/proc` *after* the launcher has been killed. By then its children (2× `libsf19_dotprod.so`, `libmaia_sidecar.so`) have been re-parented to init, so `ppid == rootPid` matches nothing and they survive. In the case that matters (a hung engine killed by `destroy`/`destroyForcibly`), each restart can leave about 350 MB of orphan helpers that may keep burning CPU, which slows the next searches (move timing) and invites a low-memory kill. Also, `extractPid()` reads the private `pid` field by reflection; if Android's hidden-API rules return null, the whole kill-tree step is skipped silently. The doc's "zero leftover after `am force-stop`" doesn't test this path (force-stop kills the whole uid). The crash test (§3.4, `kill -9` launcher) doesn't report whether the helpers died. MOODFISH-SWAP §4 N13/M4 "Fixed" overstates this.
Fix: collect the descendant PIDs (BFS over `/proc/*/stat`) **before** killing the root, then kill the root and the collected PIDs. Fall back to parsing `pid=` from `Process.toString()`, and log `KILL_TREE_SKIPPED` when the PID is null. Add a device check: `kill -9` the launcher mid-search, then `ps -A | grep libsf19` should show nothing.

**A4. Medium-High: ScreenBoardTracker.kt:426-458 (a repetition back to the start position becomes a "new game").**
Why: the start-position check (step 1) runs before move detection. In a tracked game, 1.Nf3 Nf6 2.Ng1 Ng8 recreates the exact start position, and because `prev.board != startBoard` the code calls `resetGameState(..., newEngineGame = true)`. It wipes the move list, sends `ucinewgame` (Moodfish counts an extra game, resetting book and mood and adding fatigue), and loses repetition history. M5 "Fixed" covers Undo but not this path.
Fix: in step 1, if `prev != null && moveList.isNotEmpty() && !gameOver && !needsNewGame`, first try `inferNextBoardForSingleMove(prev → detected)`. If it yields a legal move, record it as a move; only otherwise treat it as a new game.

**A5. Medium: ChessEngine.kt:401-402, 485-492 (the retry reuses a stale clock).**
Why: after a timeout, attempt 2 restarts Moodfish and resends the same `go wtime/btime`. In clock games the timeout is `myMs + 10 s` (ScreenBoardTracker.kt:1010), plus up to 19 s of restart, so the real clock has already run out. If time remains (for example with increment), Moodfish still budgets from time it no longer has.
Fix: pass a clock provider, or subtract the elapsed wall time since the reading from `myReported` and `wtime/btime` before the retry. If what's left is under about 3 s, skip the retry.

**A6. Medium (verify): ClockReader.kt:279 (`wtime 0` when the real clock is under 2 s).**
Why: `myReported = (myMs - 2000).coerceAtLeast(0)`, so from `0:02.0` down Moodfish gets `wtime 0` (the doc's OCR test shows `0:02.0`). Stockfish's time manager returns early when `time[us]==0` and keeps the previous search's limits. How Moodfish's Python wrapper treats 0 is unknown, so it may think too long or too short and flag.
Fix: floor at about 100 ms, or below about 2.5 s real time send `go movetime max(100, myMs/4)`. Test with a `0:01.5` clock.

**A7. Medium-Low (verify): ChessEngine.kt:94-108 vs 437-446 (a stray `stop` can reach an idle engine).**
Why: `requestStop()` can run after `bestmove` is read but before `isGoInFlight=false` (:443-446), sending `stop` to an idle engine. Stockfish ignores it. If Moodfish's wrapper ever answers with an extra `bestmove`, the next `readBestMoveBlocking` would return that stale move for the new position.
Fix: after each `bestmove`, send `isready` and drain until `readyok` before the next `position`/`go` (also guards against any late `info` noise).

**A8. Low: ScreenBoardTracker.kt:862-873 (`ucinewgame` is fire-and-forget).**
Why: `engine.newGame(cfg)` is launched in its own coroutine. The first search (user is White) is launched separately right after. Ordering relies on the clock OCR taking longer and on `Mutex` fairness; if OCR returns first, `go` can precede `ucinewgame`.
Fix: in the new-game branch, `await` `newGame` before `evaluateCurrentTurnAsync` (one coroutine).

**A9. Low: ScreenBoardTracker.kt:968-983 (flags).**
Why: the 0:00 checks run only when my turn starts. The opponent flagging on their own turn, or me flagging mid-think, is never seen here, so it relies on GameResultReader text. Also, `(hasClock || movesSoFar.size >= 2)` blocks both flags on the first evaluation of a game, which contradicts MOODFISH-SWAP §1/§3.4 "FLAG … including ply 1" / "FLAG opp on ply 1": by this code, that log can't come from this commit.
Fix: allow the flag on ply 0/1 when the *other* clock reads non-zero with tenths (a real reading), and run a cheap clock read on the opponent's turn every ~1 s. Correct the doc.

**A10. Low: ChessEngine.kt:513-522.**
`scoreCp` and `mateIn` are never cleared against each other, so a stale `mate` can be reported after later `cp` lines. Display only. Fix: reset the other field when one is parsed.

## B. Crashes / stability
- A1 (main-thread block → ANR on service stop) is the only crash-class issue found. A2/A3 cause permanent "thinking" or memory pressure rather than a crash.
- **ScreenBoardTracker.kt:196-210** `stop()` uses `runBlocking { scanMutex.withLock }` on the main thread. This is safe only because `trackerScope` is `Dispatchers.Default` (:57). Keep it that way. Note in code that moving the tracker to Main would deadlock.

## C. MOODFISH-SWAP.md vs code (item 1)
- File/line references checked against code: all within ±2 lines (ChessEngine L94/L264/L582-635, ScreenBoardTracker L519/L567/L758/L196-210/L494, BoardVisionEngine L69/L130/L183-186/L729, ChessBoardState L269/L642/L652, MainActivity L176/L186/L213, OverlayService L264, FloatingBubbleView L183-184, BoardHighlightView L19/L126-133). True.
- Wrong or overstated: §4 **A7 "Fixed"** (A2 above), **N13 "Fixed"** and **M4 "kills leaks before restart"** (A1, A3), **M5 "Fixed"** (A4), §1/§3.4 **FLAG on ply 1** (A9). §1 "ucinewgame … L443": the call is at ScreenBoardTracker.kt:445 → :871 (cosmetic).
- Can't verify: all §3 numbers. `verification/*.json`, `job3_shots/`, `levels_game.py` and `run_heat_test.py` are not in the repo. Add them (text only) or mark §3 "evidence held locally".
- Taskset claims (§1, §3.3, §4 note) match the code: the `0x` prefix was removed (ChessEngine.kt:264), and the flag is off by default.

## D. REVIEW.md disposition (item 2)
- Fixed and confirmed in code: A2/A3/A4/N10 (no FEN; `position startpos moves`, ChessEngine.kt:396-400; mid-game → "Needs a new game" ScreenBoardTracker.kt:494), S2 (MainActivity.kt:212-213), S3 (BoardVisionEngine.kt:729), N3 (BoardVisionEngine.kt:84-92, 130), N5 (ChessEngine.kt:94-108, 478-481), N9 (ScreenBoardTracker.kt:892,898), N11 (ScreenBoardTracker.kt:196-210), M1 (ScreenBoardTracker.kt:938-944; tap eval removed), M3 (ScreenBoardTracker.kt:757).
- Fixed but incomplete: A7 (A2), N13 (A1/A3), M4 (A3), M5 (A4).
- "Fixed" with no evidence in the repo: A5 (0 GC claim), N1 (16 KB alignment; binaries aren't tracked).
- Skipped or not fixed, and the reasons hold: A1 (Review mode removed), A6 (portrait-locked; fine for this use), N4/N7/N8/N15 (low or not a defect), M2 "mitigated" (honest: the bubble can still be dragged over the board). S1/S4 "mitigated": the reasoning is sound, untested live.

## E. Core pinning (item 5)
- The mask is right: the slower cores are those below the top `cpuinfo_max_freq`, so `3f` (cpu0-5) on OnePlus 13 (doc §3.3), and also expected on Xiaomi 17 (6 slower + 2 prime). Check with `cat /sys/devices/system/cpu/cpu*/cpufreq/cpuinfo_max_freq`. Toybox takes `3f` (fixed at :264). Affinity is inherited by all helpers, and the doc reports `Cpus_allowed_list=0-5` on all 4 processes. **It does apply when the flag file exists.**
- Gaps: (1) the flag can be set only with `run-as`, i.e. on a debug build. A release build can never enable it, so add a settings toggle if it's ever wanted. (2) If a prime core is offline at launch, `freqs` misses it and pinning silently turns off (:256-259). (3) There's no read-back. Fix: after launch, log `Cpus_allowed_list` from `/proc/<pid>/status` for the root and its children.
- Keeping it off is right per the doc's own rule (1 late move pinned).

## F. Permissions, binaries, licences (item 6)
- No `INTERNET` and no `ACCESS_NETWORK_STATE`: AndroidManifest.xml:11-12 `tools:node="remove"` also strips any from ML Kit. OK.
- No binaries or weights in git: 42 tracked files, all text. `.gitignore` covers `*.so *.onnx *.nnue *.pt *.bin *.jar *.apk`, and SWAP.diff has 0 `GIT binary patch`. OK. Side effect: `gradle/wrapper/gradle-wrapper.jar` is ignored, so `./gradlew` fails on a fresh clone. Document it, or un-ignore that one jar.
- Licences shown: NoticesActivity.kt:15-19 lists NOTICES + Stockfish GPL-3.0, Maia-3 AGPL-3.0, ONNX Runtime MIT and Python PSF. python-chess (GPL-3.0+) is named in THIRD_PARTY_NOTICES and covered by the GPL text. OK for private use. If anyone else ever gets the APK, the GPL/AGPL source offer ("source/ … not published") must be honoured.

## G. One-time adb commands (item 7, MOODFISH-SWAP §2)
The commands are correct as written for Android 12+ and were verified on OnePlus 13. Notes:
- **Undo is missing.** Add:
  ```sh
  adb shell device_config delete activity_manager max_phantom_processes
  adb shell device_config set_sync_disabled_for_tests none
  adb shell settings delete global settings_enable_monitor_phantom_procs
  adb shell dumpsys deviceidle whitelist -com.chess.overlay
  adb shell run-as com.chess.overlay rm -f files/pin_slower_cores
  ```
- `set_sync_disabled_for_tests persistent` freezes **all** server-pushed feature flags phone-wide, not just this one. On Android 14+ the `settings … monitor_phantom_procs false` line alone is enough (it's the "Disable child process restrictions" developer option), so the two `device_config` lines can be dropped.
- **Xiaomi 17 (HyperOS 3):** `adb install` needs Developer options → "Install via USB", and `settings put` usually needs "USB debugging (Security settings)" (Mi account sign-in required). Doze whitelisting doesn't cover HyperOS's own battery manager: also set App info → Battery saver → "No restrictions" and Autostart on (UI only). Verify on the device.
- **OnePlus 13 (ColorOS):** the listed commands avoid `appops`/`pm grant` (blocked from shell per REPORT.md:17), which is good. Also set App info → Battery → "Allow background activity" (UI only). Overlay and notification permissions stay as UI steps (§2 step 3), as written.
