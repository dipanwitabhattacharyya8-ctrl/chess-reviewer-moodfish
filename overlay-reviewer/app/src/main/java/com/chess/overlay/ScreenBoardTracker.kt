package com.chess.overlay

import android.content.Context
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.os.Handler
import android.os.Looper
import android.util.Log
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicLong

data class TrackerStatus(
    val engineState: EngineState,
    val activeConfig: EngineConfig,
    val pendingConfig: EngineConfig,
    val moveCount: Int,
    val gameStatus: String,
    val lastClockSummary: String,
    val needsNewGame: Boolean,
    val gameOver: Boolean,
    val resigned: Boolean,
    val boardNotFound: Boolean = false,
    /** The engine's own line about its mood; null when it says nothing. */
    val mood: String? = null,
    /** Whether the new brain plays; null before the engine has said so, or when it is too old to say it. */
    val brain: AppContract.FromEngine.Brain? = null,
    /** One sentence when another engine than the wanted one had to take over. */
    val standIn: String? = null
)

class ScreenBoardTracker(
    private val context: Context,
    private val mediaProjection: MediaProjection,
    private val screenWidth: Int,
    private val screenHeight: Int,
    private val screenDensityDpi: Int,
    private val onProjectionStopped: () -> Unit,
    private val onStatusChanged: (TrackerStatus) -> Unit,
    /** The game and the mood of an overlay that Android ended a moment ago (R4). */
    private val kept: KeptGame.Kept? = null
) {

    companion object {
        private const val TAG = "ScreenBoardTracker"
        private const val MAX_HISTORY_SIZE = 400
        private const val POLL_INTERVAL_MS = 200L
        private const val CLOCK_TIMEOUT_GRACE_MS = 10_000L
        private const val RESULT_SCAN_INTERVAL_MS = 3_000L
        private const val MAX_UNRECOGNIZED_SCANS = 8 // ~3.2 s effective grace (pendingBoardSignature resets each even frame, so 8 counts ≈ 16 scans)
        private const val STARTPOS_NO_CLOCK_HOLD_MS = 5_000L
        private const val LOOKBACK_CONFIRM_MS = 3_000L
        private const val STARTPOS_CLOCKS_HOLD_MS = 3_000L
        private const val RESULT_CONFIRM_MS = 1_000L
        private const val OWN_TURN_STILL_MS = 1_500L
        private const val INCREMENT_UNSEEN_MS = 1_000L
        private const val INCREMENT_AGREE_MS = 1_500L
        /** R7: the learned increment follows the mean only when that is clearly nearer another second. */
        private const val INCREMENT_MEAN_OFF_MS = 600L
        private const val UNKNOWN_BOARD_HOLD_MS = 2_000L
        private const val MAX_LOOP_RESTARTS = 3
        private const val STILL_AFTER_MS = 1_200L // a running clock changes the picture more often than this
        private const val BOARD_NOT_FOUND_SCANS = 10
        private const val FRAME_STATS_INTERVAL_MS = 60_000L
        private const val SCREEN_ON_MS = 10 * 60_000L
        private val STANDARD_STARTING_SECS = longArrayOf(15, 30, 45, 60, 120, 180, 240, 300, 420, 480, 600, 900, 1200, 1800, 2700, 3600)
    }

    private val trackerJob = SupervisorJob()
    // Must stay off Dispatchers.Main: stop() uses runBlocking { scanMutex.withLock ... } (CHECK.md §B).
    private val trackerScope = CoroutineScope(Dispatchers.Default + trackerJob + CoroutineExceptionHandler { where, t -> onTrackerFault(where[Job], t) })
    /** R11: when the reading loop was last started again after an error. */
    private val loopRestarts = ArrayDeque<Long>()
    private val scanMutex = Mutex()
    private val evaluationGeneration = AtomicLong(0L)

    private val switches = BatterySwitches.current
    private val vision = BoardVisionEngine()
    private val clockReader = ClockReader(statusBarHeight())
    private val resultReader = GameResultReader(clockReader.recognizer)
    private val resultGate: ResultScanGate? = if (switches.resultTextOnlyWhenNew) ResultScanGate(statusBarHeight()) else null
    private val engine = ChessEngine(context.applicationContext) { state ->
        emitStatus(engineStateOverride = state)
    }

    /** The most plies the game under way has had, also when its moves were lost since. */
    private var mostPlies = 0

    /** Saves a fault file; set by the service. */
    @Volatile
    var onFault: ((String) -> Unit)? = null

    private var imageReader: ImageReader? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var reusableBitmap: Bitmap? = null
    private var reusablePaddedBitmap: Bitmap? = null
    private var reusableRowCopy: IntArray? = null
    private val stripRows = DirectFrame.RowBuffer()

    private var currentSnapshot: BoardSnapshot? = null
    private val history = ArrayDeque<BoardSnapshot>()
    private val moveList = mutableListOf<String>()

    private var pendingSavedGame: SavedGameState? = kept?.game
    private var pendingSavedSnapshot: BoardSnapshot? = kept?.position
    /** R4: when the game under way last began, moved or ended; 0 before the first one. */
    @Volatile
    private var gameActiveAtMs = 0L
    // In-memory verified snapshot stashed if a long popup/drag triggers Needs a new game mid-game
    // (resumed ONLY on exact match or 1 legal move — never guesses history, no ucinewgame).
    private var lastLostGame: SavedGameState? = null
    private var lastLostSnapshot: BoardSnapshot? = null
    /** The engine was told of a new game after the stashed one, so it has to hear when the stashed one goes on. */
    private var newGameSinceStash = false
    /** A kept game that didn't come back at once. It may still, but it no longer stands in the way of a new one. */
    private var givenUpGame: SavedGameState? = null

    @Volatile
    private var userIsWhite = true
    @Volatile
    private var activeConfig: EngineConfig = PreferencesManager.getPendingConfig(context)
    @Volatile
    private var pendingConfig: EngineConfig = activeConfig
    @Volatile
    private var resultLoggedForCurrentGame = false
    @Volatile
    private var lastLogEntryId: String? = null
    @Volatile
    private var needsNewGame = false
    /** G10: the engine's last move didn't fit the board. Shown like an engine that gave none: red, and a tap asks again. */
    @Volatile
    private var moveRejected = false

    private fun shown(state: EngineState) = if (moveRejected && state == EngineState.READY) EngineState.NOT_RUNNING else state
    @Volatile
    private var gameOver = false
    @Volatile
    private var gameResigned = false
    /** FB-5: the page's text hasn't said how this game ended since Moodfish resigned. */
    @Volatile
    private var resignationNotOnPage = false
    /** The board itself shows checkmate, stalemate or too few pieces: the only end that no later picture can undo (F2). */
    @Volatile
    private var gameEndedOnBoard = false
    @Volatile
    private var lastGameStatus = "Waiting for a new game"
    @Volatile
    private var lastClockSummary = "No clock read yet"
    @Volatile
    private var boardBounds: Rect = Rect(0, (screenHeight * 0.25f).toInt(), screenWidth, (screenHeight * 0.25f).toInt() + screenWidth)

    // Clock tracking state
    private var hasClock = false
    private var clockInitialMs: Long? = null
    private var clockIncMs: Long = 0L
    private var myLastClockMs: Long? = null
    private var oppLastClockMs: Long? = null
    private var myTurnStartedAtMs: Long = 0L
    private var lastMyClockElapsedMs: Long? = null
    /** F7: when both clocks were last read (or estimated), and whether that was an estimate. */
    private var lastClockReadAtMs = 0L
    private var lastClockWasEstimate = false
    /** F28: how many plies were played at that reading. */
    private var lastClockPlies = 0
    /** T3's S4: the board was out of sight or changed before any move was made, so this may be another game. */
    private var emptyGameInterrupted = false
    /** T3's S5: since when a board has been on the screen that no game explains; 0 when none has. */
    private var unknownBoardSinceMs = 0L
    /** R8: both clocks as last seen while the board showed the game, also on the opponent's turn. */
    @Volatile
    private var seenClocks: Pair<Long, Long>? = null
    /** R7: since the last clock reading the board was out of sight, or moves came as a pair or were taken back. */
    private var clockGapTainted = false
    private var boardUnseenSinceMs = 0L
    /** R7: the increment the turn before pointed to, waiting for this turn to say the same. */
    private var incrementSeenMs = 0L
    /** R7: what the whole turns that fit the learned increment gained, together, and how many they were. */
    private var incrementGainedMs = 0L
    private var incrementTurns = 0

    @Volatile
    var hasActiveBoard: Boolean = false
        private set

    private var consecutiveNoBoardScans = 0
    private var boardNotFound = false
    private var savedResumeMismatchCount = 0
    private var unrecognizedTransitionCount = 0
    private var midGameStartposFirstSeenMs = 0L
    private var midGameStartposLogged = false
    /** F2: the start position was seen once and waits for a second matching look before anything is done with it. */
    private var startposWaitsSecondLook = false
    private var startposLookedTwice = false
    /** A start position that was not yet taken for a new game gave way to another picture; until the game is on the screen again. */
    private var startposGone = false
    private var startposGuardLogged = false
    private var startposClocksSince = 0L
    private var startposClocksSeen: Pair<Long, Long>? = null
    private var pendingBoardSignature: String? = null
    private var lastFrameBoardBounds: Rect? = null
    /** F4: moves taken off by a look back (or a takeback), with their positions, until another move is played. */
    private val lookBackTail = ArrayList<Pair<String, BoardSnapshot>>(kept?.lookBack.orEmpty())
    /** F6: the last picture of the screen, to look at again when no new one comes while something waits on it. */
    @Volatile private var lastPicture: Bitmap? = null
    private var stillRecheckLogged: String? = null
    private var lastPictureAtMs = 0L
    /** F20: the last picture shows the tracked position, so its text may be read for a result. */
    @Volatile private var pictureShowsGame = false
    /** F20: ... but it came less than 3 s after the last text scan, so nothing has read it yet. */
    @Volatile private var pictureWaitsForScan = false
    /** F22: the board moved since the arrow was drawn; the arrow comes back once two looks agree on the board's place. */
    private var arrowWaitsForSteadyBoard = false
    private var pollJob: Job? = null
    private var frameStatsJob: Job? = null
    private val framesAcquired = AtomicLong(0L)
    private val framesNull = AtomicLong(0L)
    private val framesSkippedLock = AtomicLong(0L)
    private val framesBmpNull = AtomicLong(0L)
    private val framesNoBoard = AtomicLong(0L)
    private val framesWithBoard = AtomicLong(0L)
    private val framesErrors = AtomicLong(0L)
    private var lastResultScanAtMs = 0L
    @Volatile
    private var resultScanInFlight = false
    /** F8: a result read once, waiting for a second read about 1 s later before it counts. */
    private data class ResultSighting(
        val key: String, val plies: Int, val atMs: Long, val myMs: Long?, val oppMs: Long?, val found: DetectedGameResult,
        /** How often it was read again with the clocks running on. */
        val ranOn: Int = 0,
        val holdsArrow: Boolean = true
    )
    @Volatile
    private var pendingResult: ResultSighting? = null
    /** F8: results that play went on after, in this game: the same text later is not the result. */
    private val falseResults = java.util.Collections.synchronizedSet(HashSet<String>())   // the text reader and the board both use it
    /** F23: results read while the clocks ran on, in this game: text that belongs to the page. It never holds the arrow back. */
    private val pageTexts: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    /** F8: a logged result was undone by a later move, so the next result replaces that Game Log entry. */
    private var resultReopened = false
    /** F8: gameOver came from text read on the screen or a clock read as 0:00, not from the board. */
    @Volatile
    private var gameOverByText = false
    /** The result last logged from a text; null when it came from a clock at 0:00, which may be right the next time (F32). */
    private var lastResultKey: String? = null
    @Volatile
    private var lastNewGameJob: Job? = null
    @Volatile
    private var resumeEvalRequested = false
    @Volatile
    private var sessionNewGameCount = 0

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            Log.i(TAG, "MediaProjection stopped by system/user")
            onProjectionStopped()
        }
    }

    fun start() {
        Log.i(TAG, "Starting ScreenBoardTracker (${screenWidth}x$screenHeight @ $screenDensityDpi dpi)")
        pendingConfig = PreferencesManager.getPendingConfig(context)
        activeConfig = pendingConfig
        engine.onTrouble = { onFault?.invoke(it) }
        engine.keep = kept?.engineKeep
        if (switches.anyOn) UciLogger.log("BATTERY_SWITCHES $switches")
        ReplayRecorder.startIfRequested(context, screenWidth, screenHeight, screenDensityDpi, activeConfig)

        trackerScope.launch {
            lastGameStatus = "Loading Moodfish…"
            emitStatus(engineStateOverride = EngineState.LOADING)
            OverlayService.instance?.showLoadingMessage("Loading Moodfish…")
            installWaitingEngine()
            val started = engine.startEngine(activeConfig)
            if (started && lastGameStatus == "Loading Moodfish…") {
                lastGameStatus = "Waiting for a new game"
            } else if (!started) {
                lastGameStatus = "Moodfish failed to start"
            }
            emitStatus()
        }

        mediaProjection.registerCallback(projectionCallback, Handler(Looper.getMainLooper()))
        val reader = ImageReader.newInstance(screenWidth, screenHeight, PixelFormat.RGBA_8888, 2)
        imageReader = reader

        virtualDisplay = try {
            mediaProjection.createVirtualDisplay(
                "MoodfishOverlayCapture",
                screenWidth,
                screenHeight,
                screenDensityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                null
            )
        } catch (e: Exception) { // the permission was taken back between the yes and here
            Log.e(TAG, "The screen reading could not start", e)
            onProjectionStopped() // stops the overlay, which releases the rest
            return
        }

        startPollLoop(0L)

        frameStatsJob = trackerScope.launch {
            while (isActive) {
                repeat(6) {
                    delay(FRAME_STATS_INTERVAL_MS / 6)
                    AppExits.mainThreadStuck()?.let { line ->
                        Events.add(line)
                        onFault?.invoke(line)
                    }
                }
                logFrameStats()
            }
        }
    }

    private fun startPollLoop(waitMs: Long) {
        pollJob = trackerScope.launch {
            delay(waitMs)
            while (isActive) {
                delay(POLL_INTERVAL_MS)
                try {
                    captureAndProcess()
                } catch (e: Exception) {
                    framesErrors.incrementAndGet()
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    val line = "CAPTURE_ERROR why=${AppExits.where(e)}"
                    Log.e(TAG, "Error in capture loop: ${AppExits.where(e)}")
                    Events.add(line)
                    onFault?.invoke(line)
                }
            }
        }
    }

    /**
     * R11: an error nobody caught, such as an Error rather than an Exception, would end the app. It is noted, and the reading
     * loop, if it was the one, starts again: at most [MAX_LOOP_RESTARTS] times a minute, later if it keeps failing.
     */
    private fun onTrackerFault(job: Job?, t: Throwable) {
        framesErrors.incrementAndGet()
        val line = "TRACKER_FAULT why=${AppExits.where(t)}"
        Log.e(TAG, "Unexpected error: ${AppExits.where(t)}")
        Events.add(line)
        onFault?.invoke(line)
        if (job !== pollJob) return
        val nowMs = System.currentTimeMillis()
        loopRestarts.addLast(nowMs)
        while (loopRestarts.size > MAX_LOOP_RESTARTS + 1) loopRestarts.removeFirst()
        val waitMs = if (loopRestarts.size > MAX_LOOP_RESTARTS) (loopRestarts.first() + 60_000L - nowMs).coerceAtLeast(0L) else 0L
        startPollLoop(waitMs)
    }

    /** An engine the PC put there is installed before the engine starts, so this start already plays with it. */
    private fun installWaitingEngine() {
        if (Engines.installer(context).waiting() == null) return
        lastGameStatus = "Installing the new engine…"
        emitStatus(engineStateOverride = EngineState.LOADING)
        OverlayService.instance?.showLoadingMessage("Installing the new engine…")
        val outcome = Engines.installWaiting(context) ?: return
        UciLogger.log("ENGINE_INSTALL ok=${outcome.ok} what=[${outcome.sentence}] ${outcome.detail}")
        lastGameStatus = "Loading Moodfish…"
        OverlayService.instance?.showLoadingMessage("Loading Moodfish…")
    }

    private fun logFrameStats() {
        UciLogger.log(
            "FRAME_STATS acquired=${framesAcquired.getAndSet(0L)} " +
                "null=${framesNull.getAndSet(0L)} " +
                "skipped_lock=${framesSkippedLock.getAndSet(0L)} " +
                "bmp_null=${framesBmpNull.getAndSet(0L)} " +
                "no_board=${framesNoBoard.getAndSet(0L)} " +
                "board=${framesWithBoard.getAndSet(0L)} " +
                "err=${framesErrors.getAndSet(0L)} " +
                "hasBoard=$hasActiveBoard boardNotFound=$boardNotFound " +
                "needsNewGame=$needsNewGame plies=${moveList.size} state=${engine.currentState}"
        )
        resultGate?.let {
            UciLogger.log("RESULT_SCAN_STATS since_start screen_reads=${it.textReads} screen_skipped=${it.textSkips} clock_reads=${it.clockReads} clock_skipped=${it.clockSkips}")
        }
    }

    fun stop() {
        frameStatsJob?.cancel()
        pollJob?.cancel()
        try {
            runBlocking {
                scanMutex.withLock {
                    virtualDisplay?.release()
                    imageReader?.close()
                    virtualDisplay = null
                    imageReader = null
                    reusableBitmap?.recycle()
                    reusableBitmap = null
                    reusablePaddedBitmap?.recycle()
                    reusablePaddedBitmap = null
                    reusableRowCopy = null
                    lastPicture = null
                }
            }
        } catch (_: Exception) {
            try { virtualDisplay?.release() } catch (_: Exception) {}
            try { imageReader?.close() } catch (_: Exception) {}
            virtualDisplay = null
            imageReader = null
        }

        trackerJob.cancel()

        try {
            mediaProjection.unregisterCallback(projectionCallback)
        } catch (_: Exception) {}
        try {
            mediaProjection.stop()
        } catch (_: Exception) {}

        clockReader.close()
        ReplayRecorder.stop()
        // Run process teardown off the main thread to avoid blocking/ANR in OverlayService.onDestroy() (CHECK.md A1)
        engine.stopEngineAsync()
        emitStatus(engineStateOverride = EngineState.NOT_RUNNING)
    }

    fun onPendingConfigChanged() {
        pendingConfig = PreferencesManager.getPendingConfig(context)
        if (ReplayRecorder.active) ReplayRecorder.onPendingConfig(pendingConfig)
        UciLogger.log("PENDING_CONFIG_SET config=${pendingConfig.displayLabel()} mode=${pendingConfig.mode} (applies next game; active=${activeConfig.displayLabel()})")
        emitStatus()
    }

    /** F11 (Claude Code): turns that began while paused were never sent to Moodfish; the next matching frame asks for the move. */
    fun onAssistanceResumed() {
        resumeEvalRequested = true
    }

    /** R6: no engine gave a move. Starts one again, and asks for the move of this turn on the next matching picture. */
    fun askAgain() {
        UciLogger.log("USER_ASKS_AGAIN")
        moveRejected = false
        trackerScope.launch {
            if (!engine.startEngine(activeConfig)) return@launch
            lastGameStatus = "Asking again…"
            resumeEvalRequested = true
            emitStatus()
        }
    }

    /** Call only from processBoard() with a frame that matches the tracked position. */
    private fun evaluateIfResumed(snapshot: BoardSnapshot, frame: ScreenFrame, bubbleRect: Rect?) {
        if (!resumeEvalRequested) return
        val overlay = OverlayService.instance ?: return
        when (engine.currentState) {
            EngineState.LOADING, EngineState.THINKING, EngineState.RESTARTING -> return // decide once it settles
            else -> {}
        }
        resumeEvalRequested = false
        if (!overlay.isAssistanceActive || gameOver || needsNewGame) return
        overlay.currentReview?.let { ready ->
            // R10: the move was ready before the pause. Show it again if it is still this position's.
            if (ready.boardSnapshot == snapshot.board && ready.userIsWhite == userIsWhite) {
                UciLogger.log("RESUME_SHOW plies=${moveList.size}")
                overlay.reshowCurrentReviewIfValid()
            }
            return
        }
        if (gameResigned) return
        if (snapshot.sideToMoveIsWhite != userIsWhite) return
        UciLogger.log("RESUME_EVAL plies=${moveList.size}")
        val strips = clockReader.captureStrips(frame, boardBounds, bubbleRect)
        evaluateCurrentTurnAsync(snapshot, moveList.toList(), activeConfig, strips)
    }

    fun currentBoardBounds(): Rect = Rect(boardBounds)

    /** Why there is no arrow now, in words; null when nothing here stands in the way of one. */
    private fun whyNoMove(): String? {
        val snap = currentSnapshot
        return when {
            engine.currentState == EngineState.LOADING -> "the engine is still loading"
            engine.currentState == EngineState.RESTARTING -> "the engine is being restarted"
            boardNotFound || !hasActiveBoard -> "no board is on the screen"
            needsNewGame -> "the moves before this position aren't known (needs a new game)"
            gameOver -> "the game is over"
            snap == null -> "no game has begun yet"
            gameResigned -> "the game is over"
            snap.sideToMoveIsWhite != userIsWhite -> "it is the opponent's turn"
            engine.currentState == EngineState.NOT_RUNNING -> "the engine isn't running"
            engine.currentState == EngineState.THINKING -> "the engine is thinking (${engine.stepSeconds()} s)"
            pendingBoardSignature != null -> "the board just changed; waiting for a second look"
            pendingResult != null -> "checking whether the game is over"
            else -> null
        }
    }

    /** The present state for dumpsys and the fault files. No move, position, result or name is in it. */
    fun state(): org.json.JSONObject {
        val overlay = OverlayService.instance
        val snap = currentSnapshot
        fun obj(f: org.json.JSONObject.() -> Unit) = org.json.JSONObject().apply(f)
        return obj {
            put("engine", obj {
                put("state", engine.currentState.toString())
                put("step", engine.step)
                put("step_s", engine.stepSeconds())
                put("alive", engine.isAlive())
                put("level", activeConfig.displayLabel())
                put("brain", Engines.playStyle(context, activeConfig))
                put("version", engine.playing?.let { Engines.label(it) } ?: "none")
                put("update_in_use", engine.playsWithUpdate())
                put("new_brain", engine.brain?.state?.toString() ?: "not said")
            })
            put("processes", obj { for ((name, pid, mb) in engine.processes()) put("$name:$pid", "$mb MB") })
            put("memory", AppExits.memory())
            put("board", obj {
                put("seen", hasActiveBoard)
                put("place", boardBounds.let { "${it.left},${it.top},${it.right},${it.bottom}" })
                put("plies", moveList.size)
                put("my_turn", snap != null && snap.sideToMoveIsWhite == userIsWhite)
                put("playing_white", userIsWhite)
                put("needs_new_game", needsNewGame)
                put("looks_without_board", consecutiveNoBoardScans)
            })
            put("clock", obj {
                put("reading", lastClockSummary)
                put("read_s_ago", if (lastClockReadAtMs > 0L) (System.currentTimeMillis() - lastClockReadAtMs) / 1000 else -1)
                put("estimated", lastClockWasEstimate)
            })
            put("pictures", obj {
                put("taken", framesAcquired.get())
                put("with_board", framesWithBoard.get())
                put("without_board", framesNoBoard.get())
                put("errors", framesErrors.get())
            })
            put("arrow", when {
                overlay?.isArrowShowing() == true -> "shown"
                overlay?.isAssistanceActive == false -> "not shown: paused (long-press the bubble)"
                else -> "not shown: " + (whyNoMove() ?: if (overlay?.currentReview != null) {
                    if (overlay.isArrowHidden()) "hidden because the board on the screen doesn't match the move, or is covered" else "dismissed by a tap on the bubble"
                } else "the engine gave no move; see the events")
            })
            put("mood", engine.statusLine ?: "none")
        }
    }

    /** F17: whether the search with this number is still the current one (no move or new search since). */
    fun isEvaluationCurrent(gen: Long): Boolean = gen == evaluationGeneration.get()

    fun getSquareBounds(sq: String): Rect {
        val bb = boardBounds
        return ChessBoardState.getSquareRect(sq, bb.left, bb.top, bb.right, bb.bottom, userIsWhite)
    }

    fun getCurrentStatus(): TrackerStatus = TrackerStatus(
        engineState = shown(engine.currentState),
        activeConfig = activeConfig,
        pendingConfig = pendingConfig,
        moveCount = moveList.size,
        gameStatus = lastGameStatus,
        lastClockSummary = lastClockSummary,
        needsNewGame = needsNewGame,
        gameOver = gameOver,
        resigned = gameResigned,
        boardNotFound = boardNotFound,
        mood = engine.statusLine,
        brain = engine.brain,
        standIn = engine.standIn()
    )

    private fun emitStatus(engineStateOverride: EngineState? = null) {
        onStatusChanged(
            TrackerStatus(
                engineState = shown(engineStateOverride ?: engine.currentState),
                activeConfig = activeConfig,
                pendingConfig = pendingConfig,
                moveCount = moveList.size,
                gameStatus = lastGameStatus,
                lastClockSummary = lastClockSummary,
                needsNewGame = needsNewGame,
                gameOver = gameOver,
                resigned = gameResigned,
                boardNotFound = boardNotFound,
                mood = engine.statusLine,
        brain = engine.brain,
        standIn = engine.standIn()
            )
        )
    }

    /**
     * Plain-word fix action when the user taps "Try again" on the "Needs a new game" card.
     * Clears the warning flag so the next frame re-checks stash recovery / starting position.
     */
    fun retryAfterNeedsNewGame() {
        UciLogger.log("USER_RETRY_NEEDS_NEW_GAME")
        needsNewGame = false
        unrecognizedTransitionCount = 0
        pendingBoardSignature = null
        midGameStartposFirstSeenMs = 0L
        midGameStartposLogged = false
        lastGameStatus = "Looking for your game…"
        emitStatus()
    }

    /** R4: the phone must not lock while a game is followed: Android would end the screen capture, and with it the overlay. */
    fun keepsScreenOn(): Boolean = gameActiveAtMs > 0L && System.currentTimeMillis() - gameActiveAtMs in 0..SCREEN_ON_MS

    /** R4: what the next start goes on with when Android ends this overlay. Call it before [stop]. */
    fun whatToKeep(): KeptGame.Kept = runBlocking {
        // A look at the board may be waiting for a text read, whose answer comes through this very (main) thread.
        pollJob?.cancel()
        scanMutex.withLock {
            val now = System.currentTimeMillis()
            val position = currentSnapshot
            when {
                gameOver || gameResigned -> KeptGame.Kept(null, null, engine.keep, now)
                position != null && moveList.isNotEmpty() -> KeptGame.Kept(buildSavedState(), position, engine.keep, now, lookBackTail.toList())
                pendingSavedGame != null -> KeptGame.Kept(pendingSavedGame, pendingSavedSnapshot, engine.keep, now, lookBackTail.toList())
                else -> KeptGame.Kept(lastLostGame?.takeIf { !it.resultLogged }, lastLostSnapshot, engine.keep, now)
            }
        }
    }

    /** The engine keeps the moods, so it hears how each game ended. A corrected result is sent again; the last one counts. */
    private fun tellResult(resultLabel: String, endedBy: String) {
        val outcome = when (resultLabel) {
            "Moodfish won" -> AppContract.Outcome.WIN
            "Opponent won" -> AppContract.Outcome.LOSS
            "Draw" -> AppContract.Outcome.DRAW
            else -> null
        }
        engine.tell(if (outcome == null) AppContract.NO_RESULT else AppContract.resultLine(outcome, AppContract.reason(endedBy)))
    }

    private fun logGameResult(resultLabel: String, endedBy: String, bannerLabel: String) {
        if (resultLoggedForCurrentGame) return
        resultLoggedForCurrentGame = true
        lastResultKey = "$resultLabel/$endedBy"
        gameActiveAtMs = System.currentTimeMillis()
        tellResult(resultLabel, endedBy)
        val reopenedId = lastLogEntryId
        if (resultReopened && reopenedId != null) {
            // F8: the earlier result was wrong (play went on); this one replaces it in the Game Log.
            resultReopened = false
            GameLog.update(reopenedId, resultLabel, endedBy)
            UciLogger.log("GAME_LOG_UPDATED id=$reopenedId result='$resultLabel' endedBy='$endedBy'")
            OverlayService.instance?.showResultBannerWithFix(bannerLabel)
            OverlayService.instance?.notifyGameLogChanged()
            return
        }
        val entry = GameLog.add(activeConfig, Engines.playStyle(context, activeConfig), resultLabel, endedBy)
        lastLogEntryId = entry.id
        UciLogger.log("GAME_LOG_ADDED result='$resultLabel' endedBy='$endedBy' level='${entry.levelLabel}' mode='${entry.mode}'")
        OverlayService.instance?.showResultBannerWithFix(bannerLabel)
        OverlayService.instance?.notifyGameLogChanged()
    }

    /** FB-5: the loss is logged as soon as Moodfish resigns, but the game may end another way without one more move. */
    private val resultStillOpen get() = !resultLoggedForCurrentGame || (gameResigned && resignationNotOnPage)

    /**
     * FB-5: a result read on the page takes the place of Moodfish's own resignation, as after a move (R9).
     * False when the page also says he lost: that is in the Game Log and the engine has heard it.
     */
    private fun takePageResult(found: DetectedGameResult): Boolean {
        if (!gameResigned || !resignationNotOnPage) return true
        // Seen while the clocks ran on (F23): a line of the page, not the end of this game.
        if ("${found.resultLabel}/${found.endedBy}" in pageTexts) return false
        resignationNotOnPage = false
        if (found.resultLabel == "Opponent won") {
            UciLogger.log("RESULT_AS_RESIGNED label='${found.displayLabel}' match='${found.matchedText}'")
            // NX-1: the page says it too, so the game is over like any other; a move played on takes that back.
            lastResultKey = "${found.resultLabel}/${found.endedBy}"
            gameOverByText = true
            gameOver = true
            gameResigned = false
            lastGameStatus = found.displayLabel
            emitStatus()
            return false
        }
        gameResigned = false
        resultLoggedForCurrentGame = false
        resultReopened = true
        return true
    }

    fun fixLoggedResult(resultLabel: String) {
        resignationNotOnPage = false // his word stands, whatever the page says later
        val id = lastLogEntryId
        if (id != null) {
            GameLog.update(id, resultLabel, "manual fix")
            // Once the next game runs, the engine would take the word for that one.
            if (resultLoggedForCurrentGame || resultReopened) tellResult(resultLabel, "unknown")
        } else {
            val entry = GameLog.add(activeConfig, Engines.playStyle(context, activeConfig), resultLabel, "manual fix")
            lastLogEntryId = entry.id
        }
        val msg = "Fixed: $resultLabel"
        UciLogger.log("GAME_LOG_FIXED id=$id result='$resultLabel'")
        lastGameStatus = msg
        OverlayService.instance?.showStatusMessage(msg, StatusTone.INFO)
        OverlayService.instance?.notifyGameLogChanged()
        emitStatus()
    }

    private fun statusBarHeight(): Int {
        val id = context.resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) context.resources.getDimensionPixelSize(id) else 0
    }

    /** Squares the last three plies touched: their moves and highlights explain every change on them. */
    private fun recentlyMovedSquares(): List<Rect> {
        val squares = LinkedHashSet<String>()
        for (uci in moveList.takeLast(3)) {
            val from = uci.substring(0, 2)
            val to = uci.substring(2, 4)
            squares.add(from)
            squares.add(to)
            when (uci) {
                "e1g1" -> { squares.add("h1"); squares.add("f1") }
                "e1c1" -> { squares.add("a1"); squares.add("d1") }
                "e8g8" -> { squares.add("h8"); squares.add("f8") }
                "e8c8" -> { squares.add("a8"); squares.add("d8") }
            }
            if (kotlin.math.abs(from[0] - to[0]) == 1 && kotlin.math.abs(from[1] - to[1]) == 1) squares.add("${to[0]}${from[1]}") // en passant
        }
        return squares.map { getSquareBounds(it) }
    }

    /** C1: what of this scan is worth reading. Null when the switch is off (read everything, as 1.3.0). */
    private fun askResultGate(frame: ScreenFrame, bubbleRect: Rect?, arrowMask: OverlayArrowMask?): ResultScanGate.Decision? {
        val gate = resultGate ?: return null
        val overlay = OverlayService.instance
        val rev = overlay?.currentReview
        return gate.check(
            pixel = frame::argb,
            w = screenWidth,
            h = screenHeight,
            board = boardBounds,
            covered = listOfNotNull(bubbleRect, overlay?.getStatusPillScreenRect()),
            arrow = arrowMask,
            arrowSquares = if (rev != null) listOf(getSquareBounds(rev.fromSquare), getSquareBounds(rev.toSquare)) else emptyList(),
            movedSquares = recentlyMovedSquares(),
            nowMs = System.currentTimeMillis()
        )
    }

    private fun triggerScreenResultScan(frame: ScreenFrame, bubbleRect: Rect?, arrowMask: OverlayArrowMask?, triggerReason: String) {
        pictureShowsGame = true
        pictureWaitsForScan = false
        if (!resultStillOpen || moveList.isEmpty() || !hasActiveBoard) return
        if (resultScanInFlight) {
            pictureWaitsForScan = true
            return
        }
        lastResultScanAtMs = System.currentTimeMillis()
        val worth = if (pendingResult != null) null else askResultGate(frame, bubbleRect, arrowMask)
        if (worth != null && !worth.readText && !worth.readClocks) return

        val copy = if (worth != null && !worth.readText) null else try {
            frame.copy()
        } catch (_: Exception) {
            return
        }
        // F29: F8 compares the clocks of the two pictures a result is read from, so they are cut out even when C1 needs no look
        // at them for 0:00. Without a result they are thrown away unread.
        val clocksOnlyForResult = worth != null && !worth.readClocks
        val strips = clockReader.captureStrips(frame, boardBounds, bubbleRect)
        val excludes = buildList {
            bubbleRect?.let { add(it) }
            OverlayService.instance?.getStatusPillScreenRect()?.let { add(it) }
        }
        val isWhite = userIsWhite
        val gameMoves = moveList.size
        val clockActive = hasClock

        // Only now: cutting the pictures can run out of memory, and then nothing would ever take this back.
        resultScanInFlight = true
        trackerScope.launch {
            try {
                // F6 with C2+C3: the copy may be kept for a second look on a still screen, so it is freed below, not by the reader.
                val found = if (copy != null) resultReader.scanFullScreen(copy, excludes, isWhite, recycleAfter = !switches.readCaptureInPlace) else null
                if (found != null && resultStillOpen && !confirmResult(found, gameMoves, strips, clockActive)) {
                    keepForStillRecheck(copy)
                    return@launch
                }
                if (found == null && copy != null && pendingResult != null) {
                    UciLogger.log("RESULT_NOT_CONFIRMED text gone plies=$gameMoves")
                    pendingResult = null
                }
                if (found != null && resultStillOpen && !takePageResult(found)) {
                    strips.topStrip?.recycle()
                    strips.botStrip?.recycle()
                    return@launch
                }
                if (found != null && !resultLoggedForCurrentGame) {
                    gameOverByText = true
                    UciLogger.log("RESULT_OCR_READ trigger=$triggerReason match='${found.matchedText}' label='${found.displayLabel}'")
                    gameOver = true
                    evaluationGeneration.incrementAndGet()
                    engine.requestStop()
                    lastGameStatus = found.displayLabel
                    OverlayService.instance?.clearReview()
                    logGameResult(found.resultLabel, found.endedBy, found.displayLabel)
                    emitStatus()
                    strips.topStrip?.recycle()
                    strips.botStrip?.recycle()
                    return@launch
                }
                // F21: the gate may only take over a picture it was asked about. A second look (F8) reads without asking it, and
                // the gate would then count the picture of the first look, with the result on it, as read and empty.
                if (worth != null && copy != null && found == null && !resultReader.lastReadFailed) resultGate?.onNoResultText()
                if (clocksOnlyForResult) {
                    strips.topStrip?.recycle()
                    strips.botStrip?.recycle()
                    return@launch
                }

                // 0:00 clock loss detection (fires even on ply 1 when both clocks are visible and one is 0:00 while the other is > 0)
                val clk = clockReader.readStrips(strips)
                resultGate?.onClocksRead(clk, ofCheckedFrame = worth != null)
                if (clk.bothFound && moveList.size == gameMoves) seenClocks = clk.myClockMs!! to clk.oppClockMs!!
                if (!resultLoggedForCurrentGame && clk.bothFound) {
                    val myZero = clk.myClockMs == 0L && clk.myRawText.contains("0:00")
                    val oppZero = clk.oppClockMs == 0L && clk.oppRawText.contains("0:00")
                    if (myZero && !oppZero && (clk.oppClockMs ?: 0L) > 0L) {
                        UciLogger.log("CLOCK_ZERO_TIMEOUT side=MY(Moodfish) raw='${clk.myRawText}' opp='${clk.oppRawText}' trigger=$triggerReason")
                        gameOver = true
                        gameOverByText = true
                        evaluationGeneration.incrementAndGet()
                        engine.requestStop()
                        lastGameStatus = "Opponent won: time out"
                        OverlayService.instance?.clearReview()
                        logGameResult("Opponent won", "time out", "Opponent won: time out")
                        lastResultKey = null
                        emitStatus()
                    } else if (oppZero && !myZero && (clk.myClockMs ?: 0L) > 0L) {
                        UciLogger.log("CLOCK_ZERO_TIMEOUT side=OPP raw='${clk.oppRawText}' my='${clk.myRawText}' trigger=$triggerReason")
                        gameOver = true
                        gameOverByText = true
                        evaluationGeneration.incrementAndGet()
                        engine.requestStop()
                        lastGameStatus = "Moodfish won: time out"
                        OverlayService.instance?.clearReview()
                        logGameResult("Moodfish won", "time out", "Moodfish won: time out")
                        lastResultKey = null
                        emitStatus()
                    }
                }
            } finally {
                if (switches.readCaptureInPlace && copy != null && lastPicture !== copy) copy.recycle()
                resultScanInFlight = false
            }
        }
    }

    /**
     * F8: ordinary text on the page ("White wins 54%", a series score) could end the game. A result counts only when the
     * same result is read again about 1 s later, with no move in between and no clock running.
     */
    private suspend fun confirmResult(found: DetectedGameResult, plies: Int, strips: ClockStrips?, clockGame: Boolean): Boolean {
        val key = "${found.resultLabel}/${found.endedBy}"
        val nowMs = System.currentTimeMillis()
        if (key in falseResults) {
            UciLogger.log("RESULT_IGNORED_PLAYED_ON label='${found.displayLabel}' match='${found.matchedText}'")
            return false
        }
        val first = pendingResult
        if (first == null || first.key != key || first.plies != plies) {
            UciLogger.log("RESULT_SEEN_ONCE label='${found.displayLabel}' match='${found.matchedText}' plies=$plies")
            val clk = strips?.let { clockReader.readStrips(it) }
            val pageText = key in pageTexts
            if (!pageText) lastResultScanAtMs = nowMs - RESULT_SCAN_INTERVAL_MS + RESULT_CONFIRM_MS
            if (moveList.size != plies) return false // a move or the next game came while the text was read
            pendingResult = ResultSighting(key, plies, nowMs, clk?.myClockMs, clk?.oppClockMs, found, ranOn = if (pageText) 1 else 0, holdsArrow = !pageText)
            return false
        }
        val clk = strips?.let { clockReader.readStrips(it) }
        if (pendingResult !== first || moveList.size != plies) return false // a move or the next game came while the text was read
        val seen = first.copy(atMs = nowMs, myMs = clk?.myClockMs, oppMs = clk?.oppClockMs)
        if (nowMs - first.atMs < RESULT_CONFIRM_MS - 100L) {
            lastResultScanAtMs = nowMs - RESULT_SCAN_INTERVAL_MS + RESULT_CONFIRM_MS
            return false
        }
        val ran = clockGame && ((first.myMs != null && seen.myMs != null && first.myMs != seen.myMs) ||
            (first.oppMs != null && seen.oppMs != null && first.oppMs != seen.oppMs))
        if (ran) {
            UciLogger.log("RESULT_NOT_CONFIRMED clocks running my=${first.myMs}->${seen.myMs} opp=${first.oppMs}->${seen.oppMs} label='${found.displayLabel}'")
            // F23: the game goes on, so the text belongs to the page. Look once more after 1 s in case the clocks were just
            // stopping, then every 3 s as without it.
            if (pageTexts.add(key)) UciLogger.log("RESULT_TEXT_ON_PAGE label='${found.displayLabel}' match='${found.matchedText}'")
            pendingResult = seen.copy(ranOn = first.ranOn + 1, holdsArrow = false)
            if (first.ranOn == 0) lastResultScanAtMs = nowMs - RESULT_SCAN_INTERVAL_MS + RESULT_CONFIRM_MS
            return false
        }
        pendingResult = null
        if (clk?.bothFound == true) seenClocks = clk.myClockMs!! to clk.oppClockMs!!
        return true
    }

    /** OW-6: they played on after a dead draw, and this position from before is as dead: the game stays over. */
    private fun staysOver(earlier: BoardSnapshot) = gameEndedOnBoard && ChessBoardState.hasTooFewPieces(earlier.board)

    private fun checkAndHandleTerminal(snapshot: BoardSnapshot): Boolean {
        var outcome = ChessBoardState.getTerminalOutcome(snapshot)
        // OW-6: a new queen that was read as a knight or a bishop must not end a won game: after such a promotion only the page says "draw".
        if (outcome == GameOutcome.DEAD_DRAW && moveList.any { it.length == 5 && it[4] in "nb" }) {
            outcome = if (ChessBoardState.hasAnyLegalMove(snapshot)) GameOutcome.NONE else GameOutcome.STALEMATE
        }
        if (outcome == GameOutcome.NONE) return false

        gameOver = true
        gameEndedOnBoard = true
        needsNewGame = false
        lastLostGame = null
        lastLostSnapshot = null
        evaluationGeneration.incrementAndGet()
        engine.requestStop()

        val (resultLbl, endedBy, banner) = when (outcome) {
            GameOutcome.WHITE_CHECKMATE -> {
                val res = if (userIsWhite) "Moodfish won" else "Opponent won"
                Triple(res, "checkmate", "Game over: $res (checkmate)")
            }
            GameOutcome.BLACK_CHECKMATE -> {
                val res = if (userIsWhite) "Opponent won" else "Moodfish won"
                Triple(res, "checkmate", "Game over: $res (checkmate)")
            }
            GameOutcome.STALEMATE -> Triple("Draw", "stalemate", "Game over: Draw (stalemate)")
            GameOutcome.DEAD_DRAW -> Triple("Draw", "insufficient material", "Game over: Draw (too few pieces for mate)")
            GameOutcome.NONE -> return false
        }

        UciLogger.log("TERMINAL_BOARD outcome=$outcome plies=${moveList.size}")
        lastGameStatus = "Game over"
        OverlayService.instance?.clearReview()
        logGameResult(resultLbl, endedBy, banner)
        emitStatus()
        return true
    }

    private suspend fun captureAndProcess() {
        if (!scanMutex.tryLock()) {
            framesSkippedLock.incrementAndGet()
            return
        }
        var heldImage: android.media.Image? = null
        try {
            val reader = imageReader ?: return
            val image = reader.acquireLatestImage() ?: run {
                framesNull.incrementAndGet()
                val still = stillPictureToRecheck() ?: return scanStillPictureIfDue()
                val bubbleRect = OverlayService.instance?.getBubbleScreenRect()
                val arrowMask = OverlayService.instance?.getArrowMask()
                processBoard(BitmapFrame(still) { vision.framePixels }, vision.detectBoard(still, bubbleRect, arrowMask), bubbleRect, arrowMask)
                return
            }
            framesAcquired.incrementAndGet()
            lastPictureAtMs = System.currentTimeMillis()
            if (ReplayRecorder.active) ReplayRecorder.onImage(image)
            if (switches.readCaptureInPlace) heldImage = image // read where it is; closed when this tick ends
            val direct = if (switches.readCaptureInPlace) DirectFrame.of(image, screenWidth, screenHeight, stripRows) else null
            val bitmap = if (direct != null) null else try {
                imageToBitmap(image)
            } finally {
                image.close()
            } ?: run {
                framesBmpNull.incrementAndGet()
                return
            }

            val bubbleRect = OverlayService.instance?.getBubbleScreenRect()
            val arrowMask = OverlayService.instance?.getArrowMask()
            if (ReplayRecorder.active) {
                ReplayRecorder.onTick(
                    bubbleRect,
                    arrowMask,
                    OverlayService.instance?.getStatusPillScreenRect(),
                    OverlayService.instance?.isAssistanceActive == true
                )
            }
            val (frame, detected) = if (direct != null) {
                readInPlace(image, direct, bubbleRect, arrowMask)
            } else {
                Pair(BitmapFrame(bitmap!!) { vision.framePixels }, vision.detectBoard(bitmap, bubbleRect, arrowMask))
            }
            if (ReplayRecorder.active) ReplayRecorder.onDetected(detected, detected?.let { colorSignature(it) } ?: "")
            processBoard(frame, detected, bubbleRect, arrowMask)
            // F6: keep this picture to look at again if the screen stays still while something waits on it.
            stillRecheckLogged = null
            // F30: also while a text read is under way (asked first: it ends after pendingResult is set). Otherwise the read would
            // leave its own, older picture here, and that one would be looked at in place of the screen.
            lastPicture = when {
                bitmap != null -> bitmap
                resultScanInFlight || pendingBoardSignature != null || stillScreenWait() != null || pictureWaitsForScan || (pendingResult != null && pictureShowsGame) -> keepPicture(image, direct!!)
                else -> null
            }
        } finally {
            heldImage?.close()
            scanMutex.unlock()
        }
    }

    /** Everything done with one picture of the screen, new or looked at again (F6). */
    private suspend fun processBoard(frame: ScreenFrame, detected: DetectedBoard?, bubbleRect: Rect?, arrowMask: OverlayArrowMask?) {
        pictureShowsGame = false
        pictureWaitsForScan = false
        arrowWaitsForSteadyBoard = false
        if (detected == null) {
            framesNoBoard.incrementAndGet()
            onNoBoardDetected()
            return
        }
        framesWithBoard.incrementAndGet()
        if (boardUnseenSinceMs != 0L) {
            if (System.currentTimeMillis() - boardUnseenSinceMs > INCREMENT_UNSEEN_MS) clockGapTainted = true
            boardUnseenSinceMs = 0L
        }

        boardBounds = detected.bounds
        val boundsSteady = sameRect(lastFrameBoardBounds, detected.bounds)
        lastFrameBoardBounds = Rect(detected.bounds)
        consecutiveNoBoardScans = 0
        if (boardNotFound) {
            boardNotFound = false
            emitStatus()
        }
        if (!hasActiveBoard) {
            hasActiveBoard = true
            OverlayService.instance?.setBoardVisible(true)
        }

        // Hide the arrow immediately if 4 or more squares stop matching the position it was made for.
        // Dragging a piece changes only 1-2 squares, so the arrow stays during drags.
        val activeRev = OverlayService.instance?.currentReview
        if (activeRev?.boardSnapshot != null) {
            val revDiffs = vision.countColorDiffs(activeRev.boardSnapshot, detected, activeRev.userIsWhite)
            val drawnFor = OverlayService.instance?.arrowDrawnForBoard
            if (revDiffs >= 4) {
                if (OverlayService.instance?.hideArrowTemporary() == true) {
                    UciLogger.log("ARROW_HIDDEN_DIFF diffs=$revDiffs move=${activeRev.moveUci}")
                }
            } else if (drawnFor != null && boardMovedFrom(drawnFor, detected.bounds) && OverlayService.instance?.isArrowShowing() == true) {
                // F1: the page scrolled under the arrow. Hide it while the board moves; draw it again where the board
                // is once two frames agree on the new place.
                if (!boundsSteady) {
                    UciLogger.log("ARROW_HIDDEN_BOARD_MOVED from=$drawnFor to=${detected.bounds} move=${activeRev.moveUci}")
                    OverlayService.instance?.hideArrowTemporary()
                    arrowWaitsForSteadyBoard = revDiffs == 0
                } else if (revDiffs == 0 && OverlayService.instance?.isAssistanceActive == true && currentSnapshot?.board == activeRev.boardSnapshot) {
                    UciLogger.log("ARROW_MOVED_WITH_BOARD from=$drawnFor to=${detected.bounds} move=${activeRev.moveUci}")
                    OverlayService.instance?.redrawArrowForBoard(detected.bounds)
                }
            } else if (revDiffs == 0 && OverlayService.instance?.isArrowHidden() == true &&
                OverlayService.instance?.isAssistanceActive == true &&
                currentSnapshot != null && currentSnapshot?.board == activeRev.boardSnapshot
            ) {
                val moved = drawnFor != null && boardMovedFrom(drawnFor, detected.bounds)
                if (moved && !boundsSteady) {
                    arrowWaitsForSteadyBoard = true // F22: still scrolling
                } else {
                    if (moved) UciLogger.log("ARROW_MOVED_WITH_BOARD from=$drawnFor to=${detected.bounds} move=${activeRev.moveUci}")
                    OverlayService.instance?.reshowCurrentReviewIfValid()
                }
            }
        }

        // 1. Standard starting position (exact 32-piece layout) begins a real new game — EXCEPT:
        //    - legal repetitions back to startpos (CHECK.md A4)
        //    - mid-game false startpos: allow NEW_GAME only if both clocks are back at a full starting time,
        //      the last game ended, or (with no clocks visible) it stays continuously for 5 s.
        val startOrientation = vision.detectStartingOrientation(detected)
        if (startOrientation != null) {
            unknownBoardSinceMs = 0L
            val startBoard = buildStartingBoard()
            val prev = currentSnapshot
            if (prev == null || prev.board != startBoard || userIsWhite != startOrientation || !vision.isCalibrated || needsNewGame || gameOver) {
                // F2: like a move, the start position needs two matching looks before anything is done with it.
                if (!startposWaitsSecondLook && !startposLookedTwice) {
                    startposWaitsSecondLook = true
                    UciLogger.log("STARTPOS_SEEN_ONCE white=$startOrientation plies=${moveList.size}")
                    return
                }
                startposWaitsSecondLook = false
                startposLookedTwice = true
                // NX-3: also after Moodfish resigned and the page said nothing.
                if ((gameOver || gameResigned) && resultLoggedForCurrentGame && !needsNewGame && userIsWhite == startOrientation && seenClocks != null &&
                    clocksOfTheFinishedGame(clockReader.readStrips(clockReader.captureStrips(frame, boardBounds, bubbleRect)))
                ) {
                    UciLogger.log("STARTPOS_OF_FINISHED_GAME plies=${moveList.size}")
                    return
                }
                val oldGuard = prev != null && prev.board != startBoard && moveList.isNotEmpty() &&
                    vision.isCalibrated && userIsWhite == startOrientation && !needsNewGame && !gameOver && !gameResigned
                // F2: 1.3.0 skipped this guard after a restart, when the board was never calibrated. A game that ended
                // (result read, or Moodfish resigned) still needs no guard: play that goes on after it clears those marks.
                val inMidGame = prev != null && prev.board != startBoard && moveList.isNotEmpty() &&
                    userIsWhite == startOrientation && !needsNewGame && !gameOver && !gameResigned
                // F2: an unfinished game seen the other way round, kept after "Needs a new game", or saved before a restart.
                val kept: StartposGuard? = when {
                    inMidGame -> null
                    prev != null && prev.board != startBoard && moveList.isNotEmpty() && !gameOver && !gameResigned ->
                        StartposGuard("flipped", userIsWhite, prev.sideToMoveIsWhite, clockInitialMs, clockIncMs, myLastClockMs, oppLastClockMs, lastMyClockElapsedMs)
                    needsNewGame && lastLostGame?.resultLogged == false && lastLostGame !== givenUpGame && lastLostSnapshot != null && lastLostSnapshot?.board != startBoard ->
                        lastLostGame!!.let { StartposGuard("needs_new_game", it.userIsWhite, lastLostSnapshot!!.sideToMoveIsWhite, it.clockInitialMs, it.clockIncMs, it.myLastClockMs, it.oppLastClockMs, null) }
                    prev == null && pendingSavedGame?.resultLogged == false && pendingSavedSnapshot != null ->
                        pendingSavedGame!!.let { StartposGuard("saved_game", it.userIsWhite, pendingSavedSnapshot!!.sideToMoveIsWhite, it.clockInitialMs, it.clockIncMs, it.myLastClockMs, it.oppLastClockMs, null) }
                    else -> null
                }
                // F24: a game that had barely begun can't be told from a new one by its clocks, so it isn't guarded.
                val guard = kept?.takeUnless { barelyBegun(it) }
                if (kept != null && guard == null) UciLogger.log("STARTPOS_GUARD_OFF why=${kept.why} reason=barely_begun")
                if (inMidGame && !oldGuard && !startposGuardLogged) {
                    startposGuardLogged = true
                    UciLogger.log("STARTPOS_GUARD why=not_calibrated plies=${moveList.size}")
                }
                if (guard != null) {
                    if (!startposGuardLogged) {
                        startposGuardLogged = true
                        UciLogger.log("STARTPOS_GUARD why=${guard.why} plies=${moveList.size} stash=${lastLostGame?.moves?.size}")
                    }
                    val strips = clockReader.captureStrips(frame, boardBounds, bubbleRect)
                    val clk = clockReader.readStrips(strips)
                    if (!clk.bothFound) {
                        // F24: without clocks to compare, waiting 5 s here lost the whole game when a bot moved first. Start it, as 1.3.0
                        // does; if this was only a glimpse, the kept game comes back with its board.
                        UciLogger.log("STARTPOS_GUARD_OFF why=${guard.why} reason=no_clock")
                    } else if (clocksOfAnotherGame(clk.myClockMs!!, clk.oppClockMs!!, guard, startOrientation)) {
                        UciLogger.log("STARTPOS_GUARD_OFF why=${guard.why} reason=other_clock my=${clk.myClockMs} opp=${clk.oppClockMs} lastMy=${guard.myLastMs} lastOpp=${guard.oppLastMs}")
                    } else {
                        if (!isClockResetForNewGame(clk, guard.moverIsWhite, guard)) {
                            if (!startposClocksHeld(clk, guard.initMs)) {
                                midGameStartposFirstSeenMs = 0L
                                midGameStartposLogged = false
                                if (OverlayService.instance?.hideArrowTemporary() == true) {
                                    UciLogger.log("ARROW_HIDDEN_STARTPOS_MIDGAME")
                                }
                                UciLogger.log("STARTPOS_IGNORED_CLOCKS my=${clk.myClockMs} opp=${clk.oppClockMs} init=${guard.initMs} plies=${moveList.size} guard=${guard.why}")
                                return
                            }
                        } else {
                            UciLogger.log("NEW_GAME_CLOCK_RESET guard=${guard.why} prevMy=${guard.myLastMs} currMy=${clk.myClockMs} prevOpp=${guard.oppLastMs} currOpp=${clk.oppClockMs} init=${guard.initMs}")
                        }
                    }
                }
                if (inMidGame) {
                    val moverIsWhite = prev!!.sideToMoveIsWhite
                    val singleNext = vision.inferNextBoardForSingleMove(
                        prev.board,
                        detected,
                        userIsWhite,
                        moverIsWhite = moverIsWhite,
                        enPassantTarget = prev.enPassantTarget
                    )
                    val repMove = if (singleNext != null) {
                        ChessBoardState.detectMove(prev.board, singleNext, moverIsWhite = moverIsWhite)
                    } else null

                    val strips = clockReader.captureStrips(frame, boardBounds, bubbleRect)
                    val clkReading = clockReader.readStrips(strips)
                    val clockReset = isClockResetForNewGame(clkReading, moverIsWhite)

                    if (singleNext != null && repMove != null) {
                        if (!clockReset) {
                            midGameStartposFirstSeenMs = 0L
                            midGameStartposLogged = false
                            if (moverIsWhite == userIsWhite && myTurnStartedAtMs > 0L) {
                                lastMyClockElapsedMs = (System.currentTimeMillis() - myTurnStartedAtMs).coerceAtLeast(0L)
                                myTurnStartedAtMs = 0L
                            }
                            evaluationGeneration.incrementAndGet()
                            engine.requestStop()
                            unrecognizedTransitionCount = 0
                            val tag = if (moverIsWhite == userIsWhite) "MOVE_USER" else "MOVE_OPP"
                            playedNewMove()
                            UciLogger.log("$tag ${repMove.uci} (ply=${moveList.size + 1}) [repetition to startpos, same game]")
                            val nextSnap = advanceSnapshot(prev, repMove, nextSideIsWhite = !moverIsWhite, actualBoard = singleNext)
                            recordMoveAndSnapshot(repMove.uci, nextSnap)
                            OverlayService.instance?.clearReview()
                            if (!checkAndHandleTerminal(nextSnap)) {
                                lastGameStatus = if (moverIsWhite == userIsWhite) {
                                    "Waiting for opponent (ply ${moveList.size})"
                                } else {
                                    "Opponent played ${repMove.uci}"
                                }
                                emitStatus()
                                if (moverIsWhite != userIsWhite) {
                                    evaluateCurrentTurnAsync(
                                        nextSnap,
                                        moveList.toList(),
                                        activeConfig,
                                        strips = null,
                                        preReadClock = clkReading
                                    )
                                }
                            }
                            return
                        } else {
                            UciLogger.log("NEW_GAME_CLOCK_RESET prevMy=${myLastClockMs} currMy=${clkReading.myClockMs} prevOpp=${oppLastClockMs} currOpp=${clkReading.oppClockMs} init=$clockInitialMs")
                        }
                    } else {
                        // Not 1 legal move away from prev.board (e.g. endgame or mid-game false startpos)
                        if (clkReading.bothFound) {
                            // R8: the next game's first clock already runs, so neither clock is at the start any more.
                            val another = !clockReset && clocksOfAnotherGame(clkReading.myClockMs!!, clkReading.oppClockMs!!,
                                StartposGuard("tracked", userIsWhite, moverIsWhite, clockInitialMs, clockIncMs, seenClocks?.first ?: myLastClockMs, seenClocks?.second ?: oppLastClockMs, lastMyClockElapsedMs), startOrientation)
                            if (another) {
                                UciLogger.log("NEW_GAME_OTHER_CLOCKS prevMy=${myLastClockMs} currMy=${clkReading.myClockMs} prevOpp=${oppLastClockMs} currOpp=${clkReading.oppClockMs} init=$clockInitialMs")
                            } else if (!clockReset) {
                                if (!startposClocksHeld(clkReading, clockInitialMs)) {
                                    midGameStartposFirstSeenMs = 0L
                                    midGameStartposLogged = false
                                    if (OverlayService.instance?.hideArrowTemporary() == true) {
                                        UciLogger.log("ARROW_HIDDEN_STARTPOS_MIDGAME")
                                    }
                                    UciLogger.log("STARTPOS_IGNORED_CLOCKS my=${clkReading.myClockMs} opp=${clkReading.oppClockMs} init=$clockInitialMs plies=${moveList.size}")
                                    return
                                }
                            } else {
                                UciLogger.log("NEW_GAME_CLOCK_RESET prevMy=${myLastClockMs} currMy=${clkReading.myClockMs} prevOpp=${oppLastClockMs} currOpp=${clkReading.oppClockMs} init=$clockInitialMs")
                            }
                        } else if (holdingStartposWithoutClock()) {
                            return
                        }
                    }
                }

                midGameStartposFirstSeenMs = 0L
                midGameStartposLogged = false
                evaluationGeneration.incrementAndGet()
                engine.requestStop()

                // F33: a result was read once and then the next game was there, too soon for the second look: the old game did end.
                // Before the old game is stashed below, so that it is kept as a finished one (F27).
                pendingResult?.takeIf { it.ranOn == 0 && it.plies == moveList.size && !gameOver && resultStillOpen && takePageResult(it.found) }?.let {
                    UciLogger.log("RESULT_THEN_NEW_GAME label='${it.found.displayLabel}' match='${it.found.matchedText}'")
                    logGameResult(it.found.resultLabel, it.found.endedBy, it.found.displayLabel)
                }

                // Keep the old active game stashed so it can come back on exact match or 1 legal move
                // (never stash a game already sitting on startpos, or move 1 of a real new game would hijack it).
                if (prev != null && prev.board != startBoard && moveList.isNotEmpty() && !gameOver && !gameResigned) {
                    lastLostGame = buildSavedState()
                    lastLostSnapshot = prev
                    UciLogger.log("STASHED_ON_NEW_GAME plies=${moveList.size}")
                } else if (prev != null && prev.board != startBoard && moveList.isNotEmpty() && !gameEndedOnBoard) {
                    // F2: a result read from the screen or a resignation can be wrong, or the game goes on: keep it too.
                    lastLostGame = buildSavedState()
                    lastLostSnapshot = prev
                    UciLogger.log("STASHED_ON_NEW_GAME_AFTER_RESULT plies=${moveList.size} over=$gameOver resigned=$gameResigned")
                } else if (prev == null && kept?.why == "saved_game" && pendingSavedGame!!.moves.size > 2) {
                    // F24: a saved game that never came back on the screen is kept too, in case this is only a glimpse.
                    lastLostGame = pendingSavedGame!!.copy(resultLogged = resultLoggedForCurrentGame)
                    lastLostSnapshot = pendingSavedSnapshot
                    UciLogger.log("STASHED_ON_NEW_GAME saved plies=${pendingSavedGame!!.moves.size}")
                } else if (lastLostSnapshot?.board == startBoard) {
                    lastLostGame = null
                    lastLostSnapshot = null
                }

                val newGameJob = beginGame(detected, startOrientation)
                lastGameStatus = if (userIsWhite) "New game (White) - thinking..." else "New game (Black) - waiting"
                OverlayService.instance?.hideResultBanner()
                OverlayService.instance?.clearReview()
                emitStatus()

                if (userIsWhite) {
                    val strips = clockReader.captureStrips(frame, boardBounds, bubbleRect)
                    evaluateCurrentTurnAsync(currentSnapshot!!, moveList.toList(), activeConfig, strips, waitForNewGameJob = newGameJob)
                }
            } else {
                startposWaitsSecondLook = false
                if (startOverWithOtherClocks(frame, detected, bubbleRect)) return
                evaluateIfResumed(prev!!, frame, bubbleRect)
            }
            return
        }
        if (startposWaitsSecondLook || midGameStartposFirstSeenMs != 0L) startposGone = true
        midGameStartposFirstSeenMs = 0L
        midGameStartposLogged = false
        forgetStartposLooks()

        val prev = currentSnapshot
        if (prev != null) unknownBoardSinceMs = 0L
        if (prev == null) {
            val sig = colorSignature(detected)
            if (sig != pendingBoardSignature) {
                pendingBoardSignature = sig
                return
            }
            pendingBoardSignature = null

            val saved = pendingSavedGame
            val savedSnap = pendingSavedSnapshot
            if (saved != null && savedSnap != null) {
                // NX-2: he had looked back when the board went away: the moves taken off come back too, or the live game itself does.
                val tail = if (saved.resultLogged) emptyList() else lookBackTail.toList()
                var resumed = tryResumeSavedGame(saved, savedSnap, detected)
                if (resumed) {
                    val since = moveList.drop(saved.moves.size)
                    if (tail.size > since.size && tail.take(since.size).map { it.first } == since) lookBackTail.addAll(tail.drop(since.size))
                } else if (tail.isNotEmpty()) {
                    resumed = tryResumeSavedGame(saved.copy(moves = saved.moves + tail.map { it.first }), tail.last().second, detected)
                }
                if (resumed) {
                    savedResumeMismatchCount = 0
                    val snapNow = currentSnapshot
                    if (snapNow != null && !checkAndHandleTerminal(snapNow) && snapNow.sideToMoveIsWhite == userIsWhite && !gameOver) {
                        val strips = clockReader.captureStrips(frame, boardBounds, bubbleRect)
                        evaluateCurrentTurnAsync(snapNow, moveList.toList(), activeConfig, strips)
                    }
                    return
                }
                savedResumeMismatchCount++
                if (savedResumeMismatchCount < 5) {
                    // Tolerate app-switch transition frames before discarding a valid saved game
                    return
                }
                savedResumeMismatchCount = 0
                pendingSavedGame = null
                pendingSavedSnapshot = null
                // Something may only cover the board or stand before it: the game can still come back, like any lost one.
                if (!saved.resultLogged) {
                    lastLostGame = saved
                    lastLostSnapshot = savedSnap
                    givenUpGame = saved
                    newGameSinceStash = false
                }
            }

            // If a long popup/drag temporarily showed Needs a new game, auto-resume ONLY on exact match or 1 legal move
            val lost = lastLostGame
            val lostSnap = lastLostSnapshot
            if (lost != null && lostSnap != null && tryResumeSavedGame(lost, lostSnap, detected)) {
                UciLogger.log("RESUMED_FROM_STASH plies=${moveList.size} [no ucinewgame]")
                if (newGameSinceStash) engine.tell(AppContract.RESUMED)
                lastLostGame = null
                lastLostSnapshot = null
                OverlayService.instance?.clearReview()
                val snapNow = currentSnapshot
                if (snapNow != null && !checkAndHandleTerminal(snapNow) && snapNow.sideToMoveIsWhite == userIsWhite && !gameOver) {
                    val strips = clockReader.captureStrips(frame, boardBounds, bubbleRect)
                    evaluateCurrentTurnAsync(snapNow, moveList.toList(), activeConfig, strips)
                }
                return
            }

            // R3: a game that had already begun when it was first looked at.
            val unfinished = lost?.takeUnless { it.resultLogged || it === givenUpGame }?.let { keptGuard(it, lostSnap!!) }
                ?: saved?.takeUnless { it.resultLogged }?.let { keptGuard(it, savedSnap!!) }
            if (startFromOpening(frame, detected, bubbleRect, unfinished, clocksNeeded = false)) return
            if (!needsNewGame) {
                // T3's S5: as the overlay starts, the screen may still be changing. Say it only once it has stayed.
                val nowMs = System.currentTimeMillis()
                if (unknownBoardSinceMs == 0L) {
                    unknownBoardSinceMs = nowMs
                    UciLogger.log("UNKNOWN_BOARD_WAITS")
                }
                if (nowMs - unknownBoardSinceMs >= UNKNOWN_BOARD_HOLD_MS) markNeedsNewGame("Mid-game detected without saved move list")
            }
            return
        }

        // 2. If board matches current tracked snapshot, scan result text every 3 s
        if (vision.matchesObservedColors(prev.board, detected, userIsWhite)) {
            pendingBoardSignature = null
            unrecognizedTransitionCount = 0
            startposGone = false
            pictureShowsGame = true
            if (resultStillOpen && moveList.isNotEmpty()) {
                if (System.currentTimeMillis() - lastResultScanAtMs >= RESULT_SCAN_INTERVAL_MS) {
                    triggerScreenResultScan(frame, bubbleRect, arrowMask, "periodic_3s")
                } else {
                    pictureWaitsForScan = true
                }
            }
            evaluateIfResumed(prev, frame, bubbleRect)
            return
        }

        // Require two consecutive matching frames (200 ms apart)
        val sig = colorSignature(detected)
        if (sig != pendingBoardSignature) {
            pendingBoardSignature = sig
            return
        }
        pendingBoardSignature = null

        // R3: the next game after a finished one, its first move or two already made. Never while a game is unfinished, and
        // not when a legal move or two explain the picture: then play goes on. A picture the finished game has been through
        // may be a look back at it, so only the clocks can tell that it is a new game.
        // NX-1: also after Moodfish resigned and the page hasn't said so, but then a position of that game is only a look back.
        if ((gameOver || gameResigned && findHistoryMatchIndex(detected) == -1) &&
            vision.inferNextBoardForSingleMove(prev.board, detected, userIsWhite, moverIsWhite = prev.sideToMoveIsWhite, enPassantTarget = prev.enPassantTarget) == null &&
            vision.inferNextBoardForTwoMoves(prev.board, detected, userIsWhite, prev.sideToMoveIsWhite) == null &&
            startFromOpening(frame, detected, bubbleRect, null, clocksNeeded = findHistoryMatchIndex(detected) != -1)
        ) return

        // Without clocks a start position has to stand for 5 s before it replaces an unfinished game. When the next game's first
        // move comes sooner, that opening says it instead, unless the followed game went through this very position.
        if (startposGone && !hasClock && !gameOver && moveList.isNotEmpty() && findHistoryMatchIndex(detected) == -1 &&
            lookBackTail.none { vision.matchesObservedColors(it.second.board, detected, userIsWhite) } &&
            vision.inferNextBoardForSingleMove(prev.board, detected, userIsWhite, moverIsWhite = prev.sideToMoveIsWhite, enPassantTarget = prev.enPassantTarget) == null &&
            vision.inferNextBoardForTwoMoves(prev.board, detected, userIsWhite, prev.sideToMoveIsWhite) == null &&
            startFromOpening(frame, detected, bubbleRect, null, clocksNeeded = false)
        ) return

        // If a NEW_GAME started over an unfinished non-startpos game and no move has been played yet,
        // recover the old stashed game when the board matches it exactly or by 1 legal move.
        if (moveList.isEmpty()) {
            val lost = lastLostGame
            val lostSnap = lastLostSnapshot
            // F27: a finished game of a move or two is not brought back: the new game may simply start with the same moves.
            if (lost != null && lostSnap != null && lostSnap.board != buildStartingBoard() &&
                !(lost.resultLogged && lost.moves.size <= 2) &&
                tryResumeSavedGame(lost, lostSnap, detected)
            ) {
                UciLogger.log("RESUMED_FROM_STASH plies=${moveList.size} [recovered after new game]")
                engine.tell(AppContract.RESUMED)
                lastLostGame = null
                lastLostSnapshot = null
                unrecognizedTransitionCount = 0
                OverlayService.instance?.clearReview()
                val snapNow = currentSnapshot
                if (snapNow != null && !checkAndHandleTerminal(snapNow) && snapNow.sideToMoveIsWhite == userIsWhite && !gameOver) {
                    val strips = clockReader.captureStrips(frame, boardBounds, bubbleRect)
                    evaluateCurrentTurnAsync(snapNow, moveList.toList(), activeConfig, strips)
                }
                return
            }
        }

        // F4: back to the longer game after a look back: put the taken-off moves back instead of losing the game.
        if (lookBackTail.isNotEmpty()) {
            var j = -1
            for (k in lookBackTail.indices.reversed()) {
                if (vision.matchesObservedColors(lookBackTail[k].second.board, detected, userIsWhite)) { j = k; break }
            }
            if (j >= 0) {
                UciLogger.log("LOOKBACK_FORWARD restored=${j + 1} plies=${moveList.size + j + 1}")
                clockGapTainted = true
                evaluationGeneration.incrementAndGet()
                engine.requestStop()
                unrecognizedTransitionCount = 0
                val back = lookBackTail.subList(0, j + 1).toList()
                lookBackTail.subList(0, j + 1).clear()
                for ((uci, snap) in back) recordMoveAndSnapshot(uci, snap)
                OverlayService.instance?.clearReview()
                val snapNow = currentSnapshot!!
                if (!checkAndHandleTerminal(snapNow) && !gameOver) {
                    if (snapNow.sideToMoveIsWhite == userIsWhite) {
                        val strips = clockReader.captureStrips(frame, boardBounds, bubbleRect)
                        evaluateCurrentTurnAsync(snapNow, moveList.toList(), activeConfig, strips)
                    } else {
                        lastGameStatus = "Waiting for opponent (ply ${moveList.size})"
                        emitStatus()
                    }
                }
                return
            }
        }

        // 3. Single move detection runs BEFORE Undo so legal repetitions (e.g. Nf3 Nf6 Ng1) are recorded as moves (fixes M5)
        val moverIsWhite = prev.sideToMoveIsWhite
        val singleNext = vision.inferNextBoardForSingleMove(
            prev.board,
            detected,
            userIsWhite,
            moverIsWhite = moverIsWhite,
            enPassantTarget = prev.enPassantTarget
        )
        if (singleNext != null) {
            val move = ChessBoardState.detectMove(prev.board, singleNext, moverIsWhite = moverIsWhite)
            if (move != null) {
                unrecognizedTransitionCount = 0
                if (moverIsWhite == userIsWhite) {
                    if (myTurnStartedAtMs > 0L) {
                        lastMyClockElapsedMs = (System.currentTimeMillis() - myTurnStartedAtMs).coerceAtLeast(0L)
                        myTurnStartedAtMs = 0L
                    }
                    evaluationGeneration.incrementAndGet()
                    engine.requestStop()
                    playedNewMove()
                    UciLogger.log("MOVE_USER ${move.uci} (ply=${moveList.size + 1})")
                    val nextSnap = advanceSnapshot(prev, move, nextSideIsWhite = !userIsWhite, actualBoard = singleNext)
                    recordMoveAndSnapshot(move.uci, nextSnap)
                    OverlayService.instance?.clearReview()
                    if (!checkAndHandleTerminal(nextSnap)) {
                        lastGameStatus = "Waiting for opponent (ply ${moveList.size})"
                        emitStatus()
                        triggerScreenResultScan(frame, bubbleRect, arrowMask, "after_user_move")
                    }
                    return
                } else {
                    evaluationGeneration.incrementAndGet()
                    engine.requestStop()
                    playedNewMove()
                    UciLogger.log("MOVE_OPP ${move.uci} (ply=${moveList.size + 1})")
                    val nextSnap = advanceSnapshot(prev, move, nextSideIsWhite = userIsWhite, actualBoard = singleNext)
                    recordMoveAndSnapshot(move.uci, nextSnap)
                    OverlayService.instance?.clearReview()
                    if (!checkAndHandleTerminal(nextSnap)) {
                        lastGameStatus = "Opponent played ${move.uci}"
                        emitStatus()
                        triggerScreenResultScan(frame, bubbleRect, arrowMask, "after_opp_move")
                        val strips = clockReader.captureStrips(frame, boardBounds, bubbleRect)
                        evaluateCurrentTurnAsync(nextSnap, moveList.toList(), activeConfig, strips)
                    }
                    return
                }
            }
        }

        // 4. Undo / Back against history snapshots (checked only if not a legal single move for side to move; fixes M5)
        val undoIdx = findHistoryMatchIndex(detected)
        val repeated = if (undoIdx == -1) null else arrowPlayedAndAnswered(prev, detected, undoIdx)
        if (undoIdx != -1 && repeated == null) {
            unrecognizedTransitionCount = 0
            val popped = history.size - 1 - undoIdx
            // G7: the history holds only the newest positions of a very long game, so count from the end of the moves.
            val remaining = moveList.size - popped
            // F4: keep what was taken off, in case this is only a look back at an earlier move.
            lookBackTail.addAll(0, (1..popped).map { i -> moveList[remaining + i - 1] to history[undoIdx + i] })
            UciLogger.log("LOOKBACK_KEPT plies=$remaining kept=${lookBackTail.size}")
            UciLogger.log("UNDO detected: popping $popped ply (remaining=$remaining)")
            clockGapTainted = true
            evaluationGeneration.incrementAndGet()
            engine.requestStop()
            while (history.size - 1 > undoIdx) {
                history.removeLast()
            }
            while (moveList.size > remaining) {
                moveList.removeAt(moveList.lastIndex)
            }
            val restored = history.last()
            currentSnapshot = restored
            if (staysOver(restored)) {
                UciLogger.log("UNDO_STILL_OVER plies=${moveList.size}")
                OverlayService.instance?.clearReview()
                return
            }
            gameOver = false
            gameEndedOnBoard = false
            gameResigned = false
            // G9: a finished game taken back may end again. That ending takes the place of the one noted.
            pendingResult = null
            if (resultLoggedForCurrentGame) {
                resultLoggedForCurrentGame = false
                resultReopened = true
                UciLogger.log("RESULT_REOPENED plies=${moveList.size}")
            }
            OverlayService.instance?.clearReview()
            lastGameStatus = "Move undone (${moveList.size} plies)"
            emitStatus()

            if (restored.sideToMoveIsWhite == userIsWhite) {
                val strips = clockReader.captureStrips(frame, boardBounds, bubbleRect)
                // F4: no arrow for an earlier position until the takeback has held for 3 s.
                val holdUntil = if (lookBackTail.isNotEmpty()) System.currentTimeMillis() + LOOKBACK_CONFIRM_MS else 0L
                evaluateCurrentTurnAsync(restored, moveList.toList(), activeConfig, strips, arrowNotBeforeMs = holdUntil)
            }
            return
        }

        // 5. Simultaneous two-move interval
        val twoMoves = repeated ?: vision.inferNextBoardForTwoMoves(prev.board, detected, userIsWhite, prev.sideToMoveIsWhite)
            ?.takeUnless { heldOnTheWay(it.first, it.second, detected) }
        if (twoMoves != null) {
            if (repeated != null) UciLogger.log("POSITION_REPEATED first at ply ${moveList.size - (history.size - 1 - undoIdx)}")
            else if (vision.lastPairWasRecapture) UciLogger.log("MOVE_PAIR_RECAPTURE ${twoMoves.first.uci} ${twoMoves.second.uci} (plies=${moveList.size + 2})")
            unrecognizedTransitionCount = 0
            val (firstMove, secondMove, finalBoard) = twoMoves
            val actualFirstWhite = firstMove.piece.isUpperCase()
            if (actualFirstWhite == userIsWhite && myTurnStartedAtMs > 0L) {
                lastMyClockElapsedMs = (System.currentTimeMillis() - myTurnStartedAtMs).coerceAtLeast(0L)
                myTurnStartedAtMs = 0L
            }
            evaluationGeneration.incrementAndGet()
            engine.requestStop()
            clockGapTainted = true
            val midBoard = ChessBoardState.applyMove(prev.board, firstMove)
            val midSnap = advanceSnapshot(prev, firstMove, nextSideIsWhite = !actualFirstWhite, actualBoard = midBoard)
            val finalSnap = advanceSnapshot(midSnap, secondMove, nextSideIsWhite = actualFirstWhite, actualBoard = finalBoard)
            recordMoveAndSnapshot(firstMove.uci, midSnap)
            recordMoveAndSnapshot(secondMove.uci, finalSnap)
            playedNewMove()
            UciLogger.log("MOVE_PAIR ${firstMove.uci} ${secondMove.uci} (plies=${moveList.size})")
            OverlayService.instance?.clearReview()

            if (!checkAndHandleTerminal(finalSnap)) {
                triggerScreenResultScan(frame, bubbleRect, arrowMask, "after_move_pair")
                if (finalSnap.sideToMoveIsWhite == userIsWhite) {
                    val strips = clockReader.captureStrips(frame, boardBounds, bubbleRect)
                    evaluateCurrentTurnAsync(finalSnap, moveList.toList(), activeConfig, strips)
                } else {
                    lastGameStatus = "Waiting for opponent (ply ${moveList.size})"
                    emitStatus()
                }
            }
            return
        }

        // F26: the opponent moved while an earlier position was on the screen, and the page jumped to the live game with that
        // move on it. Put the kept moves back and look at the same picture from there.
        if (lookBackTail.isNotEmpty()) {
            val live = lookBackTail.last().second
            val next = vision.inferNextBoardForSingleMove(live.board, detected, userIsWhite, moverIsWhite = live.sideToMoveIsWhite, enPassantTarget = live.enPassantTarget)
            // LR4: on a page that stands still, his own move just before the look back may not have been seen twice yet.
            if (next != null && ChessBoardState.detectMove(live.board, next, moverIsWhite = live.sideToMoveIsWhite) != null ||
                next == null && vision.inferNextBoardForTwoMoves(live.board, detected, userIsWhite, live.sideToMoveIsWhite) != null
            ) {
                UciLogger.log("LOOKBACK_FORWARD restored=${lookBackTail.size} plies=${moveList.size + lookBackTail.size} (live game moved on)")
                clockGapTainted = true
                evaluationGeneration.incrementAndGet()
                engine.requestStop()
                unrecognizedTransitionCount = 0
                val back = lookBackTail.toList()
                lookBackTail.clear()
                for ((uci, snap) in back) recordMoveAndSnapshot(uci, snap)
                OverlayService.instance?.clearReview()
                pendingBoardSignature = sig // two looks already agree on this board
                return processBoard(frame, detected, bubbleRect, arrowMask)
            }
        }

        // A piece held still over one square and dropped on another counts as a move too early. When the picture fits a
        // different move of the same side from the position before (or that and the reply), that one takes its place. In a
        // local game the other side's piece is dragged on this screen too; then the search on the wrong position ends first.
        // FB-6: also while moves are kept from a look back, but only on his turn and once nothing else has explained the
        // screen for over a second: a piece caught halfway on its way back would pass for another move, and the kept ones
        // would be gone.
        if (moveList.isNotEmpty() && history.size >= 2 &&
            (lookBackTail.isEmpty() || prev.sideToMoveIsWhite == userIsWhite && unrecognizedTransitionCount >= 3)
        ) {
            val before = history[history.size - 2]
            val mover = !prev.sideToMoveIsWhite
            val other = vision.inferNextBoardForSingleMove(before.board, detected, userIsWhite, moverIsWhite = mover, enPassantTarget = before.enPassantTarget)
                ?.let { ChessBoardState.detectMove(before.board, it, moverIsWhite = mover) }
            if (other != null || vision.inferNextBoardForTwoMoves(before.board, detected, userIsWhite, before.sideToMoveIsWhite) != null) {
                UciLogger.log("MOVE_CORRECTED ${moveList.last()} was only held there (plies=${moveList.size - 1})")
                lookBackTail.clear()
                if (mover != userIsWhite) {
                    clockGapTainted = true
                    evaluationGeneration.incrementAndGet()
                    engine.requestStop()
                    OverlayService.instance?.clearReview()
                }
                history.removeLast()
                moveList.removeAt(moveList.lastIndex)
                currentSnapshot = before
                if (gameEndedOnBoard && !staysOver(before)) {
                    // The held piece gave mate, stalemate or too few pieces there: the game never ended. As after a takeback (G9).
                    gameOver = false
                    gameEndedOnBoard = false
                    if (resultLoggedForCurrentGame) {
                        resultLoggedForCurrentGame = false
                        resultReopened = true
                        UciLogger.log("RESULT_REOPENED plies=${moveList.size}")
                    }
                }
                unrecognizedTransitionCount = 0
                pendingBoardSignature = sig // two looks already agree on this board
                return processBoard(frame, detected, bubbleRect, arrowMask)
            }
        }

        if (moveList.isEmpty()) emptyGameInterrupted = true

        // 6. Unrecognized transition or reset: tolerate brief popups/animations/drags before wiping game
        unrecognizedTransitionCount++
        if (unrecognizedTransitionCount < MAX_UNRECOGNIZED_SCANS) {
            if (unrecognizedTransitionCount == 1) {
                val sampleDiffs = vision.countColorDiffs(prev.board, detected, userIsWhite)
                UciLogger.log("TRANSIENT_DIFF count=$unrecognizedTransitionCount/$MAX_UNRECOGNIZED_SCANS diffs=$sampleDiffs (holding)")
            }
            return
        }
        unrecognizedTransitionCount = 0
        val diffSq = mutableListOf<String>()
        for (file in 'a'..'h') {
            for (rank in '1'..'8') {
                val sq = "$file$rank"
                val fIdx = file - 'a'
                val rIdx = rank - '1'
                val col = if (userIsWhite) fIdx else 7 - fIdx
                val row = if (userIsWhite) 7 - rIdx else rIdx
                val obs = detected.squareColors[row][col]
                val exp = when {
                    prev.board[sq] == null -> SquareColor.EMPTY
                    prev.board[sq]!!.isUpperCase() -> SquareColor.WHITE
                    else -> SquareColor.BLACK
                }
                if (obs != SquareColor.OCCLUDED && obs != exp) {
                    diffSq.add("$sq:$exp->$obs")
                }
            }
        }
        val diffs = diffSq.size
        if (diffs > 4) {
            markNeedsNewGame("Board changed by $diffs squares (lost move order) ${diffSq.take(12)}")
        } else {
            markNeedsNewGame("Ambiguous board transition (lost move order) ${diffSq.take(12)}")
        }
    }

    /**
     * A piece held still over a square on its way, and the reply on the board as soon as it is dropped: the reply and "the
     * rest of the way" look like a pair of moves. The same picture comes from a reply and a quick second move of that piece.
     * The page tells them apart, because it marks the last move: the reply here, the piece that went on there. MOVE_CORRECTED
     * then takes the held move back. On a page that marks nothing the pair stands.
     */
    private fun heldOnTheWay(reply: MoveResult, rest: MoveResult, detected: DetectedBoard): Boolean {
        if (lookBackTail.isNotEmpty() || history.size < 2 || moveList.lastOrNull()?.substring(2, 4) != rest.from) return false
        val before = history[history.size - 2]
        return vision.marksRather(reply.from, rest.from, detected, userIsWhite) &&
            vision.inferNextBoardForTwoMoves(before.board, detected, userIsWhite, before.sideToMoveIsWhite) != null
    }

    /** Everything that starts over with a new game. The result is the engine's "new game", to wait for before the first move. */
    private fun beginGame(detected: DetectedBoard, white: Boolean): Job? {
        val startBoard = buildStartingBoard()
        userIsWhite = white
        vision.calibrateFromStartingPosition(detected, userIsWhite)
        pendingSavedGame = null
        pendingSavedSnapshot = null

        // Level and Mode apply only between games (locked for this game)
        activeConfig = PreferencesManager.getPendingConfig(context)
        pendingConfig = activeConfig
        resultLoggedForCurrentGame = false
        lastLogEntryId = null
        pendingResult = null
        falseResults.clear()
        pageTexts.clear()
        resultReopened = false
        gameOverByText = false
        lastResultKey = null
        needsNewGame = false
        gameOver = false
        gameEndedOnBoard = false
        gameResigned = false

        if (sessionNewGameCount > 0 && mostPlies < 2) engine.tell(AppContract.NO_RESULT) // no move by both sides: no game
        mostPlies = 0
        resetClockState()
        unrecognizedTransitionCount = 0
        forgetStartposLooks()
        val newGameJob = resetGameState(startBoard, sideToMoveIsWhite = true, newEngineGame = true)
        lastNewGameJob = newGameJob
        sessionNewGameCount++
        newGameSinceStash = lastLostGame != null
        UciLogger.log("NEW_GAME count=$sessionNewGameCount calibrated userIsWhite=$userIsWhite config=${activeConfig.displayLabel()} mode=${activeConfig.mode}")
        return newGameJob
    }

    /**
     * T3's S4: a game with no move yet looks like the next one of the same colour. Its clocks tell them apart: full again at
     * another starting time, or full again after they had run.
     */
    private suspend fun startOverWithOtherClocks(frame: ScreenFrame, detected: DetectedBoard, bubbleRect: Rect?): Boolean {
        if (!emptyGameInterrupted) return false
        emptyGameInterrupted = false
        val init = clockInitialMs ?: return false
        if (moveList.isNotEmpty() || gameOver) return false
        val clk = clockReader.readStrips(clockReader.captureStrips(frame, boardBounds, bubbleRect))
        if (!clk.bothFound || kotlin.math.abs(clk.myClockMs!! - clk.oppClockMs!!) > 1_000L || !isStandardStartingClockMs(clk.myClockMs)) return false
        val otherTime = kotlin.math.abs(clk.myClockMs - init) >= 5_000L
        val hadRun = listOfNotNull(seenClocks?.first ?: myLastClockMs, seenClocks?.second ?: oppLastClockMs).any { it < init - 3_000L }
        if (!otherTime && !hadRun) return false

        UciLogger.log("NEW_GAME_OTHER_START my=${clk.myClockMs} opp=${clk.oppClockMs} init=$init")
        evaluationGeneration.incrementAndGet()
        engine.requestStop()
        val job = beginGame(detected, userIsWhite)
        lastGameStatus = if (userIsWhite) "New game (White) - thinking..." else "New game (Black) - waiting"
        OverlayService.instance?.clearReview()
        emitStatus()
        if (userIsWhite) {
            val strips = clockReader.captureStrips(frame, boardBounds, bubbleRect)
            evaluateCurrentTurnAsync(currentSnapshot!!, moveList.toList(), activeConfig, strips, waitForNewGameJob = job)
        }
        return true
    }

    /** A new game found [plies] after its start: the moves so far and the positions they lead to. */
    private class Opening(val userIsWhite: Boolean, val plies: List<Pair<MoveResult, Map<String, Char>>>)

    /** The start position plus one or two plies, seen from either side. Every square has to be readable. */
    private fun findOpening(detected: DetectedBoard): Opening? {
        if (detected.squareColors.any { row -> row.any { it == SquareColor.OCCLUDED } }) return null
        val start = buildStartingBoard()
        for (white in listOf(true, false)) {
            val one = vision.inferNextBoardForSingleMove(start, detected, white, moverIsWhite = true)
            if (one != null && vision.matchesObservedColors(one, detected, white)) {
                val move = ChessBoardState.detectMove(start, one, moverIsWhite = true) ?: continue
                return Opening(white, listOf(move to one))
            }
            val two = vision.inferNextBoardForTwoMoves(start, detected, white, firstMoverIsWhite = true) ?: continue
            if (vision.matchesObservedColors(two.third, detected, white)) {
                return Opening(white, listOf(two.first to ChessBoardState.applyMove(start, two.first), two.second to two.third))
            }
        }
        return null
    }

    /**
     * R3: whether the clocks can be those of a game a move or two old: one still about at a usual starting time, none far
     * from it. Without clocks on the screen there is nothing against it.
     */
    private fun clocksFitAnOpening(clk: ClockReading): Boolean {
        val read = listOfNotNull(clk.myClockMs, clk.oppClockMs)
        return read.isEmpty() || STANDARD_STARTING_SECS.any { secs ->
            val start = secs * 1000L
            read.any { kotlin.math.abs(it - start) <= 3_000L } && read.all { it > 0L && it >= start - 60_000L && it <= start + 30_000L }
        }
    }

    private fun keptGuard(g: SavedGameState, snap: BoardSnapshot): StartposGuard =
        StartposGuard("kept", g.userIsWhite, snap.sideToMoveIsWhite, g.clockInitialMs, g.clockIncMs, g.myLastClockMs, g.oppLastClockMs, null)

    /**
     * R3: the overlay started a moment late, or the first move came at once (as Black). Call only for a picture seen twice,
     * with no unfinished game being followed. [unfinished] is one that was lost and could still come back: the clocks then
     * have to say that this is another one.
     */
    private suspend fun startFromOpening(
        frame: ScreenFrame,
        detected: DetectedBoard,
        bubbleRect: Rect?,
        unfinished: StartposGuard?,
        clocksNeeded: Boolean
    ): Boolean {
        val opening = findOpening(detected) ?: return false
        val clk = clockReader.readStrips(clockReader.captureStrips(frame, boardBounds, bubbleRect))
        if (!clocksFitAnOpening(clk) || (clocksNeeded && (!clk.bothFound || clocksOfTheFinishedGame(clk)))) return false
        if (unfinished != null && !barelyBegun(unfinished) &&
            (!clk.bothFound || !clocksOfAnotherGame(clk.myClockMs!!, clk.oppClockMs!!, unfinished, opening.userIsWhite))
        ) return false

        evaluationGeneration.incrementAndGet()
        engine.requestStop()
        val job = beginGame(detected, opening.userIsWhite)
        for ((move, board) in opening.plies) {
            val before = currentSnapshot!!
            recordMoveAndSnapshot(move.uci, advanceSnapshot(before, move, !before.sideToMoveIsWhite, board))
        }
        UciLogger.log("NEW_GAME_FROM_OPENING plies=${moveList.size} userIsWhite=$userIsWhite")
        val snap = currentSnapshot!!
        lastGameStatus = if (snap.sideToMoveIsWhite == userIsWhite) "New game - thinking..." else "New game - waiting"
        OverlayService.instance?.hideResultBanner()
        OverlayService.instance?.clearReview()
        emitStatus()
        if (snap.sideToMoveIsWhite == userIsWhite) {
            val strips = clockReader.captureStrips(frame, boardBounds, bubbleRect)
            evaluateCurrentTurnAsync(snap, moveList.toList(), activeConfig, strips, waitForNewGameJob = job)
        }
        return true
    }

    /** C2 and C3. Goes back to 1.3.0's copy for a picture with see-through pixels, which a bitmap would change. */
    private fun readInPlace(
        image: android.media.Image,
        direct: DirectFrame,
        bubbleRect: Rect?,
        arrowMask: OverlayArrowMask?
    ): Pair<ScreenFrame, DetectedBoard?> {
        val detected = vision.detectBoard(direct, bubbleRect, arrowMask)
        if (!direct.sawTransparent) return Pair(direct, detected)
        val bitmap = imageToBitmap(image) ?: return Pair(direct, detected)
        return Pair(BitmapFrame(bitmap) { vision.framePixels }, vision.detectBoard(bitmap, bubbleRect, arrowMask))
    }

    private fun tryResumeSavedGame(
        saved: SavedGameState,
        savedSnap: BoardSnapshot,
        detected: DetectedBoard
    ): Boolean {
        val exactMatch = vision.matchesObservedColors(savedSnap.board, detected, saved.userIsWhite)
        var resumedMoves = saved.moves.toMutableList()
        var resumeReason = "exact match"

        if (!exactMatch) {
            val mismatches = mutableListOf<String>()
            for (file in 'a'..'h') {
                for (rank in '1'..'8') {
                    val sq = "$file$rank"
                    val fIdx = file - 'a'
                    val rIdx = rank - '1'
                    val col = if (saved.userIsWhite) fIdx else 7 - fIdx
                    val row = if (saved.userIsWhite) 7 - rIdx else rIdx
                    val obs = detected.squareColors[row][col]
                    val exp = when {
                        savedSnap.board[sq] == null -> SquareColor.EMPTY
                        savedSnap.board[sq]!!.isUpperCase() -> SquareColor.WHITE
                        else -> SquareColor.BLACK
                    }
                    if (obs != SquareColor.OCCLUDED && obs != exp) {
                        mismatches.add("$sq:$exp!=$obs")
                    }
                }
            }
            UciLogger.log("RESUME_MISMATCH bounds=${detected.bounds} diffs=${mismatches.size} ${mismatches.take(12)}")
            val nextBoard = vision.inferNextBoardForSingleMove(
                savedSnap.board,
                detected,
                saved.userIsWhite,
                moverIsWhite = savedSnap.sideToMoveIsWhite,
                enPassantTarget = savedSnap.enPassantTarget
            )
            if (nextBoard != null) {
                val move = ChessBoardState.detectMove(savedSnap.board, nextBoard, savedSnap.sideToMoveIsWhite) ?: return false
                resumedMoves.add(move.uci)
                resumeReason = "continued by ${move.uci}"
            } else {
                // While the phone was locked and the overlay gone, both sides may have moved.
                if (saved !== kept?.game && savedSnap !== kept?.lookBack?.lastOrNull()?.second) return false // LR3: or from the live game he had looked back from
                val (first, second, _) = vision.inferNextBoardForTwoMoves(savedSnap.board, detected, saved.userIsWhite, savedSnap.sideToMoveIsWhite) ?: return false
                resumedMoves.add(first.uci)
                resumedMoves.add(second.uci)
                resumeReason = "continued by ${first.uci} ${second.uci}"
            }
        }

        val rebuiltHistory = ArrayDeque<BoardSnapshot>()
        val startBoard = buildStartingBoard()
        var cur = BoardSnapshot(startBoard, true, CastlingRights.fromBoard(startBoard), null, 1)
        rebuiltHistory.addLast(cur)
        for (uci in resumedMoves) {
            val from = uci.substring(0, 2)
            val to = uci.substring(2, 4)
            val piece = cur.board[from] ?: return false
            val move = MoveResult(from, to, uci, piece)
            val nextBoard = ChessBoardState.applyMove(cur.board, move)
            cur = advanceSnapshot(cur, move, !cur.sideToMoveIsWhite, nextBoard)
            rebuiltHistory.addLast(cur)
        }

        userIsWhite = saved.userIsWhite
        activeConfig = saved.activeConfig
        pendingConfig = PreferencesManager.getPendingConfig(context)
        resultLoggedForCurrentGame = saved.resultLogged
        hasClock = saved.hasClock
        clockInitialMs = saved.clockInitialMs
        clockIncMs = saved.clockIncMs
        incrementGainedMs = 0L
        incrementTurns = 0
        myLastClockMs = saved.myLastClockMs
        oppLastClockMs = saved.oppLastClockMs
        needsNewGame = false
        // A game whose end was seen is still over; a move played on takes that back (playedNewMove).
        gameOver = saved.over
        gameOverByText = saved.over
        if (saved.resultLogged && !saved.over) { // taken back or resigned: it may go on, and its real end takes the place of the one noted
            resultLoggedForCurrentGame = false
            resultReopened = true
        }
        gameEndedOnBoard = false
        gameResigned = false

        moveList.clear()
        moveList.addAll(resumedMoves)
        lookBackTail.clear()
        history.clear()
        history.addAll(rebuiltHistory)
        currentSnapshot = cur
        pendingSavedGame = null
        pendingSavedSnapshot = null

        if (!exactMatch) playedNewMove() // the move played on is there already

        gameActiveAtMs = System.currentTimeMillis()
        mostPlies = maxOf(mostPlies, moveList.size)
        // Per spec: NEVER send ucinewgame when resuming the same game after a crash!
        UciLogger.log("RESUMED_GAME reason=[$resumeReason] plies=${moveList.size} config=${activeConfig.displayLabel()} mode=${activeConfig.mode} [no ucinewgame]")
        lastGameStatus = if (gameOver) "Game over" else "Resumed game (${moveList.size} plies)"
        emitStatus()
        return true
    }

    private fun markNeedsNewGame(reason: String) {
        UciLogger.log("NEEDS_NEW_GAME reason=[$reason]")
        // Losing a game it was following is a failure; a game it never saw the start of is not.
        if (moveList.size >= 2 && !gameOver && !gameResigned) onFault?.invoke("GAME_LOST why=${if (reason.startsWith("Engine")) "engine_gave_no_move" else "board_changed_too_much"} plies=${moveList.size}")
        // Keep the last verified in-memory game snapshot if we tracked from move 1 and it isn't finished,
        // so closing a popup or finishing a slow drag recovers cleanly without guessing history or sending ucinewgame.
        if (currentSnapshot != null && moveList.isNotEmpty() && !gameOver && !gameResigned) {
            lastLostGame = buildSavedState()
            lastLostSnapshot = currentSnapshot
            newGameSinceStash = false
            UciLogger.log("STASHED_FOR_RECOVERY plies=${moveList.size}")
        }
        evaluationGeneration.incrementAndGet()
        engine.requestStop()
        currentSnapshot = null
        history.clear()
        moveList.clear()
        lookBackTail.clear()
        pendingSavedGame = null
        pendingSavedSnapshot = null
        unrecognizedTransitionCount = 0
        resetClockState()
        needsNewGame = true
        gameOver = false
        gameEndedOnBoard = false
        gameResigned = false
        lastGameStatus = "Needs a new game"
        OverlayService.instance?.clearReview()
        OverlayService.instance?.showStatusMessage("Needs a new game", StatusTone.WARNING)
        emitStatus()
    }

    private fun onNoBoardDetected() {
        if (boardUnseenSinceMs == 0L) boardUnseenSinceMs = System.currentTimeMillis()
        emptyGameInterrupted = moveList.isEmpty()
        unknownBoardSinceMs = 0L
        pendingBoardSignature = null
        // NY-1: the next game's first move may come while the board is away.
        if (startposWaitsSecondLook || midGameStartposFirstSeenMs != 0L) startposGone = true
        midGameStartposFirstSeenMs = 0L
        midGameStartposLogged = false
        forgetStartposLooks()
        consecutiveNoBoardScans++
        if (consecutiveNoBoardScans == BOARD_NOT_FOUND_SCANS && !boardNotFound) {
            boardNotFound = true
            emitStatus()
        }
        if (consecutiveNoBoardScans < 2) return

        if (hasActiveBoard) {
            Log.i(TAG, "Chess board no longer visible; hiding overlay")
            hasActiveBoard = false
            OverlayService.instance?.setBoardVisible(false)
        }

        // Only reset templates when no active game is tracked (fixes M3: shade/menu mid-game kept snapshot but wiped templates)
        if (consecutiveNoBoardScans == 15 && currentSnapshot == null && pendingSavedGame == null) {
            vision.resetCalibration()
        }

        if (consecutiveNoBoardScans >= 150 && currentSnapshot != null) {
            UciLogger.log("AWAY_FROM_BOARD stashing ${moveList.size} plies as resumable")
            evaluationGeneration.incrementAndGet()
            engine.requestStop()
            if (moveList.isNotEmpty()) {
                val saved = buildSavedState()
                pendingSavedGame = saved
                pendingSavedSnapshot = currentSnapshot
            }
            currentSnapshot = null
            history.clear()
            OverlayService.instance?.clearReview()
        }
    }

    /**
     * F6: what waits on the next picture, if anything does. Android sends a picture only when the screen changes, so on a
     * still screen the second matching look never came. On the user's own turn only once the picture has stood still for
     * [OWN_TURN_STILL_MS]: without a clock, his move and a recapture would otherwise never be seen. A piece held still over a
     * square may count as played then, as with a running clock; MOVE_CORRECTED puts that right when it lands elsewhere.
     */
    private fun stillScreenWait(): String? {
        val snap = currentSnapshot
        return when {
            pendingBoardSignature != null && (snap == null || snap.sideToMoveIsWhite != userIsWhite) -> "first_match"
            pendingBoardSignature != null && System.currentTimeMillis() - lastPictureAtMs >= OWN_TURN_STILL_MS -> "first_match_own_turn"
            startposWaitsSecondLook -> "startpos"
            midGameStartposFirstSeenMs != 0L -> "startpos_hold"
            startposClocksSince != 0L -> "startpos_clocks"
            arrowWaitsForSteadyBoard -> "arrow_place"
            unknownBoardSinceMs != 0L && !needsNewGame && snap == null -> "unknown_board"
            savedResumeMismatchCount > 0 && pendingSavedGame != null && snap == null && consecutiveNoBoardScans == 0 -> "saved_game" // ends at the fifth look
            else -> null
        }
    }

    /**
     * F6 with C2+C3 on: the picture is read where it was captured and only copied when something waits on it, but a
     * result is first seen by the text read after the tick, so that tick kept no picture. Keep the copy the text was
     * read from, so the second look can still happen on a still screen.
     */
    private fun keepForStillRecheck(copy: Bitmap?) {
        if (copy == null || !switches.readCaptureInPlace || pendingResult == null || imageReader == null) return
        if (lastPicture == null) lastPicture = copy
    }

    /**
     * F20: a result often comes with the last change on the screen. If that was less than 3 s after the last text scan,
     * nothing read it, and Android sends no other picture of a still screen. So read the kept picture when the 3 s are over
     * (or 1 s after a first look at a result, F8). Only its text and clocks are read, not the board: a piece held still
     * mid-drag can't count as played.
     */
    private fun scanStillPictureIfDue() {
        val why = if (pendingResult != null) "result" else if (pictureWaitsForScan) "result_due" else return
        if (why == "result" && lastPicture != null) logStillRecheck(why)
        if (!pictureShowsGame || resultScanInFlight || !resultStillOpen || !hasActiveBoard || moveList.isEmpty()) return
        val nowMs = System.currentTimeMillis()
        if (nowMs - lastResultScanAtMs < RESULT_SCAN_INTERVAL_MS) return
        // A second look needs a picture newer than the first one, or a screen that has really stopped: on the first look's own
        // picture a running clock would seem to stand still.
        val newerThanFirstLook = pendingResult?.let { lastPictureAtMs > it.atMs } == true
        if (nowMs - lastPictureAtMs < STILL_AFTER_MS && !newerThanFirstLook) return
        val pic = lastPicture?.takeIf { !it.isRecycled } ?: return
        logStillRecheck(why)
        val frame = BitmapFrame(pic) { if (switches.readCaptureInPlace) null else vision.framePixels }
        triggerScreenResultScan(frame, OverlayService.instance?.getBubbleScreenRect(), OverlayService.instance?.getArrowMask(), "periodic_3s")
    }

    private fun logStillRecheck(why: String) {
        if (stillRecheckLogged == why) return
        stillRecheckLogged = why
        UciLogger.log("STILL_SCREEN_RECHECK why=$why plies=${moveList.size}")
    }

    /** With C2+C3 on: a copy of this tick's picture for a later look. One plain copy, cheaper than [imageToBitmap]. */
    private fun keepPicture(image: android.media.Image, direct: DirectFrame): Bitmap? {
        if (direct.sawTransparent) return imageToBitmap(image)
        val bmp = reusableBitmap?.takeIf { !it.isRecycled && it.width == screenWidth && it.height == screenHeight }
            ?: Bitmap.createBitmap(screenWidth, screenHeight, Bitmap.Config.ARGB_8888).also { reusableBitmap = it }
        direct.copyInto(bmp)
        return bmp
    }

    private fun stillPictureToRecheck(): Bitmap? {
        val pic = lastPicture?.takeIf { !it.isRecycled } ?: return null
        logStillRecheck(stillScreenWait() ?: return null)
        return pic
    }

    private fun sameRect(a: Rect?, b: Rect): Boolean =
        a != null && a.left == b.left && a.top == b.top && a.right == b.right && a.bottom == b.bottom

    /** F1: more than 4 px on any side counts as the board having moved (finding the board can wobble by a pixel or two). */
    private fun boardMovedFrom(drawnFor: Rect, now: Rect): Boolean =
        kotlin.math.abs(drawnFor.left - now.left) > 4 || kotlin.math.abs(drawnFor.top - now.top) > 4 ||
            kotlin.math.abs(drawnFor.right - now.right) > 4 || kotlin.math.abs(drawnFor.bottom - now.bottom) > 4

    private fun colorSignature(detected: DetectedBoard): String {
        val sb = StringBuilder(64)
        for (r in 0..7) {
            for (c in 0..7) {
                sb.append(
                    when (detected.squareColors[r][c]) {
                        SquareColor.EMPTY -> '.'
                        SquareColor.WHITE -> 'W'
                        SquareColor.BLACK -> 'B'
                        SquareColor.OCCLUDED -> '?'
                    }
                )
            }
        }
        return sb.toString()
    }

    private fun imageToBitmap(image: android.media.Image): Bitmap? {
        val plane = image.planes.firstOrNull() ?: return null
        val buffer = plane.buffer
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        val rowPadding = rowStride - pixelStride * screenWidth

        if (rowPadding <= 0) {
            val bmp = reusableBitmap?.takeIf { !it.isRecycled && it.width == screenWidth && it.height == screenHeight }
                ?: Bitmap.createBitmap(screenWidth, screenHeight, Bitmap.Config.ARGB_8888).also { reusableBitmap = it }
            buffer.rewind()
            bmp.copyPixelsFromBuffer(buffer)
            return bmp
        }

        val paddedWidth = screenWidth + rowPadding / pixelStride
        val padded = reusablePaddedBitmap?.takeIf { !it.isRecycled && it.width == paddedWidth && it.height == screenHeight }
            ?: Bitmap.createBitmap(paddedWidth, screenHeight, Bitmap.Config.ARGB_8888).also { reusablePaddedBitmap = it }
        buffer.rewind()
        padded.copyPixelsFromBuffer(buffer)

        val dst = reusableBitmap?.takeIf { !it.isRecycled && it.width == screenWidth && it.height == screenHeight }
            ?: Bitmap.createBitmap(screenWidth, screenHeight, Bitmap.Config.ARGB_8888).also { reusableBitmap = it }
        val needed = screenWidth * screenHeight
        var rowBuf = reusableRowCopy
        if (rowBuf == null || rowBuf.size != needed) {
            rowBuf = IntArray(needed)
            reusableRowCopy = rowBuf
        }
        padded.getPixels(rowBuf, 0, screenWidth, 0, 0, screenWidth, screenHeight)
        dst.setPixels(rowBuf, 0, screenWidth, 0, 0, screenWidth, screenHeight)
        return dst
    }

    private fun buildStartingBoard(): Map<String, Char> {
        val backWhite = charArrayOf('R', 'N', 'B', 'Q', 'K', 'B', 'N', 'R')
        val backBlack = charArrayOf('r', 'n', 'b', 'q', 'k', 'b', 'n', 'r')
        val board = HashMap<String, Char>(32)
        for (i in 0..7) {
            val file = 'a' + i
            board["${file}1"] = backWhite[i]
            board["${file}2"] = 'P'
            board["${file}7"] = 'p'
            board["${file}8"] = backBlack[i]
        }
        return board
    }

    private fun isStandardStartingClockMs(ms: Long): Boolean {
        return STANDARD_STARTING_SECS.any { s -> kotlin.math.abs(ms - s * 1000L) <= 1_500L }
    }

    /** F2: the clocks of the game that a start position would replace, when it is not the game being tracked now. */
    private data class StartposGuard(
        val why: String,
        val userIsWhite: Boolean,
        val moverIsWhite: Boolean,
        val initMs: Long?,
        val incMs: Long,
        val myLastMs: Long?,
        val oppLastMs: Long?,
        val myLastElapsedMs: Long?
    )

    /**
     * The finished game's own clocks, standing still: he only steps through it. A new game has its clocks at the start, so
     * clocks that could be at a start say nothing.
     */
    private fun clocksOfTheFinishedGame(clk: ClockReading): Boolean {
        val (myLast, oppLast) = seenClocks ?: return false
        val my = clk.myClockMs ?: return false
        val opp = clk.oppClockMs ?: return false
        if (kotlin.math.abs(my - myLast) > 1_000L || kotlin.math.abs(opp - oppLast) > 1_000L) return false
        val init = clockInitialMs
        val barelyBegun = init != null && minOf(myLast, oppLast) >= init - 3_000L
        return !barelyBegun && !(kotlin.math.abs(my - opp) <= 1_000L && isStandardStartingClockMs(my))
    }

    /** F24: both clocks were last read within 3 s of the start. */
    private fun barelyBegun(g: StartposGuard): Boolean =
        g.initMs != null && g.myLastMs != null && g.oppLastMs != null && g.myLastMs >= g.initMs - 3_000L && g.oppLastMs >= g.initMs - 3_000L

    /**
     * F24: the guard for a game that isn't tracked now must not swallow a real new game whose first clock already runs. The
     * clocks can't be the kept game's when one stands well above its last reading, or when the side that moves second still
     * has all of another starting time and White has used less than a minute.
     */
    private fun clocksOfAnotherGame(my: Long, opp: Long, g: StartposGuard, startWhite: Boolean): Boolean {
        val margin = maxOf(3_000L, g.incMs + 1_000L) + 2_000L
        fun above(now: Long, last: Long?) = last != null && now > last + margin
        val asKept = above(my, g.myLastMs) || above(opp, g.oppLastMs)
        val swapped = above(my, g.oppLastMs) || above(opp, g.myLastMs) // the kept game, shown from the other side
        if (asKept && (g.userIsWhite == startWhite || swapped)) return true
        // Neither clock above its last reading, and neither far below it: that may be the kept game going on.
        fun goesOn(now: Long, last: Long?) = last != null && now <= last + g.incMs + 1_000L && now >= last - 90_000L
        if ((goesOn(my, g.myLastMs) && goesOn(opp, g.oppLastMs)) || (goesOn(my, g.oppLastMs) && goesOn(opp, g.myLastMs))) return false
        val white = if (startWhite) my else opp
        val black = if (startWhite) opp else my
        return isStandardStartingClockMs(black) && white >= black - 60_000L && white <= black + 1_000L &&
            (g.initMs == null || kotlin.math.abs(black - g.initMs) >= 5_000L)
    }

    private fun forgetStartposLooks() {
        startposWaitsSecondLook = false
        startposLookedTwice = false
        startposGuardLogged = false
        startposClocksSince = 0L
        startposClocksSeen = null
    }

    /**
     * F5: after a game of a move or two, both clocks are still within 3 s of the start, so a clock reset can't show. A start
     * position that stays for 3 s with both clocks within 1 s of the start and neither running is a new game.
     */
    private fun startposClocksHeld(clk: ClockReading, initMs: Long?): Boolean {
        val my = clk.myClockMs ?: return false
        val opp = clk.oppClockMs ?: return false
        val start = initMs ?: maxOf(my, opp)
        val nowMs = System.currentTimeMillis()
        if (kotlin.math.abs(my - start) > 1_000L || kotlin.math.abs(opp - start) > 1_000L) {
            startposClocksSince = 0L
            startposClocksSeen = null
            return false
        }
        val seen = startposClocksSeen
        if (seen == null || seen.first != my || seen.second != opp) {
            startposClocksSince = nowMs
            startposClocksSeen = my to opp
            return false
        }
        val heldMs = nowMs - startposClocksSince
        if (heldMs < STARTPOS_CLOCKS_HOLD_MS) return false
        UciLogger.log("NEW_GAME_STARTPOS_CLOCKS_HELD my=$my opp=$opp init=$initMs heldMs=$heldMs plies=${moveList.size}")
        return true
    }

    /** With no clocks to read, a start position counts as a new game only after it stays for 5 s. */
    private fun holdingStartposWithoutClock(): Boolean {
        val nowMs = System.currentTimeMillis()
        if (midGameStartposFirstSeenMs == 0L) {
            midGameStartposFirstSeenMs = nowMs
            midGameStartposLogged = false
        }
        val heldMs = nowMs - midGameStartposFirstSeenMs
        if (heldMs < STARTPOS_NO_CLOCK_HOLD_MS) {
            if (!midGameStartposLogged) {
                midGameStartposLogged = true
                UciLogger.log("STARTPOS_HOLDING_NO_CLOCK plies=${moveList.size} holdNeed=${STARTPOS_NO_CLOCK_HOLD_MS}ms")
            }
            return true
        }
        UciLogger.log("NEW_GAME_STARTPOS_HELD elapsed=${heldMs}ms plies=${moveList.size}")
        return false
    }

    private fun isClockResetForNewGame(reading: ClockReading, moverIsWhite: Boolean): Boolean =
        isClockResetForNewGame(reading, moverIsWhite, StartposGuard("tracked", userIsWhite, moverIsWhite, clockInitialMs, clockIncMs, myLastClockMs, oppLastClockMs, lastMyClockElapsedMs))

    private fun isClockResetForNewGame(reading: ClockReading, moverIsWhite: Boolean, g: StartposGuard): Boolean {
        if (!reading.bothFound) return false
        val myCurr = reading.myClockMs!!
        val oppCurr = reading.oppClockMs!!
        val initMs = g.initMs
        val myLastClockMs = g.myLastMs
        val oppLastClockMs = g.oppLastMs
        val clockIncMs = g.incMs
        val lastMyClockElapsedMs = g.myLastElapsedMs
        val userIsWhite = g.userIsWhite
        val resetDropThreshold = maxOf(3_000L, clockIncMs + 1_000L)
        if (initMs != null) {
            val myEstPrev = if (myLastClockMs != null && moverIsWhite != userIsWhite) {
                (myLastClockMs - (lastMyClockElapsedMs ?: 0L) + clockIncMs).coerceAtLeast(0L)
            } else myLastClockMs
            val myReset = myEstPrev != null && myEstPrev < initMs - resetDropThreshold && myCurr >= initMs - 1_000L
            val oppReset = oppLastClockMs != null && oppLastClockMs < initMs - resetDropThreshold && oppCurr >= initMs - 1_000L
            if ((myReset || oppReset) && myCurr >= initMs - 1_000L && oppCurr >= initMs - 1_000L) {
                return true
            }
            // LR1: with added seconds a clock can stand well above the start; in the next game it falls back to it. Not while he
            // steps back through the game: a page that shows the clocks of that moment has them at the start there too.
            val fellBack = lookBackTail.isEmpty() && listOfNotNull(myEstPrev, oppLastClockMs).any { it > initMs + resetDropThreshold }
            if (fellBack && kotlin.math.abs(myCurr - initMs) <= 1_000L && kotlin.math.abs(oppCurr - initMs) <= 1_000L) {
                return true
            }
            val bothEqualStandard = kotlin.math.abs(myCurr - oppCurr) <= 1_000L && isStandardStartingClockMs(myCurr)
            val bothChanged = myLastClockMs != null && oppLastClockMs != null &&
                kotlin.math.abs(myCurr - myLastClockMs) >= 2_000L &&
                kotlin.math.abs(oppCurr - oppLastClockMs) >= 2_000L
            if (bothEqualStandard && bothChanged && kotlin.math.abs(myCurr - initMs) >= 5_000L) {
                return true
            }
            return false
        }
        return kotlin.math.abs(myCurr - oppCurr) <= 1_000L && isStandardStartingClockMs(myCurr)
    }

    private fun resetClockState() {
        resultGate?.forgetClocks()
        hasClock = false
        clockInitialMs = null
        clockIncMs = 0L
        myLastClockMs = null
        oppLastClockMs = null
        myTurnStartedAtMs = 0L
        lastMyClockElapsedMs = null
        lastClockReadAtMs = 0L
        lastClockWasEstimate = false
        lastClockPlies = 0
        seenClocks = null
        clockGapTainted = false
        incrementSeenMs = 0L
        incrementGainedMs = 0L
        incrementTurns = 0
        lastClockSummary = "No clock read yet"
    }

    private fun resetGameState(squares: Map<String, Char>, sideToMoveIsWhite: Boolean, newEngineGame: Boolean): Job? {
        evaluationGeneration.incrementAndGet()
        pendingBoardSignature = null
        val snap = BoardSnapshot(
            board = HashMap(squares),
            sideToMoveIsWhite = sideToMoveIsWhite,
            castlingRights = CastlingRights.fromBoard(squares),
            enPassantTarget = null,
            fullmoveNumber = 1
        )
        currentSnapshot = snap
        history.clear()
        history.addLast(snap)
        moveList.clear()
        lookBackTail.clear()
        moveRejected = false
        return if (newEngineGame) {
            val cfg = activeConfig
            gameActiveAtMs = System.currentTimeMillis()
            trackerScope.launch {
                engine.newGame(cfg)
            }
        } else {
            null
        }
    }

    /**
     * NX-4: his move and a quick reply, seen in one look, can bring back an earlier position. Taken as a look back, Moodfish
     * never hears that the position was there before, and walks into the third repetition of a won game. It was played when
     * he made the arrow's move and one legal reply explains the rest, unless the page marks the move that led to the
     * earlier position: then he looks back at it. Without marks a look back may pass for play; the way back is found all the same.
     */
    private fun arrowPlayedAndAnswered(prev: BoardSnapshot, detected: DetectedBoard, earlierIdx: Int): Triple<MoveResult, MoveResult, Map<String, Char>>? {
        if (prev.sideToMoveIsWhite != userIsWhite || lookBackTail.isNotEmpty() || gameOver || gameResigned) return null
        val arrow = OverlayService.instance?.currentReview ?: return null
        if (arrow.resigned || arrow.moveUci.length != 4 || arrow.boardSnapshot != prev.board) return null
        val his = MoveResult(arrow.fromSquare, arrow.toSquare, arrow.moveUci, prev.board[arrow.fromSquare] ?: return null)
        val between = ChessBoardState.applyMove(prev.board, his)
        val after = vision.inferNextBoardForSingleMove(between, detected, userIsWhite, moverIsWhite = !userIsWhite) ?: return null
        if (after != history[earlierIdx].board) return null
        val reply = ChessBoardState.detectMove(between, after, moverIsWhite = !userIsWhite) ?: return null
        val replySquares = listOf(reply.from, reply.to)
        val ledThere = moveList.getOrNull(moveList.size - (history.size - 1 - earlierIdx) - 1)
        val itsSquares = if (ledThere == null) emptyList() else listOf(ledThere.substring(0, 2), ledThere.substring(2, 4))
        if ((itsSquares - replySquares.toSet()).any { old -> (replySquares - itsSquares.toSet()).any { vision.marksRather(old, it, detected, userIsWhite) } }) return null
        return Triple(his, reply, after)
    }

    private fun findHistoryMatchIndex(detected: DetectedBoard): Int {
        for (i in history.size - 2 downTo 0) {
            if (vision.matchesObservedColors(history[i].board, detected, userIsWhite)) {
                return i
            }
        }
        return -1
    }

    private fun advanceSnapshot(
        prev: BoardSnapshot,
        move: MoveResult,
        nextSideIsWhite: Boolean,
        actualBoard: Map<String, Char>
    ): BoardSnapshot {
        val nextCastling = prev.castlingRights.updateForMove(move.from, move.to)
        val nextEp = ChessBoardState.enPassantTargetAfter(move)
        val nextFullmove = if (move.piece.isLowerCase()) prev.fullmoveNumber + 1 else prev.fullmoveNumber
        return BoardSnapshot(
            board = HashMap(actualBoard),
            sideToMoveIsWhite = nextSideIsWhite,
            castlingRights = nextCastling,
            enPassantTarget = nextEp,
            fullmoveNumber = nextFullmove
        )
    }

    /** A move was played that is not one coming back from a look back. */
    private fun playedNewMove() {
        lookBackTail.clear()
        playGoesOnAfterResignation()
        pendingResult = null
        if (gameOver && gameOverByText && !gameEndedOnBoard) {
            // F8: a legal move after a result read from the screen: the game was not over.
            gameOver = false
            gameOverByText = false
            if (resultLoggedForCurrentGame) {
                resultLoggedForCurrentGame = false
                resultReopened = true
            }
            lastResultKey?.let { falseResults.add(it) }
            UciLogger.log("GAME_OVER_CLEARED plies=${moveList.size} result=$lastResultKey")
        }
    }

    /** F2: a move after Moodfish resigned means the game goes on, so it is guarded again like any unfinished game. */
    private fun playGoesOnAfterResignation() {
        if (!gameResigned) return
        gameResigned = false
        // R9: the loss by resignation is logged already; what the game really ends with takes its place.
        if (resultLoggedForCurrentGame) {
            resultLoggedForCurrentGame = false
            resultReopened = true
        }
        UciLogger.log("RESIGNATION_PLAYED_ON plies=${moveList.size}")
    }

    private fun recordMoveAndSnapshot(uci: String, snapshot: BoardSnapshot) {
        gameActiveAtMs = System.currentTimeMillis()
        moveRejected = false
        moveList.add(uci.lowercase())
        currentSnapshot = snapshot
        history.addLast(snapshot)
        while (history.size > MAX_HISTORY_SIZE) {
            history.removeFirst()
        }
        if (moveList.isNotEmpty() && lastLostGame != null) {
            lastLostGame = null
            lastLostSnapshot = null
        }
        mostPlies = maxOf(mostPlies, moveList.size)
    }

    private fun buildSavedState(): SavedGameState {
        return SavedGameState(
            moves = moveList.toList(),
            userIsWhite = userIsWhite,
            activeConfig = activeConfig,
            // A finished game that is only looked back at has had its result (G9 opened it again in case it is played on).
            resultLogged = resultLoggedForCurrentGame || (resultReopened && lookBackTail.isNotEmpty()),
            hasClock = hasClock,
            clockInitialMs = clockInitialMs,
            clockIncMs = clockIncMs,
            myLastClockMs = myLastClockMs,
            oppLastClockMs = oppLastClockMs,
            timestampMs = System.currentTimeMillis(),
            over = resultLoggedForCurrentGame && !gameResigned
        )
    }

    private fun evaluateCurrentTurnAsync(
        snapshot: BoardSnapshot,
        movesSoFar: List<String>,
        configForGame: EngineConfig,
        strips: ClockStrips?,
        waitForNewGameJob: Job? = lastNewGameJob,
        preReadClock: ClockReading? = null,
        arrowNotBeforeMs: Long = 0L
    ) {
        // Strictly never ask Moodfish for a move on the opponent's turn (fixes M1)
        if (snapshot.sideToMoveIsWhite != userIsWhite) {
            UciLogger.log("SKIP_EVAL not my turn (sideToMove=${if (snapshot.sideToMoveIsWhite) 'w' else 'b'}, userIsWhite=$userIsWhite)")
            strips?.topStrip?.recycle()
            strips?.botStrip?.recycle()
            return
        }
        val overlay = OverlayService.instance ?: run {
            strips?.topStrip?.recycle()
            strips?.botStrip?.recycle()
            return
        }
        if (!overlay.isAssistanceActive) {
            strips?.topStrip?.recycle()
            strips?.botStrip?.recycle()
            return
        }

        val gen = evaluationGeneration.incrementAndGet()
        moveRejected = false
        // F25: the clocks were already read in this turn (a look back, a resume). The time between two reads of one turn says
        // nothing about an increment, and a wrong one stays for the rest of the game.
        val readBefore = myTurnStartedAtMs > 0L
        myTurnStartedAtMs = System.currentTimeMillis()

        trackerScope.launch {
            // Ensure ucinewgame + readyok completes before the first go (fixes CHECK.md A8)
            waitForNewGameJob?.join()
            if (gen != evaluationGeneration.get()) {
                strips?.topStrip?.recycle()
                strips?.botStrip?.recycle()
                return@launch
            }

            val readFromMs = System.currentTimeMillis()
            val reading = preReadClock ?: if (strips != null) {
                clockReader.readStrips(strips).also { Events.add("CLOCKS_READ both=${it.bothFound}", System.currentTimeMillis() - readFromMs) }
            } else {
                ClockReading(null, null, "", "")
            }
            if (reading.capturedAtMs > 0L) resultGate?.onClocksRead(reading, ofCheckedFrame = false)
            if (gen != evaluationGeneration.get()) return@launch

            val clockArgs: ClockGoArgs?
            val timeoutMs: Long
            // Aligned with triggerScreenResultScan: allow ply-1 0:00 flag when both clocks are found and the other is > 0 (CHECK.md A9)
            val myZero = reading.myClockMs == 0L && reading.myRawText.contains("0:00")
            val oppZero = reading.oppClockMs == 0L && reading.oppRawText.contains("0:00")
            if (reading.bothFound && myZero && !oppZero && (reading.oppClockMs ?: 0L) > 0L) {
                UciLogger.log("CLOCK_ZERO_TIMEOUT side=MY(Moodfish) raw='${reading.myRawText}' opp='${reading.oppRawText}' trigger=turn_clock")
                gameOver = true
                gameOverByText = true
                lastGameStatus = "Opponent won: time out"
                logGameResult("Opponent won", "time out", "Opponent won: time out")
                lastResultKey = null
                emitStatus()
                return@launch
            }
            if (reading.bothFound && oppZero && !myZero && (reading.myClockMs ?: 0L) > 0L) {
                UciLogger.log("CLOCK_ZERO_TIMEOUT side=OPP raw='${reading.oppRawText}' my='${reading.myRawText}' trigger=turn_clock")
                gameOver = true
                gameOverByText = true
                lastGameStatus = "Moodfish won: time out"
                logGameResult("Moodfish won", "time out", "Moodfish won: time out")
                lastResultKey = null
                emitStatus()
                return@launch
            }
            // F7: a game with a clock where one clock can't be read now: estimate it from the last reading and the time
            // since, rather than telling Moodfish to think 3 s whatever the clock says.
            // F28: the owner's own clock only from the turn before. After a pause of several turns nobody knows how the time was split.
            // G2: read once. A new or lost game on the reading loop's thread may clear them while this runs.
            val lastMy = myLastClockMs
            val lastOpp = oppLastClockMs
            val estimate = if (!reading.bothFound && hasClock && lastMy != null && lastOpp != null && lastClockReadAtMs > 0L &&
                (reading.myClockMs != null || movesSoFar.size - lastClockPlies <= 2)
            ) {
                val nowMs = System.currentTimeMillis()
                val myTurn = lastMyClockElapsedMs ?: 0L
                val myEst = reading.myClockMs ?: (lastMy - myTurn + clockIncMs).coerceAtLeast(1L)
                val oppEst = reading.oppClockMs ?: (lastOpp - (nowMs - lastClockReadAtMs - myTurn).coerceAtLeast(0L) + clockIncMs).coerceAtLeast(1L)
                val unread = if (reading.myClockMs == null && reading.oppClockMs == null) "both" else if (reading.myClockMs == null) "my" else "opp"
                UciLogger.log("CLOCK_ESTIMATED unread=$unread my=$myEst opp=$oppEst lastMy=$lastMy lastOpp=$lastOpp sinceRead=${nowMs - lastClockReadAtMs}ms")
                myEst to oppEst
            } else null
            if (reading.bothFound || estimate != null) {
                val myMs = reading.myClockMs ?: estimate!!.first
                val oppMs = reading.oppClockMs ?: estimate!!.second
                val wasEstimate = lastClockWasEstimate
                // R7: only a turn seen from end to end, and the one right after the reading before, says anything about an increment.
                val wholeTurn = !clockGapTainted && movesSoFar.size - lastClockPlies == 2
                val beforeFirstMove = lastClockPlies < 2 // the clock may not have run yet at that reading
                lastClockWasEstimate = estimate != null
                lastClockReadAtMs = System.currentTimeMillis()
                lastClockPlies = movesSoFar.size
                seenClocks = myMs to oppMs
                clockGapTainted = false
                if (estimate != null || wasEstimate) {
                    incrementSeenMs = 0L // no increment is learned from an estimate
                } else if (!hasClock) {
                    hasClock = true
                    clockInitialMs = maxOf(myMs, oppMs)
                } else if (readBefore) {
                    // no increment is learned within one turn
                } else if (!wholeTurn) {
                    incrementSeenMs = 0L
                } else {
                    learnIncrement(myMs, beforeFirstMove)
                }
                myLastClockMs = myMs
                oppLastClockMs = oppMs

                val args = ClockReader.buildGoArgs(
                    userIsWhite = userIsWhite,
                    myClockMs = myMs,
                    oppClockMs = oppMs,
                    incMs = clockIncMs,
                    readAtMs = reading.capturedAtMs.takeIf { it > 0L } ?: System.currentTimeMillis() // OG-10
                )
                clockArgs = args
                timeoutMs = maxOf(ChessEngine.MIN_STUCK_TIMEOUT_MS, myMs + CLOCK_TIMEOUT_GRACE_MS)
                val bufText = if (myMs >= ClockReader.LOW_CLOCK_THRESHOLD_MS) "-2s" else "-${myMs - args.myReportedClockMs}ms"
                lastClockSummary = "Me ${formatClock(myMs)} ($bufText→${formatClock(args.myReportedClockMs)}) | Opp ${formatClock(oppMs)} | +${clockIncMs / 1000}s" +
                    if (estimate != null) " (estimated)" else ""
            } else {
                clockArgs = null
                timeoutMs = ChessEngine.MIN_STUCK_TIMEOUT_MS
                lastClockSummary = "No clock found (fallback movetime 3000 ms)"
            }
            emitStatus()

            val result = engine.searchMove(
                movesUci = movesSoFar,
                config = configForGame,
                clockArgs = clockArgs,
                timeoutMs = timeoutMs,
                shouldAbort = { gen != evaluationGeneration.get() }
            )

            if (gen != evaluationGeneration.get()) {
                UciLogger.log("STALE_RESULT discarded gen=$gen")
                return@launch
            }

            if (result == null) {
                lastGameStatus = "Moodfish did not return a move"
                Events.add("NO_MOVE_FROM_ENGINE plies=${movesSoFar.size}")
                emitStatus()
                return@launch
            }

            if (result.resigned) {
                gameResigned = true
                resignationNotOnPage = true
                lastGameStatus = "Moodfish resigns"
                UciLogger.log("RESIGN_SHOWN plies=${movesSoFar.size}")
                logGameResult("Opponent won", "resignation", "Moodfish resigns")
                if (!result.isNoneMove && result.bestMoveUci.length >= 4) {
                    val fromPiece = snapshot.board[result.from]
                    if (fromPiece != null && fromPiece.isUpperCase() == userIsWhite) {
                        val rev = MoveReview(result.from, result.to, result.bestMoveUci, resigned = true, boardSnapshot = HashMap(snapshot.board), userIsWhite = userIsWhite, evalGeneration = gen)
                        overlay.setLatestReview(rev, autoShow = true)
                    } else {
                        UciLogger.log("REJECT_BAD_ARROW move=${result.bestMoveUci} from=${result.from} piece=${fromPiece ?: "EMPTY"} userIsWhite=$userIsWhite resigned=true")
                    }
                }
                emitStatus()
                return@launch
            }

            if (result.isNoneMove) {
                val outcome = ChessBoardState.getTerminalOutcome(snapshot)
                if (outcome != GameOutcome.NONE) {
                    checkAndHandleTerminal(snapshot)
                } else {
                    markNeedsNewGame("Engine returned ${result.bestMoveUci} on non-terminal position")
                }
                return@launch
            }

            val fromPiece = snapshot.board[result.from]
            if (fromPiece == null || fromPiece.isUpperCase() != userIsWhite) {
                UciLogger.log("REJECT_BAD_ARROW move=${result.bestMoveUci} from=${result.from} piece=${fromPiece ?: "EMPTY"} userIsWhite=$userIsWhite")
                onFault?.invoke("MOVE_DOES_NOT_FIT why=no_own_piece_there plies=${movesSoFar.size}")
                moveRejected = true
                lastGameStatus = "Moodfish's move didn't fit the board. Tap the bubble to ask again."
                emitStatus()
                return@launch
            }

            // F8: a result was just read once. Its arrow and message could cover that text before the second read, so the
            // arrow waits (at most 2 s) until the result is confirmed or turns out wrong.
            var waitedMs = 0L
            while (pendingResult?.let { it.holdsArrow && it.plies == movesSoFar.size } == true && waitedMs < 2 * RESULT_CONFIRM_MS) {
                if (waitedMs == 0L) UciLogger.log("ARROW_WAITS_FOR_RESULT_CHECK move=${result.bestMoveUci} plies=${movesSoFar.size}")
                delay(100L)
                waitedMs += 100L
            }
            if (waitedMs > 0L && gen != evaluationGeneration.get()) {
                UciLogger.log("STALE_RESULT discarded gen=$gen")
                return@launch
            }
            val holdMs = arrowNotBeforeMs - System.currentTimeMillis()
            if (holdMs > 0L) {
                // F4: still maybe only a look back at an earlier move.
                UciLogger.log("LOOKBACK_ARROW_HELD move=${result.bestMoveUci} plies=${movesSoFar.size} waitMs=$holdMs")
                delay(holdMs)
                if (gen != evaluationGeneration.get()) {
                    UciLogger.log("STALE_RESULT discarded gen=$gen")
                    return@launch
                }
            }
            lastGameStatus = "Moodfish's move: ${result.bestMoveUci}"
            UciLogger.log("SHOW_MOVE ${result.bestMoveUci} plies=${movesSoFar.size} clock=${clockArgs != null}")
            val rev = MoveReview(result.from, result.to, result.bestMoveUci, resigned = false, boardSnapshot = HashMap(snapshot.board), userIsWhite = userIsWhite, evalGeneration = gen)
            overlay.setLatestReview(rev, autoShow = true)
            emitStatus()
        }
    }

    /**
     * R7: an increment counts only when two turns in a row point to it. One late look or one misread clock would otherwise
     * stay for the whole game. The clocks show whole seconds, so one turn is a second off either way (and a first turn on a
     * clock that already ran looks shorter still): once learned, the value is the mean of the turns that fit it.
     */
    private fun learnIncrement(myMs: Long, beforeFirstMove: Boolean) {
        val last = myLastClockMs ?: return
        // A clock still at the start before my first move may not have run: then only a gain says anything.
        val ran = !beforeFirstMove || last < (clockInitialMs ?: Long.MAX_VALUE)
        val thought = if (ran) lastMyClockElapsedMs ?: 0L else 0L
        val pointsTo = if (ran || myMs > last) ClockReader.inferIncrementMs(last, thought, myMs, 0L) else 0L
        // A short increment doesn't stand out after a long think, but what was gained still has to fit the one seen.
        val gained = myMs - last + thought
        if (clockIncMs > 0L && kotlin.math.abs(gained - clockIncMs) <= INCREMENT_AGREE_MS) {
            incrementSeenMs = 0L // only two turns in a row that don't fit change it at once
            if (!ran) return
            incrementGainedMs += gained
            incrementTurns++
            val mean = incrementGainedMs / incrementTurns
            if (incrementTurns >= 2 && kotlin.math.abs(mean - clockIncMs) >= INCREMENT_MEAN_OFF_MS) clockIncMs = (mean + 500L) / 1000L * 1000L
            return
        }
        val before = incrementSeenMs
        val agrees = before > 0L && kotlin.math.abs(gained - before) <= INCREMENT_AGREE_MS
        if (agrees) {
            // The smaller of the two: an increment too long makes Moodfish think too long.
            val both = minOf(before, (gained + 500L) / 1000L * 1000L).takeIf { it > 0L } ?: before
            if (kotlin.math.abs(both - clockIncMs) >= 1_000L) {
                clockIncMs = both
                incrementGainedMs = if (ran) gained else 0L
                incrementTurns = if (ran) 1 else 0
            }
        }
        incrementSeenMs = if (pointsTo > 0L || !agrees) pointsTo else before
    }

    private fun formatClock(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val m = totalSec / 60L
        val s = totalSec % 60L
        val tenths = (ms % 1000L) / 100L
        return if (totalSec < 60L && tenths > 0L) {
            "%d:%02d.%d".format(m, s, tenths)
        } else {
            "%d:%02d".format(m, s)
        }
    }
}
