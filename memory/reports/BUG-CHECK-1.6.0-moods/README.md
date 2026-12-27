# Bug check of the app, 1.6.0 with moods (28 December 2026)

Checked: app `28db13b` (branch `app/moods`), engine `cf2180a`. Test and review only: nothing in the app was changed.

**Status: first part.** Fable's review is finished and checked. Sonnet (tests on the OnePlus 13) and Gemini (complete lists, mass
tests) are still at work. Their results, and the tests on the phone that are still missing, will be added on this branch.

## Result so far

No serious fault found in games with running clocks. The app's own tests pass on this version: 71 unit tests, 66 fix tests,
153 replayed games with 0 unexplained differences.

"Confirmed" means: the test was run a second time by the conversation that ordered the check, and the cause was read in the code.
A = wrong or missing arrow, or the game lost. B = works worse than it should. C = small.

| No. | What goes wrong | How bad | State | Since |
|---|---|---|---|---|
| F9 | The screen locks during a game: Android probably ends the overlay, and a stopped overlay forgets the game, so no arrows for the rest of it | A if true | Forgetting confirmed. **That the lock ends the overlay is not tried on a phone yet** | moods version |
| F1, F8 | Game without clocks: the opponent takes the piece that was just moved, the old arrow stays, the app can lose track for good | A | Confirmed. With "No clock" games only | older |
| F2 | The engine hangs once: no arrows until the player's own clock + 10 s has passed | A, rare | Confirmed with a stand-in engine. Never seen with the real one | older |
| F3 | Board covered for a few seconds right after a move: the app believes in 5 to 7 s extra per move for the rest of the game | B | Confirmed | older |
| F4 | After pause and resume there is no arrow until the bubble is tapped | C | Confirmed | older |
| F5 | Mate is listed as resignation if "Resign" is on the page | C | Confirmed | older |
| F6 | Switching debug off can leave a few moves in memory until the overlay stops | C | Confirmed | moods version |
| F7 | `files/replay/` (debug recordings) is not part of the clean-up of old files | C | Read in the code, no test | moods version |
| F10 | Moods sink to -200 Elo after about 26 games without a break | not a fault | Matches the numbers in the order for the moods | moods version |

Causes with file and line, and a suggested fix for each: [fable.md](fable.md).
That is Fable's report, unchanged. Its paths under `/home/amitava/projects/bugcheck-1227` exist only on the PC.

## The tests that show the faults

[fable-tests.patch](fable-tests.patch) adds 13 replay tests and 4 unit tests. It is kept as a patch, so the app's own test suite
stays as it was. From the top folder of the repository:

```
git apply memory/reports/BUG-CHECK-1.6.0-moods/fable-tests.patch
```

Then 10 of the 79 fix tests fail (FB1 ×4, FB2 ×2, FB3, FB4, FA1 ×2) and 3 of the 75 unit tests (F5, F6, F10). Each of them fails
because of the fault it names. The other 66 + 3 and 71 + 1 pass. F10's test only shows the numbers: it is not a fault.
