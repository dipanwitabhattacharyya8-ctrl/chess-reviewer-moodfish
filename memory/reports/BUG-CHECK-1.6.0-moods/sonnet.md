# Sonnet bug check of Moodfish 1.6.0 (app 28db13b, engine cf2180a), 27–28 Dec 2026

## Verdict
The app held up for a 30-minute run on the test page: no crash, nothing kept growing, no illegal arrow, and no move found in any file it wrote.
Three faults can lose him a game: a piece held over a square while dragging, the screen switching off, and (rarely) a frozen engine that is not restarted until his time is gone.
Everything else found is small; the first fault is proven only on the PC replay, not on the phone.

## Findings, worst first
Paths are under `overlay-reviewer/app/src/main/java/com/chess/overlay/`. My scripts are in `sonnet/phone/`.

### S1 (A) — A piece held over a square while dragging counts as played, and the game is then lost
- **He sees:** in a timed game he drags his piece, holds it about 2 s over a legal square, then drops it elsewhere. The app has already taken the first square as his move; then "Needs a new game".
- **How often:** sometimes (whenever he hesitates mid-drag with the clock running).
- **Cause:** `ScreenBoardTracker.kt:1290-1300` takes any stable legal-looking change as a move. The guard against this (DECISIONS 2026-12-24: no second look at a still screen on his own move, `:1636-1643`) does not help while a clock ticks, because each tick brings a new picture. The set-aside game holds the wrong move, so it cannot be recovered.
- **Proof:** PROVEN in the replay. `bin/replay sonnet/proof --what fixes --only fix-S` (from `bugcheck-1227/`): `fix-S1-hold-over-a-square-then-drop-on-another` fails, both controls pass (the harness marks controls "BAD" only because they also pass on 1.3.0; one empty part reports "crashed").
- **Not checked:** the test page cannot drag. The stand-in draws the origin square empty during a drag; a site that leaves a faded piece there may not trigger it.
- **Since:** older (also in 1.3.0).
- **Fix:** when a picture fits nothing, first try "take back my last move, play another one from the same square".

### S2 (A) — Screen off or locked: the overlay silently disappears and the game is lost
- **He sees:** press power (or let the screen time out) mid-game, wake: no bubble, no notification, no message.
- **How often:** sometimes.
- **Cause:** Android ends the screen capture; `OverlayService.kt:233-235` answers with a bare `stopSelf()`, and stopping forgets the game.
- **Proof:** PROVEN on the phone (`e2.py`: screen off 8 s; service, capture and engine all gone). That restarting mid-game gives "Needs a new game" is READ (`ScreenBoardTracker.kt:1196-1198`).
- **Since:** the stop is older; "stopping forgets" is tonight's agreed rule, and here it does harm.
- **Fix:** the app can't keep capturing, but it can post "Moodfish stopped because the screen went off — tap to start again", and could keep the game in memory when Android, not he, ended it (his call).

### S3 (A) — A frozen engine is not restarted before he has lost on time
- **He sees:** "thinking" for minutes; no arrow, no message, no fault file.
- **How often:** rare (needs the engine to freeze; I froze it on purpose).
- **Cause:** `ChessEngine.kt:641-642` and `ScreenBoardTracker.kt:2153`: give-up time is max(30 s, his whole clock + 10 s).
- **Proof:** PROVEN on the phone (`e1.py`: engine paused with SIGSTOP at 10+0; after 100 s still thinking). The 10-minute wait itself is from the code. Stop Overlay still worked (2.7 s, nothing left).
- **Since:** older.
- **Fix:** a short time limit is wrong (the engine pauses like a human, 78 s seen in the soak). Instead send `isready` every few seconds while waiting and restart if nothing answers (not checked that this engine answers it mid-search).

### S4 (C) — A new game of the same colour, after one with no move made, is not noticed
- **He sees:** nothing wrong on the board (the opening arrow stays), but the app and engine carry on the old game: old time control remembered, no new mood.
- **How often:** rare (a game aborted before the first move).
- **Cause:** `ScreenBoardTracker.kt:927` looks for a new game only if the tracked board differs from the start, colour changed, game over, etc.
- **Proof:** PROVEN on the phone (soak game 1: 10+0 then 5+5, no `NEW_GAME`; `soak_fail_1.log`). Older.
- **Fix:** treat clocks jumping back to a different full time as a new game at ply 0.

### S5 (C) — "Needs a new game" can flash just after the overlay starts
- **He sees:** a warning for about 2 s, then it recovers; the fault collector counts it as "game lost".
- **How often:** seen at 2 starts tonight.
- **Cause:** `ScreenBoardTracker.kt:1197` declares it on the first odd picture. That the picture is the app switch still animating is my guess.
- **Proof:** symptom PROVEN (phone events 00:30:05 and 00:34:20, `NEEDS_NEW_GAME` then `NEW_GAME`). Older.
- **Fix:** wait a second or two after start before declaring it.

### S6 (C) — A rook, bishop or knight promotion is drawn like a queen promotion
- **He sees:** the same arrow; only the short text "Moodfish's move: h7g8r" says which piece.
- **How often:** rare. The engine did suggest `h7g8r` once on the phone.
- **Cause:** `BoardHighlightView.kt` draws from and to only. Nothing is lost: the app reads whatever piece he picks.
- **Proof:** READ (screenshot of such an arrow would prove it). Older.
- **Fix:** put the piece letter on the arrow when it is not a queen.

### S7 (C) — After a dead engine is restarted, it is told the old clock
- **He sees:** nothing normally; with seconds left the engine believes it has about 3 s more than it does.
- **Cause:** `ChessEngine.kt:574-583` restarts on the first try; the clock is corrected only on the second (`:603`).
- **Proof:** READ (a replay test that kills the engine before a low-clock `go`). Older. **Fix:** apply the same correction on the first try.

### S8 (C) — A crash report has no board or engine state after the overlay was restarted once
- **Cause:** `AppExits.kt:72` sets the crash handler only once, so it keeps the first, already destroyed service, whose tracker is null (`OverlayService.kt:142`, `:929`). The events are still saved.
- **Proof:** READ (crash the app after stop and start, open the fault file). Since tonight. **Fix:** let the handler ask `OverlayService.instance`.

## Agreed in DECISIONS.md, but does harm
- "A tap always counts" plus "newest 5": six taps on "That was wrong" removed every older fault file (PROVEN on the phone, `e9.py`).
- "Stopping the overlay forgets everything": see S2.

## Checked and found sound
- 30-minute soak: 12 games, 349 moves, 177 arrows; 0 illegal arrows, 0 cases of the app's move list differing from the board.
- Soak stops, all explained: 3 = the test page never promotes (below), 1 = S4, 1 = a deliberate 78 s "human" think (`moodfish/uci.py:955-957`; answered 1 ms after `stop`).
- Memory flat: app PSS 172 → 198 → 191 MB (start, middle, end); threads 68 → 74 → 73; open files 281 → 259 → 236; 5 processes throughout; app files unchanged in number and size.
- New-brain helper's memory rises and falls (175 → 710 → 490 MB). My guess: its model file being paged in; no steady growth.
- Processor: app about 27 % of one core over the soak, about 23 % while only waiting for his move with a clock running.
- Queen promotion (both colours, arrow on the square or not): recorded correctly, game continues. The stock test page leaves the pawn a pawn, which first looked like the app reading a rook; retested with a copy of the page that shows a queen (`sonnet/page/`).
- Takeback of 2 plies and playing forward again; new game right after the old one; own flag at 0:00.
- Stop via "Sharing" chip; double Start; stop 0.3 s after start, three times: never more than one engine tree, none left.
- App killed mid-game: engine processes gone within 1 s; next start records it and plays.
- Landscape and back; notification shade and Settings over the board: arrow hidden, then back, game kept.
- Long-press pause and resume: arrow comes back.
- Tile start and stop; Moods switch mid-game (counts from the next game, as it says).
- `dumpsys` (plain, json, since, junk arguments) and `collect_faults.py` during a game; no move in the saved folder, with debug mode on.
- Privacy by reading and by `no_traces_check.py`: no game or name in files or Android's log; no internet permission.
- Stop cannot deadlock on the text reader; stopping kills the whole engine process tree.

## Tests run
| Test | Result |
|---|---|
| `bin/replay copy --unit` | 71 OK |
| `bin/replay copy --what fixes` | 66 pass, 0 bad |
| `bin/replay copy` (full) | 153 games, 0 unexplained differences |
| `--self-test` | FAILS against 1.3.0 (I think because of the intended two-look change); passes with `--base c6c135d` |
| `tools/test_collect_faults.py` | 16 OK |
| `run_check_suite.py --restarts 50` (phone) | 23/23 |
| `no_traces_check.py` | pass |
| `test_arrows_and_dots.py` | pass (first try failed: my output folder was missing) |
| `new_brain_check.py --minutes 3` | all pass |
| `settings_check.py` | all pass |

The phone runs had new brain on and the battery switches c1, c9, c10, c2c3 present.

## Not checked
Real chess sites (their drag, animations, promotion chooser, result banners); permissions taken away; low memory; split screen; Android 14–16; the Xiaomi; `battery_run.py` (needs the cable off); a long evening on the old brain with the AI chip; other board themes; more than 30 minutes; a reboot.

## Phone as left (checked at the end)
Overlay stopped, app process ended (so debug mode is off), no engine process, settings file and the five fault files (fault-5..9) byte-identical to before, Quick Settings tiles as before, `screen_off_timeout` 1800000, rotation as before, my `/sdcard` files deleted, both `adb reverse` links removed, my web servers stopped, screen asleep.
- Still there: many test-page tabs in Firefox. My test fault files (21–25) were removed from the phone; copies are in `phone/faults_after/`.
- `settings_check.py` had left two keys (`new_brain`, `ai_chip`, both at their defaults) in the settings file; the original file is back.
- Mistake: port 8766 on this PC already had another process's web server. For one test run my `adb reverse` pointed the phone at it (it served a test page); I removed the link and used 8781.
