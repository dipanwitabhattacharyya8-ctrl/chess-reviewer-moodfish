# Moodfish Android App Bug Check — Gemini Report (`28db13b`)

## 1. Verdict
The app's core move-tracking, chess rules (100,259 legal moves checked vs `python-chess`), `Moods` bounds/averaging (1,051,366 simulated games), and multi-threaded `Events`/`GameLog` storage are fundamentally solid and pass all 66 existing replay fix tests plus 83 unit tests. However, real bugs remain: most seriously, OCR misreads `"l0:00"`/`"I0:00"`/`"0:00:000"` parse as `"0:00"` and can end a live game as a timeout, `ScreenBoardTracker` has two unsynchronized cross-thread state races (`myLastClockMs!!`/`oppLastClockMs!!` NPE and `falseResults` `HashSet`), `GameResultReader` still matches 25 ordinary/chat phrases and misses `"White resigns"`/`"50-move rule"`, and `Events.scrub` (plus `tools/collect_faults.py`) misses double-disambiguated SAN, `0-0`, `=q`, and double-quoted/unquoted names. Exhaustive tables of every file write/log, opened resource, `catch`, setting, limit, UI string, and crash site are in `gemini/LISTS.md` in the check folder on the PC.

## 2. Findings (Worst First)

- **G1 — Clock misreads of `"10:00"` (`"l0:00"`, `"I0:00"`) or `"0:00:000"` end a live game as a timeout.**
  - Sees/when: At any game start or clock scan where ML Kit misreads the leading `1` of `10:00` as `l` or `I`, or reads `"0:00:000"`, the game is immediately flagged `"time out"`, Moodfish stops, and the arrow clears.
  - Severity/freq: **A**, sometimes (whenever OCR confuses `1` with `l`/`I` on a 10+ minute clock).
  - Cause: `ClockReader.kt:72-73,200-209` uses `(?<!\d)` (not excluding letters like `l`/`I`) and doesn't map `l`/`I`→`1`, returning `0 ms` with raw text `"0:00"`; `ScreenBoardTracker.kt:688-710,2077-2097` triggers `CLOCK_ZERO_TIMEOUT` on a single read without confirmation or checking against the prior clock.
  - Proof: **PROVEN** — `ClockReaderFuzzTest` + `EdgeCasesProofTest` (`bin/replay /home/amitava/projects/bugcheck-1227/gemini/copy --unit`).
  - Since: Older than tonight's commit.
  - Fix: Map leading `l`/`I`→`1` (or reject matches adjacent to `[A-Za-z0-9:]`) and require two consistent `0:00` reads (or a plausible drop from the previous clock) before flagging timeout.

- **G2 — Race on `myLastClockMs!!`/`oppLastClockMs!!` can crash the app with `NullPointerException`.**
  - Sees/when: App crashes if a new game starts or the board is lost (`resetClockState()`) right while `evaluateCurrentTurnAsync` is estimating an unreadable clock or inferring increment.
  - Severity/freq: **A**, rare.
  - Cause: `ScreenBoardTracker.kt:2107-2108,2127,2135` checks non-null then force-unwraps mutable `myLastClockMs`/`oppLastClockMs` outside `scanMutex` while `resetClockState()` nulls them inside `scanMutex`; `trackerScope` has no `try/catch` or `CoroutineExceptionHandler`.
  - Proof: **READ** — would prove via a concurrent test alternating `evaluateCurrentTurnAsync` and `resetClockState()`.
  - Since: Older (`a80e57e`, F7).
  - Fix: Copy `myLastClockMs`/`oppLastClockMs` into local `val`s (or read them under a lock/snapshot object) before null-checking.

- **G3 — Unsynchronized `falseResults` `HashSet` risks `ConcurrentModificationException`.**
  - Sees/when: Result checking crashes or fails if a new move or new game clears/adds to `falseResults` while a result OCR scan is running.
  - Severity/freq: **A**, rare.
  - Cause: `ScreenBoardTracker.kt:204,728,1110,1980` declares `falseResults` as plain `HashSet<String>` (unlike `pageTexts` right below it using `ConcurrentHashMap.newKeySet()`), read in `confirmResult` off `scanMutex` and mutated in `playedNewMove`/`NEW_GAME` under `scanMutex`.
  - Proof: **READ** — would prove via a concurrent stress test hitting `playedNewMove`/`NEW_GAME` and `confirmResult`.
  - Since: Older (`5368161`, F8).
  - Fix: Change `falseResults` to `ConcurrentHashMap.newKeySet<String>()`.

- **G4 — Illegal castling (out of/through/into check, blocked, or without rights) is accepted.**
  - Sees/when: If a glitch, misread, or non-standard app shows king+rook moving like castling when illegal, the tracker records it and desyncs from the game.
  - Severity/freq: **A**, rare.
  - Cause: `ChessBoardState.kt:304-328` (`detectMove`) skips `isInCheck(before)`, attacked pass-through/destination squares, occupied-square checks, and `CastlingRights`; `BoardVisionEngine.kt:611-627` (`inferNextBoardForSingleMove`) calls it without passing `CastlingRights` or checking attacks.
  - Proof: **PROVEN** — `ChessRulesFuzzTest` (19/19 curated illegal castling & stale-EP cases accepted; `blockedCastleDetectMove=e1g1`) + `EdgeCasesProofTest` (`visionAcceptsIllegalCastlingThroughCheck`, `visionAcceptsCastlingWithoutCastlingRights`) via `bin/replay ... --unit`.
  - Since: Older.
  - Fix: Pass `CastlingRights` into `detectMove`/`inferNextBoardForSingleMove`, verify empty intermediate squares, and check `!isInCheck`/`!isSquareAttacked` on start, pass-through, and destination squares.

- **G5 — Result OCR falsely matches common phrases and misses real endings.**
  - Sees/when: Phrases like `"You won't..."`, `"White wins 54%"`, `"White wins a piece"`, `"Not aborted yet"`, `"Chat: ... aborted"`, `"Stalemate trap!"`, `"Time to play!" + "1 - 0"`, or `"Good game, mate!" + "1 - 0"` trigger a result on a still/no-clock page (or pause the arrow 2 s while F8 checks); `"White resigns"`, `"Black resigns"`, `"50-move rule"`, and `"Dead position"` are missed.
  - Severity/freq: **A**, sometimes (whenever chat/stats/hints sit on a still or non-clock screen; F8 stops flashes on running clocks only).
  - Cause: `GameResultReader.kt:71-175` uses bare `\byou\s+won\b` (matches `"won't"`), bare `\baborted\b` checked first, bare `\bstalemate\b`, broad `resultWordRegex` (`time`, `mate`, `win`), omits `resigns` from `whiteLostRegex`/`blackLostRegex`, and omits 50-move/dead-position phrases. (Also `"Timeout vs insufficient material"` reports `endedBy="time out"` instead of `"insufficient material"`.)
  - Proof: **PROVEN** — `GameResultReaderFuzzTest` (`25` false positives out of 35 misleading lines; `5` real ending misses excluding standalone `"Draw"` and `endedBy` order) via `bin/replay ... --unit`.
  - Since: Older (F8 only guarded bare scores).
  - Fix: Exclude contractions (`(?!'t)`), require context for `"aborted"`/`"stalemate"`/`"white wins"` (ignore `%`/piece names), tighten `resultWordRegex`, and add `resigns`, `50-move rule`, and `dead position`.

- **G6 — `Events.scrub` and `tools/collect_faults.py` miss several move/name patterns.**
  - Sees/when: If an engine `info string` or error line ever prints double-disambiguated SAN (`Qh4e1`, `Qh4xe1`, `Nb1d2`), `0-0`/`0-0-0`, lowercase `=q`, `"double-quoted"` text, or unquoted player names, they survive into `Events` and `files/fault-N.jsonl` (and `~/moodfish-faults/`). Normal UCI moves (`e2e4`) and single-quoted text are stripped.
  - Severity/freq: **A** (privacy promise if triggered), rare.
  - Cause: `Events.kt:64-83` and `tools/collect_faults.py:29-48` share the same `MOVE` regex (missing `[a-h][1-8]` double disambiguation, `0-0(-0)?`, lowercase `=[qrbn]`) and `QUOTED` strips only `'...'`, not `"..."`.
  - Proof: **PROVEN** — `EventsAndGameLogFuzzTest` + Python test on `collect_faults.scrub()`.
  - Since: Tonight's commit (`abb8e6d`).
  - Fix: Extend `MOVE` to cover double disambiguation, `0-0(?:-0)?`, and case-insensitive `=[qrbnQRBN]`; strip `"..."` and allowlist safe `<<< info string` prefixes instead of passing arbitrary text.

- **G7 — Undo after ply 400 corrupts `moveList` and desyncs it from the board.**
  - Sees/when: In a game longer than 400 plies, undoing 1 move silently drops extra moves (e.g., 12 moves instead of 1 at ply 410), breaking subsequent `position startpos moves ...` commands.
  - Severity/freq: **A**, rare (>200 full moves + takeback).
  - Cause: `ScreenBoardTracker.kt:53,1346-1351,1997` caps `history` at `MAX_HISTORY_SIZE = 400` while `moveList` grows uncapped, then `UNDO` trims `moveList` to `history`'s index `undoIdx` instead of subtracting `popped`.
  - Proof: **READ** — would prove with a 405-ply replay game followed by 1 undo.
  - Since: Older.
  - Fix: Track `popped = history.size - 1 - undoIdx` and remove exactly `popped` entries from `moveList` (keeping `lookBackTail` indexing relative to `moveList.size - popped`).

- **G8 — `stopEngineAsync()` runs `destroyProcessTreeLocked()` without `ioMutex`.**
  - Sees/when: If stopping overlaps an in-progress engine start or retry, teardown and startup concurrently mutate `process`/`aiChipOwner` (potentially double-tearing down or clobbering `aiChipOwner`).
  - Severity/freq: **B**, rare.
  - Cause: `ChessEngine.kt:865-872,887-969` spawns `"MoodfishStop"` calling `destroyProcessTreeLocked()` without `ioMutex`, and clears/stops `aiChipOwner` outside `writeLock`.
  - Proof: **READ** — would prove with a unit test invoking `startEngine()` and `stopEngineAsync()` concurrently on a slow stub launcher.
  - Since: Older.
  - Fix: Guard `aiChipOwner` under `writeLock` (or serialize `destroyProcessTreeLocked()` with a dedicated lock) without deadlocking `onDestroy()`.

- **G9 — Undo after a result/resignation prevents logging the real new ending.**
  - Sees/when: If a game ends by text/0:00/resignation and the user takes back the last move and plays on, the real ending is never added to Game Log and Moods keeps the undone result.
  - Severity/freq: **B**, sometimes (when using takeback after a false result/resignation).
  - Cause: `ScreenBoardTracker.kt:1351-1358` resets `gameOver`/`gameEndedOnBoard`/`gameResigned` but leaves `resultLoggedForCurrentGame = true`, `pendingResult`, `lastResultKey`, and `moods.ended(...)` untouched.
  - Proof: **READ** — would prove in a replay test: resign/result -> undo 1 ply -> checkmate.
  - Since: Older.
  - Fix: Clear `pendingResult` and call `moods.ended(null, ...)` on undo, and when `resultLoggedForCurrentGame` was true, mark `resultReopened = true` and `resultLoggedForCurrentGame = false` (matching `playedNewMove()`).

- **G10 — `REJECT_BAD_ARROW` displays `"Needs a new game"` without entering that state.**
  - Sees/when: After Moodfish returns a move from an empty/opponent square, status text says `"Needs a new game"`, but the bubble stays blue/green and the `"Needs a new game"` / `"Try again"` banner never shows.
  - Severity/freq: **B**, rare.
  - Cause: `ScreenBoardTracker.kt:2212-2217` sets `lastGameStatus = "Needs a new game"` and emits status without calling `markNeedsNewGame(...)` or setting `needsNewGame = true` / clearing the arrow.
  - Proof: **READ** — would prove in replay with a fake engine returning an illegal `from` square.
  - Since: Older (`e914314`, v1.1.0).
  - Fix: Call `markNeedsNewGame(...)` (or clear review and set `needsNewGame = true`).

- **G11 — `"That was wrong"` after process kill and failed `createVirtualDisplay` throw uncaught `SecurityException`.**
  - Sees/when: Tapping `"That was wrong"` after Android killed the overlay service (or revoking/invalidating screen capture right before start) crashes the service on Android 14–17 (targetSdk 35).
  - Severity/freq: **B**, rare.
  - Cause: `OverlayService.kt:105,180-189` calls `startForeground(..., FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)` unconditionally in `onCreate()` before checking `ACTION_THAT_WAS_WRONG` or `canDrawOverlays`; `ScreenBoardTracker.kt:251-262` doesn't catch `SecurityException` on `createVirtualDisplay()` (and leaks `imageReader` + `projectionCallback` if it throws).
  - Proof: **READ** — needs phone test on Android 14+ (kill process, tap notification action).
  - Since: Tonight (`abb8e6d`) for `ACTION_THAT_WAS_WRONG`; older for `createVirtualDisplay`.
  - Fix: Cancel/dismiss notification on stop (or handle `ACTION_THAT_WAS_WRONG` in a non-projection receiver/service), and wrap `createVirtualDisplay()` in `try/catch` releasing `imageReader` and unregistering callback on failure.

- **G12 — `ClockReader` misses `9.8` format, truncates `1:05::09`/`0:09,8`, and accepts non-clock strip text.**
  - Sees/when: Sub-10 s sites showing `"9.8"` drop to no-clock/estimate; `"1:05::09"` becomes `65 s`; `"0:09,8"` loses tenths; strip text like `"9:58am"`, `"12:30 PM"`, `"14:25 IST"`, `"Eval +1:23"`, `"Round 1:02"`, `"2026-12-28 00:35"`, `"25:00:00"` parses as a clock.
  - Severity/freq: **B**, rare (depends on site/page text inside clock strips).
  - Cause: `ClockReader.kt:71-73,200-226` requires `:`, doesn't collapse `::` or map `,`→`.` in tenths, and doesn't reject `am`/`pm`/`+`/date/triple-colon context.
  - Proof: **PROVEN** — `ClockReaderFuzzTest` (`valid_missed=2`, `misread_missed=10`, `false_positives=8`).
  - Since: Older.
  - Fix: Support standalone `SS.d` only inside low-clock context, collapse `::`→`:`, normalize decimal `,` between digits→`.`, and reject matches adjacent to `:`, `am`/`pm`, or `+`/`-`.

- **G13 — Turn-clock `0:00` timeout leaves stale arrow and running search.**
  - Sees/when: If `0:00` is detected inside `evaluateCurrentTurnAsync` instead of the periodic scan, the previous arrow stays on screen and an earlier search isn't cancelled via `evaluationGeneration`/`requestStop()`.
  - Severity/freq: **B**, rare.
  - Cause: `ScreenBoardTracker.kt:2079-2097` omits `evaluationGeneration.incrementAndGet()`, `engine.requestStop()`, and `OverlayService.instance?.clearReview()`, unlike `ScreenBoardTracker.kt:690-693`.
  - Proof: **READ** — would prove in a replay test triggering `0:00` on `turn_clock`.
  - Since: Older.
  - Fix: Extract a shared timeout helper that bumps `evaluationGeneration`, stops the engine, and clears the review.

- **G14 — Outdated RAM, settings timing, licence notices, and missing help/banner cases.**
  - Sees/when: Settings says `"~440–485 MB RAM"` and `"waits up to 2 min for Maia-3 to load"` (actual: `~780–1600 MB` with ponder/Allie 2.2), `"Changes apply from the next game."` (New brain & AI chip apply next overlay start), omits Allie 2.2 and python-chess from Licences card/`NoticesActivity`, `THIRD_PARTY_NOTICES.md` still documents Maia-3 23M instead of 79M + 23M-ponder + Allie 2.2, `MainActivity` shows no problem banner when `engineState == NOT_RUNNING`, and `"How it works"` omits tile/long-press/tap/notification button/Moods.
  - Severity/freq: **B**, every session someone reads settings/notices.
  - Cause: `activity_main.xml:168,420,530,556`, `NoticesActivity.kt:13-19`, `THIRD_PARTY_NOTICES.md`, `MainActivity.kt:425-479`.
  - Proof: **READ** (all texts inspected directly against `STATE.md`/`DECISIONS.md`).
  - Since: Older (accumulated across 1.1–1.6).
  - Fix: Update RAM/loading text, clarify next-game vs next-overlay-start, add Allie 2.2/python-chess/79M notices, add a `NOT_RUNNING` banner, and mention tile/bubble/notification controls.

- **G15 — Backward phone clock causes false breaks or false character resets in `Moods`.**
  - Sees/when: After NTP or manual clock rollback, playing 1 minute later appears as a 5+ min break (halving tiredness/annoyance, +25 Elo in repro) or a 30+ min gap (drawing a new character, +107→-88 Elo swing in repro). Also `tired` is uncapped over marathon sessions (still clamped at `-200`/90%, but takes many 5-min breaks to decay).
  - Severity/freq: **B**, rare.
  - Cause: `Moods.kt:64-68` uses wall-clock `System.currentTimeMillis()` (`gap < 0` leaves `lastActiveMs` shifted back instead of clamping or using monotonic `elapsedRealtime()`).
  - Proof: **PROVEN** — `MoodsFuzzTest` (`MOODS_CLOCK_BACK afterBack=7 afterReturn=-3`; `MOODS_CLOCK_BACK_2H start=112 afterBack=107 afterReturn=-88`; `MOODS_GAP_OVERFLOW elo=7`).
  - Since: Tonight's commit (`abb8e6d`).
  - Fix: Use `SystemClock.elapsedRealtime()` (monotonic) or clamp `if (gap < 0)` without moving `lastActiveMs` backwards, and cap `tired` near `250.0`.

- **G16 — Overflow fault filename disables future fault saves and crashes `dumpsys`.**
  - Sees/when: If `filesDir` ever holds `fault-99999999999999999999.jsonl`, `FaultFiles.save()` silently returns `null` forever and `dumpsys` throws `NumberFormatException`.
  - Severity/freq: **C**, rare.
  - Cause: `Events.kt:104,116` uses `.toLong()` instead of `.toLongOrNull()`.
  - Proof: **PROVEN** — `EventsAndGameLogFuzzTest` (`FAULT_OVERFLOW save=NULL list=THROW:NumberFormatException`).
  - Since: Tonight's commit (`abb8e6d`).
  - Fix: Use `toLongOrNull()` in `list()` and `save()`.

- **G17 — `MaiaQnnServer` asset extraction and accept thread cleanup gaps.**
  - Sees/when: A failed graph copy leaves a `.tmp` file up to ~100 MB in `filesDir`; an unreadable `.stamp` file falls back to CPU; native accept thread has no catch and `join(1000)` may return mid-inference.
  - Severity/freq: **C**, rare.
  - Cause: `MaiaQnnServer.kt:141,148-152,232,310`.
  - Proof: **READ**.
  - Since: Older.
  - Fix: Delete `tmp` on exception (`try/catch`), guard `stampFile.readText()`, and wrap `nativeAcceptLoop()` in `try/catch`.

- **G18 — Coroutine cancellation mid-OCR can recycle a bitmap while ML Kit still reads it.**
  - Sees/when: Possible native/Java crash if the overlay stops or cancels while clock/result OCR is in flight.
  - Severity/freq: **C**, rare.
  - Cause: `ClockReader.kt:93,101,134` and `GameResultReader.kt:35,65` recycle `strip`/`bitmapCopy` in `finally` immediately on coroutine cancellation without waiting for ML Kit task completion.
  - Proof: **READ** — needs cancellation stress test on phone.
  - Since: Older.
  - Fix: Defer `recycle()` to task completion listeners (or an `AtomicBoolean` shared between `finally` and listeners).

- **G19 — `FloatingBubbleView` and `BoardHighlightView` don't cancel pending work on detach.**
  - Sees/when: Stopping the overlay mid-long-press or mid-arrow-fade can fire `onLongClickListener` on a detached bubble or hold the view 150 ms.
  - Severity/freq: **C**, rare.
  - Cause: `FloatingBubbleView.kt:120,202` and `BoardHighlightView.kt:258` omit `onDetachedFromWindow()` cleanup.
  - Proof: **READ**.
  - Since: Older.
  - Fix: Cancel `longPressRunnable` and `dismissAnimator` in `onDetachedFromWindow()`.

- **G20 — `EngineUpdate.label()` reads zip files on the main thread with uncapped `readBytes()`.**
  - Sees/when: Minor UI hitch on `onCreate`/`onResume`/settings taps if storage is busy; OOM if a crafted `engine.zip` contains a huge `BUILD.json`.
  - Severity/freq: **C**, rare.
  - Cause: `MainActivity.kt:343` calls `EngineUpdate.label(this)` synchronously on the main thread; `EngineUpdate.kt:28` calls `readBytes()` with no size limit.
  - Proof: **READ**.
  - Since: Older (1.6.0).
  - Fix: Cache the label off the main thread and reject `BUILD.json` entries larger than 64 KB.

- **G21 — Minor stale state on OCR failure, lost/resumed game, and no-clock fallback.**
  - Sees/when: An OCR error clears a pending result confirmation; `markNeedsNewGame`/`tryResumeSavedGame` leave `pendingResult`/`falseResults`/`pageTexts`/`resultReopened`/`lastResultKey`/`gameOverByText`/`lastLogEntryId` uncleared; fallback no-clock leaves `lastClockWasEstimate` stale.
  - Severity/freq: **C**, rare.
  - Cause: `ScreenBoardTracker.kt:658,1525-1586,2157`.
  - Proof: **READ**.
  - Since: Older.
  - Fix: Gate line 658 on `!resultReader.lastReadFailed`, clear result-tracking fields in `markNeedsNewGame`/`tryResumeSavedGame`, and set `lastClockWasEstimate = false` in the no-clock branch.

- **G22 — Minor input-bounds hygiene (`AppExits`, `ClockReader`, `ScreenFrame`).**
  - Sees/when: `AppExits.step` could split a multi-byte UTF-8 character at byte 120; `ClockReader.cutStrips` and `ScreenFrame.cutRows`/`DirectFrame.of` lack zero/negative-dimension guards (normal phone dims are safe).
  - Severity/freq: **C**, rare.
  - Cause: `AppExits.kt:29`, `ClockReader.kt:255-261`, `ScreenFrame.kt:61,86`.
  - Proof: **READ**.
  - Since: Tonight (`AppExits.kt`) / older (`ClockReader`, `ScreenFrame`).
  - Fix: Bound `step.toByteArray()` by `bytes.size` on a codepoint boundary and validate `width > 0 && height > 0` / `y`/`rows` bounds.

- **G23 — Minor rule/gate/recorder edges (`inferNextBoardForTwoMoves`, `ReplayRecorder`, `ResultScanGate`, `2499→2500 ms` step).**
  - Sees/when: `BoardVisionEngine.inferNextBoardForTwoMoves` omits `enPassantTarget` (accepting a fake en passant pair if a glitch erases an enemy pawn); debug-only `ReplayRecorder` can strand concurrent callers on `maxBytes` stop and doesn't clear `writer`; `ResultScanGate` pads `CLOCK` boxes by `r.height()` (suppressing result text strictly inside that halo); `ClockReader.computeReportedClockMs` drops from `2000 ms` (at `2499`) to `500 ms` (at `2500`, pinned in `ClockReaderTest`).
  - Severity/freq: **C**, rare.
  - Cause: `BoardVisionEngine.kt:776`, `ReplayRecorder.kt:267,319`, `ResultScanGate.kt:178`, `ClockReader.kt:292`.
  - Proof: **PROVEN** for `inferNextBoardForTwoMoves` (`VISION_TWO_MOVE_FAKE_EP=e5d6,a7a6` in `EdgeCasesProofTest`) and `2499→2500` step (`ClockReaderFuzzTest`); **READ** for `ReplayRecorder`/`ResultScanGate`.
  - Since: Older.
  - Fix: Pass `enPassantTarget` through `inferNextBoardForTwoMoves`; release waiters per thread in `ReplayRecorder` and clear `writer`; reduce `CLOCK` halo padding; optionally smooth the `2500 ms` threshold (requires owner approval since pinned).

## 3. Checked and Found Sound (One Line Each)
- `AndroidManifest.xml`: `INTERNET` and `ACCESS_NETWORK_STATE` removed via `tools:node="remove"`, `allowBackup="false"`, `OverlayService` `exported="false"`, `OverlayTileService` protected by `BIND_QUICK_SETTINGS_TILE`.
- `PreferencesManager.kt`: Only 6 settings stored (no games, moves, names, or mood values); `clamped()` handles `Int.MIN_VALUE`/`MAX_VALUE` safely and `fromValue()` defaults unknown modes to `CALM`.
- `AppExits.kt`: `setProcessStateSummary` receives only step words + ply count; `watchCrashes()` omits `e.message`; `sinceLastLook()` ignores old ends on first install.
- `GameLog.kt` & `OldGameFiles`: In-memory only (capped at 100), synchronized, deletes legacy `active_game.json`/`game_log.json`/`moodfish_uci.log` (+`.tmp`).
- `Events.kt` & `FaultFiles`: Exact 2,000-event ring buffer and 5-file cap, 60 s dedup (`USER_SAID_WRONG` bypasses), `e.raw` never written to fault files, zero exceptions across 10 concurrent threads.
- `Moods.kt`: Over 100,000 evenings (1,051,366 games), Elo stayed in `[-200..150]`, pace in `[90..100]`, 6-game sitting mean was `+0.136` Elo, midnight rollover works cleanly.
- `ChessBoardState.kt`: Across 3,294 positions (3,264 replayed, 100,259 legal moves) vs `python-chess`, `replayFail=0`, `nonEpFenFails=0`, `checkFail=0`, `outcomeFail=0`, `legalDetectFail=0`. (`detectTwoMoves` and `replayMoves` have 0 callers in `src/main`, so their internal gaps aren't filed as app bugs.)
- `BoardVisionEngine.kt`: All dynamic divisors guarded, template banks and streams properly closed/recycled, legal-move dot filter bounds sound.
- `OverlayService.kt`: All 5 overlay views cleaned up on partial attach failure and `onDestroy()`; notification has zero game/player text; `dumpsys` prints `e.raw` only in debug mode.
- `ClockReader.kt`: `CLOCK_OCR` logs only regex-matched clock strings; `CLOCK_OCR_ERROR` logs class name only; `computeReportedClockMs` never returns `0` or `> myClockMs` (1..20,000 ms).
- `GameResultReader.kt`: Raw page text stays inside ML Kit listener; `RESULT_OCR_ERROR` logs class name only; `RESULT_BARE_SCORE_IGNORED` logs score only.
- `tools/push_brain.py` & `tools/push_engine.py`: SHA-256 verification, atomic `mv`, `chmod 600`, free-space check (`push_brain.py`), trial run before install (`push_engine.py`).
- `BenchHooks.kt` & `ReplayRecorder.kt`: Properly gated by hidden file (`files/bench_hooks`) and `FLAG_DEBUGGABLE && files/replay_record && Events.debug`.
- Zero `Log.*`, `println`, `printStackTrace`, broadcasts, or receivers leak player names, moves, or results.
- `Moods` advances while `moodsOn == false` (`ScreenBoardTracker.kt:521-525`): minor/intentional sitting continuity, noted in `LISTS.md`.

## 4. Tests Run and Results
- `bin/replay copy --what fixes`: **PASS** — `66 fix tests, 0 bad`.
- `bin/replay copy --unit` (original 71 + 5 new suites = 83 tests, 7.58 s): **OK (83 tests)** —
  - `ChessRulesFuzzTest`: 3,294 positions (46 random games + 34 curated edge cases), 3,264 replays, 100,259 legal moves, 6,517 illegal moves vs `python-chess`: `replayFail=0`, `nonEpFenFails=0`, `checkFail=0`, `outcomeFail=0`, `legalDetectFail=0`, `illegalDetectAccepted=19` (G4), `badTwoMove=e4d4,h8g8`, `badPromoReplayX=true`, `badTeleportReplay=true`, `blockedCastleDetectMove=e1g1`.
  - `ClockReaderFuzzTest`: `valid_missed=2` (`9.8`, `09.8`), `misread_missed=10` (incl. `l0:00`→`0:00`, `I0:00`→`0:00`, `1:05::09`→`1:05`, `0:09,8`→`0:09`), `false_positives=8` (incl. `0:00:000`→`0:00`, `25:00:00`→`25:00`, `9:58am`→`9:58`), `boundary_2499=2000`, `boundary_2500=500`.
  - `GameResultReaderFuzzTest`: `missed_endings=7` (5 real misses: `White/Black resigns`, `50-move rule`, `Dead position`), `false_positives=25` (G5).
  - `MoodsFuzzTest`: 100,000 evenings = 1,051,366 games, `elo=[-200..150]`, `pace=[90..100]`, `hitLow=3.20%`, `hitHigh=7.31%`, `hitFast=7.04%`, `sixGameMean=0.136`, backward clock repros (G15).
  - `EventsAndGameLogFuzzTest`: 10 threads × 500 ops `STRESS_OK events=2000 faults=5 gamelog=100`, 200 KB & odd Unicode/JSON chars OK, missing/file-as-dir OK, `FAULT_OVERFLOW save=NULL list=THROW:NumberFormatException` (G16), 7 `SCRUB` gap checks (G6).
  - `EdgeCasesProofTest`: Proved G4 through `BoardVisionEngine.inferNextBoardForSingleMove`, G1 exact `0:00` timeout trigger on `l0:00`/`I0:00`/`0:00:000`, and G23 fake EP in `inferNextBoardForTwoMoves`.
- Python check on `tools/collect_faults.py`: Confirmed identical 7 `scrub()` gaps (G6).
- Compiler warnings (Part 3): `kotlinc 2.0.20` without `-nowarn` emitted 0 warnings in K2 mode (even on an intentional `Probe.kt`); with `-language-version 1.9` (K1) on the 24 non-Android-shell `.kt` files it emitted 3 benign app warnings (`BoardVisionEngine.kt:522` unused `userIsWhite`, `ChessEngine.kt:454` unreachable `false`, `ScreenBoardTracker.kt:1140` unnecessary `prev!!`) and 5 stand-in `AppShell.kt` warnings.

## 5. What I Couldn't Check
- **Android Lint offline:** Could not run without downloading — `/home/amitava/projects/moodfish-v3/.build-tools/gradle-home/caches/modules-2/files-2.1/com.android.tools.lint/` contains only `lint-model` and `lint-typedef-remover`, and `copy/overlay-reviewer` has no `gradle-wrapper.jar` / `local.properties`.
- **Compiler warnings on 4 Android-only files** (`MainActivity.kt`, `NoticesActivity.kt`, `OverlayTileService.kt`, `AppExits.kt`): skipped by standalone `kotlinc` because AndroidX/Material/API-30+ stubs aren't in the replay stand-ins.
- **Full multi-minute replay suite (`bin/replay copy` / `--what quick`)**: omitted to stay within the 45-minute window (ran `--what fixes` and `--unit` + 5 fuzz suites instead).
- **Phone-only behavior:** Real ML Kit OCR accuracy/internal telemetry, Android 14–17 `SecurityException` on `ACTION_THAT_WAS_WRONG` / `createVirtualDisplay`, real timing/races (G2, G3, G8, G18), and native libraries (`libmaia_qnn_jni.so`, `libstockfish.so`, `liballie_sidecar.so`).
