# Moodfish bug check: Fable

App `28db13b` (branch `app/moods`), engine `cf2180a`. Read: every Kotlin file in `overlay-reviewer/app/src/main`, the manifest,
`tools/`, the engine where the app talks to it. No phone was used. Nothing was fixed.

## 1. Verdict

In games with running clocks the app follows the board soundly: all its own tests pass (71 unit, 66 fix, 153 replayed games), and apart
from two small debug-mode leftovers (F6, F7) I found no way for a move or a name to reach a file, Android's log or another app. The faults I could prove are in the corners: a game
**without clocks on a page where nothing else moves** can fall behind for good with an old arrow left on screen (F1), an engine that
hangs once costs the arrows for almost the rest of the game (F2), and a covered board teaches the app an increment the game doesn't
have (F3). Two things agreed last night deserve a look on the phone before he plays: a locked screen probably ends the overlay, and
since last night that means no arrows for the rest of that game (F9); and on a long evening the moods sink to 200 Elo under the level (F10).

## 2. Findings, worst first

All commands: `B=/home/amitava/projects/bugcheck-1227`. My tests are in `fable/copy` (`verification/replay/src/Fixes.kt`, ids FB/FA/FS,
and `app/src/test/.../FableBugCheckTest.kt`). Each FB/FA test **fails because of the fault**. File and line are in
`overlay-reviewer/app/src/main/java/com/chess/overlay/`.

### F1. Without clocks on a still page, the app falls behind when the opponent takes the piece he just moved, and an old arrow stays
- **What he sees:** a local game or a bot game with no clocks, on a page where nothing else moves. He moves a piece, the opponent
  takes it (as Black: 1.e4 d5 2.exd5; as White: 1.e4 d5 2.Bc4 dxc4). The app still shows the arrow for the position *before* his
  move (in the test: `e7e5` after 1.e4 d5 2.exd5) and has not noticed either move. If he now **taps** a piece, the app catches up.
  If he **drags** his next move, it never catches up: three moves later it still has 1 move of 7, shows no arrow and no message;
  two minutes later still nothing. (By reading: "Needs a new game" comes after 8 more looks that don't fit, about one a minute.)
- **How bad:** A (old arrow over a new position; game lost track of). It can happen several times a game, but only in games without clocks on a
  still page. With running clocks it can't happen (the clock redraws the screen every second).
- **Cause:** every board change needs two identical looks (`ScreenBoardTracker.kt:1218-1224`), but Android sends a picture only when
  the screen changes. The second look on a still screen is made only on the opponent's turn (`stillScreenWait`, `:1633-1643`). His own
  move is therefore seen once and not counted; when the reply comes the app still believes it's his turn, so again no second look.
  An ordinary reply is rescued by accident: 4 changed squares hide the arrow (`:887-893`), which changes the screen. A capture on
  the square he moved to changes only 3 (or 2), so nothing rescues it.
- **Proof:** PROVEN. `$B/bin/replay $B/fable/copy --what fixes --only still-page` → `FB1 moved-piece-taken-white/-black`,
  `FB1 then-he-drags-on`, `FB1 drags-on-two-minutes-later` fail; `FS1 plain-moves-*` and `FS1 then-he-taps-a-piece` pass.
- **Since:** older (as in 1.3.0; untouched last night). `DECISIONS.md` 2026-12-25 accepts only "capture and recapture on one square
  is seen when something else changes"; it is wider than that and doesn't always recover.
- **Fix:** when a second look is missing and the last picture differs from the tracked position by a legal move *pair*, look again
  at the kept picture as on the opponent's turn (a held piece mid-drag is never a legal pair); and hide the arrow as soon as his own
  move is seen once.

### F2. If the engine hangs once, there are no arrows until his clock has run down
- **What he sees:** the engine stops answering during one of his turns. He moves by himself; from then on the app stays at
  "thinking" and no arrow comes: in the test, none 60 s into the next turn with 8:53 left on his clock. The app waits
  `his clock + 10 s` (10 minutes in a 10+0 game) before it restarts the engine. Stopping and starting the overlay brings the engine
  back but, since last night, forgets the game (F9).
- **How bad:** A (hang), rare: it needs an engine fault. I have no case of the real engine hanging; an engine that *dies* is noticed
  at once and restarted (sound).
- **Cause:** `ChessEngine.kt:641-645` sets the wait to `max(30 s, clock + 10 s)` and `:674-676` waits that long even after
  `requestStop()` (`:136-150`) has sent "stop", which a healthy engine answers at once. Every later turn queues behind it.
- **Proof:** PROVEN with a stand-in engine that answers neither the search nor "stop":
  `$B/bin/replay $B/fable/copy --what fixes --only engine-hangs-once`. On the phone it would need the engine process frozen (section 5).
- **Since:** older (2026-12-20).
- **Fix:** once "stop" is sent, give the engine about 5 s to answer, then restart it.

### F3. A board covered right after his move makes the app invent an increment for the rest of the game
- **What he sees:** a 5+0 game. Right after his move he pulls down the notification shade, looks at another app, or a pop-up covers
  the board for a few seconds. From then on Moodfish is told `winc 7000 binc 7000` (6 s covered) or `winc 5000` (20 s away while
  the opponent answered), in every later move of that game. Moodfish plans with time he doesn't get: slower arrows, a worse clock.
- **How bad:** B, sometimes (each time the board is hidden for 2.5 s or more just after his move).
- **Cause:** the app measures his thinking time up to the moment it *sees* his move (`ScreenBoardTracker.kt:1296`, `:1377`). Seen
  late, the time is too long, and `ClockReader.inferIncrementMs` (`ClockReader.kt:304-327`) reads the difference as an increment of
  1-60 s. An increment is never taken back within a game (`:2127-2134`).
- **Proof:** PROVEN. `$B/bin/replay $B/fable/copy --what fixes --only FB2` (both tests fail with the `go` line).
- **Since:** older (threshold last changed 2026-12-22).
- **Fix:** learn no increment from a turn in which the board was not seen for more than a second (or the move came as a pair after
  a gap), and require the same increment twice before believing it.

### F4. After pausing and resuming in the same position there is no arrow
- **What he sees:** an arrow is shown; he long-presses the bubble (pause), long-presses again (resume): "Moodfish Overlay active",
  but no arrow. A tap on the bubble shows it.
- **How bad:** C, every time he does this.
- **Cause:** `ScreenBoardTracker.kt:375`: on resume nothing is done when a move is already there (`currentReview != null`), and
  `OverlayService.kt:672-686` doesn't draw it again.
- **Proof:** PROVEN. `$B/bin/replay $B/fable/copy --what fixes --only no-arrow-after-pause`. **Since:** older.
- **Fix:** on resume, show the ready move again if it still fits the board.

### F5. A checkmate is listed as "resignation" when the word "Resign" is anywhere on the page
- **What he sees:** in the app's game list the ending says resignation though it was mate (the result itself is right).
- **How bad:** C. **Cause:** `GameResultReader.kt:92` and `:192-204` search the whole page's text, and "resign" comes first.
- **Proof:** PROVEN. `$B/bin/replay $B/fable/copy --unit` → `aCheckmateIsNotCalledAResignation` fails. **Since:** older.
- **Fix:** look for the reason only in the lines next to the result.

### F6. "Debug off" can leave a few moves in memory
- **What happens:** debug mode keeps moves in memory; switching it off should forget them. A line logged at that instant keeps its
  move (8-9 lines in 300 tries) until the overlay stops; `dumpsys ... since N` would print it. Memory only, never a file.
- **How bad:** C, and only for whoever uses debug mode. **Cause:** `Events.kt:44-52` reads `debug` outside the lock.
- **Proof:** PROVEN. `--unit` → `debugOffForgetsEveryMove` fails (a race, so the count varies). **Since:** last night's change.
- **Fix:** read `debug` inside the lock.

### F7. Old screen recordings are not part of last night's clean-up
- **What happens:** `files/replay/<time>/` (whole-screen pictures and moves, written only by a debug build with the recording flag
  set) is not in `OldGameFiles` (`GameLog.kt:49-55`), and a running recording goes on after "debug off" until the overlay stops.
- **How bad:** C; only on a phone where recording was ever switched on. **Proof:** READ; `adb shell run-as com.chess.overlay ls
  files/replay` on each phone would show whether any exist. **Since:** last night (the clean-up). **Fix:** delete that folder too.

### Agreed in `memory/DECISIONS.md`, but it does harm (listed apart)

**F8. Still page without clocks, as agreed 2026-12-24/25.** He takes and the opponent retakes on the same square: same picture as F1
(old arrow, two moves behind). And after any own move on such a page the arrow he just followed stays until the reply.
PROVEN: `--only FA1` (2 tests fail). The fix of F1 covers both.

**F9. "Stopping the overlay forgets everything" (2026-12-27) turns every stop in mid-game into a game without arrows.** A game
joined in the middle always ends in "Needs a new game" (the code to rebuild a position, `BoardVisionEngine.kt:394`, is never
called). Until last night a restarted overlay took the saved game back. Now anything that stops it mid-game costs the rest of that
game: Android ending the capture, the app being killed for memory, or the screen being locked. Android 15 QPR1 and later end
screen capture when the phone locks (developer.android.com/media/grow/media-projection and androidauthority.com/android-15-qpr1-stop-screen-shares-3489652; not tried on these phones), the app then
stops itself (`OverlayService.kt:233-234`), and nothing keeps the screen on. PROVEN for the forgetting (the app's own test
`MEM restart-forgets-the-game`); the lock needs the phone (section 5). How bad: A if the lock does end it. A fix that keeps the
promise: on a stop the app didn't ask for, keep the game in memory for a few minutes while the app's process lives.

**F10. Moods on a long evening.** Tiredness grows 10 Elo a game from the third; a 5-minute break halves it, 30 minutes away start afresh. With games
one after the other (usual character, no results): game 6 is -8, game 10 -48, game 15 -98, game 20 -148, from game 26 the floor of
-200; thinking time is at its 90 % limit from game 12. PROVEN: `--unit` → `aLongEveningStaysNearTheLevel` fails with the list.
Since last night. If unwanted: cap tiredness (say at 60 Elo).

## 3. Checked and found sound

- Chess rules (`ChessBoardState`): moves, castling, en passant, promotion, mate and stalemate: read, 71 unit tests pass.
- One move, two moves at once, capture and recapture read from colours (`BoardVisionEngine`): read; replay passes.
- Both sides, start position guards, new game, rematch, takeback, result read twice, clock at zero: read; 66 fix tests pass.
- An arrow for an old position after a new game or a move during thinking: guarded by a counter checked before clocks and before drawing.
- Clock state, increment and result are reset for each game; a late evaluation of the old game gives up before writing (by reading).
- Engine: start, death, restart, kill of the whole process tree, update zip with strikes and fall-back: read; fix tests pass.
- Moods reach the engine as it expects (`"<Elo> <percent>"`, `<empty>`), are sent again after a restart, and both sides clamp.
- Stop of the overlay against a clock read in progress: no deadlock (the scan is cancelled before the wait).
- Privacy, files: fault files hold only scrubbed lines; the three old game files are deleted; this repository's history (83 commits)
  shows no other game file name; the engine on the phone writes no log, no session, no game.
- Privacy, elsewhere: no Android log call, toast, notification or exception message carries a move or screen text; a crash is
  recorded as class and line; the service isn't exported; no network permission; no backup.
- Events and fault files from 8 writer threads with readers, clears and saves: in order, never over 2,000, at most 5 files.
- Settings: level is clamped and stepped before the slider gets it; its stored type never changed; missing values have defaults.
- Tile on Android 14+: uses the PendingIntent form. Overlay windows are added once, inside a try.
- `tools/collect_faults.py` (its 16 tests pass), `push_engine.py`, `push_brain.py`: read, no fault found.
- Memory over an evening, by reading: events, game list (100), fault files (5), history are all bounded.

## 4. Tests run

| What | Command (`$B/bin/replay $B/fable/copy …`) | Result |
|---|---|---|
| Unit tests, unchanged copy | `--unit` | 71 pass |
| Fix tests, the app's own | `--what fixes` | 66 of 66 pass |
| Quick replay | `--what quick` | PASS, 40 games, 0 unexplained differences |
| Full replay | (no option) | PASS, 153 games, 0 unexplained differences |
| My replay tests | `--what fixes --only FB` / `FA1` / `FS1` | FB1 ×4, FB2 ×2, FB3, FB4, FA1 ×2 fail (the faults); FS1 ×3 pass |
| My unit tests | `--unit` | 75 run: 72 pass, 3 fail (F5, F6, F10) |
| Fault collector | `python3 tools/test_collect_faults.py` | 16 pass |

Logs: `fable/unit-baseline.log`, `run-quick.log`, `run-full.log`, `final-fixes.log`, `final-unit.log`.
`fable/dbg.sh ARGS` runs a test with the app's log printed.

## 5. What I couldn't check (needs the test phone; never the Xiaomi, never `logcat -c`)

State is read with `adb shell dumpsys activity service com.chess.overlay/.OverlayService` (`board: plies`, `arrow`, events).

1. **F9, first:** start the overlay, play 4 moves, press the power button, wait 10 s, unlock. Is the notification "Moodfish
   Overlay Running" gone? Start the overlay again: does it say "Needs a new game"? Also: leave the screen untouched until it turns
   off by itself during a game.
2. **F1:** a local game without clocks, overlay on, playing Black from the bottom: 1.e4, wait for the arrow, play d5, then exd5
   for White. Does the old arrow stay, and does `plies` stay 1? Then drag the queen to d5 and play on: does it ever catch up?
   Whether his site's local and bot games show clocks or anything moving decides how often this happens.
3. **F3:** a 5+0 game; right after a move pull the shade down for 6 s. Then look in the events for `>>> go … winc` other than 0.
4. **F2:** during a search, freeze the engine (`run-as com.chess.overlay kill -STOP <engine pid>`), move on, and time the next
   arrow; `kill -CONT` afterwards. Only if freezing a process on the test phone is wanted.
5. **F4:** long-press twice with an arrow shown.
6. Not looked at at all on a device: rotation and split screen (by reading: in landscape no board is found, no wrong arrow),
   capture ended by the system, overlay permission taken away, little memory, the app killed, tile tapped twice quickly,
   Android 14-17 rules, real engine speed and memory over many games, real ML Kit clock reading, piece animations and highlights
   of real sites, Chess960 (by reading: taken for a standard start).
