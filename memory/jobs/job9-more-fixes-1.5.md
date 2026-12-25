# Job 9 (more fixes for 1.5.0): what changed and what to test again

Branch `claude/1.5-more-fixes`, on top of `duet/1.5-fixes` `cec18a9`. Written 2026-12-25 after a review of `duet/1.5-fixes` by reading and by running the app's real code in the replay tool. App code and replay tests only: the engine files, the AI chip and engine start/stop code, the manifest, the switches and the version numbers are untouched. Nothing here has run on a phone.

## Order of work

1. Don't start the battery run yet: F20, F29, F30 and F34 change what C1 and C2+C3 do, so it would have to be repeated.
2. Commit and push `release/1.5.0` as it is, with the OnePlus results so far, bad ones too.
3. `git fetch && git merge origin/claude/1.5-more-fixes`. This branch doesn't touch `STATE.md` or `DECISIONS.md`. If app code conflicts, take this branch's side and note what was there.
4. On the PC: `run_replay.py --what fixes` and `--unit`. **Pass:** `PASS: 64 fix tests, 0 bad` and `OK (51 tests)`.
5. Rebuild as in job 8 (versionCode 7, versionName 1.5.0, same signing certificate, engine files unchanged) and install over the build on the phone.
6. OnePlus, all four battery switches on, C1 too: the steps under "What to run on the phone again".
7. Push the results. Then ask the owner to unplug the OnePlus and run `battery_run.py --switch all`. The script turns every switch off at its end: turn them on again.
8. The Xiaomi at bedtime, as in job 8, with the same build and the same steps, without the battery run.

Job 8's rules stay as they are, also for a switch that fails. If one has to stay off, take it out of `FILES` in `battery_run.py` for that run, so that the run measures what ships.

## What the OnePlus test of 25 Dec found (build without this branch)

- **C1, false texts** ("White wins 54%", "Puzzle: White wins", "Last game: aborted"): F29. The cause agy found is right.
- **C1, time-outs after a reload:** F34. The cause agy found is right.
- **Turning C1 off doesn't cure the time-outs.** On a page where nothing else moves, that build with C1 off never logged 47 of 64 time-outs in the replay tool; whether it does depends on the moment 0:00 falls on. On a page where something keeps moving it logged all 64. That is F20, and 1.3.0 has it too. So the passes at 2.39 and 2.42 s don't show that C1 off is enough.
- With both fixed, C1 goes on again. If it fails on this build, it stays off (job 8).
- **`ARROW_MOVED_WITH_BOARD` missing in F1:** not C9's buffering. That build never writes it after `ARROW_HIDDEN_BOARD_MOVED`; the arrow comes back without a line. F22 writes it.
- **Recordings, 146 pictures:** job 6 step 3 asks for at least 1,000 per phone, so that mark isn't met yet.
- **`meminfo`, 413,453 KB on and 387,562 KB off:** job 6 step 7.4 asks for "not higher than off", so that mark isn't met yet either. It was one reading each. By reading, the switches keep no more pictures in memory than 1.3.0 does.

## The commits

"New in 1.5" means 1.3.0 did not have the fault, or could not.

| Fix | Fault | Now | New in 1.5? | Log line |
|---|---|---|---|---|
| F20 | A result that comes less than 3 s after the last text scan, on a screen that then stays still, was not read until something changed. Leaving the page right after a result was first seen kept the app searching the still home screen 5 times a second. | The kept picture's text is read when the 3 s are over; the board isn't searched for it. | first part no, second yes | `STILL_SCREEN_RECHECK why=result_due` |
| F21 | C1 on: a result covered at the second look was never read again. | It is read again. | yes | |
| F22 | During a scroll the arrow blinked. | It stays hidden until two looks agree on the board's place. | yes | `ARROW_HIDDEN_BOARD_MOVED`, then `ARROW_MOVED_WITH_BOARD` |
| F23 | Result-like text that stays on the page held every arrow back 2 s and was read every second. | It is recognised as page text: at most one arrow waits about 1 s, and it is read every 3 s. | yes | `RESULT_TEXT_ON_PAGE` |
| F24 | A real new game was missed or 5 s late while an older game was kept: bot games without clocks after an overlay restart, after "Needs a new game" or with the other colour, and games whose first clock already ran. | Found at once, as in 1.3.0. | yes | `STARTPOS_GUARD_OFF reason=...` |
| F25 | Looking back at a move taught Moodfish a false increment for the rest of the game. | No increment is learned from a second clock read in one turn. | worse in 1.5 | |
| F26 | The opponent moved while the owner looked back two or more plies: "Needs a new game". | The game is kept. | no | `LOOKBACK_FORWARD ... (live game moved on)` |
| F27 | After a game aborted on move 1, the next game with the same first move was taken for it, so its result was not logged. | Logged. | yes | |
| F28 | An unread clock was estimated across a pause of several turns, far too high. | Not estimated then (`movetime 3000`, as in 1.3.0). | yes | |
| F29 | C1 on: text like "White wins 54%" ended a game with running clocks. | The clocks are compared with C1 on too. | yes | |
| F30 | C2+C3 on: after a slow text read, an old picture could be looked at in place of the screen (text already gone logged as a result, a played move taken back). | The newest picture is kept. | yes | |
| F31 | The arrow was lost when the board was covered in the instant Moodfish answered. | It shows when the board is back. | no | |
| F32 | A clock misread as 0:00 at the start of Moodfish's turn stayed in the Game Log as the result. | Play going on clears it; the real result replaces it. | no | `GAME_OVER_CLEARED`, `GAME_LOG_UPDATED` |
| F33 | A new game started before the second look lost the old game's result. | It is logged when the new game starts. | yes | `RESULT_THEN_NEW_GAME` |
| F34 | C1 on: a clock that jumped (a page reload) and then ran out was not read for up to 30 s, and on a still screen never. | A running clock is read at every scan, as in 1.3.0. C1 skips a clock read only while the clocks look as they did at the last one. | yes | |

## What the computer checked

- `--what fixes`: 64 pass. Every new test was also run on `cec18a9`: the tests for a fault of `cec18a9` fail there.
- `--unit`: 51 tests OK (two new ones for F34; no old one changed).
- Battery switches on this code: C1, and all four on, each against switches off, 153 games, 0 differences. C2+C3 alone: the same, before F34, which doesn't touch it.
- Against 1.3.0, switches off, 153 games: 0 differences no fix explains. Lost games 32 -> 22, results 56 -> 64, arrows 1,671 -> 1,827, `go` lines 1,685 -> 1,860, new games 257 -> 257.
- Against `cec18a9`, switches off: 101 games the same, 47 differ from a new log line on, 5 were looked at by hand: 4 are false increments that are gone (F25; those games have none), 1 logs a result 0.2 s later. In `random-81`, a page without clocks whose game was already lost, a glimpse of the start position starts a false new game, as in 1.3.0 (F24's trade).
- Time-outs at 384 moments (16 for each of: opponent or own clock, with or without a jump, a still or a busy page, switches off, C1, all four): every one logged, the slowest after 3.6 s. `cec18a9` at the same moments: 215 never logged and 12 later than 5 s.
- What F34 costs C1, over the 153 games: whole-screen reads stay 22% below switches off; the picture area read is 23% below (31% before F34), because running clocks are read again.
- With C2+C3 on, 73% fewer bytes are copied than with switches off (3 drawn clock games); it was 89% before F20.
- Not checked here: a phone, real ML Kit, the APK build (no Android SDK on that computer).

## What to run on the phone again

All four battery switches on. Not again if they passed: job 7 step 1, CC1 (3.11), CC2 (3.12) and F18 (3.13); that code is unchanged.

1. **Job 7 step 2** (whole suite) and **step 3** (the fixes one by one). Marks that change:
   - **3.1 (scroll):** the arrow is gone while the board moves, and `ARROW_MOVED_WITH_BOARD` comes once after it stops.
   - **3.7 (F8):** the four texts one by one, and all six endings. End two of the six games within 1 s after your own move, on a page where nothing else moves. Do both time-outs twice: with the reload, and with a clock that runs down from 40 s without a reload. Each result within 5 s.
2. **The new steps** below.
3. **Job 6 step 6.1 and 6.2** (C10 screenshots and window) and **step 7.1 and 7.2** (`FRAME_STATS`, 20 stops): `OverlayService.kt` and the picture handling changed.
4. **Recordings (job 6 steps 2 and 3), switches off:** more games until this phone has at least 1,000 pictures in total. A running clock gives about one picture a second, so that is about 15 more minutes of play. The three recordings from 25 Dec count, but play them back again on the new code with `--base HEAD`.
5. **`meminfo` (job 6 step 7.4):** three readings with the switches off and three with them on, in turn, each a minute after the same move of the same scripted game. Compare the medians. The mark stays "not higher than off". If it isn't met, find the switch, write the number down and go on: whether some extra memory is acceptable is the owner's decision.

The new steps, on the local page or against a bot:

1. **Bot game without clocks after a restart.** Leave a game unfinished, stop and start the overlay, then start a new game as Black in which the bot moves within 2 s. **Pass:** `NEW_GAME`, `MOVE_OPP`, an arrow; no "Needs a new game".
2. **Look back in a 10+0 game**, once on your turn and once on the opponent's, for 3 s each. **Pass:** every later `go` has `winc 0 binc 0`.
3. **Opponent moves while you look back three plies.** Return to the live move. **Pass:** `LOOKBACK_FORWARD`, the arrow for the live position, no "Needs a new game".
4. **Quick rematch:** end a game, start the next one as soon as `RESULT_SEEN_ONCE` is in the log. **Pass:** the old game is in the Game Log with the right result.
5. **Leave the page** for the home screen within 1 s after a result shows, wait 1 minute. **Pass:** `FRAME_STATS` shows `no_board` below 30 for that minute.

If a step fails, save the log, write it down and follow job 8's rule 11.

## For DECISIONS.md (add when merging)

- 2026-12-25 | 1.5.0 also gets F20-F34 from `claude/1.5-more-fixes` | A second review found faults the phone steps would miss, several of them not in 1.3.0; it is the last version.
- 2026-12-25 | C1 goes on again after F29 and F34; it stays off if it fails once more on the phone | The OnePlus test found both faults on the build without them.
- 2026-12-25 | F34: C1 reads a running clock at every scan, as in 1.3.0 | A bound from an older reading fails when a clock jumps; the small clock reads cost little beside the whole-screen reads C1 still saves.
- 2026-12-25 | F24: without readable clocks, an older kept game no longer holds a start position back for 5 s | A bot's first move in those 5 s lost the whole new game; a false new game at a glimpse comes back from the stash.
- 2026-12-25 | F20: with C2+C3 on, the picture is copied while a text read is due | Without it a result on a still screen is never read; it costs part of the copying C2+C3 saves (89% -> 73%).
- 2026-12-25 | Left as in 1.3.0: a same-colour bot game without clocks started while the old game still counts as unfinished waits 5 s; a capture and recapture on one square on a still page without clocks is seen only when something else changes | Fixing them needs larger changes.
