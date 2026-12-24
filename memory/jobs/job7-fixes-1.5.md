# Job 7 (1.5 fixes): agy's steps on the phones

Branch `duet/1.5-fixes`, from `duet/1.4-battery` `b66e150`. Engine stays v3.6 and its files are not touched. Written and checked on a cloud computer without a phone (2026-12-24). `main` and `duet/1.4-battery` are untouched. The 1.4 battery switches stay as they were (all off by default); run every step below with them off, then step 4 with them on.

Scope, from the owner (24 Dec): F1 to F8, F10, F11 and F17 from `memory/reports/CHECK-1.3.md`, Claude Code's four fixes from `fix/review-1.3.0` (`4119f5a`), F18 with a hidden switch, and deleting the old AI files. F9 and F16 are left out on purpose. T1 is fixed by Claude Code on `main`, not here.

## The commits

Each fix has one commit and at least one test in the replay tool (`python3 verification/replay/run_replay.py --what fixes`). Every test fails on 1.3.0's code and passes with the fix, except F18's, which can't run on 1.3.0 here (see below).

| Commit | Fix | What changes | Log line to look for | Moodfish told or moves differently? |
|---|---|---|---|---|
| `1635be8` | replay tool | fix tests; a difference counts as explained only if the first timed log difference is that fix's own log line | | no (tool only) |
| `3f9cdba` | F1 | arrow hides when the board moves more than 4 px and is drawn again on the new squares once the board is steady | `ARROW_HIDDEN_BOARD_MOVED`, `ARROW_MOVED_WITH_BOARD` | no (overlay only) |
| `94ce1b7` | F6 | on a still screen (no new picture), the last picture is looked at again, on the opponent's turn and at the start position | `STILL_SCREEN_RECHECK why=...` | **yes**: an opponent's move on a still screen is seen sooner, so `position`+`go` come earlier |
| `94dc7de` | F2 | the start position must be seen twice before it counts; the guard works before calibration, on a flipped board, after a restart, after a resignation you play on and while a new game is needed | `STARTPOS_SEEN_ONCE`, `STARTPOS_GUARD why=...`, `RESIGNATION_PLAYED_ON`, `STASHED_ON_NEW_GAME_AFTER_RESULT` | **yes**: the first `go` of a game comes one look later; no false `ucinewgame` mid-game |
| `173f1db` | F3 | a capture and an instant recapture on the same square are seen as two moves | `MOVE_PAIR_RECAPTURE` | **yes**: `position ... moves ... X Y` + `go` instead of a lost game |
| `c2c915d` | F4 | looking back at earlier moves no longer rewrites the game; going forward restores it; the arrow waits 3 s after a takeback | `LOOKBACK_KEPT`, `LOOKBACK_FORWARD`, `LOOKBACK_ARROW_HELD` | **yes**: the live game's moves are kept, so no `ucinewgame`/lost game; the arrow after a takeback shows up to 3 s later |
| `d9b9f23` | F5 | start position with both clocks at the start for 3 s starts a new game, even right after a short one | `NEW_GAME_STARTPOS_CLOCKS_HELD` | **yes**: `ucinewgame` + `go` about 3 s after the new game shows, where 1.3.0 sent nothing |
| `a80e57e` | F7 | an unread clock is estimated from the last reading and the time since | `CLOCK_ESTIMATED` | **yes**: `go wtime ... btime ...` instead of `go movetime 3000` |
| `5368161` | F8 | a bare score ("1-0") needs a result word nearby; a result must be read twice about 1 s apart with the same moves and the clocks stopped; a legal move after a text result clears it | `RESULT_SEEN_ONCE`, `RESULT_BARE_SCORE_IGNORED`, `RESULT_NOT_CONFIRMED`, `GAME_OVER_CLEARED`, `RESULT_IGNORED_PLAYED_ON`, `GAME_LOG_UPDATED`, `ARROW_WAITS_FOR_RESULT_CHECK` | **yes**: searches are not stopped by false results; real results are logged about 1 s later; while a result is being checked the arrow waits up to 2 s |
| `09f71f4` | F10 | after the board is covered (shade, popup), the arrow comes back, for the current position | `ARROW_WAITS_FOR_BOARD` | no (overlay only) |
| `23050af` | F11 (Claude Code's) | resuming from pause on your turn asks for a move | `RESUME_EVAL` | **yes**: `go` right after resume, where 1.3.0 sent none |
| `6750bd1` | Claude Code's fix 1 | an engine launched while the overlay is stopping is ended | `START_ABORTED_SHUTDOWN` | no in normal play |
| `18a8d54` | Claude Code's fix 2 (F19's AI chip part) | an old engine's shutdown no longer stops the new engine's AI chip server | `AI_CHIP_STOP_OWNER`, `AI_CHIP_STOP_SKIPPED` | **yes, which chip**: Moodfish keeps the AI chip after a quick restart instead of falling back to the CPU |
| `44aec4b` | Claude Code's fix 3 | a cut-off or damaged AI chip file is replaced; the check uses a stamp file so the big graph isn't read twice on every start | `AI_CHIP_GRAPH_REFRESHED`, `AI_CHIP_CACHE_RETRY` | **yes, which chip**: AI chip instead of CPU after a damaged file |
| `8a4e2c7` | F17 | an arrow from a search started before the last move is dropped | `ARROW_DROPPED_STALE` | no (overlay only) |
| `21d8eff` | F18 | the AI chip test hooks in `MainActivity` work only with `files/bench_hooks` | `BENCH_HOOK_REFUSED`, `BENCH_HOOK_ALLOWED` | no |
| `a530d02` | old files | `maia_gpu_ctx.onnx` and `maia3-23m-noeinsum.graph` are deleted from `files/` when the overlay starts | `OLD_AI_FILE_REMOVED` | no |
| `d2d2e50` | F6 with the 1.4 switch C2+C3 | with `battery_c2c3` on, the picture where a result was first seen is kept, so F8's second look still happens on a still screen | `STILL_SCREEN_RECHECK why=result` | only with that switch on: results are logged as with the switch off, not up to 3 s later or lost |

**One unit test was changed (RULES 7):** `GameResultReaderTest` expected a bare `0-1` to be a result; with F8 it must not be. That case now expects no result, a `1-0` next to "Game over" still gives one, and a new test `bareScoresAreNotResults` was added. 49 unit tests pass.

## What the computer checked (2026-12-24)

- `--what fixes`: 24 fix tests pass; 22 fail on 1.3.0 as they should. Two are not run on 1.3.0: F18's (1.3.0 starts the server without asking, which the stand-in phone can't do; by reading, `MainActivity` in 1.3.0 has no check) and `result-still-in-place` (a fault of the 1.5 code with C2+C3 on; it fails on `a530d02`'s code).
- `--unit`: 49 tests OK.
- Replay, one fix at a time (each commit against the one before it, switches off, 153 drawn games): every difference starts with that fix's own log line, 0 that no fix explains. F1, F7, F11, Claude Code's three, F17, F18 and old files change no drawn game. Where a fix changes the start of every game (F2), later differences can't be told apart by the tool, so the outcomes were compared instead: the named games end the same.
- The 1.4 promise still holds: each battery switch set (`c1`, `c9`, `c10`, `c2c3`, `all`) against this branch with switches off, 153 games, 0 differences (`run_replay.py --base HEAD`). This check first found 13 differences with C2+C3 on, fixed in `d2d2e50`.
- Replay against 1.3.0, every switch set, 153 drawn games: PASS, 0 differences no fix explains. With switches off: lost games 32 -> 21, results 56 -> 61, arrows 1,671 -> 1,828, `go` lines 1,685 -> 1,859, new games 257 -> 256. Every game differs from 1.3.0 because F2 looks at the start position twice; one drawn game (`random-59`) lost a checkmate only because the moves played went another way after that.
- The debug APK builds (`assembleDebug`, 13.6 MB, without the engine files, so it can't play). No `INTERNET` or `ACCESS_NETWORK_STATE`. `versionCode` 6 and `versionName` 1.3.0 are unchanged, as in job 6.

## What the computer could not check

Real ML Kit, real timing, the real engine and AI chip, Android's own file stamp (`sourceDir` date), the notification shade, real scrolling, and how often F6, F7, F8 and F17 happen. The steps below are for those.

## Rules for every step

- Xiaomi 17 first, then OnePlus 13. All `battery_*` switches off.
- Only the local test page and bot or local games. No live games against people, no sign-ins.
- Stop at the first failed mark on a phone: save the log outside git, write it in the results table, go on to the next step. Don't fix code on the phone's word alone.
- Never change a test to make it pass without telling the owner.

## Step 0. Before installing

1. `adb shell run-as com.chess.overlay ls -l files/` and save the list. Note whether `maia_gpu_ctx.onnx` and `maia3-23m-noeinsum.graph` are there and their sizes (about 107 MB together).
2. `git fetch && git checkout duet/1.5-fixes`, add 1.3.0's engine files unchanged, build the debug APK the way 1.3.0 was built, install it over 1.3.0 (keep the data).
3. **Pass:** `libmfpy_engine.so` and the Maia files have 1.3.0's SHA-256, `libstockfish.so bench` = `2497913`, the manifest has no `INTERNET`, `ACCESS_NETWORK_STATE` or `VIBRATE`.
4. On the PC: `python3 verification/replay/run_replay.py --what fixes` and `--unit`. **Pass:** `PASS: 23 fix tests, 0 bad`; all unit tests OK.

## Step 1. Old files and AI chip files (first start)

1. Start the overlay once. **Pass:** the log has `OLD_AI_FILE_REMOVED` for each old file that was there; `ls -l files/` no longer lists them; `du -sh files` is about 107 MB smaller than in step 0.
2. **Pass:** `AI_CHIP_GRAPH_REFRESHED` at most once per graph on this first start (the APK is new), then the AI chip is in use (`run_check_suite.py` `A8 npu_ok=True`, no `AI_CHIP_FALLBACK_CPU`).
3. Stop and start the overlay again. **Pass:** no `AI_CHIP_GRAPH_REFRESHED` this time (the stamp shortcut works); `files/maia3-79m-split-nopow.graph.stamp` exists.
4. Damaged file: stop the overlay, `adb shell run-as com.chess.overlay truncate -s 1000 files/maia3-79m-split-nopow.graph` (if `truncate` is missing, `dd if=/dev/zero of=files/maia3-79m-split-nopow.graph bs=1000 count=1` the same way), start. **Pass:** the graph is replaced (`AI_CHIP_GRAPH_REFRESHED` or `AI_CHIP_CACHE_RETRY`), the AI chip is in use, size equals the APK's asset again.

## Step 2. Whole suite

`run_check_suite.py`, `test_arrows_and_dots.py` and `levels_game.py` on both phones.
**Pass:** 20/20, pass, 0 late, as with 1.3.0. If a check fails only by a small delay, look whether F2 (first move one look later), F4 (arrow up to 3 s after a takeback) or F8 (result about 1 s later, arrow up to 2 s while a result is checked) explains it, and report it; don't change the check.

## Step 3. The fixes one by one (local test page unless said)

1. **F1 scroll.** With the arrow showing, scroll the page so the board moves, then stop. **Pass:** the arrow hides while the board moves and is on the right squares within about 1 s after it stops (`ARROW_MOVED_WITH_BOARD`); never on the old place.
2. **F2 start position.** a) Mid-game, show the start position for about 1 s (another tab or the page's reset), then go back. **Pass:** no `c2c4`/`e2e4` arrow, no `ucinewgame`; `STARTPOS_SEEN_ONCE` or `STARTPOS_GUARD` in the log. b) Same with the board flipped. c) Stop and start the overlay mid-game, then do a). d) A real new game is still found: **Pass:** `ucinewgame` and the first arrow within about 3 s.
3. **F3 recapture.** Play a capture and the recapture on the same square quickly, so both are on the board at the next look (the page's two-move button, or a premove in a bot game). **Pass:** `MOVE_PAIR_RECAPTURE`, the next `position` has both moves, no lost game.
4. **F4 look back.** Mid-game, tap back two moves, wait 5 s, go forward to the live move. **Pass:** no move of the live game rewritten (`LOOKBACK_KEPT`, then `LOOKBACK_FORWARD`), no `ucinewgame`, the arrow comes back. Then a real takeback in a bot game: **Pass:** the arrow for the new position shows within about 3 s (`LOOKBACK_ARROW_HELD`).
5. **F5 short game.** Start a game, end it after 1 or 2 moves (abort or resign), start a new one at once. **Pass:** `NEW_GAME_STARTPOS_CLOCKS_HELD`, `ucinewgame` and the first arrow within about 4 s.
6. **F7 unread clock.** In a clock game, hide one clock for a few moves (page setting, or cover it). **Pass:** the `go` lines have `wtime`/`btime` close to the real clocks (within a few seconds), not `movetime 3000`; `CLOCK_ESTIMATED` in the log.
7. **F8 texts that are not results.** Mid-game, put on the page in turn: "Friend 1 - 0 You", "White wins 54%", "Puzzle: White wins", "Last game: aborted". **Pass:** no entry in the Game Log, the arrows go on, `RESULT_BARE_SCORE_IGNORED` or `RESULT_NOT_CONFIRMED`. Then end 6 real games: resignation, checkmate, draw by agreement, repetition, opponent out of time, own time out. **Pass:** each in the Game Log with the right result and reason, within 5 s of it showing.
8. **F10 shade.** On your turn with the arrow showing, pull the notification shade over the board and let it go. **Pass:** the arrow is back within 1 s. Again, and let the opponent move while the shade is down. **Pass:** after the shade, the arrow is for the new position (`ARROW_WAITS_FOR_BOARD`).
9. **F11 pause.** Pause the overlay, wait for your turn, resume. **Pass:** `RESUME_EVAL`, a `go`, and the arrow within the usual time.
10. **F17.** In every game above, look for an arrow that appeared after your move for the move you just made. **Pass:** none; note the count of `ARROW_DROPPED_STALE` (it may be 0).
11. **Claude Code's fix 1.** Start the overlay and stop it while Moodfish is still loading, 20 times. **Pass:** no leftover engine process (`adb shell ps -A | grep -i -E "mfpy|stockfish|maia"` empty after each stop); `START_ABORTED_SHUTDOWN` may appear.
12. **Claude Code's fix 2.** Stop and start the overlay quickly, 10 times, playing one move each time. **Pass:** the AI chip is in use after each start (no `AI_CHIP_FALLBACK_CPU`); `AI_CHIP_STOP_SKIPPED` may appear.
13. **F18.** With the overlay stopped:
    ```sh
    adb shell am start -n com.chess.overlay/.MainActivity --ez bench_gpu_server true
    ```
    **Pass:** `BENCH_HOOK_REFUSED` and no server started. Then `adb shell run-as com.chess.overlay touch files/bench_hooks`, the same command: **Pass:** `BENCH_HOOK_ALLOWED`. Remove `files/bench_hooks` afterwards. (The bench hooks' default cache name is `maia_gpu_ctx.onnx`, one of the old files: it is deleted again at the next overlay start.)
14. **F6 and F12 risk.** On your turn, drag one of your pieces and hold it over another square for 3 s without letting go, then put it back. **Pass:** no `MOVE_USER` for it and no `go`. F6 doesn't look again on your own turn, so this should be as in 1.3.0. Note how many `STILL_SCREEN_RECHECK` lines a normal game has.

## Step 4. With the 1.4 switches (only after job 6 has passed them)

Turn on the battery switches that passed job 6 on that phone and repeat step 2 and F8's 6 endings from step 3. **Pass:** the same as with them off. With `battery_c2c3` on, a result on a still screen must have `STILL_SCREEN_RECHECK why=result` and be logged within 5 s.

## Clean up

Remove `files/bench_hooks`, `adb reverse --remove-all`, put screen timeout, brightness and `stayon` back. Keep the test build or install 1.3.0 again, as the owner says.

## Results (agy fills in)

| | Xiaomi 17 | OnePlus 13 |
|---|---|---|
| Step 1 old files, AI chip files, stamp, damaged file | | |
| Step 2 suite, arrows, levels | | |
| F1 scroll | | |
| F2 a, b, c, d | | |
| F3 recapture | | |
| F4 look back, takeback | | |
| F5 short game | | |
| F7 unread clock | | |
| F8 false texts, 6 endings | | |
| F10 shade | | |
| F11 pause | | |
| F17 count | | |
| CC1 20 stops | | |
| CC2 10 restarts | | |
| F18 refused, allowed | | |
| F12 drag hold, F6 count | | |
| Step 4 with 1.4 switches | | |

Then stop and report. Merging to `main`, the version number and the release wait for the owner.
