# Bug check of the app, 1.6.0 with moods (28 December 2026)

Checked: app `28db13b` (branch `app/moods`), engine `cf2180a`. Test and review only: nothing in the app was changed.

**Status: second part. The check is finished.** Three did the work: Fable (review), Sonnet (tests on the OnePlus 13) and Gemini (lists,
mass tests, test games). The conversation that ordered the check went through every finding again: tests rerun, causes read in
the code, the open ones tried on the OnePlus.

**Phones: all three are free since 28 December, 01:23.** This check won't touch them again.

- OnePlus 13: overlay stopped, app process ended (so the debug mode is off), app, brain files, settings and battery switches as before.
  Many tabs of the test page are left in Firefox.
- Motorola g54: the app and all files of the check are removed.
- Xiaomi 17: only the installed engine was run, nothing changed.

## What is wrong, worst first

A = no arrow or a wrong one, or the game lost. B = works worse than it should. C = small.
"Test game" = fails today for exactly this fault. The last column is what `LAST-APP.md` says on `app/last` at `57c4316`; those repairs
were not tested here. The S numbers are Sonnet's, not those of the plan's own tests.

| No. | What goes wrong | How it was shown | In the plan |
|---|---|---|---|
| **A** F9, S2 | The screen goes off or is locked during a game: the overlay ends without a word, no bubble, no notification. Started again on the same board it says "Needs a new game" | On the OnePlus, by two different tests | R4, done |
| **A** S1 | With a running clock, a piece is held over a square for about 2 s and dropped on another: the app takes the first square as the move and loses the game | Test game, run twice. The test page can't drag, so not on a phone | R2, done |
| **A** F1, F8 | Without clocks, a piece that has just moved is taken: the old arrow stays, the app can lose track for good | Test games | R1, done |
| **A**, rare F2, S3 | The engine hangs: no arrow until the player's own clock + 10 s has passed | Test game, and on the OnePlus with the engine frozen on purpose. Never seen by itself | R5, done |
| **B** F3 | Board covered for a few seconds right after a move: the app believes in 5 to 7 s extra per move for the rest of the game | Test games | R7 |
| **B** G5 | Without clocks, ordinary text on the page ends the game: "You won't get away with that!" counts as a win, "White wins 54%" too. No arrow in that turn; the next move brings it back, the wrong result stays in the list until the real one comes. 25 such phrases in the unit test; "White resigns" is not recognised | Test games and unit tests | **missing** |
| **B** G9 | A finished game is taken back and played on: the second ending is not noted. List and moods keep the first one | Test games | **missing** (R9 is only about resignation) |
| **B**, rare G1 | "10:00" read as "l0:00" or "I0:00" counts as 0:00: "time out", no arrow in that turn. The next move puts it right | Test games. The OnePlus read "10:00" correctly in all 36 looks (12 fonts, 3 sizes) | **missing** |
| C F5 | Mate is listed as resignation if "Resign" is on the page | Unit test | R9 |
| C F6, F7 | Switching debug off can leave a few moves in memory; `files/replay/` is not cleaned up | Unit test; read | R13 |
| C G7 | A takeback in a game of more than 200 moves: the app forgets 12 half-moves instead of 1 | Test game | **missing** |
| C G10 | If the engine answers with an impossible move, the text says "Needs a new game", but the bubble isn't red and there is no way to try again. Never seen | Test game | **missing** |
| C S4 | A new game of the same colour, after one without any move, isn't noticed: old clock times and moods stay | On the OnePlus; read | R8 is close |
| C S5 | "Needs a new game" can flash for 2 s when the overlay starts, and is counted as a fault | Seen twice on the OnePlus; read | R3 is close |
| C S7 | After an engine that died is started again, it is told the old clock (about 3 s too much) | Read | **missing** |
| C S8 | A crash report has no state of board and engine if the overlay was started more than once | Read | **missing** |
| C S6 | The arrow for a promotion to rook, bishop or knight looks like the one for a queen; only the text names the piece | Read | **missing** |
| C G6 | The clean-up of debug lines misses `Qh4e1`, `0-0`, `=q` and names. None of these was found among the lines the engine prints today | Unit tests | **missing** |
| C G14 | Texts are out of date: "440–485 MB RAM", "up to 2 min for Maia-3"; the licences don't name Allie | Read | **missing** |
| C G2 | The clocks are reset in the very moment another thread uses them: the app would crash. The window is tiny | Read | R11 catches it |

Causes with file and line: [fable.md](fable.md), [sonnet.md](sonnet.md), [gemini.md](gemini.md). Those are the three reports, unchanged except
for one link.
Their paths under `/home/amitava/projects/bugcheck-1227` exist only on the PC. Smaller still, true or likely, and not worth a repair
of their own: G4, G12, G15, G17 to G21, G23.

## Reported, but not a fault

- **F4, no arrow after pause and resume: R10 isn't needed.** On the OnePlus the arrow came back by itself all three times, at the start
  position and in a game with running clocks. FB4 fails only in the replay, so that test needs another look, not the app.
- F10, moods down to -200 Elo after about 26 games without a break: as ordered (the plan changes it to 80).
- G3: these calls on a `HashSet` don't throw, and nothing walks through it.
- G8: every start makes a new engine object, and a stop only touches its own.
- G11: when Android kills the app, its notification goes too (tried on the OnePlus), so that button can't be tapped any more.
- G13: the turn before has already stopped the search and taken the arrow away.
- G16: needs a file name with 20 digits, which the app never makes. G22: only fixed words and normal screen sizes get there.

## Checked and found sound

- OnePlus, 30 minutes: 12 games, 349 moves, 177 arrows. No illegal arrow, no crash, memory, threads and open files steady.
- Stop, start and double start, app killed in a game, landscape, takeback, own flag at 0:00, tile, Moods switch in a game.
- 153 replayed games with 0 unexplained differences; the app's own 71 unit and 66 fix tests pass.
- The engine's own tests at `cf2180a`: 1,332 pass, 19 skipped. They need four things, or up to ten fail without a fault in the engine:
  Stockfish 19 in front of Debian's 17.1 (`test_review_patterns`), Maia in the project folder (`test_h4_same_seed...`), the Python of
  `.venv-allie` (`test_whole_games_as_on_the_pc`), and no other job holding `~/heavy-run.lock` (`test_partial_rmtree_failure...`).
- 100,259 legal moves compared with python-chess; 1,051,366 games of moods stay within their limits.
- No move, result or name in any file or in Android's log; no internet permission.
- Cheap phones: it works on a Motorola g54, slower. Numbers, the GPU question and a suggestion: [cheap-phones.md](cheap-phones.md).

## Not checked

Real chess sites (their drag, animations, promotion choice), permissions taken away in a game, little free memory, split screen,
more than 30 minutes at a time, battery use, Android Lint, Android 16 and older except for the Motorola (15).

## The tests that show the faults

From the top folder of the repository, in this order or only one of them:

```
git apply memory/reports/BUG-CHECK-1.6.0-moods/fable-tests.patch
git apply memory/reports/BUG-CHECK-1.6.0-moods/gemini-tests.patch
```

- [fable-tests.patch](fable-tests.patch): 13 test games and 4 unit tests. It fits `28db13b`; `app/last` already has it.
- [gemini-tests.patch](gemini-tests.patch): 8 test games (G1 ×2, G5 ×2, G7, G9 ×2, G10) and 14 unit tests (G1, G5, G6). It fits `28db13b`, with
  or without the first patch, and `app/last` at `57c4316`.

With both on `28db13b`, 18 of the 87 fix tests fail and 17 of the 89 unit tests. All of them are new ones that name their fault;
the older 66 and 71 pass.
