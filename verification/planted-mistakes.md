# Planted mistakes: do the app's tests notice one?

One small mistake at a time was put into a copy of the app, both test suites were run (`--unit`, then `--what fixes`, or the other way round for `ChessEngine.kt` and `ScreenBoardTracker.kt`; the second only when the first noticed nothing), and the copy was thrown away. Started from `t3/together` at `d12c176`; the line numbers are that commit's. A failure counts only if it comes back when the same test class runs alone twice more: `EngineInstallerTest.killedAtAnyMoment...` compares files that carry the clock's time, so on a busy computer it fails now and then by itself.

So far 20 planted, 1 noticed, 19 slipped through. Of those, 15 would hurt a game or an engine update and have a test now; for the others the table says why not. Every new test passes on the app as it is and was seen to fail with its mistake in. In the app itself nothing was changed.

| Nr | File | Line | Mistake | Noticed | New test |
|---|---|---|---|---|---|
| M001 | `EngineStore.kt` | 311 | clean-up deletes the other engines even when `current` is damaged | **no** | `PlantedMistakesTest.m001` |
| M002 | `EngineStore.kt` | 331 | an empty brain file counts as a whole brain | **no** | `PlantedMistakesTest.m002` |
| M003 | `EngineInstaller.kt` | 150 | folder entries in the zip (`bin/`, `data/`) aren't skipped | **no** | `PlantedMistakesTest.m003` |
| M004 | `EngineInstaller.kt` | 228 | a folder already there is kept without checking its checksums | **no** | `PlantedMistakesTest.m004` |
| M005 | `EngineTrial.kt` | 91 | an engine that keeps talking never runs out of time | **no** | none: no effect. Once the time is up the wait ends at the first moment the engine says nothing |
| M006 | `AppContract.kt` | 167 | a chain of `only_if` settings is followed only one step | **no** | `PlantedMistakesTest.m006` |
| M007 | `KeptGame.kt` | 9 | a game is kept 90 s instead of 15 minutes | **no** | `PlantedMistakesTest.m007` |
| M008 | `GameResultReader.kt` | 193 | "Opponent lost" counts as a loss | **no** | `PlantedMistakesTest.m008` |
| M009 | `ChessEngine.kt` | 859 | strikes are never cleared by good moves | **no** | fix test `M009` |
| M010 | `ScreenBoardTracker.kt` | 631 | a finished game is kept over a lock of the phone as if it were unfinished | **no** | none: does no harm. The finished game comes back as finished, without an arrow |
| M011 | `EngineStore.kt` | 385 | only the first 20 good moves in a row clear the strikes, later ones don't | **no** | `PlantedMistakesTest.m011` |
| M012 | `EngineStore.kt` | 181 | a long APP.json is read only in part | **no** | none: no effect. The first read already gives up to 64 kB |
| M013 | `EngineInstaller.kt` | 230 | a failed trial of the engine before deletes it | yes: `EngineFileFindingsTest.gf1_failedTrialOnReinstallKeepsStrikes` |  |
| M014 | `EngineTrial.kt` | 119 | the trial skips the move on a clock | **no** | `PlantedMistakesTest.m014` |
| M015 | `AppContract.kt` | 253 | an abandoned game reaches the engine as "unknown" | **no** | `PlantedMistakesTest.m015` |
| M016 | `AppContract.kt` | 193 | an APP.json can set level and Board Delay itself | **no** | `PlantedMistakesTest.m016` |
| M017 | `GameResultReader.kt` | 200 | "You resigned" counts as a win | **no** | `PlantedMistakesTest.m008` |
| M018 | `ChessEngine.kt` | 612 | the second try is given the clock of the first | **no** | none: no effect. A second try always starts the engine anew, and the clock is brought up to date after that start |
| M019 | `ChessEngine.kt` | 827 | no `isready` before the next move | **no** | fix test `M019` |
| M020 | `ScreenBoardTracker.kt` | 2535 | an increment is learned from turns not seen as a whole | **no** | fix test `M020` |
