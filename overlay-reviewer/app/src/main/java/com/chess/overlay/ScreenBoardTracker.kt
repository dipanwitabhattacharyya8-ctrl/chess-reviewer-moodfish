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
    val resigned: Boolean
)

class ScreenBoardTracker(
    private val context: Context,
    private val mediaProjection: MediaProjection,
    private val screenWidth: Int,
    private val screenHeight: Int,
    private val screenDensityDpi: Int,
    private val onProjectionStopped: () -> Unit,
    private val onStatusChanged: (TrackerStatus) -> Unit
) {

    companion object {
        private const val TAG = "ScreenBoardTracker"
        private const val MAX_HISTORY_SIZE = 400
        private const val POLL_INTERVAL_MS = 200L
        private const val CLOCK_TIMEOUT_GRACE_MS = 10_000L
        private const val RESULT_SCAN_INTERVAL_MS = 3_000L
    }

    private val trackerJob = SupervisorJob()
    private val trackerScope = CoroutineScope(Dispatchers.Default + trackerJob)
    private val scanMutex = Mutex()
    private val evaluationGeneration = AtomicLong(0L)

    private val vision = BoardVisionEngine()
    private val clockReader = ClockReader()
    private val resultReader = GameResultReader(clockReader.recognizer)
    private val engine = ChessEngine(context.applicationContext) { state ->
        emitStatus(engineStateOverride = state)
    }

    private var imageReader: ImageReader? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var reusableBitmap: Bitmap? = null
    private var reusablePaddedBitmap: Bitmap? = null
    private var reusableRowCopy: IntArray? = null

    private var currentSnapshot: BoardSnapshot? = null
    private val history = ArrayDeque<BoardSnapshot>()
    private val moveList = mutableListOf<String>()

    private var pendingSavedGame: SavedGameState? = null
    private var pendingSavedSnapshot: BoardSnapshot? = null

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
    @Volatile
    private var gameOver = false
    @Volatile
    private var gameResigned = false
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

    @Volatile
    var hasActiveBoard: Boolean = false
        private set

    private var consecutiveNoBoardScans = 0
    private var savedResumeMismatchCount = 0
    private var pendingBoardSignature: String? = null
    private var pollJob: Job? = null
    private var lastResultScanAtMs = 0L
    @Volatile
    private var resultScanInFlight = false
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

        val saved = PreferencesManager.loadActiveGame(context)
        if (saved != null && saved.moves.isNotEmpty()) {
            val replayed = ChessBoardState.replayMoves(saved.moves)
            if (replayed != null) {
                pendingSavedGame = saved
                pendingSavedSnapshot = replayed
                // Boot engine at the saved game's locked config so resume needs no mid-game switch
                activeConfig = saved.activeConfig
                UciLogger.log("SAVED_GAME_LOADED plies=${saved.moves.size} config=${saved.activeConfig.displayLabel()} mode=${saved.activeConfig.mode.uciValue} resultLogged=${saved.resultLogged}")
            } else {
                PreferencesManager.clearActiveGame(context)
                UciLogger.log("SAVED_GAME_INVALID cleared")
            }
        }

        trackerScope.launch {
            vision.loadBuiltInThemes(context.applicationContext)
            lastGameStatus = "Loading Moodfish…"
            emitStatus(engineStateOverride = EngineState.LOADING)
            OverlayService.instance?.showLoadingMessage("Loading Moodfish…")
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

        virtualDisplay = mediaProjection.createVirtualDisplay(
            "MoodfishOverlayCapture",
            screenWidth,
            screenHeight,
            screenDensityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            null
        )

        pollJob = trackerScope.launch {
            while (isActive) {
                delay(POLL_INTERVAL_MS)
                try {
                    captureAndProcess()
                } catch (e: Exception) {
                    Log.e(TAG, "Error in capture loop", e)
                }
            }
        }
    }

    fun stop() {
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
        engine.stopEngine()
        emitStatus(engineStateOverride = EngineState.NOT_RUNNING)
    }

    fun onPendingConfigChanged() {
        pendingConfig = PreferencesManager.getPendingConfig(context)
        UciLogger.log("PENDING_CONFIG_SET config=${pendingConfig.displayLabel()} mode=${pendingConfig.mode.uciValue} (applies next game; active=${activeConfig.displayLabel()})")
        emitStatus()
    }

    fun getSquareBounds(sq: String): Rect {
        val bb = boardBounds
        return ChessBoardState.getSquareRect(sq, bb.left, bb.top, bb.right, bb.bottom, userIsWhite)
    }

    fun getCurrentStatus(): TrackerStatus = TrackerStatus(
        engineState = engine.currentState,
        activeConfig = activeConfig,
        pendingConfig = pendingConfig,
        moveCount = moveList.size,
        gameStatus = lastGameStatus,
        lastClockSummary = lastClockSummary,
        needsNewGame = needsNewGame,
        gameOver = gameOver,
        resigned = gameResigned
    )

    private fun emitStatus(engineStateOverride: EngineState? = null) {
        onStatusChanged(
            TrackerStatus(
                engineState = engineStateOverride ?: engine.currentState,
                activeConfig = activeConfig,
                pendingConfig = pendingConfig,
                moveCount = moveList.size,
                gameStatus = lastGameStatus,
                lastClockSummary = lastClockSummary,
                needsNewGame = needsNewGame,
                gameOver = gameOver,
                resigned = gameResigned
            )
        )
    }

    private fun logGameResult(resultLabel: String, endedBy: String, bannerLabel: String) {
        if (resultLoggedForCurrentGame) return
        resultLoggedForCurrentGame = true
        val entry = PreferencesManager.appendGameLog(context, activeConfig, resultLabel, endedBy)
        lastLogEntryId = entry.id
        persistGame()
        UciLogger.log("GAME_LOG_ADDED result='$resultLabel' endedBy='$endedBy' level='${entry.levelLabel}' mode='${entry.mode}'")
        OverlayService.instance?.showResultBannerWithFix(bannerLabel)
        OverlayService.instance?.notifyGameLogChanged()
    }

    fun fixLoggedResult(resultLabel: String) {
        val id = lastLogEntryId
        if (id != null) {
            PreferencesManager.updateGameLogEntry(context, id, resultLabel, "manual fix")
        } else {
            val entry = PreferencesManager.appendGameLog(context, activeConfig, resultLabel, "manual fix")
            lastLogEntryId = entry.id
        }
        val msg = "Fixed: $resultLabel"
        UciLogger.log("GAME_LOG_FIXED id=$id result='$resultLabel'")
        lastGameStatus = msg
        OverlayService.instance?.showStatusMessage(msg, StatusTone.INFO)
        OverlayService.instance?.notifyGameLogChanged()
        emitStatus()
    }

    private fun triggerScreenResultScan(bitmap: Bitmap, bubbleRect: Rect?, triggerReason: String) {
        if (resultScanInFlight || resultLoggedForCurrentGame || moveList.isEmpty() || !hasActiveBoard) return
        lastResultScanAtMs = System.currentTimeMillis()
        resultScanInFlight = true

        val copy = try {
            bitmap.copy(Bitmap.Config.ARGB_8888, false)
        } catch (_: Exception) {
            resultScanInFlight = false
            return
        }
        val strips = clockReader.captureStrips(bitmap, boardBounds, bubbleRect)
        val excludes = buildList {
            bubbleRect?.let { add(it) }
            OverlayService.instance?.getStatusPillScreenRect()?.let { add(it) }
        }
        val isWhite = userIsWhite
        val gameMoves = moveList.size
        val clockActive = hasClock

        trackerScope.launch {
            try {
                val found = resultReader.scanFullScreen(copy, excludes, isWhite)
                if (found != null && !resultLoggedForCurrentGame) {
                    UciLogger.log("RESULT_OCR_READ trigger=$triggerReason match='${found.matchedText}' label='${found.displayLabel}' raw='${found.rawText.replace('\n', ' ')}'")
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

                // 0:00 clock loss detection (fires even on ply 1 when both clocks are visible and one is 0:00 while the other is > 0)
                val clk = clockReader.readStrips(strips)
                if (!resultLoggedForCurrentGame && clk.bothFound) {
                    val myZero = clk.myClockMs == 0L && clk.myRawText.contains("0:00")
                    val oppZero = clk.oppClockMs == 0L && clk.oppRawText.contains("0:00")
                    if (myZero && !oppZero && (clk.oppClockMs ?: 0L) > 0L) {
                        UciLogger.log("CLOCK_ZERO_TIMEOUT side=MY(Moodfish) raw='${clk.myRawText}' opp='${clk.oppRawText}' trigger=$triggerReason")
                        gameOver = true
                        evaluationGeneration.incrementAndGet()
                        engine.requestStop()
                        lastGameStatus = "Opponent won: time out"
                        OverlayService.instance?.clearReview()
                        logGameResult("Opponent won", "time out", "Opponent won: time out")
                        emitStatus()
                    } else if (oppZero && !myZero && (clk.myClockMs ?: 0L) > 0L) {
                        UciLogger.log("CLOCK_ZERO_TIMEOUT side=OPP raw='${clk.oppRawText}' my='${clk.myRawText}' trigger=$triggerReason")
                        gameOver = true
                        evaluationGeneration.incrementAndGet()
                        engine.requestStop()
                        lastGameStatus = "Moodfish won: time out"
                        OverlayService.instance?.clearReview()
                        logGameResult("Moodfish won", "time out", "Moodfish won: time out")
                        emitStatus()
                    }
                }
            } finally {
                resultScanInFlight = false
            }
        }
    }

    private fun checkAndHandleTerminal(snapshot: BoardSnapshot): Boolean {
        val outcome = ChessBoardState.getTerminalOutcome(snapshot)
        if (outcome == GameOutcome.NONE) return false

        gameOver = true
        needsNewGame = false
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
        if (!scanMutex.tryLock()) return
        try {
            val reader = imageReader ?: return
            val image = reader.acquireLatestImage() ?: return
            val bitmap = try {
                imageToBitmap(image)
            } finally {
                image.close()
            } ?: return

            val bubbleRect = OverlayService.instance?.getBubbleScreenRect()
            val detected = vision.detectBoard(bitmap, bubbleRect)
            if (detected == null) {
                onNoBoardDetected()
                return
            }

            boardBounds = detected.bounds
            consecutiveNoBoardScans = 0
            if (!hasActiveBoard) {
                hasActiveBoard = true
                OverlayService.instance?.setBoardVisible(true)
            }

            // 1. Standard starting position (exact 32-piece layout) begins a real new game -> send ucinewgame once
            val startOrientation = vision.detectStartingOrientation(detected)
            if (startOrientation != null) {
                val startBoard = buildStartingBoard()
                val prev = currentSnapshot
                if (prev == null || prev.board != startBoard || userIsWhite != startOrientation || !vision.isCalibrated || needsNewGame || gameOver) {
                    evaluationGeneration.incrementAndGet()
                    engine.requestStop()

                    userIsWhite = startOrientation
                    vision.calibrateFromStartingPosition(detected, userIsWhite)
                    pendingSavedGame = null
                    pendingSavedSnapshot = null

                    // Level and Mode apply only between games (locked for this game)
                    activeConfig = PreferencesManager.getPendingConfig(context)
                    pendingConfig = activeConfig
                    resultLoggedForCurrentGame = false
                    lastLogEntryId = null
                    needsNewGame = false
                    gameOver = false
                    gameResigned = false

                    resetClockState()
                    resetGameState(startBoard, sideToMoveIsWhite = true, newEngineGame = true)
                    sessionNewGameCount++
                    UciLogger.log("NEW_GAME count=$sessionNewGameCount calibrated userIsWhite=$userIsWhite config=${activeConfig.displayLabel()} mode=${activeConfig.mode.uciValue}")
                    lastGameStatus = if (userIsWhite) "New game (White) - thinking..." else "New game (Black) - waiting"
                    OverlayService.instance?.hideResultBanner()
                    OverlayService.instance?.clearReview()
                    emitStatus()

                    if (userIsWhite) {
                        val strips = clockReader.captureStrips(bitmap, boardBounds, bubbleRect)
                        evaluateCurrentTurnAsync(currentSnapshot!!, moveList.toList(), activeConfig, strips)
                    }
                }
                return
            }

            val prev = currentSnapshot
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
                    val resumed = tryResumeSavedGame(saved, savedSnap, detected)
                    if (resumed) {
                        savedResumeMismatchCount = 0
                        val snapNow = currentSnapshot
                        if (snapNow != null && !checkAndHandleTerminal(snapNow) && snapNow.sideToMoveIsWhite == userIsWhite && !gameOver) {
                            val strips = clockReader.captureStrips(bitmap, boardBounds, bubbleRect)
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
                    PreferencesManager.clearActiveGame(context)
                }

                if (!needsNewGame) {
                    markNeedsNewGame("Mid-game detected without saved move list")
                }
                return
            }

            // 2. If board matches current tracked snapshot, scan result text every 3 s
            if (vision.matchesObservedColors(prev.board, detected, userIsWhite)) {
                pendingBoardSignature = null
                if (!resultLoggedForCurrentGame && moveList.isNotEmpty() &&
                    System.currentTimeMillis() - lastResultScanAtMs >= RESULT_SCAN_INTERVAL_MS
                ) {
                    triggerScreenResultScan(bitmap, bubbleRect, "periodic_3s")
                }
                return
            }

            // Require two consecutive matching frames (200 ms apart)
            val sig = colorSignature(detected)
            if (sig != pendingBoardSignature) {
                pendingBoardSignature = sig
                return
            }
            pendingBoardSignature = null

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
                    if (moverIsWhite == userIsWhite) {
                        if (myTurnStartedAtMs > 0L) {
                            lastMyClockElapsedMs = (System.currentTimeMillis() - myTurnStartedAtMs).coerceAtLeast(0L)
                            myTurnStartedAtMs = 0L
                        }
                        evaluationGeneration.incrementAndGet()
                        engine.requestStop()
                        UciLogger.log("MOVE_USER ${move.uci} (ply=${moveList.size + 1})")
                        val nextSnap = advanceSnapshot(prev, move, nextSideIsWhite = !userIsWhite, actualBoard = singleNext)
                        recordMoveAndSnapshot(move.uci, nextSnap)
                        OverlayService.instance?.clearReview()
                        if (!checkAndHandleTerminal(nextSnap)) {
                            lastGameStatus = "Waiting for opponent (ply ${moveList.size})"
                            emitStatus()
                            triggerScreenResultScan(bitmap, bubbleRect, "after_user_move")
                        }
                        return
                    } else {
                        evaluationGeneration.incrementAndGet()
                        engine.requestStop()
                        UciLogger.log("MOVE_OPP ${move.uci} (ply=${moveList.size + 1})")
                        val nextSnap = advanceSnapshot(prev, move, nextSideIsWhite = userIsWhite, actualBoard = singleNext)
                        recordMoveAndSnapshot(move.uci, nextSnap)
                        OverlayService.instance?.clearReview()
                        if (!checkAndHandleTerminal(nextSnap)) {
                            lastGameStatus = "Opponent played ${move.uci}"
                            emitStatus()
                            triggerScreenResultScan(bitmap, bubbleRect, "after_opp_move")
                            val strips = clockReader.captureStrips(bitmap, boardBounds, bubbleRect)
                            evaluateCurrentTurnAsync(nextSnap, moveList.toList(), activeConfig, strips)
                        }
                        return
                    }
                }
            }

            // 4. Undo / Back against history snapshots (checked only if not a legal single move for side to move; fixes M5)
            val undoIdx = findHistoryMatchIndex(detected)
            if (undoIdx != -1) {
                val popped = history.size - 1 - undoIdx
                UciLogger.log("UNDO detected: popping $popped ply (remaining=$undoIdx)")
                evaluationGeneration.incrementAndGet()
                engine.requestStop()
                while (history.size - 1 > undoIdx) {
                    history.removeLast()
                }
                while (moveList.size > undoIdx) {
                    moveList.removeAt(moveList.lastIndex)
                }
                val restored = history.last()
                currentSnapshot = restored
                gameOver = false
                gameResigned = false
                persistGame()
                OverlayService.instance?.clearReview()
                lastGameStatus = "Move undone (${moveList.size} plies)"
                emitStatus()

                if (restored.sideToMoveIsWhite == userIsWhite) {
                    val strips = clockReader.captureStrips(bitmap, boardBounds, bubbleRect)
                    evaluateCurrentTurnAsync(restored, moveList.toList(), activeConfig, strips)
                }
                return
            }

            // 5. Simultaneous two-move interval
            val twoMoves = vision.inferNextBoardForTwoMoves(prev.board, detected, userIsWhite, prev.sideToMoveIsWhite)
            if (twoMoves != null) {
                val (firstMove, secondMove, finalBoard) = twoMoves
                val actualFirstWhite = firstMove.piece.isUpperCase()
                if (actualFirstWhite == userIsWhite && myTurnStartedAtMs > 0L) {
                    lastMyClockElapsedMs = (System.currentTimeMillis() - myTurnStartedAtMs).coerceAtLeast(0L)
                    myTurnStartedAtMs = 0L
                }
                evaluationGeneration.incrementAndGet()
                engine.requestStop()
                val midBoard = ChessBoardState.applyMove(prev.board, firstMove)
                val midSnap = advanceSnapshot(prev, firstMove, nextSideIsWhite = !actualFirstWhite, actualBoard = midBoard)
                val finalSnap = advanceSnapshot(midSnap, secondMove, nextSideIsWhite = actualFirstWhite, actualBoard = finalBoard)
                recordMoveAndSnapshot(firstMove.uci, midSnap)
                recordMoveAndSnapshot(secondMove.uci, finalSnap)
                UciLogger.log("MOVE_PAIR ${firstMove.uci} ${secondMove.uci} (plies=${moveList.size})")
                OverlayService.instance?.clearReview()

                if (!checkAndHandleTerminal(finalSnap)) {
                    triggerScreenResultScan(bitmap, bubbleRect, "after_move_pair")
                    if (finalSnap.sideToMoveIsWhite == userIsWhite) {
                        val strips = clockReader.captureStrips(bitmap, boardBounds, bubbleRect)
                        evaluateCurrentTurnAsync(finalSnap, moveList.toList(), activeConfig, strips)
                    } else {
                        lastGameStatus = "Waiting for opponent (ply ${moveList.size})"
                        emitStatus()
                    }
                }
                return
            }

            // 6. Unrecognized transition or reset: never guess move order
            val diffs = vision.countColorDiffs(prev.board, detected, userIsWhite)
            if (diffs > 4) {
                markNeedsNewGame("Board changed by $diffs squares (lost move order)")
            } else {
                markNeedsNewGame("Ambiguous board transition (lost move order)")
            }
        } finally {
            scanMutex.unlock()
        }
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
            ) ?: return false
            val move = ChessBoardState.detectMove(savedSnap.board, nextBoard, savedSnap.sideToMoveIsWhite) ?: return false
            resumedMoves.add(move.uci)
            resumeReason = "continued by ${move.uci}"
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
        myLastClockMs = saved.myLastClockMs
        oppLastClockMs = saved.oppLastClockMs
        needsNewGame = false
        gameOver = false
        gameResigned = false

        moveList.clear()
        moveList.addAll(resumedMoves)
        history.clear()
        history.addAll(rebuiltHistory)
        currentSnapshot = cur
        pendingSavedGame = null
        pendingSavedSnapshot = null

        persistGame()
        // Per spec: NEVER send ucinewgame when resuming the same game after a crash!
        UciLogger.log("RESUMED_GAME reason=[$resumeReason] plies=${moveList.size} config=${activeConfig.displayLabel()} mode=${activeConfig.mode.uciValue} [no ucinewgame]")
        lastGameStatus = "Resumed game (${moveList.size} plies)"
        emitStatus()
        return true
    }

    private fun markNeedsNewGame(reason: String) {
        UciLogger.log("NEEDS_NEW_GAME reason=[$reason]")
        evaluationGeneration.incrementAndGet()
        engine.requestStop()
        currentSnapshot = null
        history.clear()
        moveList.clear()
        pendingSavedGame = null
        pendingSavedSnapshot = null
        resetClockState()
        PreferencesManager.clearActiveGame(context)
        needsNewGame = true
        gameOver = false
        gameResigned = false
        lastGameStatus = "Needs a new game"
        OverlayService.instance?.clearReview()
        OverlayService.instance?.showStatusMessage("Needs a new game", StatusTone.WARNING)
        emitStatus()
    }

    private fun onNoBoardDetected() {
        pendingBoardSignature = null
        consecutiveNoBoardScans++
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
                PreferencesManager.saveActiveGame(context, saved)
                pendingSavedGame = saved
                pendingSavedSnapshot = currentSnapshot
            }
            currentSnapshot = null
            history.clear()
            OverlayService.instance?.clearReview()
        }
    }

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

    private fun resetClockState() {
        hasClock = false
        clockInitialMs = null
        clockIncMs = 0L
        myLastClockMs = null
        oppLastClockMs = null
        myTurnStartedAtMs = 0L
        lastMyClockElapsedMs = null
        lastClockSummary = "No clock read yet"
    }

    private fun resetGameState(squares: Map<String, Char>, sideToMoveIsWhite: Boolean, newEngineGame: Boolean) {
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
        PreferencesManager.clearActiveGame(context)
        if (newEngineGame) {
            val cfg = activeConfig
            trackerScope.launch {
                engine.newGame(cfg)
            }
        }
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

    private fun recordMoveAndSnapshot(uci: String, snapshot: BoardSnapshot) {
        moveList.add(uci.lowercase())
        currentSnapshot = snapshot
        history.addLast(snapshot)
        while (history.size > MAX_HISTORY_SIZE) {
            history.removeFirst()
        }
        persistGame()
    }

    private fun buildSavedState(): SavedGameState {
        return SavedGameState(
            moves = moveList.toList(),
            userIsWhite = userIsWhite,
            activeConfig = activeConfig,
            resultLogged = resultLoggedForCurrentGame,
            hasClock = hasClock,
            clockInitialMs = clockInitialMs,
            clockIncMs = clockIncMs,
            myLastClockMs = myLastClockMs,
            oppLastClockMs = oppLastClockMs,
            timestampMs = System.currentTimeMillis()
        )
    }

    private fun persistGame() {
        PreferencesManager.saveActiveGame(context, buildSavedState())
    }

    private fun evaluateCurrentTurnAsync(
        snapshot: BoardSnapshot,
        movesSoFar: List<String>,
        configForGame: EngineConfig,
        strips: ClockStrips
    ) {
        // Strictly never ask Moodfish for a move on the opponent's turn (fixes M1)
        if (snapshot.sideToMoveIsWhite != userIsWhite) {
            UciLogger.log("SKIP_EVAL not my turn (sideToMove=${if (snapshot.sideToMoveIsWhite) 'w' else 'b'}, userIsWhite=$userIsWhite)")
            strips.topStrip?.recycle()
            strips.botStrip?.recycle()
            return
        }
        val overlay = OverlayService.instance ?: return
        if (!overlay.isAssistanceActive) {
            strips.topStrip?.recycle()
            strips.botStrip?.recycle()
            return
        }

        val gen = evaluationGeneration.incrementAndGet()
        myTurnStartedAtMs = System.currentTimeMillis()

        trackerScope.launch {
            val reading = clockReader.readStrips(strips)
            if (gen != evaluationGeneration.get()) return@launch

            val clockArgs: ClockGoArgs?
            val timeoutMs: Long
            if (reading.myClockMs == 0L && reading.myRawText.contains("0:00") && reading.oppClockMs != 0L && (hasClock || movesSoFar.size >= 2)) {
                UciLogger.log("CLOCK_ZERO_TIMEOUT side=MY(Moodfish) raw='${reading.myRawText}' trigger=turn_clock")
                gameOver = true
                lastGameStatus = "Opponent won: time out"
                logGameResult("Opponent won", "time out", "Opponent won: time out")
                emitStatus()
                return@launch
            }
            if (reading.oppClockMs == 0L && reading.oppRawText.contains("0:00") && reading.myClockMs != 0L && (hasClock || movesSoFar.size >= 2)) {
                UciLogger.log("CLOCK_ZERO_TIMEOUT side=OPP raw='${reading.oppRawText}' trigger=turn_clock")
                gameOver = true
                lastGameStatus = "Moodfish won: time out"
                logGameResult("Moodfish won", "time out", "Moodfish won: time out")
                emitStatus()
                return@launch
            }
            if (reading.bothFound) {
                val myMs = reading.myClockMs!!
                val oppMs = reading.oppClockMs!!
                if (!hasClock) {
                    hasClock = true
                    clockInitialMs = maxOf(myMs, oppMs)
                } else if (myLastClockMs != null && myLastClockMs!! < (clockInitialMs ?: Long.MAX_VALUE)) {
                    // Only infer increment after my clock has actually started ticking down from initial time
                    clockIncMs = ClockReader.inferIncrementMs(
                        prevMyClockMs = myLastClockMs,
                        prevTurnElapsedMs = lastMyClockElapsedMs,
                        currMyClockMs = myMs,
                        currentIncMs = clockIncMs
                    )
                } else if (myLastClockMs != null && myMs > myLastClockMs!!) {
                    clockIncMs = ClockReader.inferIncrementMs(
                        prevMyClockMs = myLastClockMs,
                        prevTurnElapsedMs = 0L,
                        currMyClockMs = myMs,
                        currentIncMs = clockIncMs
                    )
                }
                myLastClockMs = myMs
                oppLastClockMs = oppMs
                persistGame()

                val args = ClockReader.buildGoArgs(
                    userIsWhite = userIsWhite,
                    myClockMs = myMs,
                    oppClockMs = oppMs,
                    incMs = clockIncMs
                )
                clockArgs = args
                timeoutMs = maxOf(ChessEngine.MIN_STUCK_TIMEOUT_MS, myMs + CLOCK_TIMEOUT_GRACE_MS)
                lastClockSummary = "Me ${formatClock(myMs)} (-2s→${formatClock(args.myReportedClockMs)}) | Opp ${formatClock(oppMs)} | +${clockIncMs / 1000}s"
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
                emitStatus()
                return@launch
            }

            if (result.resigned) {
                gameResigned = true
                lastGameStatus = "Moodfish resigns"
                UciLogger.log("RESIGN_SHOWN plies=${movesSoFar.size}")
                logGameResult("Opponent won", "resignation", "Moodfish resigns")
                if (!result.isNoneMove && result.bestMoveUci.length >= 4) {
                    val rev = MoveReview(result.from, result.to, result.bestMoveUci, resigned = true)
                    overlay.setLatestReview(rev, autoShow = true)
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

            lastGameStatus = "Moodfish's move: ${result.bestMoveUci}"
            UciLogger.log("SHOW_MOVE ${result.bestMoveUci} plies=${movesSoFar.size} clock=${clockArgs != null}")
            val rev = MoveReview(result.from, result.to, result.bestMoveUci, resigned = false)
            overlay.setLatestReview(rev, autoShow = true)
            emitStatus()
        }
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
