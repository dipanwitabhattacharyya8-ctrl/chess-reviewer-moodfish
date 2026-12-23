# CHECK-1.3.md: bug hunt in app 1.3.0 (main `722d203`), for 1.5

Report only: no code was changed. All app code was read. Paths are in `overlay-reviewer/app/src/main/java/com/chess/overlay/` unless noted. Worst first.

**How it was checked.** The real 1.3.0 Kotlin files (tracker, vision, clock reader, engine wrapper, overlay service) were compiled and run on a computer, against small stand-ins for Android, a drawn board, scripted clock text and a scripted UCI engine. No phone, ML Kit, real Moodfish engine or APK build was involved.
- **Proven**: the fault happened in that run, or a real function gave the wrong value.
- **Proven by reading**: the code can only do this, but it was not run.
- **Suspected**: possible in the code, not shown to happen.

"Proven" says what the code does with a given screen. How often a phone shows that screen is a separate question, and is marked where it matters.

**Count: 19 app findings** (4 High, 7 Medium, 8 Low) **and 1 test fault.** 15 proven, 2 proven by reading (F18, half of F19), 2 suspected (F12, F17).

## Answers to the three questions

**1. Can a wrong arrow still show? Yes. F1, F2, F4 and F6 are proven, F17 is suspected.** The 21 Dec fix works in a normally tracked game (tested), but it is skipped in four states (F2).
- The 21 Dec case, on v1.0.0 code: one 0.45 s look at the start position, clocks still running, gave `SHOW_MOVE c2c4 plies=0`, then `NEEDS_NEW_GAME`, then no more log lines. That is the pattern in STATE.md. One captured frame of the start position is enough.
- Still not proven: what put the start position on the screen. A page reload or reconnect that draws the start position first, or a jump to the first move, would do it.
- v1.0.0 also clears the arrow when it logs `NEEDS_NEW_GAME` (15:50:55). So the arrow was probably seen just before that and reported at 15:58. If it was really on screen at 15:58, there is a path I have not found.

**2. Can 1.3's thinking time alone make `MG_startpos_6s` miss its 20 s? Yes (T1).** No missed tap is needed. At that exact position (8 plies, 10+0, about 9:27 left, opponent took about 10 s), v3.6's own wait code and the real thinking-time model give:

| Level | Median wait | No arrow within 20 s |
|---|---|---|
| 400 | 11.7 s | 21% |
| 600 | 12.1 s | 23% |
| 1200 | 6.7 s | 7% |
| 1500 | 6.2 s | 5.5% |
| 1800 | 4.8 s | 3.5% |
| 2200 | 7.9 s | 15% |
| 2600 | 8.8 s | 19% |
| 3000 | 8.3 s | 18% |

  The odds come from 40,000 draws per level. Board Delay (2.3 s) is taken off and 1.2 s is allowed for the app to see the move; 0.8 to 1.8 s changes little. If the private book knows this position, the wait is shorter and the chance lower. A long think and a missed `f8e7` tap give the same five result flags as the Xiaomi r4 run (both were run), so the saved JSON cannot tell them apart. The phone log can: `MOVE_OPP f8e7` is there after a long think and missing after a missed tap. The re-run that passed proves nothing, since most runs pass. The same applies to `plies=6` in `MG_startpos_1s` (about 2 to 10%).

**3. The low-clock quirk is real but harmless (F16).** The app does send 2.8 s as 0.8 s and 2.0 s as 1.6 s. Through v3.6's own code, a move at any clock from 1 to 4 s gets a search budget of 10 to 17 ms and a think time of at most 0.3 s (15% of the clock sent). Board Delay then cancels the wait. The phone runs agree: 149 to 166 ms for every low clock in `check_suite_xi_v130_r4.json`. It changes what Moodfish is told, not when it moves.

## High

**F1. The arrow stays put when the board moves. Proven.** `OverlayService.kt:742-763`, `ScreenBoardTracker.kt:495`
- Why: the arrow is placed once, when it is shown. The tracker updates `boardBounds` on every frame, but nothing moves the arrow. The 4-square check (:510) compares squares, not positions, so it sees no problem.
- Trigger: the page scrolls, or the browser's address bar slides in or out, while an arrow shows. In the run the board moved down one square and the `a2a3` arrow stayed for 3 s, now pointing from a3.
- Fix: keep the bounds the arrow was drawn for. When a frame's bounds differ by more than about 4 px, redraw the arrow at the new place, or hide it until two frames agree.

**F2. The start-position guard is skipped in four states, so `c2c4` can still show mid-game. Proven, all four.** `ScreenBoardTracker.kt:531-533`, `:627`
- Why: `inMidGame` needs `vision.isCalibrated`, the same orientation, `!needsNewGame`, `!gameOver` and `!gameResigned`. If any fails, one frame of the start position starts a new game with no clock check, sends `ucinewgame` and shows the first-move arrow.
- Trigger, each with a glimpse of the start position while the clocks still run:
  - a. The overlay was restarted and the game resumed. `isCalibrated` stays false for the rest of that game.
  - b. You play Black and the page draws White's side first.
  - c. Moodfish has resigned and you play on, or the app wrongly thinks the game ended (F8).
  - d. The app already says "Needs a new game".
- Result: in (a) and (b) the game comes back when the board does. In (c) the old game isn't stashed (:627), so it is lost for good. In all four, Moodfish counts an extra game.
- Fix: use the clock check (or the 5 s hold) whenever an unfinished game is tracked or stashed, in either orientation. Need two matching frames before any new game. Calibrate again on resume. Stash the game in (c) too.

**F3. A capture and an instant recapture lose the game. Proven.** `BoardVisionEngine.kt:687-710`
- Why: when two moves land in one look, the search tries only squares whose colour changed. After exd5 Qxd5, d5 is Black before and after, so d5 is never tried.
- Trigger: you capture, and a bot or a premove recaptures on that square within about 0.4 s. In the run, `NEEDS_NEW_GAME` came after 3 s, and the stash can't help because the board is two moves on.
- Fix: also try enemy-held squares that the first mover can capture on and the second mover can retake on. If more than one pair fits, keep today's behaviour. In 1,046 recaptures from random games, 95% had exactly one fit.

**F4. Looking back at earlier moves rewrites the live game. Proven.** `ScreenBoardTracker.kt:817-845`
- Why: any earlier position counts as a takeback. The moves after it are deleted, and if it was your turn there, Moodfish thinks and shows an arrow for the old position.
- Trigger: at ply 8, look back to ply 4, then jump to the live position. The run showed an arrow for ply 4, then "Needs a new game" after 3 s. The stash holds only the shortened game, so tracking can't recover. One step back and forward survives, but Moodfish thinks twice.
- Fix: keep the removed moves until a different move is played. If the board matches the longer game again, restore it. While looking back, show no arrow unless the takeback is confirmed (clock running on that side, or about 3 s).

## Medium

**F5. A new game right after a very short one is ignored. Proven.** `ScreenBoardTracker.kt:1140-1163`
- Why: a clock reset counts only if a clock had dropped more than 3 s below its start. The other test needs a different starting time.
- Trigger: a game stops after a move or two (abort, or a quick restart) with both clocks near 10:00, and the next is also 10+0. The run logged `STARTPOS_IGNORED_CLOCKS` for as long as the board stayed. No arrow came, and after 1.d4 the app said "Needs a new game". If the page shows "aborted" and it is read, this doesn't happen.
- Fix: if the start position holds for about 3 s with both clocks within 1 s of the start and neither running, start a new game.

**F6. On a still screen, the last move can go unseen. Proven; how often is unknown.** `ScreenBoardTracker.kt:471-474`, `:739-744`
- Why: a move needs two matching frames, but Android sends a frame only when the screen changes, and the code stops when there is none. A phone log had 262 empty polls out of 287 in a minute.
- Trigger: no ticking clock, and the final picture arrives as one frame. In the run a move sat unseen for 6 s with the old arrow still up, until one more frame came. With a clock that ticks once a second it only adds up to 1 s.
- Fix: if a first match is waiting and no new frame comes, check the last picture again and accept it. C2/C3 in 1.4 must keep that picture available. This makes some moves register sooner, so it belongs in 1.5, not 1.4.

**F7. One unreadable clock at low time makes Moodfish think 3 s. Proven for the code path; how often is unknown.** `ScreenBoardTracker.kt:1365-1369`, `ChessEngine.kt:455-459`
- Why: if either clock can't be read, the app sends `go movetime 3000`, even when the last reading was 6 s.
- Trigger: OCR drops the dot ("0:053") or one clock is covered. The run sent `go movetime 3000` with about 5 s left.
- Fix: in a game with a clock, use the last reading minus the time that passed, or read once more. Use `movetime` only when no clock was ever seen.

**F8. Ordinary text on the page can end the game. Proven.** `GameResultReader.kt:57-66`, `:78`, `:137`, `ScreenBoardTracker.kt:387-398`
- Why: the whole screen is searched for phrases, with no check that the game is over.
- Trigger: "Friend 1 - 0 You" (a series score) was read as "Moodfish won". So were "White wins 54%" and "Puzzle: White wins". "Last game: aborted" was read as "Game aborted". That move got no arrow, a false result went into the Game Log, the real result can't be logged later, and F2(c) opened up.
- Fix: need the same result in two scans about 1 s apart with the board unchanged and no clock running. Ignore bare scores unless a word like "won" or "resigned" is next to them. Clear `gameOver` when a legal move follows.

**F9. Increments of 1 and 2 s are never learned. Proven, with modelled move times.** `ClockReader.kt:294-307`
- Why: 1.2.0 raised the bar to 2.5 s to stop false increments. A 2 s increment gives about 2 s of gain, so it can't pass, except when a whole turn takes under about 1.5 s. Your median is 2.3 s after the arrow alone.
- Trigger: any +1 or +2 game. In 32 (+1) and 39 (+2) modelled turns the app stayed at 0. +3 was right from turn 4; +5 was read as 4.
- Effect: Moodfish thinks it has less time than it does, and reads the opponent's time 1 to 2 s short.
- Fix: collect the gain over the last 5 turns and take the median. Accept 1 or 2 s only if at least 4 agree within 0.7 s. Test against the 152 clock lines of 21 Dec, which must give 0 false increments.

**F10. After the board is covered, the arrow doesn't come back. Proven.** `OverlayService.kt:714-740`, `ScreenBoardTracker.kt:501-504`
- Trigger: pull the notification shade over the board for a second during your turn, or have the move arrive while it is down. In the run there was no arrow 3 to 4 s after the board was back. The bubble says "move ready", and a tap shows it.
- Fix: when the board is visible again and matches the stored move's position, show the arrow again.

**F11. Resuming from pause on your turn gives no move. Proven.** `OverlayService.kt:582-595`, `ScreenBoardTracker.kt:1283-1287`
- Trigger: long-press to pause, the opponent moves, long-press to resume. No search starts until your next turn.
- Fix: on resume, if it is your turn and no move is stored, start the search with a fresh clock reading.

## Low

**F12. A piece held over a square can count as played. Suspected on a phone.** `ScreenBoardTracker.kt:777-797`
- Trigger: you hold a pawn over d3 for about 0.4 s, then drop it on d4. When the held piece reads as standing on d3, the run logged `d2d3`, then lost the game. Whether a lifted piece reads that way needs a phone check.
- Fix: if your last move's piece then stands on another legal square from the same start, replace the move.

**F13. The clock sent can be old after a wait. Proven.** `ClockReader.kt:36`, `:316`, `ChessEngine.kt:408-456`
- Trigger: the overlay restarts mid-game. The clock is read, then the search waits for the engine to load. With a 6 s load the run sent 27.4 s (29.4 s read) when the real clock had about 24 s. The age is counted from after the OCR, not from the picture.
- Fix: store the capture time and subtract the wait just before `go`.

**F14. A finished game gets a new arrow after the overlay restarts. Proven.** `ScreenBoardTracker.kt:979-987`
- Trigger: the game ends by resignation or time, and you restart the overlay with that board on screen.
- Fix: if the saved game has a logged result, resume it as over.

**F15. A fast repetition is treated as a takeback. Proven.** `ScreenBoardTracker.kt:817-829`
- Trigger: both sides move back within one look. The position and arrow are right, but two moves drop out of the list, so Moodfish can't see the repetition.
- Fix: try the two-move check before the takeback check when the position is exactly two moves away.

**F16. The low-clock step. Proven, harmless (answer 3).** `ClockReader.kt:272-280`
- Fix: send `max(clock - 2000, clock / 5)`, at least 1 ms. It has no jump: 2.8 s gives 0.8, 2.5 gives 0.5, 2.0 gives 0.4. `compute_reported_clock_ms` in `run_check_suite.py:287` needs the same change.

**F17. An arrow can appear just after you have moved. Suspected.** `ScreenBoardTracker.kt:1380-1430`
- Why: the "is this still current?" check and the drawing are separate steps, with two log writes between them. If your move is seen in that gap, the old arrow is drawn last and stays, because a move changes only 2 squares and hiding needs 4.
- Not triggered in 16 forced overlaps, so it is rare at most.
- Fix: pass the turn number with the arrow and check it again on the main thread, just before drawing.

**F18. A test hook is open to other apps. Proven by reading.** `MainActivity.kt:78-118`, `AndroidManifest.xml:28`
- Any app on the phone can open the main screen with `bench_gpu_server` set and replace the running AI-chip server.
- Fix: allow it in debug builds only.

**F19. Engine left off or without the AI chip.** `ChessEngine.kt:425-427`, `:593-597`, `:796`
- Proven by reading: after a skipped low-clock retry, Moodfish stays off until your next turn, which then pays the 2 to 3 s start. Fix: restart it during the opponent's turn.
- Suspected: stop and restart the overlay within about 1.3 s, and the old engine's shutdown can stop the new AI-chip server, because both share one. Fix: stop it only if this engine started it.

## Test fault

**T1. `MG_startpos_6s` and `MG_startpos_1s` fail by chance. Proven.** `verification/run_check_suite.py:980`, `:961`
- Why: they wait 20 s for the arrow, but what they test is that the game is kept. A longer limit only lowers the odds: at level 400, 7% still miss at 35 s and 2% at 60 s.
- Fix: pass when the log shows `MOVE_OPP f8e7` within 5 s and then `>>> position startpos moves` with all 8 moves and a `>>> go`. If `MOVE_OPP f8e7` is missing, report a missed tap and play it again once. The other checks stay.

## Not tested here
- Real phones: capture timing, how often F6, F7, F8 and F12 happen, ML Kit's reading, animations, HyperOS and ColorOS behaviour.
- The real engine binary, NPU and private book, style and think-time files. The T1 odds assume the book doesn't know the position.
- Whether v3.5 in app 1.2.0 had the same odds: its ordinary waits use the private file.
- The Xiaomi r4 log, which isn't in the repo. If it was kept, search it for `MOVE_OPP f8e7`.

## Looked at and dropped
- Timestamps from several threads in `UciLogger`: 160,000 lines from 8 threads, no errors.
- Stopping the overlay while a clock is being read: the wait is cancelled first, so no freeze is expected (reading only).

## For the owner to choose
1. **Scope of 1.5.** Pick: F1 to F11, then F16 because it is one line. The other Low ones only if time allows.
2. **The test.** RULES.md 7 says no test changes without telling you. Pick: change T1 as above, before 1.4's phone runs, or it will keep failing by chance.
