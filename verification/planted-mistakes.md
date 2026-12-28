# Planted mistakes: do the app's tests notice one?

One small mistake at a time was put into a copy of the app, both test suites were run (`--unit`, then `--what fixes`, or the other way round for `ChessEngine.kt` and `ScreenBoardTracker.kt`; the second only when the first noticed nothing), and the copy was thrown away. Started from `t3/together` at `d12c176`; the line numbers are that commit's. A failure counts only if it comes back when the same test class runs alone twice more: `EngineInstallerTest.killedAtAnyMoment...` compares files that carry the clock's time, so on a busy computer it fails now and then by itself.

So far 60 planted, 28 noticed, 32 slipped through. Of those, 26 would hurt a game or an engine update and have a test now; for the others the table says why not. Every new test passes on the app as it is and was seen to fail with its mistake in. In the app itself nothing was changed.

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
| M021 | `EngineStore.kt` | 265 | the third strike of the previous engine leaves it as the previous one | yes: `HostAttackTest.theThirdStrikeOfThePreviousLeavesTheCurrent` |  |
| M022 | `EngineStore.kt` | 152 | an old `previous` stays when there should be none | yes: `EngineStoreTest.threeStrikesPutItAsideForGood` |  |
| M023 | `EngineInstaller.kt` | 186 | no look at the free space before unpacking | **no** | `PlantedMistakesTest.m023` |
| M024 | `EngineTrial.kt` | 115 | any move passes the trial, also an illegal one | yes: `EngineTrialTest.anIllegalMove` |  |
| M025 | `AppContract.kt` | 237 | an over-long memory line is cut instead of left out | yes: `AppContractTest.theEnginesAppLines` |  |
| M026 | `GameResultReader.kt` | 175 | a score that says otherwise no longer makes a result doubtful | yes: `GeminiBugCheckTest.g5_falseResultPhrasesIgnored` |  |
| M027 | `KeptGame.kt` | 28 | a kept game is handed out again and again | yes: `KeptGameTest.isHandedOutOnceAndOnlyForAQuarterOfAnHour` |  |
| M028 | `ChessEngine.kt` | 293 | another engine than the meant one is not noticed at a real start | yes: `fix-H2-engine-names-another-commit` |  |
| M029 | `ScreenBoardTracker.kt` | 1512 | an arrow for a look back comes at once | yes: `fix-F4-look-back` |  |
| M030 | `ScreenBoardTracker.kt` | 1275 | a saved game is given up at the first picture that differs | **no** | none: does no harm. The game is kept as a lost one and comes back with its board |
| M031 | `EngineStore.kt` | 222 | Go back offers an engine whose brain is gone or that was put aside | yes: `EngineStoreTest.anEngineWhoseBrainIsGoneIsSkipped` |  |
| M032 | `EngineInstaller.kt` | 207 | newer counts as older | yes: `AfterFreezeTest.noSpaceForTheThirdStrike` |  |
| M033 | `EngineInstaller.kt` | 122 | the free space isn't looked at while a large file is copied | **no** | none: no effect. On a full phone the write itself fails, the copy is deleted, and the sentence is the same |
| M034 | `EngineTrial.kt` | 120 | an engine that says its brain is missing passes the trial | yes: `EngineTrialTest.brainMissingThoughABrainOptionWasSent` |  |
| M035 | `AppContract.kt` | 118 | a step of 0 in a number setting makes the whole APP.json unreadable | **no** | `PlantedMistakesTest.m035` |
| M036 | `GameResultReader.kt` | 239 | any bare score on the page is a result | yes: `GameResultReaderTest.bareScoresAreNotResults` |  |
| M037 | `ChessEngine.kt` | 762 | an engine that ignores `stop` is waited for until the full limit | yes: `fix-FB3-engine-hangs-once` |  |
| M038 | `ChessEngine.kt` | 302 | the engine's mood isn't given back after a restart | yes: `fix-H1-engine-dies-twice` |  |
| M039 | `ScreenBoardTracker.kt` | 862 | a result counts though one clock still runs | **no** | fix test `M039` |
| M040 | `ScreenBoardTracker.kt` | 1686 | every new game wipes the result of the last one for the engine | yes: `fix-H6-result-and-a-glimpse-of-a-new-game` |  |
| M041 | `EngineStore.kt` | 377 | two failures 20 moves apart still lose the engine | yes: `EngineStoreTest.failuresFarApartDoNot` |  |
| M042 | `EngineStore.kt` | 283 | installing the current engine again forgets the previous one | **no** | `PlantedMistakesTest.m042` |
| M043 | `EngineInstaller.kt` | 247 | a newly installed engine keeps its old strikes | **no** | `PlantedMistakesTest.m043` |
| M044 | `EngineTrial.kt` | 56 | helpers of a dead engine can't be found any more | yes: `EngineTrialTest.oneThatDies` |  |
| M045 | `AppContract.kt` | 203 | a hidden setting counts as needing the brain | **no** | `PlantedMistakesTest.m045` |
| M046 | `KeptGame.kt` | 22 | a game of yesterday is taken up again | yes: `KeptGameTest.isHandedOutOnceAndOnlyForAQuarterOfAnHour` |  |
| M047 | `GameResultReader.kt` | 236 | the words around a score on its line no longer matter | **no** | `PlantedMistakesTest.m047` |
| M048 | `ChessEngine.kt` | 276 | a start in mid-game may use up the whole clock | yes: `fix-OGF-engine-hangs-and-hangs-again-as-it-starts` |  |
| M049 | `ChessEngine.kt` | 911 | a resignation with a reason isn't seen | **no** | fix test `M049` |
| M050 | `ScreenBoardTracker.kt` | 1296 | the engine isn't told that the game before goes on | yes: `fix-OGI-glimpse-of-a-start-position-then-30s-away` |  |
| M051 | `EngineStore.kt` | 320 | an old brain (0.8 GB) stays on the phone after a cut-off exchange | **no** | `PlantedMistakesTest.m051` |
| M052 | `EngineInstaller.kt` | 205 | a damaged brain can't be repaired by its own file | **no** | `PlantedMistakesTest.m052` |
| M053 | `EngineInstaller.kt` | 164 | any text passes as the commit, which becomes a folder's name | **no** | `PlantedMistakesTest.m053` |
| M054 | `AppContract.kt` | 283 | 1.6's style Persistent is lost | yes: `AppContractTest.theSettingsOf16` |  |
| M055 | `GameResultReader.kt` | 50 | a text line one of our windows only touches is dropped without a word | yes: `fix-SC4-result-touching-the-status-message` |  |
| M056 | `GameResultReader.kt` | 257 | a loss on time is told to the engine as checkmate | yes: `GameResultReaderTest.commonResults` |  |
| M057 | `ChessEngine.kt` | 669 | time spent waiting isn't taken off the clock | yes: `fix-OGG-clock-told-after-a-lock-while-the-engine-loads` |  |
| M058 | `ChessEngine.kt` | 204 | an engine already lost for this run is tried once more | yes: `fix-OGK-engine-lost-between-two-games` |  |
| M059 | `ScreenBoardTracker.kt` | 2506 | his own clock is estimated from a reading many turns old | yes: `fix-F28-unread-clock-after-pause` |  |
| M060 | `ScreenBoardTracker.kt` | 2183 | a clock a moment above its last reading makes it another game | yes: `fix-OGA-capture-ended-while-the-clocks-are-read` |  |
