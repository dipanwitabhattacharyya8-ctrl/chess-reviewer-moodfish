# Planted mistakes: do the app's tests notice one?

One small mistake at a time was put into a copy of the app, both test suites were run (`--unit`, then `--what fixes`, or the other way round for `ChessEngine.kt` and `ScreenBoardTracker.kt`; the second only when the first noticed nothing), and the copy was thrown away. Started from `t3/together` at `d12c176`; the line numbers up to M334 are that commit's. From M335 on they are those of `t3/together` at `02d6e23`, which was merged in here on 29 December. A failure counts only if it comes back when the same test class runs alone twice more: `EngineInstallerTest.killedAtAnyMoment...` compares files that carry the clock's time, so on a busy computer it fails now and then by itself.

405 planted, 227 noticed, 178 slipped through. Of those, 71 would hurt a game or an engine update and have a test now; for the others the table says why not. Every new test passes on the app as it is and was seen to fail with its mistake in. In the app itself nothing was changed.

The longest run without a harmful slip is 24: from M256 to M286 every mistake was noticed except those that do no harm. Counting the harmless ones too, the longest run is 8: many small mistakes in this code change only a log line, a millisecond or how often something is read, and no test should fail for those.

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
| M101 | `EngineInstaller.kt` | 267 | `if (got < 0) return buffer.copyOf(n)`: < off by one | **no** | none: no effect. A read never gives 0 bytes here |
| M102 | `GameResultReader.kt` | 238 | `…e listOfNotNull(norm.getOrNull(i - 1), norm.getOrNull(i + 1)).any {…`: - turned round | yes: `GeminiBugCheckTest.g5_falseResultPhrasesIgnored` |  |
| M103 | `ChessEngine.kt` | 916 | `if (cpIdx != -1 && cpIdx + 1 < parts.size) {`: != becomes == | **no** | none: no effect. Nothing in the app uses the score |
| M104 | `EngineStore.kt` | 311 | `if (!currentFile.exists() \|\| line(cur…`: a `!` is missing | yes: `PlantedMistakesTest.m001_aDamagedCurrentDoesNotCostTheEngines` |  |
| M105 | `ScreenBoardTracker.kt` | 1049 | `startposWaitsSecondLook = true`: true turned round | yes: `fix-T3S4b-same-game-after-a-look-away-before-any-move` |  |
| M106 | `ScreenBoardTracker.kt` | 1178 | `if (!startposClocksHeld(clkReading, c…`: a `!` is missing | yes: `fix-OGA-capture-ended-while-the-clocks-are-read` |  |
| M107 | `ScreenBoardTracker.kt` | 1707 | `if (moveList.isNotEmpty() \|\| gameOver) return false`: \|\| becomes && | **no** | none: does no harm. It takes four knight moves back to the start and both clocks together at another usual starting time |
| M108 | `GameResultReader.kt` | 26 | `var lastReadFailed = false`: false turned round | **no** | none: no effect. It is set anew before every read |
| M109 | `ScreenBoardTracker.kt` | 2005 | `…= null \|\| snap.sideToMoveIsWhite != userIsWhite) -> "first_match"`: != becomes == | yes: `fix-G9b-taken-back-mate-then-a-draw-on-the-page` |  |
| M110 | `ScreenBoardTracker.kt` | 2036 | `…eShowsGame \|\| resultScanInFlight \|\| resultLoggedForCurrentGame \|\| !h…`: \|\| becomes && | **no** | none: no effect. The scan itself looks at both again |
| M111 | `ChessEngine.kt` | 539 | `} else if (process != null) {`: != becomes == | yes: `fix-OGK-engine-lost-between-two-games` |  |
| M112 | `ChessEngine.kt` | 986 | `destroyProcessTreeLocked()`: skipped | **no** | fix test `M112` |
| M113 | `AppContract.kt` | 237 | `"keep" -> if (text.isNotEmpty() && text.length <= MAX_KEEP) FromEng…`: && becomes \|\| | yes: `AppContractTest.theEnginesAppLines` |  |
| M114 | `ScreenBoardTracker.kt` | 1961 | `midGameStartposLogged = false`: false turned round | **no** | none: no effect. Only for the log |
| M115 | `ScreenBoardTracker.kt` | 2268 | `…ropThreshold && myCurr >= initMs - 1_000L`: - turned round | **no** | none: does no harm. The clocks standing above their last reading show the new game too |
| M116 | `ScreenBoardTracker.kt` | 2669 | `if (incrementTurns >= 2 && kotlin.math.abs(mean - cloc…`: >= off by one | **no** | none: does no harm. The better value comes one turn later |
| M117 | `AppContract.kt` | 169 | `…it.shown && it.value == wanted } == true }`: == becomes != | yes: `AppContractTest.setOptionLinesForWhatTheEngineListsInItsSpelling` |  |
| M118 | `EngineStore.kt` | 132 | `…_+-][A-Za-z0-9._+-]{0,99}")) && !name.endsWith(".part")`: a `!` is missing | yes: `AfterFreezeTest.noSpaceForTheThirdStrike` |  |
| M119 | `ScreenBoardTracker.kt` | 494 | `boardNotFound \|\| !hasActiveBoard -> "no board is…`: \|\| becomes && | **no** | none: no effect. Only the words of the state shown over adb |
| M120 | `GameResultReader.kt` | 148 | `…s.subList(a.coerceAtLeast(0), (b + 1).coerceAtMost(normLines.size))…`: + turned round | yes: `FableBugCheckTest.aCheckmateIsNotCalledAResignation` |  |
| M121 | `ScreenBoardTracker.kt` | 1330 | `if (!resultLoggedForCurrentGame && mo…`: a `!` is missing | yes: `fix-SC4-result-touching-the-status-message` |  |
| M122 | `EngineTrial.kt` | 167 | `if (root != null) {`: != becomes == | **no** | `PlantedMistakesTest.m122` |
| M123 | `AppContract.kt` | 271 | `…ame = PRIVATE.firstOrNull { body == it \|\| body.startsWith("$it ") }…`: == becomes != | yes: `AppContractTest.resultsAndMemoryAreCutToTheirNamesForEvents` |  |
| M124 | `ScreenBoardTracker.kt` | 977 | `arrowWaitsForSteadyBoard = false`: false turned round | yes: `fix-F20-leaves-after-first-look` |  |
| M125 | `ChessEngine.kt` | 942 | `isNoneMove = true`: true turned round | **no** | none: does no harm. The answer is refused as a move that doesn't fit, and a tap asks again |
| M126 | `ScreenBoardTracker.kt` | 1600 | `resultReopened = true`: skipped | yes: `fix-OGB-held-over-a-mating-square` |  |
| M127 | `GameResultReader.kt` | 52 | `if (box == null \|\| excludeRects.none { Rect.interse…`: \|\| becomes && | yes: `fix-SC4-result-touching-the-status-message` |  |
| M128 | `EngineInstaller.kt` | 208 | `if (older && way == Way.PC) throw Refused(OLDER)`: == becomes != | yes: `EngineFileFindingsTest.gf1_failedTrialOnReinstallKeepsStrikes` |  |
| M129 | `ScreenBoardTracker.kt` | 2384 | `resultReopened = true`: true turned round | yes: `fix-R9a-resigned-but-played-on-and-won` |  |
| M130 | `EngineStore.kt` | 311 | `if (!currentFile.exists() \|\| line(currentFile) != null) delet…`: \|\| becomes && | yes: `EngineStoreTest.cleanUpTakesWhat16AndACutOffInstallationLeft` |  |
| M131 | `AppContract.kt` | 203 | `…shown && v.value in o.needsBrain && advertised.any { it.equals(o.nam…`: && becomes \|\| | yes: `AppContractTest.withoutABrainTheStandInCountsEverywhereAndHisChoiceStays` |  |
| M132 | `EngineInstaller.kt` | 111 | `if (size > 0 && freeSpace(store.root) < size + S…`: && becomes \|\| | yes: `AfterFreezeTest.noSpaceForTheThirdStrike` |  |
| M133 | `EngineTrial.kt` | 171 | `while (up != null && up > 1 && steps++ < 32) {`: && becomes \|\| | **no** | none: no effect. The search for the parent only takes some empty steps more |
| M134 | `ScreenBoardTracker.kt` | 1246 | `…ok \|\| midGameStartposFirstSeenMs != 0L) startposGone = true`: != becomes == | **no** | fix test `M134` |
| M135 | `ScreenBoardTracker.kt` | 2567 | `shouldAbort = { gen != evaluationGeneration.get() }`: != becomes == | yes: `fix-MEM-restart-forgets-the-game` |  |
| M136 | `EngineInstaller.kt` | 310 | `if (!new.renameTo(dir)) {`: a `!` is missing | yes: `EngineInstallerTest.aBrainFile` |  |
| M137 | `ChessEngine.kt` | 453 | `if (!drainReadyOkLocked(w, r, READY_T…`: a `!` is missing | yes: `fix-G9b-taken-back-mate-then-a-draw-on-the-page` |  |
| M138 | `ScreenBoardTracker.kt` | 2516 | `if (reading.bothFound \|\| estimate != null) {`: \|\| becomes && | yes: `fix-R7a-increment-of-2-is-learned` |  |
| M139 | `ScreenBoardTracker.kt` | 2364 | `if (gameOver && gameOverByText && !gameEndedOnBo…`: && becomes \|\| | **no** | none: does no harm. Only the same ending read again after a takeback is left out, and that one is noted already |
| M140 | `EngineStore.kt` | 281 | `fun usable(n: String) = n == OWN \|\| (entry(n) != null && !isAside(n)…`: \|\| becomes && | yes: `AfterFreezeTest.noSpaceForTheThirdStrike` |  |
| M141 | `EngineStore.kt` | 256 | `if (name == OWN \|\| !isFolderName(name) \|\| !dir.isDi…`: \|\| becomes && | **no** | none: no effect. There is no folder called `own`, which the third part sees |
| M142 | `EngineStore.kt` | 180 | `if (got < 0) break`: < off by one | **no** | none: no effect. A read never gives 0 bytes here |
| M143 | `ScreenBoardTracker.kt` | 456 | `resumeEvalRequested = true`: true turned round | yes: `fix-G10a-impossible-move-from-the-engine` |  |
| M144 | `ScreenBoardTracker.kt` | 1409 | `…!checkAndHandleTerminal(snapNow) && !gameOver) {`: && becomes \|\| | yes: `fix-OGR-finished-game-stepped-through-from-its-start` |  |
| M145 | `ScreenBoardTracker.kt` | 846 | `if (first == null \|\| first.key != key \|\| first.plies != plies) {`: != becomes == | yes: `fix-SC4-result-touching-the-status-message` |  |
| M146 | `EngineTrial.kt` | 105 | `if (commit.isNotEmpty() && named != commit) throw Failed("it names c…`: != becomes == | yes: `EngineTrialTest.aHelperThatStaysAfterQuitFailsAndIsKilled` |  |
| M147 | `ChessEngine.kt` | 773 | `if (now >= (if (ownStopAtMs != 0L) ownStopA…`: >= off by one | yes: `fix-S7c-engine-deaf-to-the-stop` |  |
| M149 | `ChessEngine.kt` | 727 | `var goSent = false`: false turned round | **no** | fix test `M149` |
| M150 | `ScreenBoardTracker.kt` | 817 | `gameOverByText = true`: true turned round | **no** | fix test `M150` |
| M151 | `AppContract.kt` | 160 | `if (!brainThere && v in o.needsBrain)…`: a `!` is missing | yes: `AppContractTest.setOptionLinesForWhatTheEngineListsInItsSpelling` |  |
| M152 | `ScreenBoardTracker.kt` | 2516 | `…f (reading.bothFound \|\| estimate != null) {`: != becomes == | yes: `fix-F24-bot-game-after-restart` |  |
| M153 | `ScreenBoardTracker.kt` | 2220 | `…seen == null \|\| seen.first != my \|\| seen.second != opp) {`: \|\| becomes && | **no** | none: no effect. A clock that runs has left the start's second before the 3 s are over |
| M154 | `ChessEngine.kt` | 912 | `resigned = true`: true turned round | yes: `fix-RVC-resigned-then-40s-away` |  |
| M155 | `ChessEngine.kt` | 1019 | `advertisedOptions = emptySet()`: skipped | **no** | none: no effect. Every start fills it anew before it is used |
| M156 | `ScreenBoardTracker.kt` | 1673 | `resultLoggedForCurrentGame = false`: skipped | yes: `fix-F27-same-first-move-after-abort` |  |
| M157 | `EngineInstaller.kt` | 209 | `…(way != Way.PC && (older \|\| way == Way.SHARED)) {`: == becomes != | yes: `AfterFreezeTest.noSpaceForTheThirdStrike` |  |
| M158 | `ScreenBoardTracker.kt` | 1904 | `moveList.addAll(resumedMoves)`: skipped | yes: `fix-RVC-resigned-then-40s-away` |  |
| M159 | `KeptGame.kt` | 22 | `…nowMs - it.atMs !in 0..KEEP_MS } == true) kept = null`: == becomes != | yes: `KeptGameTest.isHandedOutOnceAndOnlyForAQuarterOfAnHour` |  |
| M160 | `ScreenBoardTracker.kt` | 1203 | `…es == moveList.size && !gameOver && !resultLoggedForCurrentGame }?.l…`: && becomes \|\| | **no** | fix test `M160` |
| M161 | `GameResultReader.kt` | 56 | `lastReadFailed = read == null && withTouched.size > kept.…`: == becomes != | yes: `fix-SC4-result-touching-the-status-message` |  |
| M162 | `EngineTrial.kt` | 105 | `if (commit.isNotEmpty() && named != commit) throw Failed("i…`: && becomes \|\| | yes: `EngineTrialTest.aHelperThatStaysAfterQuitFailsAndIsKilled` |  |
| M163 | `EngineStore.kt` | 291 | `…lter { it.isDirectory && it.name != current && it.name != previous }…`: != becomes == | yes: `AfterFreezeTest.noSpaceForTheThirdStrike` |  |
| M164 | `AppContract.kt` | 263 | `…f { it.isNotBlank() && it.length <= MAX_KEEP && it.none { c -> c ==…`: <= off by one | **no** | `PlantedMistakesTest.m164` |
| M165 | `ScreenBoardTracker.kt` | 1501 | `resultLoggedForCurrentGame = false`: skipped | yes: `fix-G9b-taken-back-mate-then-a-draw-on-the-page` |  |
| M167 | `ChessEngine.kt` | 869 | `if (!isShuttingDown && !shouldAbort()…`: a `!` is missing | **no** | none: no effect. The same look at the clock is taken again before the next try |
| M168 | `EngineInstaller.kt` | 81 | `if (way != Way.PC && overlayRunning()) retu…`: != becomes == | yes: `EngineInstallerTest.notWhileTheOverlayRuns` |  |
| M169 | `EngineInstaller.kt` | 207 | `…engine && inUse != null && m.at < inUse.at`: < off by one | **no** | `PlantedMistakesTest.m169` |
| M170 | `EngineTrial.kt` | 108 | `…("readyok", timing.readyMs) { it == "readyok" }`: == becomes != | yes: `EngineTrialTest.aHelperThatStaysAfterQuitFailsAndIsKilled` |  |
| M171 | `ChessEngine.kt` | 170 | `stopSentForCurrentGo = true`: true turned round | yes: `fix-S7c-engine-deaf-to-the-stop` |  |
| M172 | `ChessEngine.kt` | 194 | `…cess != null && process?.isAlive == true && isEngineReady) {`: == becomes != | yes: `fix-H5-kept-over-a-restart-and-a-lock` |  |
| M173 | `ScreenBoardTracker.kt` | 1046 | `…rIsWhite != startOrientation \|\| !vision.isCalibrated \|\| needsNewG…`: a `!` is missing | yes: `fix-H1-engine-dies-twice` |  |
| M174 | `EngineInstaller.kt` | 259 | `return (folder == "bin" \|\| folder == "data") && PLAIN.match…`: \|\| becomes && | yes: `EngineInstallerTest.killedAtAnyMomentOfAnInstallation` |  |
| M176 | `GameResultReader.kt` | 52 | `if (box == null \|\| excludeRects.none { Rect…`: == becomes != | **no** | fix test `M176` |
| M178 | `ChessEngine.kt` | 873 | `…terElapsed(elapsedBeforeRestart) == null) {`: == becomes != | yes: `fix-H1-engine-dies-twice` |  |
| M179 | `ScreenBoardTracker.kt` | 1977 | `…== 15 && currentSnapshot == null && pendingSavedGame == null) {`: && becomes \|\| | yes: `fix-T3S4b-same-game-after-a-look-away-before-any-move` |  |
| M180 | `ScreenBoardTracker.kt` | 618 | `…enOn(): Boolean = gameActiveAtMs > 0L && System.currentTimeMillis()…`: > off by one | **no** | none: no effect. Before the first game the time since is far more than ten minutes |
| M181 | `ScreenBoardTracker.kt` | 1334 | `pictureWaitsForScan = true`: skipped | yes: `fix-SC4-result-touching-the-status-message` |  |
| M182 | `GameResultReader.kt` | 61 | `lastReadFailed = true`: skipped | **no** | fix test `M182` |
| M183 | `ScreenBoardTracker.kt` | 1247 | `midGameStartposFirstSeenMs = 0L`: skipped | **no** | fix test `M183` |
| M184 | `EngineStore.kt` | 59 | `if (file.length() > MAX_BYTES) null else parse(file.…`: > off by one | **no** | none: does no harm. Only a manifest of exactly 65,536 bytes is concerned, a real one has about 1 kB |
| M185 | `ScreenBoardTracker.kt` | 742 | `val copy = if (worth != null && !worth.readText) null else try {`: a `!` is missing | yes: `fix-SC4-result-touching-the-status-message` |  |
| M186 | `EngineStore.kt` | 256 | `if (name == OWN \|\| !isFolderName(name) \|\| !dir.isDir…`: a `!` is missing | yes: `AfterFreezeTest.noSpaceForTheThirdStrike` |  |
| M187 | `GameResultReader.kt` | 57 | `cont.resume(read to if (read == null) bareScoreIgnored(kept) els…`: == becomes != | **no** | none: no effect. Only for the log |
| M189 | `ScreenBoardTracker.kt` | 1135 | `if (moverIsWhite == userIsWhite && myTurnStartedAtMs > 0L) {`: && becomes \|\| | **no** | none: does no harm. Only after a turn with the arrows paused, and only if his clock can't be read right after it |
| M191 | `ScreenBoardTracker.kt` | 2628 | `if (waitedMs > 0L && gen != evaluationGeneration.get()) {`: != becomes == | yes: `fix-OGR-finished-game-stepped-through-from-its-start` |  |
| M192 | `EngineTrial.kt` | 194 | `if (still.isEmpty() \|\| System.nanoTime() >= end) return…`: \|\| becomes && | yes: `EngineTrialTest.aHelperThatStaysAfterQuitFailsAndIsKilled` |  |
| M193 | `ScreenBoardTracker.kt` | 2269 | `…lockMs != null && oppLastClockMs < initMs - resetDropThreshold && o…`: < off by one | **no** | none: does no harm. Only for a clock exactly at the limit |
| M194 | `ScreenBoardTracker.kt` | 1526 | `…(actualFirstWhite == userIsWhite && myTurnStartedAtMs > 0L) {`: && becomes \|\| | **no** | none: does no harm. Only after a turn with the arrows paused, and only if his clock can't be read right after it |
| M195 | `EngineInstaller.kt` | 205 | `val sameBrain = !engine && store.brainId() != nul…`: a `!` is missing | yes: `EngineInstallerTest.aBrainFile` |  |
| M196 | `ScreenBoardTracker.kt` | 789 | `…f (worth != null && copy != null && found == null && !resultReader.l…`: && becomes \|\| | yes: `fix-SC4-result-touching-the-status-message` |  |
| M197 | `AppContract.kt` | 159 | `var held = false`: false turned round | **no** | `PlantedMistakesTest.m197` |
| M200 | `ScreenBoardTracker.kt` | 610 | `pendingBoardSignature = null`: skipped | **no** | none: does no harm. His tap then needs one look less |
| M201 | `GameResultReader.kt` | 60 | `if (!cont.isActive) return@addOnFailu…`: a `!` is missing | **no** | fix test `M182` |
| M202 | `ScreenBoardTracker.kt` | 2282 | `….abs(myCurr - oppCurr) <= 1_000L && isStandardStartingClockMs(myCurr…`: && becomes \|\| | **no** | none: does no harm. Only for a game whose clocks were never read, and there the start position must stay for a while anyway |
| M203 | `ChessEngine.kt` | 742 | `goSent = true`: true turned round | yes: `fix-MEM-restart-forgets-the-game` |  |
| M204 | `EngineStore.kt` | 281 | `fun usable(n: String) = n == OWN \|\| (entry(n) != null && !isA…`: == becomes != | yes: `HostAttackTest.installingOverABrokenCurrentKeepsTheEngineThatPlayed` |  |
| M205 | `EngineInstaller.kt` | 184 | `val takenOver = if (engine && m.files.keys.none { it.startsWit…`: && becomes \|\| | yes: `EngineInstallerTest.dataIsTakenOverFromTheEngineInUse` |  |
| M206 | `ScreenBoardTracker.kt` | 1481 | `…ap { i -> moveList[remaining + i - 1] to history[undoIdx + i] })`: - turned round | yes: `fix-G9b-taken-back-mate-then-a-draw-on-the-page` |  |
| M207 | `ScreenBoardTracker.kt` | 1092 | `if (!clk.bothFound) {`: a `!` is missing | yes: `fix-F2-flipped` |  |
| M208 | `ScreenBoardTracker.kt` | 2009 | `startposClocksSince != 0L -> "startpos_clocks"`: != becomes == | yes: `fix-OGA-capture-ended-while-the-clocks-are-read` |  |
| M209 | `AppContract.kt` | 155 | `…ind.SWITCH -> if (mine == "true" \|\| mine == "false") mine else o.def…`: \|\| becomes && | yes: `AppContractTest.setOptionLinesForWhatTheEngineListsInItsSpelling` |  |
| M210 | `ScreenBoardTracker.kt` | 1455 | `engine.requestStop()`: skipped | **no** | none: no effect. His own move just before has already stopped the search |
| M211 | `EngineStore.kt` | 148 | `…lines.getOrNull(0)?.takeIf { it == OWN \|\| isFolderName(it) } ?: OWN`: == becomes != | **no** | none: does no harm. A garbled name is refused when `current` is read |
| M212 | `ChessEngine.kt` | 770 | `ownStopAtMs = stopSentAtMs`: skipped | yes: `fix-S7c-engine-deaf-to-the-stop` |  |
| M213 | `AppContract.kt` | 115 | `if (kind == Kind.NUMBER) {`: == becomes != | yes: `AppContractTest.appJsonIsReadAndUnknownKindsAreSkipped` |  |
| M214 | `EngineStore.kt` | 127 | `…Text().trim().takeIf { it == OWN \|\| isFolderName(it) }`: \|\| becomes && | yes: `AfterFreezeTest.noSpaceForTheThirdStrike` |  |
| M215 | `EngineStore.kt` | 210 | `…de(name: String): Boolean = name != OWN && File(File(root, name), "a…`: != becomes == | yes: `AfterFreezeTest.noSpaceForTheThirdStrike` |  |
| M216 | `ScreenBoardTracker.kt` | 2144 | `…kotlin.math.abs(ms - s * 1000L) <= 1_500L }`: <= off by one | **no** | none: no effect. The clocks on the screen never stand at exactly that value |
| M217 | `EngineInstaller.kt` | 315 | `old.deleteRecursively()`: skipped | **no** | none: no effect. The clean-up right after deletes it |
| M218 | `AppContract.kt` | 271 | `…PRIVATE.firstOrNull { body == it \|\| body.startsWith("$it ") } ?: ret…`: \|\| becomes && | yes: `AppContractTest.resultsAndMemoryAreCutToTheirNamesForEvents` |  |
| M219 | `ScreenBoardTracker.kt` | 1409 | `…ckAndHandleTerminal(snapNow) && !gameOver) {`: a `!` is missing | yes: `fix-F4-look-back` |  |
| M220 | `EngineTrial.kt` | 86 | `if (!p.isAlive) line = lines.poll(200…`: a `!` is missing | yes: `EngineTrialTest.tooSlow` |  |
| M222 | `ChessEngine.kt` | 549 | `if (w == null \|\| r == null \|\| !tellLocked(before)) false else {`: a `!` is missing | yes: `fix-H1-engine-dies-twice` |  |
| M225 | `ScreenBoardTracker.kt` | 1972 | `hasActiveBoard = false`: skipped | yes: `fix-F10-move-while-covered` |  |
| M226 | `GameResultReader.kt` | 56 | `…&& withTouched.size > kept.size && parseResultLines(withTouched, us…`: && becomes \|\| | **no** | none: does no harm. Some pictures are read once more |
| M227 | `EngineInstaller.kt` | 165 | `} else if (m.id.isNullOrEmpty() \|\| m.files.isEmpty()) {`: \|\| becomes && | **no** | `PlantedMistakesTest.m227` |
| M228 | `ScreenBoardTracker.kt` | 1682 | `gameOver = false`: skipped | yes: `fix-D2-engine-is-told-something-as-it-dies` |  |
| M229 | `AppContract.kt` | 123 | `Kind.SWITCH -> if (given == "true") "true" else "false"`: == becomes != | yes: `AppContractTest.aKeptValueThatIsGoneBecomesTheDefaultAndNumbersAreHeld` |  |
| M230 | `ScreenBoardTracker.kt` | 2023 | `…InPlace \|\| pendingResult == null \|\| imageReader == null) return`: \|\| becomes && | **no** | none: does no harm. A picture is kept a little longer than needed |
| M231 | `ScreenBoardTracker.kt` | 193 | `var hasActiveBoard: Boolean = false`: false turned round | yes: `fix-SC4-result-touching-the-status-message` |  |
| M232 | `AppContract.kt` | 102 | `if (kind == Kind.CHOICE) {`: == becomes != | yes: `AppContractTest.appJsonIsReadAndUnknownKindsAreSkipped` |  |
| M233 | `ChessEngine.kt` | 827 | `pendingReadyDrain = true`: skipped | yes: `fix-M019-isready-between-two-searches` |  |
| M234 | `ScreenBoardTracker.kt` | 2075 | `…math.abs(drawnFor.top - now.top) > 4 \|\|`: > off by one | **no** | none: does no harm. One pixel more or less |
| M235 | `ScreenBoardTracker.kt` | 1784 | `engine.requestStop()`: skipped | **no** | none: does no harm. The engine finishes its thought first, a few seconds at most |
| M236 | `ScreenBoardTracker.kt` | 2418 | `…= resultLoggedForCurrentGame && !gameResigned`: a `!` is missing | yes: `fix-F33-back-from-the-start-position` |  |
| M237 | `ScreenBoardTracker.kt` | 887 | `evaluationGeneration.incrementAndGet()`: skipped | **no** | none: no effect. Every way there has counted up before |
| M239 | `ScreenBoardTracker.kt` | 1327 | `unrecognizedTransitionCount = 0`: skipped | **no** | fix test `M239` |
| M240 | `ScreenBoardTracker.kt` | 1898 | `resultReopened = true`: skipped | **no** | fix test `M240` |
| M241 | `EngineStore.kt` | 210 | `…: String): Boolean = name != OWN && File(File(root, name), "aside").…`: && becomes \|\| | yes: `AfterFreezeTest.noSpaceForTheThirdStrike` |  |
| M242 | `ScreenBoardTracker.kt` | 148 | `…ate) = if (moveRejected && state == EngineState.READY) EngineState.N…`: == becomes != | yes: `fix-G10a-impossible-move-from-the-engine` |  |
| M243 | `ScreenBoardTracker.kt` | 1596 | `gameOver = false`: skipped | yes: `fix-OGB-held-over-a-mating-square` |  |
| M244 | `EngineInstaller.kt` | 127 | `if (size > 0) progress(0.4f * (total.toFloa…`: > off by one | **no** | none: no effect. Only an empty file has the size 0 |
| M245 | `ScreenBoardTracker.kt` | 760 | `resultScanInFlight = true`: skipped | **no** | none: does no harm. Two reads of the text may run side by side |
| M246 | `ScreenBoardTracker.kt` | 1534 | `…v, firstMove, nextSideIsWhite = !actualFirstWhite, actualBoard =…`: a `!` is missing | **no** | fix test `M246` |
| M247 | `EngineInstaller.kt` | 186 | `…takenOver.sumOf { it.length() } + SPARE) throw Refused(NO_SPACE)`: + turned round | yes: `PlantedMistakesTest.m023_noSpaceToUnpackSaysSo` |  |
| M249 | `EngineInstaller.kt` | 210 | `…(engine) m.at else 0L, m.news, !engine, older)`: a `!` is missing | yes: `EngineInstallerTest.anOlderOneIsAskedOnceAndRefusedFromThePc` |  |
| M250 | `EngineStore.kt` | 146 | `if (!nextFile.exists()) return`: a `!` is missing | yes: `EngineInstallerTest.killedAtAnyMomentOfAnInstallation` |  |
| M251 | `AppContract.kt` | 107 | `…JSONArray)?.takeIf { it.length() > 1 }?.let { text(it.get(1)) } ?:…`: > off by one | **no** | `PlantedMistakesTest.m251` |
| M252 | `EngineTrial.kt` | 194 | `…l.isEmpty() \|\| System.nanoTime() >= end) return still`: >= off by one | **no** | none: no effect. A nanosecond |
| M253 | `GameResultReader.kt` | 149 | `…m, to).ifEmpty { at(from - 1, to + 1) }`: + turned round | yes: `GameResultReaderTest.theReasonStandsBesideTheResult` |  |
| M254 | `EngineStore.kt` | 260 | `if (count >= STRIKES_OUT) {`: >= off by one | yes: `AfterFreezeTest.noSpaceForTheThirdStrike` |  |
| M255 | `ScreenBoardTracker.kt` | 1757 | `…math.abs(it - start) <= 3_000L } && read.all { it > 0L && it >= star…`: && becomes \|\| | **no** | fix test `M255` |
| M256 | `ScreenBoardTracker.kt` | 2036 | `…\| resultLoggedForCurrentGame \|\| !hasActiveBoard \|\| moveList.isEmp…`: a `!` is missing | yes: `fix-F8-play-goes-on` |  |
| M257 | `EngineStore.kt` | 331 | `…-> File(dir, f).let { it.isFile && it.length() > 0 } } }`: && becomes \|\| | yes: `PlantedMistakesTest.m002_aBrainWithAnEmptyFileIsNone` |  |
| M258 | `GameResultReader.kt` | 56 | `…read == null && withTouched.size > kept.size && parseResultLines(wi…`: > off by one | **no** | none: no effect. With nothing touched both reads are the same |
| M259 | `AppContract.kt` | 208 | `…s("Brain", true) }?.value?.value == "Classic"`: == becomes != | yes: `AppContractTest.withoutABrainTheStandInCountsEverywhereAndHisChoiceStays` |  |
| M260 | `ScreenBoardTracker.kt` | 1203 | `…ngResult?.takeIf { it.ranOn == 0 && it.plies == moveList.size && !ga…`: && becomes \|\| | yes: `fix-M160-text-of-the-page-then-a-new-game` |  |
| M261 | `ScreenBoardTracker.kt` | 1636 | `if (obs != SquareColor.OCCLUDED && obs != exp) {`: && becomes \|\| | yes: `unit: HUNG/CRASHED exit -9` |  |
| M262 | `ScreenBoardTracker.kt` | 1897 | `resultLoggedForCurrentGame = false`: false turned round | yes: `fix-RVA-mate-taken-back-then-40s-away-then-a-draw` |  |
| M263 | `ChessEngine.kt` | 353 | `destroyProcessTreeLocked()`: skipped | **no** | none: does no harm. The next start, or the end of the overlay, takes the failed engine down |
| M264 | `AppContract.kt` | 208 | `…one { it.equals("Brain", true) } \|\| values.entries.firstOrNull { it.…`: \|\| becomes && | yes: `AppContractTest.withoutABrainTheStandInCountsEverywhereAndHisChoiceStays` |  |
| M265 | `EngineStore.kt` | 205 | `…e, of) -> File(dir, file).let { !it.isFile \|\| it.length() != of.f…`: a `!` is missing | yes: `AfterFreezeTest.noSpaceForTheThirdStrike` |  |
| M266 | `KeptGame.kt` | 22 | `if (kept?.let { nowMs - it.atMs !in 0..KEEP_MS } == true) kept =…`: a `!` is missing | yes: `KeptGameTest.isHandedOutOnceAndOnlyForAQuarterOfAnHour` |  |
| M267 | `ScreenBoardTracker.kt` | 1712 | `if (!otherTime && !hadRun) return false`: a `!` is missing | **no** | none: does no harm. A game without a move is started once more from the same position |
| M269 | `ScreenBoardTracker.kt` | 2193 | `…isStandardStartingClockMs(black) && white >= black - 60_000L && whit…`: && becomes \|\| | yes: `fix-OGA-capture-ended-while-the-clocks-are-read` |  |
| M270 | `AppContract.kt` | 237 | `…text.isNotEmpty() && text.length <= MAX_KEEP) FromEngine.Keep(text)…`: <= off by one | yes: `HostAttackTest.aKeepLineOver8000CharactersIsLeftOutAndNonsenseIsIgnored` |  |
| M271 | `EngineTrial.kt` | 90 | `if (line == "\u0000") throw Failed("the engi…`: == becomes != | yes: `EngineTrialTest.aHelperThatStaysAfterQuitFailsAndIsKilled` |  |
| M272 | `ScreenBoardTracker.kt` | 2215 | `startposClocksSince = 0L`: skipped | **no** | none: does no harm. A still page is only looked at more often |
| M273 | `EngineTrial.kt` | 172 | `if (up == root) { marked.add(pid); break }`: == becomes != | yes: `EngineTrialTest.brainOk` |  |
| M274 | `ChessEngine.kt` | 893 | `…rCase() == now.sideToMoveIsWhite && !ChessBoardState.isLegalMove(now…`: && becomes \|\| | yes: `fix-F1-page-scrolls` |  |
| M275 | `ScreenBoardTracker.kt` | 1363 | `…IsWhite, prev.sideToMoveIsWhite) == null &&`: == becomes != | yes: `fix-FBB2-no-clock-unfinished-then-black-again-first-move-at-once` |  |
| M276 | `EngineInstaller.kt` | 259 | `return (folder == "bin" \|\| folder == "data") && PL…`: == becomes != | yes: `EngineInstallerTest.killedAtAnyMomentOfAnInstallation` |  |
| M277 | `ScreenBoardTracker.kt` | 363 | `…l waitMs = if (loopRestarts.size > MAX_LOOP_RESTARTS) (loopRestarts…`: > off by one | **no** | none: does no harm. The reading waits after three errors in a minute instead of four |
| M278 | `ScreenBoardTracker.kt` | 1135 | `if (moverIsWhite == userIsWhite && myTurnStartedAtMs…`: == becomes != | **no** | none: does no harm. One thinking time is missing, in a game that comes back to the start position |
| M279 | `ScreenBoardTracker.kt` | 814 | `} else if (oppZero && !myZero && (clk.myClockMs ?: 0L)…`: && becomes \|\| | yes: `fix-F1-page-scrolls` |  |
| M280 | `ScreenBoardTracker.kt` | 1825 | `if (!exactMatch) {`: a `!` is missing | yes: `fix-F24-other-colour-without-clocks` |  |
| M281 | `AppContract.kt` | 263 | `…<= MAX_KEEP && it.none { c -> c == '\n' \|\| c == '\r' } }?.let { "ap…`: == becomes != | yes: `AppContractTest.theAppsLines` |  |
| M282 | `AppContract.kt` | 263 | `…Blank() && it.length <= MAX_KEEP && it.none { c -> c == '\n' \|\| c ==…`: && becomes \|\| | yes: `AppContractTest.theAppsLines` |  |
| M283 | `ScreenBoardTracker.kt` | 2665 | `if (!ran) return`: a `!` is missing | yes: `fix-R7a-increment-of-2-is-learned` |  |
| M284 | `ChessEngine.kt` | 181 | `isShuttingDown = false`: false turned round | yes: `fix-CC1-stop-during-launch` |  |
| M285 | `ScreenBoardTracker.kt` | 1072 | `…givenUpGame && lastLostSnapshot != null && lastLostSnapshot?.board…`: != becomes == | yes: `fix-F2-needs-new-game` |  |
| M286 | `AppContract.kt` | 269 | `…rk = if (line.startsWith(">>> ") \|\| line.startsWith("<<< ")) line.ta…`: \|\| becomes && | yes: `AppContractTest.resultsAndMemoryAreCutToTheirNamesForEvents` |  |
| M287 | `ChessEngine.kt` | 535 | `destroyProcessTreeLocked()`: skipped | **no** | fix test `M287` |
| M289 | `ScreenBoardTracker.kt` | 2263 | `…shold = maxOf(3_000L, clockIncMs + 1_000L)`: + turned round | **no** | none: does no harm. Only with an increment of 3 s or more, and only for a game that comes back to the start position with nearly full clocks |
| M292 | `EngineStore.kt` | 265 | `…?: OWN, null) else if (previous == name) set(current, null)`: == becomes != | yes: `HostAttackTest.theThirdStrikeOfThePreviousLeavesTheCurrent` |  |
| M293 | `ChessEngine.kt` | 635 | `if (!startEngineLocked(config, tries,…`: a `!` is missing | yes: `fix-H1-engine-dies-twice` |  |
| M294 | `EngineTrial.kt` | 109 | `seen.addAll(processes(p, mark))`: skipped | **no** | none: does no harm. The same look is taken again after each move |
| M295 | `EngineInstaller.kt` | 208 | `if (older && way == Way.PC) throw Refused(OLD…`: && becomes \|\| | yes: `EngineFileFindingsTest.gf1_failedTrialOnReinstallKeepsStrikes` |  |
| M296 | `ChessEngine.kt` | 531 | `…g?.let { wantsAiChip(config, it) != startedForChip } == true) {`: != becomes == | yes: `fix-H6-result-and-a-glimpse-of-a-new-game` |  |
| M297 | `ScreenBoardTracker.kt` | 862 | `…(first.myMs != null && seen.myMs != null && first.myMs != seen.myMs)…`: != becomes == | yes: `fix-M039-result-text-while-one-clock-runs` |  |
| M299 | `EngineTrial.kt` | 120 | `if (needsBrain(offered) && brain != AppContract.BrainState.OK) {`: != becomes == | yes: `EngineTrialTest.brainNotMentionedThoughABrainOptionWasSent` |  |
| M300 | `GameResultReader.kt` | 175 | `.any { (score, means) -> means != winner && scoreOfResult(near, sc…`: != becomes == | yes: `GameResultReaderTest.bareScoresAreNotResults` |  |
| M301 | `ScreenBoardTracker.kt` | 2521 | `val wholeTurn = !clockGapTainted && movesSoFar.size - lastClockPlies…`: && becomes \|\| | yes: `fix-M020-no-increment-from-turns-out-of-sight` |  |
| M302 | `EngineStore.kt` | 161 | `…getOrNull(0)?.takeIf { it == OWN \|\| isFolderName(it) }`: \|\| becomes && | **no** | `PlantedMistakesTest.m302` |
| M303 | `ScreenBoardTracker.kt` | 2076 | `…bs(drawnFor.bottom - now.bottom) > 4`: > off by one | **no** | none: does no harm. A window 4 pixels off is drawn again |
| M304 | `ChessEngine.kt` | 118 | `private var isGoInFlight = false`: false turned round | **no** | none: does no harm. One `stop` before the first move, which an engine ignores |
| M305 | `ChessEngine.kt` | 312 | `isEngineReady = true`: skipped | yes: `fix-H3-engine-hangs-twice` |  |
| M306 | `AppContract.kt` | 155 | `o.kind == Kind.SWITCH -> if (mine == "true…`: == becomes != | yes: `AppContractTest.setOptionLinesForWhatTheEngineListsInItsSpelling` |  |
| M307 | `GameResultReader.kt` | 236 | `…= l.removeRange(m.range).trim { !it.isLetterOrDigit() }`: a `!` is missing | yes: `GeminiBugCheckTest.g5_falseResultPhrasesIgnored` |  |
| M308 | `ScreenBoardTracker.kt` | 1929 | `if (currentSnapshot != null && moveList.isNotEmpty() && !gameOv…`: && becomes \|\| | yes: `fix-RVH-given-up-game-then-black-with-the-first-move-made` |  |
| M309 | `AppContract.kt` | 53 | `Limits(), speaksApp = false`: false turned round | yes: `AppContractTest.noneOrBrokenMeansTheBuiltInList` |  |
| M310 | `EngineStore.kt` | 291 | `…&& it.name != current && it.name != previous }.forEach {`: != becomes == | yes: `AfterFreezeTest.noSpaceForTheThirdStrike` |  |
| M311 | `ChessEngine.kt` | 625 | `…sEngineReady \|\| process?.isAlive != true) {`: != becomes == | yes: `fix-H1-engine-dies-twice` |  |
| M312 | `ScreenBoardTracker.kt` | 1788 | `…, advanceSnapshot(before, move, !before.sideToMoveIsWhite, board)…`: a `!` is missing | yes: `fix-S1c-rematch-as-black-first-move-after-300ms` |  |
| M313 | `ScreenBoardTracker.kt` | 732 | `pictureWaitsForScan = false`: false turned round | **no** | none: does no harm. A still page is looked at once more |
| M314 | `ScreenBoardTracker.kt` | 2190 | `…Ms) && goesOn(opp, g.oppLastMs)) \|\| (goesOn(my, g.oppLastMs) && goes…`: \|\| becomes && | yes: `fix-F24-glimpse-at-five-minutes` |  |
| M315 | `EngineStore.kt` | 56 | `…uble()?.takeIf { it % 1.0 == 0.0 && it >= Int.MIN_VALUE && it <= Int…`: && becomes \|\| | yes: `EngineFileFindingsTest.gf2_gf4_anUnreadableAppOrFormatIsRefusedAsTooNew` |  |
| M316 | `EngineTrial.kt` | 120 | `if (needsBrain(offered) && brain != AppContract.BrainState.…`: && becomes \|\| | yes: `EngineTrialTest.aHelperThatStaysAfterQuitFailsAndIsKilled` |  |
| M318 | `ScreenBoardTracker.kt` | 2366 | `gameOver = false`: skipped | yes: `fix-F8-play-goes-on` |  |
| M319 | `ScreenBoardTracker.kt` | 2183 | `…l margin = maxOf(3_000L, g.incMs + 1_000L) + 2_000L`: + turned round | **no** | none: does no harm. It takes an increment of 3 s or more, a move within one second and a look back at the start before the next clock reading |
| M320 | `EngineInstaller.kt` | 203 | `val sameEngine = engine && (inUse?.dir?.let { Manifest.read…`: && becomes \|\| | yes: `AfterFreezeTest.noSpaceForTheThirdStrike` |  |
| M321 | `ScreenBoardTracker.kt` | 2006 | `…ntTimeMillis() - lastPictureAtMs >= OWN_TURN_STILL_MS -> "first_matc…`: >= off by one | **no** | none: no effect. A thousandth of a second |
| M322 | `EngineInstaller.kt` | 204 | `…it == store.own().commit && m.at == store.own().at))`: == becomes != | **no** | `PlantedMistakesTest.m322` |
| M323 | `ScreenBoardTracker.kt` | 1353 | `…ntTarget = prev.enPassantTarget) == null &&`: == becomes != | yes: `fix-OGD3-back-to-the-finished-game-then-the-next-one` |  |
| M324 | `GameResultReader.kt` | 50 | `if (txt.isEmpty() \|\| box != null && excludeRects.any { it.co…`: != becomes == | **no** | none: does no harm. A line behind one of our own windows is still left out; the text is only read once more |
| M325 | `ScreenBoardTracker.kt` | 206 | `private var startposGone = false`: false turned round | **no** | none: no effect. The first look at a game sets it |
| M326 | `GameResultReader.kt` | 56 | `…tLines(withTouched, userIsWhite) != null`: != becomes == | yes: `fix-SC4-result-touching-the-status-message` |  |
| M327 | `EngineInstaller.kt` | 164 | `…hes(Regex("[A-Za-z0-9+]{1,40}")) \|\| m.at <= 0) throw Refused(NOT_OUR…`: \|\| becomes && | yes: `PlantedMistakesTest.m053_aCommitThatIsNoPlainWordIsRefused` |  |
| M328 | `ScreenBoardTracker.kt` | 1585 | `if (mover != userIsWhite) {`: != becomes == | **no** | none: does no harm. The move found next ends the old search itself |
| M329 | `ScreenBoardTracker.kt` | 631 | `…ame.Kept(lastLostGame?.takeIf { !it.resultLogged }, lastLostSnaps…`: a `!` is missing | **no** | fix test `M329` |
| M330 | `AppContract.kt` | 91 | `…ng) = s.isNotBlank() && s.length <= 200 && s.none { it < ' ' }`: <= off by one | **no** | none: no effect. No engine has a name of exactly 200 characters |
| M331 | `GameResultReader.kt` | 175 | `…score, means) -> means != winner && scoreOfResult(near, score) != nu…`: && becomes \|\| | yes: `FableBugCheckTest.aCheckmateIsNotCalledAResignation` |  |
| M332 | `EngineInstaller.kt` | 160 | `if (m.format > 1 \|\| m.app > AppContract.VERSION…`: > off by one | yes: `AfterFreezeTest.noSpaceForTheThirdStrike` |  |
| M333 | `ChessEngine.kt` | 1126 | `…r.listFiles { f -> f.isDirectory && f.name.all { it.isDigit() } } ?:…`: && becomes \|\| | **no** | none: no effect. The phone has no such files, and one is passed over right after |
| M334 | `ScreenBoardTracker.kt` | 1710 | `…n.math.abs(clk.myClockMs - init) >= 5_000L`: >= off by one | **no** | none: no effect. A thousandth of a second |
| M335 | `ScreenBoardTracker.kt` | 1985 | `…veList.isNotEmpty() && !gameOver && !gameResigned) {`: && becomes \|\| | yes: `fix-RVH-given-up-game-then-black-with-the-first-move-made` |  |
| M336 | `EngineInstaller.kt` | 209 | `if (way != Way.PC && (older \|\| way == Way.SHARED)) {`: && becomes \|\| | yes: `AfterFreezeTest.noSpaceForTheThirdStrike` |  |
| M337 | `ScreenBoardTracker.kt` | 836 | `…Read(clk, ofCheckedFrame = worth != null)`: != becomes == | **no** | none: does no harm. The clocks are read more often than needed |
| M338 | `ChessEngine.kt` | 792 | `deferred.cancel()`: skipped | **no** | none: does no harm. The engine is closed at a stop, and the wait for its line ends with it |
| M339 | `ChessEngine.kt` | 1095 | `.let { if (it.size > 1 && it[0].endsWith("/linker64")…`: > off by one | **no** | none: no effect. A list of one has no second name to show, and the state for adb says `?` |
| M340 | `ScreenBoardTracker.kt` | 1642 | `clockGapTainted = true`: skipped | **no** | none: does no harm. Only when the other side's piece is held on this same screen, and only the learnt increment could be off for a turn |
| M341 | `EngineTrial.kt` | 87 | `else if (System.nanoTime() < end) continue`: < off by one | **no** | none: no effect. A nanosecond |
| M343 | `EngineInstaller.kt` | 97 | `…false, if (freeSpace(store.root) < SPARE) NO_SPACE else UNREADABLE,…`: < off by one | **no** | none: no effect. A byte of free space |
| M344 | `GameResultReader.kt` | 42 | `if (!cont.isActive) return@addOnSucce…`: a `!` is missing | yes: `fix-SC4-result-touching-the-status-message` |  |
| M345 | `ScreenBoardTracker.kt` | 827 | `…opy != null && found == null && !resultReader.lastReadFailed) res…`: a `!` is missing | yes: `fix-M182-text-read-fails-as-the-result-appears` |  |
| M347 | `ChessEngine.kt` | 639 | `started = true`: skipped | **no** | none: does no harm. The next branch takes the same time off; only a move with under 3 s left is still asked for |
| M348 | `EngineStore.kt` | 115 | `if (!tmp.renameTo(file)) throw java.i…`: a `!` is missing | yes: `AfterFreezeTest.noSpaceForTheThirdStrike` |  |
| M349 | `AppContract.kt` | 190 | `if (!fullPower) set("UCI_Elo", elo.to…`: a `!` is missing | yes: `AppContractTest.setOptionLinesForWhatTheEngineListsInItsSpelling` |  |
| M350 | `KeptGame.kt` | 23 | `return kept != null`: != becomes == | yes: `KeptGameTest.isHandedOutOnceAndOnlyForAQuarterOfAnHour` |  |
| M351 | `GameResultReader.kt` | 51 | `withTouched.add(txt)`: skipped | yes: `fix-SC4-result-touching-the-status-message` |  |
| M352 | `ScreenBoardTracker.kt` | 2662 | `resignationNotOnPage = true`: true turned round | yes: `fix-FBB5-resigns-then-he-resigns-on-the-page` |  |
| M353 | `ChessEngine.kt` | 126 | `private var isShuttingDown = false`: false turned round | **no** | none: no effect. Every start sets it before it is asked |
| M354 | `EngineInstaller.kt` | 308 | `if (dir.exists() && !dir.renameTo(old)) throw IOExcep…`: a `!` is missing | yes: `EngineInstallerTest.aBrainFile` |  |
| M355 | `EngineInstaller.kt` | 173 | `if (of.first < 0 \|\| of.first > cap) throw Refused(NOT_OURS, "si…`: > off by one | **no** | none: no effect. No file is exactly as large as the limit |
| M356 | `ChessEngine.kt` | 1103 | `…(): Boolean = process?.isAlive == true`: true turned round | **no** | none: does no harm. Only the state for adb would say it wrong |
| M357 | `ChessEngine.kt` | 869 | `if (!isShuttingDown && !shouldAbort()) {`: a `!` is missing | **no** | none: does no harm. The same check comes again at the top of the next try |
| M358 | `EngineStore.kt` | 214 | `…&& (it.brain == null \|\| it.brain == brain) }`: == becomes != | yes: `EngineStoreTest.anEngineWhoseBrainIsGoneIsSkipped` |  |
| M359 | `EngineStore.kt` | 32 | `if ((kind != "engine" && kind != "brain") \|\| listed == nu…`: && becomes \|\| | yes: `AfterFreezeTest.noSpaceForTheThirdStrike` |  |
| M360 | `EngineStore.kt` | 273 | `if (name != OWN && isFolderName(name)) File(…`: != becomes == | yes: `EngineStoreTest.strikesClear` |  |
| M361 | `ScreenBoardTracker.kt` | 1997 | `pendingSavedGame = null`: skipped | **no** | none: no effect. A game that is followed has cleared it before |
| M362 | `ScreenBoardTracker.kt` | 1253 | `…ard && moveList.isNotEmpty() && !gameEndedOnBoard) {`: a `!` is missing | **no** | fix test `M362` |
| M363 | `AppContract.kt` | 284 | `if (prefs["moodfish_new_brain"] == false) kept["Brain"] = "Classic"`: == becomes != | yes: `AppContractTest.theSettingsOf16` |  |
| M364 | `ScreenBoardTracker.kt` | 365 | `while (loopRestarts.size > MAX_LOOP_RESTARTS + 1) loopResta…`: > off by one | yes: `fix-R11b-error-again-and-again-in-the-reading-loop` |  |
| M365 | `AppContract.kt` | 155 | `….kind == Kind.SWITCH -> if (mine == "true" \|\| mine == "false") mine…`: == becomes != | yes: `AppContractTest.aKeptValueThatIsGoneBecomesTheDefaultAndNumbersAreHeld` |  |
| M366 | `ScreenBoardTracker.kt` | 1141 | `midGameStartposLogged = false`: false turned round | **no** | none: no effect. Only a line in the app's log |
| M367 | `ScreenBoardTracker.kt` | 1739 | `gameEndedOnBoard = false`: skipped | **no** | fix test `M367` |
| M368 | `EngineStore.kt` | 256 | `…= OWN \|\| !isFolderName(name) \|\| !dir.isDirectory) return 0`: a `!` is missing | yes: `AfterFreezeTest.noSpaceForTheThirdStrike` |  |
| M370 | `EngineInstaller.kt` | 179 | `if (engine && m.brain != null && m.brain != store.brainId()) thro…`: && becomes \|\| | yes: `EngineInstallerTest.aBrainFile` |  |
| M371 | `EngineStore.kt` | 55 | `…un version(v: Any?): Int = if (v == null) 1`: == becomes != | yes: `EngineFileFindingsTest.gf2_gf4_anUnreadableAppOrFormatIsRefusedAsTooNew` |  |
| M372 | `AppContract.kt` | 91 | `…able(s: String) = s.isNotBlank() && s.length <= 200 && s.none { it <…`: && becomes \|\| | **no** | `PlantedMistakesTest.m372` |
| M373 | `EngineStore.kt` | 127 | `…le.readText().trim().takeIf { it == OWN \|\| isFolderName(it) }`: == becomes != | yes: `EngineStoreTest.damagedFilesFallBackToOwn` |  |
| M374 | `GameResultReader.kt` | 167 | `…n at(from, to).ifEmpty { at(from - 1, to + 1) }`: - turned round | yes: `OwnWebsiteResultTest.aWinOnTimeIsNotAResignation` |  |
| M375 | `EngineTrial.kt` | 171 | `while (up != null && up > 1 && steps++ < 32) {`: > off by one | **no** | none: no effect. Process 1 is never the engine's, one step more finds nothing |
| M376 | `ChessEngine.kt` | 912 | `resigned = true`: skipped | yes: `fix-F2-after-resignation` |  |
| M377 | `ScreenBoardTracker.kt` | 2159 | `…eIf { !it.isRecycled && it.width == screenWidth && it.height == scre…`: == becomes != | **no** | none: does no harm. Each picture takes new memory instead of the old |
| M378 | `AppContract.kt` | 263 | `…KEEP && it.none { c -> c == '\n' \|\| c == '\r' } }?.let { "app restor…`: \|\| becomes && | yes: `AppContractTest.theAppsLines` |  |
| M379 | `ChessEngine.kt` | 850 | `if (res != null && !shouldAbort() && wouldDrawWrongA…`: a `!` is missing | yes: `fix-FA-1-engine-plays-an-illegal-move-once` |  |
| M380 | `ScreenBoardTracker.kt` | 843 | `gameOver = true`: true turned round | **no** | fix test `M380` |
| M381 | `EngineInstaller.kt` | 204 | `…EngineStore.OWN && m.files.keys == setOf("engine.zip") && m.commit…`: == becomes != | yes: `PlantedMistakesTest.m322_theAppsOwnEngineAsAFileIsAlreadyThere` |  |
| M383 | `ChessEngine.kt` | 918 | `mateIn = null`: skipped | **no** | none: does no harm. The score isn't used to choose or show a move |
| M384 | `ScreenBoardTracker.kt` | 2555 | `…myZero = reading.myClockMs == 0L && reading.myRawText.contains("0:00…`: && becomes \|\| | yes: `fix-F5-after-short-game` |  |
| M385 | `GameResultReader.kt` | 248 | `…alse, reason.ifEmpty { if (label == "Draw") "draw" else "result" },…`: == becomes != | yes: `OwnWebsiteResultTest.theSitesOwnDrawsAreResults` |  |
| M386 | `ScreenBoardTracker.kt` | 1111 | `…&& lastLostGame !== givenUpGame && lastLostSnapshot != null && last…`: && becomes \|\| | yes: `fix-RVD-given-up-game-then-shorter-new-game` |  |
| M387 | `ScreenBoardTracker.kt` | 2329 | `….abs(myCurr - oppCurr) <= 1_000L && isStandardStartingClockMs(myCurr…`: && becomes \|\| | **no** | fix test `M387` |
| M388 | `EngineTrial.kt` | 115 | `if (best !in LEGAL) throw Failed("the move…`: a `!` is missing | yes: `EngineTrialTest.aHelperThatStaysAfterQuitFailsAndIsKilled` |  |
| M390 | `AppContract.kt` | 156 | `…-> if (o.choices.any { it.value == mine }) mine else o.default`: == becomes != | yes: `AppContractTest.aKeptValueThatIsGoneBecomesTheDefaultAndNumbersAreHeld` |  |
| M391 | `ChessEngine.kt` | 916 | `if (cpIdx != -1 && cpIdx + 1 < parts.size) {`: + turned round | **no** | none: no effect. The number always stands behind `cp` |
| M392 | `GameResultReader.kt` | 33 | `recycleAfter: Boolean = true`: true turned round | **no** | none: no effect. The one caller always says which |
| M393 | `EngineTrial.kt` | 200 | `seen.addAll(processes(p, mark))`: skipped | **no** | none: does no harm. The same look is taken again right after |
| M394 | `AppContract.kt` | 222 | `…("info string app ").takeIf { it != line.trim() } ?: return null`: != becomes == | yes: `AppContractTest.theEnginesAppLines` |  |
| M395 | `ScreenBoardTracker.kt` | 2528 | `moveRejected = false`: skipped | **no** | none: does no harm. The next move resets it too, and so does his tap on the bubble |
| M396 | `ScreenBoardTracker.kt` | 288 | `if (started && lastGameStatus == "Loading Moodf…`: && becomes \|\| | **no** | none: does no harm. Only one line of text while the engine loads |
| M397 | `ScreenBoardTracker.kt` | 1345 | `lastLostSnapshot = null`: skipped | **no** | none: no effect. Without the game the position is never looked at |
| M398 | `ScreenBoardTracker.kt` | 901 | `…Ms != null && seen.oppMs != null && first.oppMs != seen.oppMs))`: && becomes \|\| | yes: `fix-F8-play-goes-on` |  |
| M399 | `ScreenBoardTracker.kt` | 1867 | `if (!direct.sawTransparent) return Pa…`: a `!` is missing | **no** | none: does no harm. Every picture is read twice, which only costs time |
| M401 | `ScreenBoardTracker.kt` | 1539 | `while (moveList.size > remaining) {`: > off by one | yes: `fix-F4-look-back` |  |
| M402 | `ScreenBoardTracker.kt` | 1988 | `newGameSinceStash = false`: skipped | **no** | fix test `M402` |
| M403 | `ChessEngine.kt` | 1054 | `if (!proc.waitFor(400, TimeUnit.MILLI…`: a `!` is missing | **no** | fix test `M403` |
| M404 | `ScreenBoardTracker.kt` | 690 | `gameOver = true`: true turned round | yes: `fix-NXE-resigned-then-as-black-against-a-quick-first-move-no-clock` |  |
| M405 | `ScreenBoardTracker.kt` | 1113 | `…& pendingSavedGame?.resultLogged == false && pendingSavedSnapshot !=…`: == becomes != | **no** | fix test `M405` |
| M406 | `ScreenBoardTracker.kt` | 2226 | `return !barelyBegun && !(kotlin.math.abs(my - opp) <= 1…`: && becomes \|\| | **no** | none: does no harm. After a very short game the next one is noticed a second or two later |
| M407 | `ChessEngine.kt` | 415 | `if (brain?.state != said.state) Events.add("BRAIN ${…`: != becomes == | **no** | none: does no harm. Only the list of events for the phone checks |
| M408 | `ScreenBoardTracker.kt` | 2557 | `if (reading.bothFound && myZero && !oppZero && (reading.oppClockMs…`: && becomes \|\| | yes: `fix-F1-page-scrolls` |  |
| M409 | `ScreenBoardTracker.kt` | 2395 | `…sideToMoveIsWhite != userIsWhite \|\| lookBackTail.isNotEmpty() \|\| gam…`: \|\| becomes && | **no** | none: no effect. An arrow for this very position is only there on his turn |
| M410 | `ScreenBoardTracker.kt` | 1094 | `…& resultLoggedForCurrentGame && !needsNewGame && userIsWhite == s…`: a `!` is missing | yes: `fix-OGR-finished-game-stepped-through-from-its-start` |  |
| M411 | `ScreenBoardTracker.kt` | 950 | `if (!scanMutex.tryLock()) {`: a `!` is missing | yes: `fix-SC4-result-touching-the-status-message` |  |
| M412 | `ChessEngine.kt` | 768 | `if (!stopSentForCurrentGo) {`: a `!` is missing | yes: `fix-FB3-engine-hangs-once` |  |
| M413 | `ScreenBoardTracker.kt` | 1219 | `midGameStartposLogged = false`: skipped | **no** | none: no effect. Only a line in the app's log |
| M414 | `AppContract.kt` | 155 | `…CH -> if (mine == "true" \|\| mine == "false") mine else o.default`: == becomes != | yes: `AppContractTest.setOptionLinesForWhatTheEngineListsInItsSpelling` |  |
| M415 | `EngineInstaller.kt` | 160 | `if (m.format > 1 \|\| m.app > AppContract.VERSION) throw Refus…`: > off by one | yes: `AfterFreezeTest.noSpaceForTheThirdStrike` |  |
| M417 | `ScreenBoardTracker.kt` | 1631 | `if (moveList.isNotEmpty() && history.size >= 2 &&`: && becomes \|\| | yes: `fix-FBB6-looks-back-and-mine-bishop-is-seen-halfway` |  |
| M418 | `EngineStore.kt` | 233 | `…us, OWN).distinct().filter { it !in lost }`: a `!` is missing | yes: `AfterFreezeTest.noSpaceForTheThirdStrike` |  |
| M419 | `EngineTrial.kt` | 104 | `}) { it == "uciok" }`: == becomes != | yes: `EngineTrialTest.aGoodEnginePasses` |  |
| M420 | `ScreenBoardTracker.kt` | 908 | `if (first.ranOn == 0) lastResultScanAtMs = nowMs -…`: == becomes != | **no** | none: does no harm. The second look at a result comes up to 2 s later |
| M422 | `GameResultReader.kt` | 60 | `lastReadFailed = read == null && withTouched.size > kept.size &&…`: && becomes \|\| | **no** | none: does no harm. The text is read more often than needed |
| M423 | `ScreenBoardTracker.kt` | 2021 | `boardNotFound = true`: skipped | **no** | fix test `M423` |
| M425 | `EngineInstaller.kt` | 203 | `…(File(it, Manifest.FILE))?.files == m.files }`: == becomes != | yes: `AfterFreezeTest.noSpaceForTheThirdStrike` |  |
| M426 | `ChessEngine.kt` | 934 | `…bestMove == "(none)" \|\| bestMove == "0000" \|\| bestMove == null) {`: == becomes != | yes: `fix-F1-page-scrolls` |  |
| M427 | `ScreenBoardTracker.kt` | 2338 | `…otlin.math.abs(myCurr - oppCurr) <= 1_000L && isStandardStartingCloc…`: <= off by one | **no** | none: no effect. A thousandth of a second |
| M428 | `GameResultReader.kt` | 65 | `lastReadFailed = true`: true turned round | yes: `fix-M182-text-read-fails-as-the-result-appears` |  |
| M429 | `ScreenBoardTracker.kt` | 1614 | `engine.requestStop()`: skipped | **no** | none: no effect. The same picture is looked at again at once, and its move ends the old search |
| M430 | `ChessEngine.kt` | 786 | `stopSentForCurrentGo = false`: false turned round | **no** | none: no effect. The next question to the engine sets it again |
| M432 | `EngineInstaller.kt` | 326 | `if (n < 0) break`: < off by one | **no** | none: no effect. A read never gives 0 bytes here |
| M433 | `ChessEngine.kt` | 393 | `if (slow.isEmpty() \|\| slow.size == freqs.size) return null`: == becomes != | **no** | none: does no harm. The engine then isn't kept off the fastest core, so the phone gets warmer; no game changes |
| M434 | `ChessEngine.kt` | 499 | `if (ok) pendingReadyDrain = false`: false turned round | **no** | none: does no harm. One more `isready` before the next move |
