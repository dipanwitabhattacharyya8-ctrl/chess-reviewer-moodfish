package com.chess.overlay

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.util.Log
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

enum class SquareColor {
    EMPTY, WHITE, BLACK, OCCLUDED
}

data class SquarePatch(
    val diffVec: FloatArray,
    val gradVec: FloatArray,
    val fgFraction: Float,
    val meanFgLuma: Float
)

data class DetectedBoard(
    val bounds: Rect,
    val squareColors: Array<Array<SquareColor>>,
    val patches: Array<Array<SquarePatch?>>,
    val meanFgLuma: Array<FloatArray>,
    val squareBgs: Array<IntArray>,
    val medianEvenBg: Int,
    val medianOddBg: Int
)

data class MidGameReconstruction(
    val board: Map<String, Char>,
    val userIsWhite: Boolean,
    val sideToMoveIsWhite: Boolean,
    val avgScore: Float,
    val themeName: String
)

class BoardVisionEngine {

    companion object {
        private const val TAG = "BoardVisionEngine"
        private const val PATCH_N = 20
        private const val PATCH_LEN = PATCH_N * PATCH_N
        private const val DEFAULT_LUMA_THRESHOLD = 138f
        private const val OCC_FG_THRESHOLD = 0.10f
        private const val PIXEL_FG_DIFF_THRESHOLD = 36
        private const val PIXEL_SILHOUETTE_DIFF_THRESHOLD = 32
        private const val MIN_MIDGAME_THEME_SCORE = 0.78f
    }

    private data class PieceTemplate(
        val diffVec: FloatArray,
        val gradVec: FloatArray
    )

    private val activeTemplates = mutableMapOf<Char, MutableList<PieceTemplate>>()
    private val neoTemplates = mutableMapOf<Char, MutableList<PieceTemplate>>()
    private val classicTemplates = mutableMapOf<Char, MutableList<PieceTemplate>>()
    private var calibratedLumaThreshold: Float? = null
    private var hasLiveStartCalibration = false

    // Reusable per-frame buffers (eliminates ~17.4 MiB/frame LOS churn under A5)
    private var reusablePixels: IntArray? = null
    private val evenColorsBuf = IntArray(32)
    private val oddColorsBuf = IntArray(32)
    private val runStartsBuf = IntArray(64)
    private val runEndsBuf = IntArray(64)
    private val runColorsBuf = IntArray(64)
    private val medRBuf = IntArray(32)
    private val medGBuf = IntArray(32)
    private val medBBuf = IntArray(32)
    private val bgSamplesBuf = IntArray(4)

    /** The frame [detectBoard] last read, `0xAARRGGBB` row by row. Only valid until the next call. */
    val framePixels: IntArray?
        get() = reusablePixels

    val isCalibrated: Boolean
        get() = hasLiveStartCalibration

    /** True horizontal left-right mirror of a PATCH_N x PATCH_N row-major vector (fixes N3). */
    private fun mirrorHorizontal(vec: FloatArray): FloatArray {
        val out = FloatArray(PATCH_LEN)
        for (gy in 0 until PATCH_N) {
            val row = gy * PATCH_N
            for (gx in 0 until PATCH_N) {
                out[row + gx] = vec[row + (PATCH_N - 1 - gx)]
            }
        }
        return out
    }

    fun loadBuiltInThemes(context: Context) {
        if (neoTemplates.isEmpty()) {
            loadNeoAssets(context)
        }
        if (classicTemplates.isEmpty()) {
            loadClassicAssets(context)
        }
    }

    private fun loadNeoAssets(context: Context) {
        val mapping = listOf(
            "WP" to 'P', "WN" to 'N', "WB" to 'B', "WR" to 'R', "WQ" to 'Q', "WK" to 'K',
            "BP" to 'p', "BN" to 'n', "BB" to 'b', "BR" to 'r', "BQ" to 'q', "BK" to 'k'
        )
        val bgs = intArrayOf(Color.rgb(238, 238, 210), Color.rgb(118, 150, 86))
        val size = 135
        val pixels = IntArray(size * size)

        for ((code, pieceChar) in mapping) {
            try {
                val raw = context.assets.open("pieces/neo/$code.png").use { BitmapFactory.decodeStream(it) } ?: continue
                val scaled = Bitmap.createScaledBitmap(raw, size, size, true)
                if (raw !== scaled) raw.recycle()

                val list = neoTemplates.getOrPut(pieceChar) { mutableListOf() }
                for (bg in bgs) {
                    val comp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
                    val canvas = Canvas(comp)
                    canvas.drawColor(bg)
                    canvas.drawBitmap(scaled, 0f, 0f, null)
                    comp.getPixels(pixels, 0, size, 0, 0, size, size)
                    comp.recycle()

                    val patch = patchAt(pixels, size, size, 0f, 0f, size.toFloat(), bg, null, null) ?: continue
                    list.add(PieceTemplate(patch.diffVec, patch.gradVec))
                    list.add(PieceTemplate(mirrorHorizontal(patch.diffVec), mirrorHorizontal(patch.gradVec)))
                }
                scaled.recycle()
            } catch (e: Exception) {
                Log.w(TAG, "Failed to load Neo asset $code.png", e)
            }
        }
        Log.i(TAG, "Loaded Neo built-in templates for ${neoTemplates.size} piece types")
    }

    private fun loadClassicAssets(context: Context) {
        try {
            context.assets.open("pieces/classic_templates.txt").bufferedReader().useLines { lines ->
                lines.forEach { line ->
                    val trimmed = line.trim()
                    if (trimmed.isEmpty()) return@forEach
                    val parts = trimmed.split('|')
                    if (parts.size != 3 || parts[0].isEmpty()) return@forEach
                    val piece = parts[0][0]
                    val diffStr = parts[1]
                    val gradParts = parts[2].split(',')
                    if (diffStr.length != PATCH_LEN || gradParts.size != PATCH_LEN) return@forEach

                    val diffVec = FloatArray(PATCH_LEN) { i -> if (diffStr[i] == '1') 1f else 0f }
                    val gradVec = FloatArray(PATCH_LEN) { i -> gradParts[i].toFloatOrNull() ?: 0f }

                    val list = classicTemplates.getOrPut(piece) { mutableListOf() }
                    list.add(PieceTemplate(diffVec, gradVec))
                    list.add(PieceTemplate(mirrorHorizontal(diffVec), mirrorHorizontal(gradVec)))
                }
            }
            Log.i(TAG, "Loaded Classic built-in templates for ${classicTemplates.size} piece types")
        } catch (e: Exception) {
            Log.w(TAG, "Failed to load Classic templates", e)
        }
    }

    fun resetCalibration() {
        activeTemplates.clear()
        calibratedLumaThreshold = null
        hasLiveStartCalibration = false
    }

    /**
     * Locates the 8x8 chessboard grid on screen and extracts occupancy, color, and normalized patches.
     * Returns null if no chessboard is currently visible.
     */
    fun detectBoard(bitmap: Bitmap, bubbleRect: Rect?, arrowMask: OverlayArrowMask? = null): DetectedBoard? {
        val w = bitmap.width
        val h = bitmap.height
        if (w < 240 || h < 240) return null

        val needed = w * h
        var pixels = reusablePixels
        if (pixels == null || pixels.size != needed) {
            pixels = IntArray(needed)
            reusablePixels = pixels
        }
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)

        return readBoard(
            w, h,
            findBounds(pixels, w, h) ?: return null,
            { x0, y0, s -> backgroundAt(pixels, w, h, x0, y0, s, bubbleRect, arrowMask) },
            { x0, y0, s, bg -> patchAt(pixels, w, h, x0, y0, s, bg, bubbleRect, arrowMask) }
        )
    }

    /** C2: the same reading, straight from the captured picture. Check [DirectFrame.sawTransparent] before using it. */
    fun detectBoard(frame: DirectFrame, bubbleRect: Rect?, arrowMask: OverlayArrowMask? = null): DetectedBoard? {
        val w = frame.width
        val h = frame.height
        if (w < 240 || h < 240) return null
        return readBoard(
            w, h,
            findBounds(frame, w, h) ?: return null,
            { x0, y0, s -> backgroundAt(frame, w, h, x0, y0, s, bubbleRect, arrowMask) },
            { x0, y0, s, bg -> patchAt(frame, w, h, x0, y0, s, bg, bubbleRect, arrowMask) }
        )
    }

    private inline fun readBoard(
        w: Int,
        h: Int,
        rect: Rect,
        background: (x0: Float, y0: Float, s: Float) -> Int?,
        patch: (x0: Float, y0: Float, s: Float, bg: Int) -> SquarePatch?
    ): DetectedBoard? {
        val left = rect.left
        val top = rect.top
        val boardSize = rect.width()
        val sqSize = boardSize / 8f
        if (left < -16 || top < 0 || left + 7.4f * sqSize > w || top + 7.8f * sqSize > h) return null

        val bounds = Rect(left, top, left + boardSize, top + boardSize)

        val patches = Array(8) { arrayOfNulls<SquarePatch>(8) }
        val fgFracs = Array(8) { FloatArray(8) }
        val meanLumas = Array(8) { FloatArray(8) }
        val squareBgs = Array(8) { IntArray(8) }
        val occluded = Array(8) { BooleanArray(8) }

        val evenBgs = mutableListOf<Int>()
        val oddBgs = mutableListOf<Int>()

        for (r in 0..7) {
            for (c in 0..7) {
                val x0 = left + c * sqSize
                val y0 = top + r * sqSize

                val bg = background(x0, y0, sqSize)
                if (bg == null) {
                    occluded[r][c] = true
                    continue
                }
                squareBgs[r][c] = bg
                if ((r + c) % 2 == 0) evenBgs.add(bg) else oddBgs.add(bg)

                val extracted = patch(x0, y0, sqSize, bg)
                if (extracted == null) {
                    occluded[r][c] = true
                    continue
                }

                patches[r][c] = extracted
                fgFracs[r][c] = extracted.fgFraction
                meanLumas[r][c] = extracted.meanFgLuma
            }
        }

        val medEven = if (evenBgs.isNotEmpty()) medianRgb(evenBgs.toIntArray()) else 0
        val medOdd = if (oddBgs.isNotEmpty()) medianRgb(oddBgs.toIntArray()) else 0

        val lumaThreshold = calibratedLumaThreshold ?: estimateLumaThreshold(fgFracs, meanLumas, occluded)
        val squareColors = Array(8) { r ->
            Array(8) { c ->
                when {
                    occluded[r][c] -> SquareColor.OCCLUDED
                    fgFracs[r][c] < OCC_FG_THRESHOLD -> SquareColor.EMPTY
                    meanLumas[r][c] > lumaThreshold -> SquareColor.WHITE
                    else -> SquareColor.BLACK
                }
            }
        }

        return DetectedBoard(bounds, squareColors, patches, meanLumas, squareBgs, medEven, medOdd)
    }

    /**
     * Checks if `detected` matches the 32-piece standard starting layout.
     * Returns `userIsWhite`, or null if not startpos.
     */
    fun detectStartingOrientation(detected: DetectedBoard): Boolean? {
        val sc = detected.squareColors

        var topWhite = 0
        var topBlack = 0
        for (r in 0..1) {
            for (c in 0..7) {
                when (sc[r][c]) {
                    SquareColor.WHITE -> topWhite++
                    SquareColor.BLACK -> topBlack++
                    SquareColor.EMPTY -> return null
                    SquareColor.OCCLUDED -> Unit
                }
            }
        }

        for (r in 2..5) {
            for (c in 0..7) {
                if (sc[r][c] == SquareColor.WHITE || sc[r][c] == SquareColor.BLACK) {
                    return null
                }
            }
        }

        var botWhite = 0
        var botBlack = 0
        for (r in 6..7) {
            for (c in 0..7) {
                when (sc[r][c]) {
                    SquareColor.WHITE -> botWhite++
                    SquareColor.BLACK -> botBlack++
                    SquareColor.EMPTY -> return null
                    SquareColor.OCCLUDED -> Unit
                }
            }
        }

        if (topBlack >= 15 && topWhite == 0 && botWhite >= 15 && botBlack == 0) {
            return true
        }
        if (topWhite >= 15 && topBlack == 0 && botBlack >= 15 && botWhite == 0) {
            return false
        }
        return null
    }

    /**
     * Calibrates luma split and per-piece templates directly from the current starting position.
     */
    fun calibrateFromStartingPosition(detected: DetectedBoard, userIsWhite: Boolean) {
        activeTemplates.clear()
        hasLiveStartCalibration = true

        var topLumaSum = 0f
        var topCount = 0
        var botLumaSum = 0f
        var botCount = 0
        for (c in 0..7) {
            // A game first seen a move or two in has empty squares here: they say nothing about the pieces.
            for (r in 0..1) {
                if (detected.squareColors[r][c] != SquareColor.OCCLUDED && detected.squareColors[r][c] != SquareColor.EMPTY) {
                    topLumaSum += detected.meanFgLuma[r][c]
                    topCount++
                }
            }
            for (r in 6..7) {
                if (detected.squareColors[r][c] != SquareColor.OCCLUDED && detected.squareColors[r][c] != SquareColor.EMPTY) {
                    botLumaSum += detected.meanFgLuma[r][c]
                    botCount++
                }
            }
        }
        if (topCount > 0 && botCount > 0) {
            calibratedLumaThreshold = ((topLumaSum / topCount) + (botLumaSum / botCount)) / 2f
        }

        val backWhite = charArrayOf('R', 'N', 'B', 'Q', 'K', 'B', 'N', 'R')
        val backBlack = charArrayOf('r', 'n', 'b', 'q', 'k', 'b', 'n', 'r')

        for (c in 0..7) {
            val mappings = if (userIsWhite) {
                listOf(
                    Triple(0, c, backBlack[c]),
                    Triple(1, c, 'p'),
                    Triple(6, c, 'P'),
                    Triple(7, c, backWhite[c])
                )
            } else {
                listOf(
                    Triple(0, c, backWhite[7 - c]),
                    Triple(1, c, 'P'),
                    Triple(6, c, 'p'),
                    Triple(7, c, backBlack[7 - c])
                )
            }

            for ((r, col, piece) in mappings) {
                if (detected.squareColors[r][col] == SquareColor.EMPTY) continue
                val patch = detected.patches[r][col] ?: continue
                val list = activeTemplates.getOrPut(piece) { mutableListOf() }
                list.add(PieceTemplate(patch.diffVec, patch.gradVec))
                list.add(PieceTemplate(mirrorHorizontal(patch.diffVec), mirrorHorizontal(patch.gradVec)))
            }
        }
    }

    /**
     * Reconstructs the full chess board, orientation, and side-to-move mid-game without needing move 1,
     * using live calibrated templates if available, or built-in Chess.com Neo / Classic templates.
     */
    fun reconstructBoardMidGame(detected: DetectedBoard): MidGameReconstruction? {
        val whiteRows = mutableListOf<Int>()
        val blackRows = mutableListOf<Int>()

        for (r in 0..7) {
            for (c in 0..7) {
                when (detected.squareColors[r][c]) {
                    SquareColor.WHITE -> whiteRows.add(r)
                    SquareColor.BLACK -> blackRows.add(r)
                    else -> Unit
                }
            }
        }

        if (whiteRows.isEmpty() || blackRows.isEmpty()) return null
        if (whiteRows.size > 16 || blackRows.size > 16) return null

        val userIsWhite = (whiteRows.sum().toFloat() / whiteRows.size) >= (blackRows.sum().toFloat() / blackRows.size)

        val candidates = mutableListOf<Pair<String, Map<Char, List<PieceTemplate>>>>()
        if (activeTemplates.isNotEmpty()) {
            candidates.add("calibrated" to activeTemplates)
        }
        if (neoTemplates.isNotEmpty()) {
            candidates.add("neo" to neoTemplates)
        }
        if (classicTemplates.isNotEmpty()) {
            candidates.add("classic" to classicTemplates)
        }

        var bestResult: MidGameReconstruction? = null
        var bestThemeTemplates: Map<Char, List<PieceTemplate>>? = null

        for ((themeName, bank) in candidates) {
            val attempt = attemptReconstruction(detected, userIsWhite, themeName, bank) ?: continue
            if (bestResult == null || attempt.avgScore > bestResult.avgScore) {
                bestResult = attempt
                bestThemeTemplates = bank
            }
        }

        val chosen = bestResult ?: return null
        if (chosen.avgScore < MIN_MIDGAME_THEME_SCORE) {
            Log.d(TAG, "Mid-game reconstruction confidence too low (${chosen.avgScore} on ${chosen.themeName})")
            return null
        }

        // Adopt the winning theme bank if we don't yet have a live start-position calibration,
        // or if a built-in bank clearly outperformed an old app's calibration.
        if (bestThemeTemplates != null && (!hasLiveStartCalibration || chosen.themeName != "calibrated")) {
            activeTemplates.clear()
            for ((k, v) in bestThemeTemplates) {
                activeTemplates[k] = v.toMutableList()
            }
            if (chosen.themeName != "calibrated") {
                hasLiveStartCalibration = false
            }
        }

        return chosen
    }

    private fun attemptReconstruction(
        detected: DetectedBoard,
        userIsWhite: Boolean,
        themeName: String,
        bank: Map<Char, List<PieceTemplate>>
    ): MidGameReconstruction? {
        data class CellScore(val r: Int, val c: Int, val sq: String, val isWhite: Boolean, val patch: SquarePatch)

        val occupied = mutableListOf<CellScore>()
        for (r in 0..7) {
            for (c in 0..7) {
                val sc = detected.squareColors[r][c]
                if (sc != SquareColor.WHITE && sc != SquareColor.BLACK) continue
                val patch = detected.patches[r][c] ?: return null
                val sq = rowColToSquare(r, c, userIsWhite)
                occupied.add(CellScore(r, c, sq, sc == SquareColor.WHITE, patch))
            }
        }

        val whites = occupied.filter { it.isWhite }
        val blacks = occupied.filter { !it.isWhite }
        if (whites.isEmpty() || blacks.isEmpty()) return null

        // Pick exactly 1 White King and 1 Black King (the cell with highest King similarity)
        val whiteKingCell = whites.maxByOrNull { scorePiece(it.patch, 'K', bank) } ?: return null
        val blackKingCell = blacks.maxByOrNull { scorePiece(it.patch, 'k', bank) } ?: return null

        val board = HashMap<String, Char>(occupied.size)
        var scoreSum = 0f

        board[whiteKingCell.sq] = 'K'
        scoreSum += scorePiece(whiteKingCell.patch, 'K', bank)
        board[blackKingCell.sq] = 'k'
        scoreSum += scorePiece(blackKingCell.patch, 'k', bank)

        for (cell in occupied) {
            if (cell === whiteKingCell || cell === blackKingCell) continue
            val rank = cell.sq[1]
            val cands = if (cell.isWhite) {
                if (rank == '1' || rank == '8') charArrayOf('Q', 'R', 'B', 'N') else charArrayOf('P', 'Q', 'R', 'B', 'N')
            } else {
                if (rank == '1' || rank == '8') charArrayOf('q', 'r', 'b', 'n') else charArrayOf('p', 'q', 'r', 'b', 'n')
            }
            var bestP = cands[0]
            var bestS = -1f
            for (p in cands) {
                val sc = scorePiece(cell.patch, p, bank)
                if (sc > bestS) {
                    bestS = sc
                    bestP = p
                }
            }
            board[cell.sq] = bestP
            scoreSum += bestS
        }

        if (!ChessBoardState.isValidBoardState(board)) return null

        val sideToMoveIsWhite = inferSideToMoveFromHighlights(detected, userIsWhite) ?: userIsWhite
        val avgScore = scoreSum / occupied.size.toFloat()
        return MidGameReconstruction(board, userIsWhite, sideToMoveIsWhite, avgScore, themeName)
    }

    /**
     * Infers who moved last from Chess.com's 2 highlighted last-move squares, and returns `!lastMover`.
     */
    private fun inferSideToMoveFromHighlights(detected: DetectedBoard, userIsWhite: Boolean): Boolean? {
        data class HighlightCell(val dist: Int, val color: SquareColor)

        val highlights = mutableListOf<HighlightCell>()
        for (r in 0..7) {
            for (c in 0..7) {
                val sc = detected.squareColors[r][c]
                if (sc == SquareColor.OCCLUDED) continue
                val med = if ((r + c) % 2 == 0) detected.medianEvenBg else detected.medianOddBg
                val bg = detected.squareBgs[r][c]
                if (bg == 0 || med == 0) continue
                val d = colorDist(bg, med)
                if (d > 25) {
                    highlights.add(HighlightCell(d, sc))
                }
            }
        }

        if (highlights.size < 2) return null
        highlights.sortByDescending { it.dist }
        val topTwo = highlights.take(2)
        val hasEmpty = topTwo.any { it.color == SquareColor.EMPTY }
        val movedPiece = topTwo.firstOrNull { it.color == SquareColor.WHITE || it.color == SquareColor.BLACK }
        if (hasEmpty && movedPiece != null) {
            val lastMovedWhite = (movedPiece.color == SquareColor.WHITE)
            return !lastMovedWhite
        }
        return null
    }

    private fun scorePiece(patch: SquarePatch, piece: Char, bank: Map<Char, List<PieceTemplate>>): Float {
        val tmpls = bank[piece] ?: return -1f
        var best = -1f
        for (t in tmpls) {
            val sc = 0.35f * cosine(patch.diffVec, t.diffVec) + 0.65f * cosine(patch.gradVec, t.gradVec)
            if (sc > best) best = sc
        }
        return best
    }

    /**
     * Classifies a square patch among candidate piece chars (e.g., Q/R/B/N for promotion).
     */
    fun classifyPiece(patch: SquarePatch?, candidates: CharArray, fallback: Char): Char {
        if (patch == null || activeTemplates.isEmpty()) return fallback
        var bestPiece = fallback
        var bestScore = -1f
        for (p in candidates) {
            val sc = scorePiece(patch, p, activeTemplates)
            if (sc > bestScore) {
                bestScore = sc
                bestPiece = p
            }
        }
        return bestPiece
    }

    /**
     * Infers the new board state after a move from `prevBoard` using observed occupancy & colors.
     */
    fun inferNextBoardForSingleMove(
        prevBoard: Map<String, Char>,
        detected: DetectedBoard,
        userIsWhite: Boolean,
        moverIsWhite: Boolean,
        enPassantTarget: String? = null
    ): Map<String, Char>? {
        val obs = resolveColorGrid(prevBoard, detected, userIsWhite)
        val moverColor = if (moverIsWhite) SquareColor.WHITE else SquareColor.BLACK

        val emptied = mutableListOf<String>()
        val filledByMover = mutableListOf<String>()
        val otherDiffs = mutableListOf<String>()

        for (file in 'a'..'h') {
            for (rank in '1'..'8') {
                val sq = "$file$rank"
                val (r, c) = squareToRowCol(sq, userIsWhite)
                val prevC = pieceToSquareColor(prevBoard[sq])
                val obsC = obs[r][c]
                if (prevC != obsC) {
                    when {
                        prevC == moverColor && obsC == SquareColor.EMPTY -> emptied.add(sq)
                        obsC == moverColor && prevC != moverColor -> filledByMover.add(sq)
                        else -> otherDiffs.add(sq)
                    }
                }
            }
        }

        // 1. Castling
        if (emptied.size == 2 && filledByMover.size == 2 && otherDiffs.isEmpty()) {
            val candidates = if (moverIsWhite) {
                listOf(MoveResult("e1", "g1", "e1g1", 'K'), MoveResult("e1", "c1", "e1c1", 'K'))
            } else {
                listOf(MoveResult("e8", "g8", "e8g8", 'k'), MoveResult("e8", "c8", "e8c8", 'k'))
            }
            for (move in candidates) {
                val next = ChessBoardState.applyMove(prevBoard, move)
                if (ChessBoardState.detectMove(prevBoard, next, moverIsWhite) != null &&
                    matchesColorGrid(next, obs, userIsWhite)
                ) {
                    return next
                }
            }
            return null
        }

        // 2. En passant (validate enPassantTarget when known; fixes N9)
        if (emptied.size == 1 && filledByMover.size == 1 && otherDiffs.size == 1) {
            val from = emptied[0]
            val to = filledByMover[0]
            val captured = otherDiffs[0]
            val movedPiece = prevBoard[from] ?: return null
            if (((movedPiece == 'P' && moverIsWhite) || (movedPiece == 'p' && !moverIsWhite)) &&
                captured == "${to[0]}${from[1]}" &&
                (enPassantTarget == null || enPassantTarget == to)
            ) {
                val move = MoveResult(from, to, "$from$to", movedPiece)
                val next = ChessBoardState.applyMove(prevBoard, move)
                if (ChessBoardState.detectMove(prevBoard, next, moverIsWhite) != null) {
                    return next
                }
            }
            return null
        }

        // 3. Standard move, capture, or promotion
        if (emptied.size == 1 && filledByMover.size == 1 && otherDiffs.isEmpty()) {
            val from = emptied[0]
            val to = filledByMover[0]
            val movedPiece = prevBoard[from] ?: return null
            val isPromotion = (movedPiece == 'P' && to[1] == '8') || (movedPiece == 'p' && to[1] == '1')
            val promoUciSuffix = if (isPromotion) {
                val (tr, tc) = squareToRowCol(to, userIsWhite)
                val cands = if (moverIsWhite) charArrayOf('Q', 'R', 'B', 'N') else charArrayOf('q', 'r', 'b', 'n')
                val defaultPromo = if (moverIsWhite) 'Q' else 'q'
                classifyPiece(detected.patches[tr][tc], cands, defaultPromo).lowercaseChar().toString()
            } else {
                ""
            }
            val move = MoveResult(from, to, "$from$to$promoUciSuffix", movedPiece)
            val next = ChessBoardState.applyMove(prevBoard, move)
            if (ChessBoardState.detectMove(prevBoard, next, moverIsWhite) != null) {
                return next
            }
        }

        return null
    }

    fun matchesObservedColors(
        board: Map<String, Char>,
        detected: DetectedBoard,
        userIsWhite: Boolean
    ): Boolean {
        for (file in 'a'..'h') {
            for (rank in '1'..'8') {
                val sq = "$file$rank"
                val (r, c) = squareToRowCol(sq, userIsWhite)
                val obs = detected.squareColors[r][c]
                if (obs == SquareColor.OCCLUDED) continue
                if (obs != pieceToSquareColor(board[sq])) return false
            }
        }
        return true
    }

    fun countColorDiffs(
        prevBoard: Map<String, Char>,
        detected: DetectedBoard,
        userIsWhite: Boolean
    ): Int {
        var diffs = 0
        for (file in 'a'..'h') {
            for (rank in '1'..'8') {
                val sq = "$file$rank"
                val (r, c) = squareToRowCol(sq, userIsWhite)
                val obs = detected.squareColors[r][c]
                if (obs == SquareColor.OCCLUDED) continue
                if (obs != pieceToSquareColor(prevBoard[sq])) diffs++
            }
        }
        return diffs
    }

    fun inferNextBoardForTwoMoves(
        prevBoard: Map<String, Char>,
        detected: DetectedBoard,
        userIsWhite: Boolean,
        firstMoverIsWhite: Boolean
    ): Triple<MoveResult, MoveResult, Map<String, Char>>? {
        lastPairWasRecapture = false
        val obs = resolveColorGrid(prevBoard, detected, userIsWhite)
        val diffs = countColorDiffs(prevBoard, detected, userIsWhite)
        if (diffs !in 2..8) return null

        val changedSquares = mutableSetOf<String>()
        for (file in 'a'..'h') {
            for (rank in '1'..'8') {
                val sq = "$file$rank"
                val (r, c) = squareToRowCol(sq, userIsWhite)
                if (obs[r][c] != pieceToSquareColor(prevBoard[sq])) {
                    changedSquares.add(sq)
                }
            }
        }

        val fromCandidates = prevBoard.entries
            .filter { it.value.isUpperCase() == firstMoverIsWhite }
            .map { it.key }
            .filter { changedSquares.contains(it) }

        val toCandidates = HashSet<String>(changedSquares)
        if (firstMoverIsWhite && prevBoard["e1"] == 'K') {
            toCandidates.add("g1")
            toCandidates.add("c1")
        } else if (!firstMoverIsWhite && prevBoard["e8"] == 'k') {
            toCandidates.add("g8")
            toCandidates.add("c8")
        }

        for (from in fromCandidates) {
            val piece = prevBoard[from] ?: continue
            for (to in toCandidates) {
                if (from == to) continue
                val destPiece = prevBoard[to]
                if (destPiece != null && destPiece.isUpperCase() == firstMoverIsWhite) continue

                val isPromo = (piece == 'P' && to[1] == '8') || (piece == 'p' && to[1] == '1')
                val firstUci = if (isPromo) {
                    // Only infer promotion in a 2-move batch when the promoted piece remains untouched on `to`
                    // and templates are calibrated to classify it; otherwise fail closed instead of guessing 'q' (fixes S3).
                    val (tr, tc) = squareToRowCol(to, userIsWhite)
                    val promoCands = if (firstMoverIsWhite) charArrayOf('Q', 'R', 'B', 'N') else charArrayOf('q', 'r', 'b', 'n')
                    val defaultPromo = if (firstMoverIsWhite) 'Q' else 'q'
                    if (activeTemplates.isEmpty() || obs[tr][tc] != (if (firstMoverIsWhite) SquareColor.WHITE else SquareColor.BLACK)) {
                        continue
                    }
                    val promoChar = classifyPiece(detected.patches[tr][tc], promoCands, defaultPromo).lowercaseChar()
                    "$from$to$promoChar"
                } else {
                    "$from$to"
                }
                val firstMove = MoveResult(from, to, firstUci, piece)
                val midBoard = ChessBoardState.applyMove(prevBoard, firstMove)
                if (ChessBoardState.detectMove(prevBoard, midBoard, firstMoverIsWhite) == null) continue

                val finalBoard = inferNextBoardForSingleMove(midBoard, detected, userIsWhite, !firstMoverIsWhite)
                if (finalBoard != null) {
                    val secondMove = ChessBoardState.detectMove(midBoard, finalBoard, !firstMoverIsWhite)
                    if (secondMove != null) {
                        if (isPromo && (secondMove.to == to || secondMove.from == to)) {
                            continue
                        }
                        return Triple(firstMove, secondMove, finalBoard)
                    }
                }
            }
        }
        return inferCaptureAndRecapture(prevBoard, detected, userIsWhite, firstMoverIsWhite, changedSquares, fromCandidates)
    }

    /** F3: true when the last pair found by [inferNextBoardForTwoMoves] was a capture and a recapture on one square. */
    @Volatile
    var lastPairWasRecapture = false
        private set

    /**
     * F3: after exd5 Qxd5, d5 holds a black piece before and after, so the search above never tries it. Try the squares
     * the second mover held and still holds: the first mover captures there and the second retakes there. Only one pair
     * may fit; with more, nothing is guessed (as before).
     */
    private fun inferCaptureAndRecapture(
        prevBoard: Map<String, Char>,
        detected: DetectedBoard,
        userIsWhite: Boolean,
        firstMoverIsWhite: Boolean,
        changedSquares: Set<String>,
        fromCandidates: List<String>
    ): Triple<MoveResult, MoveResult, Map<String, Char>>? {
        lastPairWasRecapture = false
        val targets = prevBoard.entries.filter { it.value.isUpperCase() != firstMoverIsWhite && it.key !in changedSquares }.map { it.key }
        var found: Triple<MoveResult, MoveResult, Map<String, Char>>? = null
        var count = 0
        for (from in fromCandidates) {
            val piece = prevBoard[from] ?: continue
            for (to in targets) {
                if ((piece == 'P' && to[1] == '8') || (piece == 'p' && to[1] == '1')) continue // no promotion guesses
                val firstMove = MoveResult(from, to, "$from$to", piece)
                val midBoard = ChessBoardState.applyMove(prevBoard, firstMove)
                if (ChessBoardState.detectMove(prevBoard, midBoard, firstMoverIsWhite) == null) continue
                val finalBoard = inferNextBoardForSingleMove(midBoard, detected, userIsWhite, !firstMoverIsWhite) ?: continue
                val secondMove = ChessBoardState.detectMove(midBoard, finalBoard, !firstMoverIsWhite) ?: continue
                if (secondMove.to != to) continue
                count++
                if (count > 1) return null
                found = Triple(firstMove, secondMove, finalBoard)
            }
        }
        if (found != null) lastPairWasRecapture = true
        return found
    }

    private fun resolveColorGrid(
        prevBoard: Map<String, Char>,
        detected: DetectedBoard,
        userIsWhite: Boolean
    ): Array<Array<SquareColor>> {
        return Array(8) { r ->
            Array(8) { c ->
                val obs = detected.squareColors[r][c]
                if (obs == SquareColor.OCCLUDED) {
                    val sq = rowColToSquare(r, c, userIsWhite)
                    pieceToSquareColor(prevBoard[sq])
                } else {
                    obs
                }
            }
        }
    }

    private fun matchesColorGrid(
        board: Map<String, Char>,
        grid: Array<Array<SquareColor>>,
        userIsWhite: Boolean
    ): Boolean {
        for (file in 'a'..'h') {
            for (rank in '1'..'8') {
                val sq = "$file$rank"
                val (r, c) = squareToRowCol(sq, userIsWhite)
                if (grid[r][c] != pieceToSquareColor(board[sq])) return false
            }
        }
        return true
    }

    private fun pieceToSquareColor(piece: Char?): SquareColor {
        return when {
            piece == null -> SquareColor.EMPTY
            piece.isUpperCase() -> SquareColor.WHITE
            else -> SquareColor.BLACK
        }
    }

    private fun squareToRowCol(sq: String, userIsWhite: Boolean): Pair<Int, Int> {
        val fileIdx = sq[0] - 'a'
        val rankIdx = sq[1] - '1'
        val col = if (userIsWhite) fileIdx else 7 - fileIdx
        val row = if (userIsWhite) 7 - rankIdx else rankIdx
        return Pair(row, col)
    }

    private fun rowColToSquare(row: Int, col: Int, userIsWhite: Boolean): String {
        val file = if (userIsWhite) ('a' + col) else ('h' - col)
        val rank = if (userIsWhite) ('8' - row) else ('1' + row)
        return "$file$rank"
    }

    // The board reader below works on any picture it can ask for "pixel number i", counting `stride` a row. It is compiled
    // twice: for 1.3.0's copy of the screen (an array), and for the captured picture itself (C2).

    private fun findBounds(pixels: IntArray, w: Int, h: Int): Rect? = findBoardBounds(
        w, h, w, { pixels[it] },
        { left, top, bw -> scoreAt(pixels, w, h, left, top, bw) },
        { left, approxTop, bw -> topAt(pixels, w, h, left, approxTop, bw) },
        { approxLeft, top, bw -> leftAt(pixels, w, h, approxLeft, top, bw) }
    )

    private fun scoreAt(pixels: IntArray, w: Int, h: Int, left: Int, top: Int, bw: Int): Float =
        scoreCandidate(w, h, w, left, top, bw) { pixels[it] }

    private fun topAt(pixels: IntArray, w: Int, h: Int, left: Int, approxTop: Int, bw: Int): Int =
        refineBoardTop(w, h, w, left, approxTop, bw) { pixels[it] }

    private fun leftAt(pixels: IntArray, w: Int, h: Int, approxLeft: Int, top: Int, bw: Int): Int =
        refineBoardLeft(w, h, w, approxLeft, top, bw) { pixels[it] }

    private fun backgroundAt(pixels: IntArray, w: Int, h: Int, x0: Float, y0: Float, s: Float, bubbleRect: Rect?, arrowMask: OverlayArrowMask?): Int? =
        sampleSquareBackground(w, h, w, x0, y0, s, bubbleRect, arrowMask) { pixels[it] }

    private fun patchAt(pixels: IntArray, w: Int, h: Int, x0: Float, y0: Float, s: Float, bg: Int, bubbleRect: Rect?, arrowMask: OverlayArrowMask?): SquarePatch? =
        extractSquarePatch(w, h, w, x0, y0, s, bg, bubbleRect, arrowMask) { pixels[it] }

    private fun findBounds(frame: DirectFrame, w: Int, h: Int): Rect? = findBoardBounds(
        w, h, frame.stride, { frame.at(it) },
        { left, top, bw -> scoreAt(frame, w, h, left, top, bw) },
        { left, approxTop, bw -> topAt(frame, w, h, left, approxTop, bw) },
        { approxLeft, top, bw -> leftAt(frame, w, h, approxLeft, top, bw) }
    )

    private fun scoreAt(frame: DirectFrame, w: Int, h: Int, left: Int, top: Int, bw: Int): Float =
        scoreCandidate(w, h, frame.stride, left, top, bw) { frame.at(it) }

    private fun topAt(frame: DirectFrame, w: Int, h: Int, left: Int, approxTop: Int, bw: Int): Int =
        refineBoardTop(w, h, frame.stride, left, approxTop, bw) { frame.at(it) }

    private fun leftAt(frame: DirectFrame, w: Int, h: Int, approxLeft: Int, top: Int, bw: Int): Int =
        refineBoardLeft(w, h, frame.stride, approxLeft, top, bw) { frame.at(it) }

    private fun backgroundAt(frame: DirectFrame, w: Int, h: Int, x0: Float, y0: Float, s: Float, bubbleRect: Rect?, arrowMask: OverlayArrowMask?): Int? =
        sampleSquareBackground(w, h, frame.stride, x0, y0, s, bubbleRect, arrowMask) { frame.at(it) }

    private fun patchAt(frame: DirectFrame, w: Int, h: Int, x0: Float, y0: Float, s: Float, bg: Int, bubbleRect: Rect?, arrowMask: OverlayArrowMask?): SquarePatch? =
        extractSquarePatch(w, h, frame.stride, x0, y0, s, bg, bubbleRect, arrowMask) { frame.at(it) }

    private inline fun scoreCandidate(w: Int, h: Int, stride: Int, left: Int, top: Int, bw: Int, at: (Int) -> Int): Float {
        val evenColors = evenColorsBuf
        val oddColors = oddColorsBuf
        val s = bw / 8f
        if (s < 40f || left < -16 || top < 0 || left + 7.4f * s > w || top + 7.8f * s > h) return Float.NEGATIVE_INFINITY

        var ei = 0
        var oi = 0
        for (r in 0..7) {
            val sy = (top + (r + 0.08f) * s).toInt().coerceIn(0, h - 1)
            val rowOff = sy * stride
            for (c in 0..7) {
                val sx = (left + (c + 0.08f) * s).toInt().coerceIn(0, w - 1)
                val px = at(rowOff + sx)
                if ((r + c) % 2 == 0) evenColors[ei++] = px else oddColors[oi++] = px
            }
        }

        val medE = medianRgb(evenColors)
        val medO = medianRgb(oddColors)
        if (colorDist(medE, medO) < 38) return Float.NEGATIVE_INFINITY

        var matchE = 0
        var matchO = 0
        for (i in 0..31) {
            if (colorDist(evenColors[i], medE) < 45) matchE++
            if (colorDist(oddColors[i], medO) < 45) matchO++
        }
        if (matchE < 24 || matchO < 24) return Float.NEGATIVE_INFINITY

        var gridJumps = 0
        for (r in 2..5) {
            val sy = (top + (r + 0.10f) * s).toInt().coerceIn(0, h - 1)
            val rowOff = sy * stride
            for (c in 1..7) {
                val bx = (left + c * s).toInt()
                if (bx in 4 until (w - 4) && colorDist(at(rowOff + bx - 4), at(rowOff + bx + 4)) > 35) {
                    gridJumps++
                }
            }
        }
        if (gridJumps < 18) return Float.NEGATIVE_INFINITY

        var hJumps = 0
        val cols = intArrayOf(0, 2, 4, 6)
        for (c in cols) {
            val sx = (left + (c + 0.10f) * s).toInt().coerceIn(0, w - 1)
            for (r in 1..7) {
                val by = (top + r * s).toInt()
                if (by in 4 until (h - 4) && colorDist(at((by - 4) * stride + sx), at((by + 4) * stride + sx)) > 35) {
                    hJumps++
                }
            }
        }
        if (hJumps < 18) return Float.NEGATIVE_INFINITY

        return (matchE + matchO) * 10f + gridJumps * 5f + hJumps * 5f
    }

    private inline fun findBoardBounds(
        w: Int,
        h: Int,
        stride: Int,
        at: (Int) -> Int,
        score: (left: Int, top: Int, bw: Int) -> Float,
        refineTop: (left: Int, approxTop: Int, bw: Int) -> Int,
        refineLeft: (approxLeft: Int, top: Int, bw: Int) -> Int
    ): Rect? {
        var bestLeft = 0
        var bestTop = -1
        var bestSize = 0
        var bestScore = Float.NEGATIVE_INFINITY

        // 1. Fast path: full-width board (left=0, size=w)
        val yMinFull = (h * 0.10f).toInt()
        val yMaxFull = (h * 0.90f - w).toInt()
        var top = yMinFull
        while (top <= yMaxFull) {
            val sc = score(0, top, w)
            if (sc > bestScore) {
                bestScore = sc
                bestLeft = 0
                bestTop = top
                bestSize = w
            }
            top += 4
        }

        // 2. General path: boards with side margins, eval bars, coordinate labels, or slight right-edge clip
        if (bestTop == -1) {
            val bucketSeen = HashSet<Long>()
            val candidates = mutableListOf<Pair<Int, Int>>()
            val minSq = w * 0.075f
            val maxSq = w * 0.14f

            var y = (h * 0.12f).toInt()
            val yEnd = (h * 0.88f).toInt()
            while (y < yEnd) {
                val rowOff = y * stride
                val runStarts = runStartsBuf
                val runEnds = runEndsBuf
                val runColors = runColorsBuf
                var runCount = 0

                var rx = 0
                var startC = at(rowOff)
                var x = 2
                while (x < w && runCount < 63) {
                    val c = at(rowOff + x)
                    if (colorDist(c, startC) > 32) {
                        if (x - rx >= 20) {
                            runStarts[runCount] = rx
                            runEnds[runCount] = x
                            runColors[runCount] = startC
                            runCount++
                        }
                        rx = x
                        startC = c
                    }
                    x += 2
                }
                if (w - rx >= 20 && runCount < 64) {
                    runStarts[runCount] = rx
                    runEnds[runCount] = w
                    runColors[runCount] = startC
                    runCount++
                }

                for (i in 0..(runCount - 6)) {
                    var contiguous = true
                    for (k in 0..4) {
                        if (abs(runStarts[i + k + 1] - runEnds[i + k]) > 4) {
                            contiguous = false
                            break
                        }
                    }
                    if (!contiguous) continue

                    var sumW = 0
                    for (k in 0..5) sumW += (runEnds[i + k] - runStarts[i + k])
                    val avgS = sumW / 6f
                    if (avgS < minSq || avgS > maxSq) continue

                    var uniform = true
                    for (k in 0..5) {
                        if (abs((runEnds[i + k] - runStarts[i + k]) - avgS) > avgS * 0.18f) {
                            uniform = false
                            break
                        }
                    }
                    if (!uniform) continue

                    val c0 = runColors[i]
                    val c1 = runColors[i + 1]
                    if (colorDist(c0, c1) < 38) continue

                    var altOk = 0
                    for (k in 0..5) {
                        val expected = if (k % 2 == 0) c0 else c1
                        if (colorDist(runColors[i + k], expected) < 40) altOk++
                    }
                    if (altOk == 6) {
                        val candSize = (avgS * 8f).toInt().let { ((it + 4) / 8) * 8 }
                        val candLefts = intArrayOf((runStarts[i] - avgS).toInt(), runStarts[i])
                        for (cl in candLefts) {
                            if (cl >= -16 && cl + 7.4f * avgS <= w && candSize >= 240) {
                                val key = (((cl + 32) / 6).toLong() shl 16) or (candSize / 8).toLong()
                                if (bucketSeen.add(key)) {
                                    candidates.add(Pair(cl, candSize))
                                }
                            }
                        }
                    }
                }
                y += 16
            }

            for ((candLeft, candSize) in candidates) {
                val yMin = (h * 0.10f).toInt()
                val yMax = (h * 0.90f - candSize * 0.9f).toInt()
                var t = yMin
                while (t <= yMax) {
                    val sc = score(candLeft, t, candSize)
                    if (sc > bestScore) {
                        bestScore = sc
                        bestLeft = candLeft
                        bestTop = t
                        bestSize = candSize
                    }
                    t += 4
                }
            }
        }

        if (bestTop == -1 || bestSize <= 0) return null

        val refinedTop = refineTop(bestLeft, bestTop, bestSize)
        val refinedLeft = if (bestLeft == 0 && bestSize == w) 0 else refineLeft(bestLeft, refinedTop, bestSize)
        return Rect(refinedLeft, refinedTop, refinedLeft + bestSize, refinedTop + bestSize)
    }

    private inline fun refineBoardTop(w: Int, h: Int, stride: Int, left: Int, approxTop: Int, bw: Int, at: (Int) -> Int): Int {
        val s = bw / 8f
        val start = max(2, approxTop - 8)
        val end = min(h - bw - 1, approxTop + 8)
        var bestTop = approxTop
        var bestJump = -1

        for (t in start..end) {
            var jump = 0
            val insideOff = t * stride
            val aboveOff = (t - 2) * stride
            for (c in 0..7) {
                val sx = (left + (c + 0.15f) * s).toInt().coerceIn(0, w - 1)
                jump += colorDist(at(insideOff + sx), at(aboveOff + sx))
            }
            if (jump > bestJump) {
                bestJump = jump
                bestTop = t
            }
        }
        return bestTop
    }

    private inline fun refineBoardLeft(w: Int, h: Int, stride: Int, approxLeft: Int, top: Int, bw: Int, at: (Int) -> Int): Int {
        val s = bw / 8f
        val start = max(2, approxLeft - 8)
        val end = min(w - bw - 1, approxLeft + 8)
        var bestLeft = approxLeft
        var bestJump = -1

        for (l in start..end) {
            var jump = 0
            for (r in 0..7) {
                val sy = (top + (r + 0.15f) * s).toInt().coerceIn(0, h - 1)
                val rowOff = sy * stride
                jump += colorDist(at(rowOff + l), at(rowOff + l - 2))
            }
            if (jump > bestJump) {
                bestJump = jump
                bestLeft = l
            }
        }
        return bestLeft
    }

    private inline fun sampleSquareBackground(
        w: Int,
        h: Int,
        stride: Int,
        x0: Float,
        y0: Float,
        s: Float,
        bubbleRect: Rect?,
        arrowMask: OverlayArrowMask?,
        at: (Int) -> Int
    ): Int? {
        val samples = bgSamplesBuf
        var count = 0

        for (oyIdx in 0..1) {
            val oy = if (oyIdx == 0) 0.08f else 0.92f
            val py = (y0 + oy * s).toInt().coerceIn(0, h - 1)
            val rowOff = py * stride
            for (oxIdx in 0..1) {
                val ox = if (oxIdx == 0) 0.08f else 0.92f
                val px = (x0 + ox * s).toInt().coerceIn(0, w - 1)
                if (bubbleRect != null && bubbleRect.contains(px, py)) continue
                if (arrowMask != null && arrowMask.contains(px.toFloat(), py.toFloat())) continue
                samples[count++] = at(rowOff + px)
            }
        }
        if (count == 0) return null
        return medianRgb(samples, count)
    }

    private inline fun extractSquarePatch(
        w: Int,
        h: Int,
        stride: Int,
        x0: Float,
        y0: Float,
        s: Float,
        bg: Int,
        bubbleRect: Rect?,
        arrowMask: OverlayArrowMask?,
        at: (Int) -> Int
    ): SquarePatch? {
        val diffVec = FloatArray(PATCH_LEN)
        val lumaVec = FloatArray(PATCH_LEN)
        var validPixels = 0
        var fgCount = 0
        var fgLumaSum = 0f
        var fgLumaMin = Float.POSITIVE_INFINITY
        var fgLumaMax = Float.NEGATIVE_INFINITY
        var maxFgDist = 0

        for (gy in 0 until PATCH_N) {
            val fy = (y0 + (0.20f + 0.60f * (gy + 0.5f) / PATCH_N) * s).toInt().coerceIn(0, h - 1)
            val rowOff = fy * stride
            for (gx in 0 until PATCH_N) {
                val fx = (x0 + (0.20f + 0.60f * (gx + 0.5f) / PATCH_N) * s).toInt().coerceIn(0, w - 1)
                val idx = gy * PATCH_N + gx
                if ((bubbleRect != null && bubbleRect.contains(fx, fy)) ||
                    (arrowMask != null && arrowMask.contains(fx.toFloat(), fy.toFloat()))
                ) {
                    lumaVec[idx] = -1f
                    continue
                }
                validPixels++
                val c = at(rowOff + fx)
                val d = colorDist(c, bg)
                val l = luma(c)
                diffVec[idx] = if (d > PIXEL_SILHOUETTE_DIFF_THRESHOLD) 1f else 0f
                lumaVec[idx] = l / 255f
                if (d > PIXEL_FG_DIFF_THRESHOLD) {
                    fgCount++
                    fgLumaSum += l
                    if (l < fgLumaMin) fgLumaMin = l
                    if (l > fgLumaMax) fgLumaMax = l
                    if (d > maxFgDist) maxFgDist = d
                }
            }
        }

        if (validPixels < PATCH_LEN / 3) {
            return null
        }

        val gradVec = FloatArray(PATCH_LEN)
        for (gy in 0 until PATCH_N) {
            for (gx in 0 until PATCH_N) {
                val idx = gy * PATCH_N + gx
                val v = lumaVec[idx]
                if (v < 0f) continue
                val vr = lumaVec[gy * PATCH_N + min(PATCH_N - 1, gx + 1)]
                val vd = lumaVec[min(PATCH_N - 1, gy + 1) * PATCH_N + gx]
                var g = 0f
                if (vr >= 0f) g += abs(vr - v)
                if (vd >= 0f) g += abs(vd - v)
                gradVec[idx] = g
            }
        }

        var fgFrac = fgCount.toFloat() / validPixels.toFloat()
        // Reject Chess.com-style flat translucent legal-move dots on empty squares (CALC on Neo/Classic assets:
        // real pieces have fgFrac >= 0.453 and lumaRange >= 78.9; 14-22% dots have fgFrac ~0.215, lumaRange ~0, maxDist <= 153).
        if (fgCount > 0 && fgFrac >= OCC_FG_THRESHOLD && fgFrac < 0.32f &&
            (fgLumaMax - fgLumaMin) < 30f && maxFgDist < 180
        ) {
            fgFrac = 0f
        }
        val meanFgLuma = if (fgCount > 0) fgLumaSum / fgCount else luma(bg)
        return SquarePatch(diffVec, gradVec, fgFrac, meanFgLuma)
    }

    private fun estimateLumaThreshold(
        fgFracs: Array<FloatArray>,
        meanLumas: Array<FloatArray>,
        occluded: Array<BooleanArray>
    ): Float {
        val occupiedLumas = mutableListOf<Float>()
        for (r in 0..7) {
            for (c in 0..7) {
                if (!occluded[r][c] && fgFracs[r][c] >= OCC_FG_THRESHOLD) {
                    occupiedLumas.add(meanLumas[r][c])
                }
            }
        }
        if (occupiedLumas.size < 2) return DEFAULT_LUMA_THRESHOLD
        occupiedLumas.sort()
        var maxGap = 0f
        var split = DEFAULT_LUMA_THRESHOLD
        for (i in 0 until occupiedLumas.size - 1) {
            val gap = occupiedLumas[i + 1] - occupiedLumas[i]
            if (gap > maxGap) {
                maxGap = gap
                split = (occupiedLumas[i] + occupiedLumas[i + 1]) / 2f
            }
        }
        return if (maxGap >= 25f) split else DEFAULT_LUMA_THRESHOLD
    }

    private fun medianRgb(colors: IntArray, count: Int = colors.size): Int {
        for (i in 0 until count) {
            val c = colors[i]
            medRBuf[i] = Color.red(c)
            medGBuf[i] = Color.green(c)
            medBBuf[i] = Color.blue(c)
        }
        java.util.Arrays.sort(medRBuf, 0, count)
        java.util.Arrays.sort(medGBuf, 0, count)
        java.util.Arrays.sort(medBBuf, 0, count)
        val mid = count / 2
        return Color.rgb(medRBuf[mid], medGBuf[mid], medBBuf[mid])
    }

    private fun colorDist(c1: Int, c2: Int): Int {
        return abs(Color.red(c1) - Color.red(c2)) +
            abs(Color.green(c1) - Color.green(c2)) +
            abs(Color.blue(c1) - Color.blue(c2))
    }

    private fun luma(c: Int): Float {
        return 0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)
    }

    private fun cosine(a: FloatArray, b: FloatArray): Float {
        var dot = 0f
        var na = 0f
        var nb = 0f
        for (i in a.indices) {
            dot += a[i] * b[i]
            na += a[i] * a[i]
            nb += b[i] * b[i]
        }
        val denom = sqrt(na) * sqrt(nb)
        return if (denom > 1e-6f) dot / denom else 0f
    }
}
