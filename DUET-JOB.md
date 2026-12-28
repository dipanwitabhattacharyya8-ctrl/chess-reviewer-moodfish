# Job for Duet: prove that the Moodfish app 2.0.0 isn't finished

Repo: chess-reviewer-moodfish. Branch: `duet/app2-attack` (this one, started from `app/last` bd21754). Report: `DUET-REPORT.md` here.

## What it is
An Android app the owner uses on his own website with friends who know that an engine plays, in local games and against bots. It reads the chess
board, the clocks and the result from the phone's screen, follows the game, asks the engine inside the app for a move and draws it as an arrow.
2.0.0 is meant to be the last version. The plan is `LAST-APP.md`; read it first, then `FROZEN.md`.

## Goal
Argue that it isn't done, and prove it. Find real faults, repair each with the smallest change, and give each a test that fails before and passes after.
Look at everything that changed since `28db13b` (`git diff 28db13b bd21754 -- overlay-reviewer`), above all `KeptGame.kt`, `EngineStore.kt`,
`EngineInstaller.kt`, `EngineTrial.kt`, `EngineLaunch.kt`, `Engines.kt`, `AppContract.kt`, `ScreenBoardTracker.kt`, `ChessEngine.kt`,
`OverlayService.kt` and `MainActivity.kt`. Where it can go wrong: two threads at once, a file cut off while it is written, the phone or the process
ended at the worst moment, a second start, a takeback, a promotion, no clock, very little time, a new game right after the old one, an engine that
answers late, twice or nonsense, an engine file that is nearly right.

## Decided
- Only repairs. No new features, no other look, nothing that is only a matter of taste. Sloppy code counts when it can go wrong: a swallowed error,
  something never closed, a wrong comment, dead code, a test that can't fail.
- A fault you can't prove with a test goes into the report, not into the code. At most about 400 changed lines.
- One commit for each fault; its message says what goes wrong and with which input.

## How long
You run on the account Claude 8, whose promotional Duet credit has no daily limit, and the owner wants it used: only that credit, no usage credits. When
the list above is done, start again with fresh eyes on the files you looked at least, and go on until a whole round finds nothing new.

## Leave alone
- Others are repairing these right now: how long the app waits for a move (`ChessEngine.moveTimeoutMs`, `searchMove`), and a result that is missed when
  the arrow lies over its text.
- `LAST-APP.md` section 3 ("Decided"), "Leave alone" at the end of step 2, and section 9 ("Left out on purpose").
- Existing tests: add new ones, never change or delete one. `main`, tags and every branch but this one. No force-push.
- No engines, weights, APKs, games of real people, names or keys in a commit.

## How to test
JDK 17 or newer, Python 3, git with the whole history, and any Gradle 8.x folder (download it once; its `lib/` has the Kotlin compiler), `GRADLE_HOME` set.

    python3 verification/replay/run_replay.py --unit         # OK (146 tests) on the PC
    python3 verification/replay/run_replay.py --what fixes   # PASS: 133 fix tests, 0 bad on the PC
    python3 verification/replay/run_replay.py --what random --sets off

`verification/replay/README.md` explains the replays; the games are in `verification/replay/src/Fixes.kt`.

## Report
`DUET-REPORT.md`, under 300 words: each fault in one or two plain sentences (what goes wrong, with which input, how bad, the name of its test, the commit),
then what you suspect but couldn't prove, then the raw last lines of the tests before and after. Push after every fault, so nothing is lost.
