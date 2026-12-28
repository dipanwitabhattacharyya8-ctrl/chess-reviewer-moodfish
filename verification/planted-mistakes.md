# Planted mistakes: do the app's tests notice one?

One small mistake at a time was put into a copy of the app, both test suites were run (`--unit`, then `--what fixes`, or the other way round for `ChessEngine.kt` and `ScreenBoardTracker.kt`; the second only when the first noticed nothing), and the copy was thrown away. Started from `t3/together` at `d12c176`; the line numbers are that commit's. A failure counts only if it comes back when the same test class runs alone twice more: `EngineInstallerTest.killedAtAnyMoment...` compares files that carry the clock's time, so on a busy computer it fails now and then by itself.

So far 100 planted, 45 noticed, 55 slipped through. Of those, 39 would hurt a game or an engine update and have a test now; for the others the table says why not. Every new test passes on the app as it is and was seen to fail with its mistake in. In the app itself nothing was changed.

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
| M061 | `ScreenBoardTracker.kt` | 1885 | a game taken up again has forgotten that it has a clock | **no** | fix test `M061` |
| M062 | `ChessEngine.kt` | 761 | an engine told to stop at the limit gets no time to answer | yes: `fix-S7c-engine-deaf-to-the-stop` |  |
| M063 | `GameResultReader.kt` | 149 | the reason is looked for only on the result's own line | yes: `GameResultReaderTest.theReasonStandsBesideTheResult` |  |
| M064 | `EngineInstaller.kt` | 267 | the manifest is read with zeros behind it | yes: `AfterFreezeTest.noSpaceForTheThirdStrike` |  |
| M065 | `EngineTrial.kt` | 102 | an option with a space in its name isn't sent in the trial | **no** | `PlantedMistakesTest.m065` |
| M066 | `ScreenBoardTracker.kt` | 628 | a resigned game is taken up again after a lock | **no** | none: does no harm. The resigned game can be played on after a lock, as it can after a time away (`RVC`) |
| M067 | `EngineStore.kt` | 364 | the count of moves begins at 20 | **no** | none: no effect. Only the distance between two failures counts |
| M068 | `ScreenBoardTracker.kt` | 2275 | a changed starting time needs only one changed clock | **no** | fix test `M068` |
| M069 | `EngineTrial.kt` | 101 | the trial waits for `uciok` with the wrong limit | **no** | `PlantedMistakesTest.m069` |
| M070 | `EngineStore.kt` | 348 | the last installation is read from the wrong file | yes: `EngineInstallerTest.moreThanTheManifestSaysIsNeverWritten` |  |
| M071 | `EngineInstaller.kt` | 211 | his no to a shared file doesn't count | yes: `EngineInstallerTest.aSharedFileAsksFirst` |  |
| M072 | `ScreenBoardTracker.kt` | 1135 | his thinking time isn't noted when his move repeats the start position | **no** | none: does no harm. One turn then says nothing about an increment |
| M073 | `GameResultReader.kt` | 74 | 0-10 is read as 0-1 | **no** | none: no effect. The digit left over beside the score makes it no result |
| M074 | `ChessEngine.kt` | 223 | the engine that took over isn't known as the one that plays | yes: `fix-H1-engine-dies-twice` |  |
| M075 | `ScreenBoardTracker.kt` | 771 | a result text that has gone still counts as seen once | **no** | fix test `M075` |
| M076 | `ScreenBoardTracker.kt` | 723 | the arrow counts as a change of the page | **no** | none: does no harm. The page's text is only read more often than needed |
| M077 | `ChessEngine.kt` | 695 | the wait before a move is done when it isn't needed, and not when it is | yes: `fix-M019-isready-between-two-searches` |  |
| M078 | `ChessEngine.kt` | 1042 | an engine still thinking is told to quit without a stop | **no** | none: does no harm. The engine and its helpers are killed right after |
| M079 | `ChessEngine.kt` | 642 | the running engine gets three tries in a turn instead of two | yes: `fix-S8-engine-gives-no-move` |  |
| M080 | `ScreenBoardTracker.kt` | 985 | a turn with the board out of sight still says something about an increment | **no** | fix test `M080` |
| M081 | `GameResultReader.kt` | 140 | capital letters hide a result | yes: `FableBugCheckTest.aCheckmateIsNotCalledAResignation` |  |
| M082 | `EngineStore.kt` | 147 | an unreadable `next` puts the app's own engine in charge | **no** | `PlantedMistakesTest.m082` |
| M083 | `ScreenBoardTracker.kt` | 1958 | a first look at a board still counts after the board was gone | **no** | none: does no harm. The same picture seen twice still is two looks that agree |
| M084 | `ChessEngine.kt` | 159 | the first look whether a stop went out already is left out | **no** | none: no effect. The same look is taken again two lines on |
| M085 | `EngineInstaller.kt` | 87 | the PC's file is copied after it was renamed | yes: `EngineInstallerTest.inZipIsGoneWhateverCameOfIt` |  |
| M086 | `EngineTrial.kt` | 177 | only one of the engine's processes is found | **no** | `PlantedMistakesTest.m086` |
| M087 | `AppContract.kt` | 53 | the app speaks `app` to an engine that doesn't know it | yes: `AppContractTest.noneOrBrokenMeansTheBuiltInList` |  |
| M088 | `AppContract.kt` | 110 | a choice without choices makes the whole APP.json unreadable | **no** | `PlantedMistakesTest.m088` |
| M089 | `EngineStore.kt` | 306 | half-written `.tmp` files stay | yes: `AfterFreezeTest.noSpaceForTheThirdStrike` |  |
| M090 | `ScreenBoardTracker.kt` | 1145 | after a repetition of the start position the wrong side is to move | **no** | fix test `M090` |
| M091 | `ScreenBoardTracker.kt` | 1268 | a finished game taken up again gets a new arrow | yes: `fix-OGD4-finished-game-again-after-another-page` |  |
| M092 | `ScreenBoardTracker.kt` | 190 | the mean of the increment starts with a turn too many | **no** | none: no effect. The count is set anew as soon as an increment is learned |
| M093 | `EngineStore.kt` | 291 | the clean-up deletes the previous engine | yes: `AfterFreezeTest.noSpaceForTheThirdStrike` |  |
| M094 | `ScreenBoardTracker.kt` | 445 | no move after a pause | yes: `fix-FB4-no-arrow-after-pause-and-resume` |  |
| M095 | `GameResultReader.kt` | 217 | an abandoned game is noted as aborted | **no** | `PlantedMistakesTest.m095` |
| M096 | `ChessEngine.kt` | 287 | what the engine says as it starts takes the place of its kept mood | **no** | fix test `M096` |
| M097 | `AppContract.kt` | 156 | a kept choice the engine no longer has is sent | yes: `AppContractTest.aKeptValueThatIsGoneBecomesTheDefaultAndNumbersAreHeld` |  |
| M098 | `ScreenBoardTracker.kt` | 2484 | the engine is asked for a move after his flag fell | **no** | fix test `M098` |
| M099 | `AppContract.kt` | 84 | a switch's default true is lost | yes: `AppContractTest.aKeptValueThatIsGoneBecomesTheDefaultAndNumbersAreHeld` |  |
| M100 | `ScreenBoardTracker.kt` | 1811 | the wrong pictures are read a second time through a copy | **no** | none: does no harm to a game. Every picture is read twice, which only costs battery |
