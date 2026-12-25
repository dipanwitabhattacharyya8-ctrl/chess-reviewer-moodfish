# Job 9 (more fixes for 1.5.0): what changed and what to test again

Branch `claude/1.5-more-fixes`, on top of `duet/1.5-fixes` `cec18a9`. Written 2026-12-25 after a review of `duet/1.5-fixes` by reading and by running the app's real code in the replay tool. App code and replay tests only: the engine files, the AI chip and engine start/stop code, the manifest, the switches and the version numbers are untouched. Nothing here has run on a phone.

## Take it in

1. In `release/1.5.0`: `git fetch && git merge origin/claude/1.5-more-fixes`. If `STATE.md` or `DECISIONS.md` conflict, keep both sides' notes.
2. On the PC: `run_replay.py --what fixes` and `--unit`. **Pass:** `PASS: 58 fix tests, 0 bad` and `OK (49 tests)`.
3. Rebuild as in job 8 and install over the build on the phone.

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

## What the computer checked

- `--what fixes`: 58 pass. Every new test was also run on `cec18a9`: the tests for a fault of `cec18a9` fail there.
- `--unit`: 49 tests OK.
- Battery switches on this code: C1, C2+C3 and all four on, each against switches off, 153 games, 0 differences.
- Against 1.3.0, switches off, 153 games: 0 differences no fix explains. Lost games 32 -> 22, results 56 -> 64, arrows 1,671 -> 1,827, `go` lines 1,685 -> 1,860, new games 257 -> 257.
- Against `cec18a9`, switches off: 101 games the same, 47 differ from a new log line on, 5 were looked at by hand: 4 are false increments that are gone (F25; those games have none), 1 logs a result 0.2 s later. In `random-81`, a page without clocks whose game was already lost, a glimpse of the start position starts a false new game, as in 1.3.0 (F24's trade).
- With C2+C3 on, 73% fewer bytes are copied than with switches off (3 drawn clock games); it was 89% before F20.
- Not checked here: a phone, real ML Kit, the APK build (no Android SDK on that computer).

## What to run on the phone again

Everything that depends on `ScreenBoardTracker.kt` has to pass on the new build, all four battery switches on (job 8): job 7 steps 2 and 3, and the battery run, because C2+C3 now copies the picture between two text scans. Step 1, CC1, CC2 and F18 don't need repeating if they passed: that code is unchanged.

Pass marks that change in job 7:

- **Step 0.4:** `58 fix tests`, not 23.
- **Step 3.1 (scroll):** the arrow is gone while the board moves, and `ARROW_MOVED_WITH_BOARD` comes once after it stops.
- **Step 3.7 (F8):** the four texts also with all switches on. End two of the six games within 1 s after your own move, on a page where nothing else moves; each result still within 5 s.

New steps, on the local page or against a bot:

1. **Bot game without clocks after a restart.** Leave a game unfinished, stop and start the overlay, then start a new game as Black in which the bot moves within 2 s. **Pass:** `NEW_GAME`, `MOVE_OPP`, an arrow; no "Needs a new game".
2. **Look back in a 10+0 game**, once on your turn and once on the opponent's, for 3 s each. **Pass:** every later `go` has `winc 0 binc 0`.
3. **Opponent moves while you look back three plies.** Return to the live move. **Pass:** `LOOKBACK_FORWARD`, the arrow for the live position, no "Needs a new game".
4. **Quick rematch:** end a game, start the next one as soon as `RESULT_SEEN_ONCE` is in the log. **Pass:** the old game is in the Game Log with the right result.
5. **Leave the page** for the home screen within 1 s after a result shows, wait 1 minute. **Pass:** `FRAME_STATS` shows `no_board` below 30 for that minute.

If a step fails, save the log, write it down and follow job 8's rule 11.

## For DECISIONS.md (add when merging)

- 2026-12-25 | 1.5.0 also gets F20-F33 from `claude/1.5-more-fixes` | A second review found faults the phone steps would miss, several of them not in 1.3.0; it is the last version.
- 2026-12-25 | F24: without readable clocks, an older kept game no longer holds a start position back for 5 s | A bot's first move in those 5 s lost the whole new game; a false new game at a glimpse comes back from the stash.
- 2026-12-25 | F20: with C2+C3 on, the picture is copied while a text read is due | Without it a result on a still screen is never read; it costs part of the copying C2+C3 saves (89% -> 73%).
- 2026-12-25 | Left as in 1.3.0: a same-colour bot game without clocks started while the old game still counts as unfinished waits 5 s; a capture and recapture on one square on a still page without clocks is seen only when something else changes | Fixing them needs larger changes.
