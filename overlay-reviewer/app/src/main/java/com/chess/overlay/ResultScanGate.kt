package com.chess.overlay

import android.graphics.Rect

/**
 * C1. Decides whether a result scan has anything new to read.
 *
 * 1.3.0 reads the whole screen and both clock strips every 3 s and after every move. A read of the same pixels gives the
 * same text, so this gate keeps 1.3.0's scan moments and drops only the reads whose answer is already known:
 *
 *  - Whole screen: skipped while no sampled point has changed since the last whole-screen read that found no result.
 *    Points under the app's own windows are left out and count as new when they come free. Changes that cannot be a
 *    result are accepted without a read: the clock digits, the squares of the last moves and the status bar.
 *  - Clock strips (for 0:00): skipped while they look as they did when a scan last read them. A running clock is read at
 *    every scan, as in 1.3.0: a page reload can make it jump, so an older reading proves nothing about it (F34). Clocks
 *    that stand still are read again when they are low, and every 30 s.
 */
class ResultScanGate(private val statusBarPx: Int) {

    fun interface PixelAt {
        fun argb(x: Int, y: Int): Int
    }

    class Decision(val readText: Boolean, val readClocks: Boolean)

    companion object {
        /** Finer than the strokes of any text a phone shows: a word always covers many points. */
        const val STEP_X = 8
        const val STEP_Y = 6
        /** A clock must be this far from 0:00, on top of the time since it was read, to skip a read. */
        const val CLOCK_MARGIN_MS = 3_000L
        /** Never trust one clock reading longer than this. */
        const val CLOCK_TRUST_MS = 30_000L

        private const val PLAIN: Byte = 0
        private const val ACCEPTED: Byte = 1 // may change without a read
        private const val CLOCK: Byte = 2 // the clock rule looks after these
        private const val HIDDEN: Byte = 3 // the app's own drawing covers these
    }

    private var width = 0
    private var height = 0
    private var cols = 0
    private var rows = 0
    private var seen = IntArray(0) // pixels at the last whole-screen read, per point
    private var known = BooleanArray(0)
    private var now = IntArray(0)
    private var kind = ByteArray(0)

    private var clocksReadAtMs = 0L
    private var clocksMinMs: Long? = null
    private var clockBoxes: List<Rect> = emptyList()
    private var stripsNow: IntArray? = null // the clock strips at the last check
    private var stripsRead: IntArray? = null // ... and as a clock reading knows them
    private var stripTop = 0..0
    private var stripBottom = 0..0

    var textReads = 0L
        private set
    var textSkips = 0L
        private set
    var clockReads = 0L
        private set
    var clockSkips = 0L
        private set

    /**
     * @param pixel       the current frame's pixel at (x, y), `0xAARRGGBB`
     * @param covered     the app's own windows (bubble, message box), as left out by [GameResultReader]
     * @param arrow       the arrow on the board, and [arrowSquares] the two outlined squares
     * @param movedSquares squares the last moves changed
     */
    @Synchronized
    fun check(
        pixel: PixelAt,
        w: Int,
        h: Int,
        board: Rect,
        covered: List<Rect>,
        arrow: OverlayArrowMask?,
        arrowSquares: List<Rect>,
        movedSquares: List<Rect>,
        nowMs: Long
    ): Decision {
        if (w != width || h != height) resize(w, h)
        mark(board, covered, arrow, arrowSquares, movedSquares)

        var news = false
        var i = 0
        for (r in 0 until rows) {
            val y = r * STEP_Y + STEP_Y / 2
            for (c in 0 until cols) {
                val v = pixel.argb(c * STEP_X + STEP_X / 2, y)
                now[i] = v
                if (kind[i] == PLAIN && (!known[i] || seen[i] != v)) news = true
                i++
            }
        }
        if (!news) {
            for (p in now.indices) if (kind[p] == ACCEPTED) {
                seen[p] = now[p]
                known[p] = true
            }
        }

        val clocks = clocksWorthReading(nowMs)
        if (news) textReads++ else textSkips++
        if (clocks) clockReads++ else clockSkips++
        return Decision(news, clocks)
    }

    /** The whole-screen read of the frame last given to [check] worked and found no result. */
    @Synchronized
    fun onNoResultText() {
        for (p in now.indices) if (kind[p] != HIDDEN) {
            seen[p] = now[p]
            known[p] = true
        }
    }

    /** Any clock reading, whether for a move or for a scan. [ofCheckedFrame]: read from the frame last given to [check]. */
    @Synchronized
    fun onClocksRead(reading: ClockReading, ofCheckedFrame: Boolean) {
        if (ofCheckedFrame) stripsRead = stripsNow
        if (reading.bothFound) {
            clocksMinMs = minOf(reading.myClockMs!!, reading.oppClockMs!!)
            clocksReadAtMs = reading.capturedAtMs
            clockBoxes = listOfNotNull(reading.topClockBox, reading.botClockBox)
        } else {
            clocksMinMs = null
            clockBoxes = emptyList()
            if (!ofCheckedFrame) stripsRead = null
        }
    }

    /** New game: other clocks. */
    @Synchronized
    fun forgetClocks() {
        clocksMinMs = null
        clockBoxes = emptyList()
        stripsRead = null
    }

    private fun clocksWorthReading(nowMs: Long): Boolean {
        val strips = IntArray((stripTop.count() + stripBottom.count()) * cols)
        var i = 0
        for (r in stripTop) { System.arraycopy(now, r * cols, strips, i, cols); i += cols }
        for (r in stripBottom) { System.arraycopy(now, r * cols, strips, i, cols); i += cols }
        stripsNow = strips

        val min = clocksMinMs
        val before = stripsRead
        if (min == null) return before == null || !before.contentEquals(strips)
        // A clock needs at least the time it showed to reach 0:00; an increment only adds to that.
        val age = nowMs - clocksReadAtMs
        if (age < 0 || age >= minOf(min - CLOCK_MARGIN_MS, CLOCK_TRUST_MS)) return true
        if (before != null) return !before.contentEquals(strips)
        stripsRead = strips // the clocks were read for a move a moment ago: that reading stands for this look
        return false
    }

    private fun resize(w: Int, h: Int) {
        width = w
        height = h
        cols = w / STEP_X
        rows = h / STEP_Y
        val n = cols * rows
        seen = IntArray(n)
        known = BooleanArray(n)
        now = IntArray(n)
        kind = ByteArray(n)
        stripsNow = null
        stripsRead = null
    }

    private fun mark(board: Rect, covered: List<Rect>, arrow: OverlayArrowMask?, arrowSquares: List<Rect>, moved: List<Rect>) {
        kind.fill(PLAIN)
        fill(0, 0, width, statusBarPx, 0, ACCEPTED)
        for (r in moved) fill(r.left, r.top, r.right, r.bottom, 1, ACCEPTED)
        for (r in clockBoxes) fill(r.left, r.top, r.right, r.bottom, r.height(), CLOCK)
        for (r in covered) fill(r.left, r.top, r.right, r.bottom, 0, HIDDEN)
        if (arrow != null) {
            val pad = arrowSquares.maxOfOrNull { it.width() / 12 } ?: 0 // the outline is drawn on the square's edge
            for (r in arrowSquares) fill(r.left, r.top, r.right, r.bottom, pad, HIDDEN)
            for (y in (board.top / STEP_Y).coerceIn(0, rows) until (board.bottom / STEP_Y + 1).coerceIn(0, rows)) {
                for (x in 0 until cols) {
                    if (arrow.contains((x * STEP_X + STEP_X / 2).toFloat(), (y * STEP_Y + STEP_Y / 2).toFloat())) kind[y * cols + x] = HIDDEN
                }
            }
        }
        val strip = ClockReader.stripHeight(board.width())
        stripTop = gridRows(board.top - strip, board.top)
        stripBottom = gridRows(board.bottom, board.bottom + strip)
    }

    private fun gridRows(top: Int, bottom: Int): IntRange =
        ((top / STEP_Y) - 1).coerceIn(0, rows) until ((bottom / STEP_Y) + 1).coerceIn(0, rows)

    private fun fill(left: Int, top: Int, right: Int, bottom: Int, pad: Int, k: Byte) {
        if (right <= left || bottom <= top) return
        val x0 = ((left - pad) / STEP_X).coerceIn(0, cols)
        val x1 = ((right + pad) / STEP_X + 1).coerceIn(0, cols)
        val y0 = ((top - pad) / STEP_Y).coerceIn(0, rows)
        val y1 = ((bottom + pad) / STEP_Y + 1).coerceIn(0, rows)
        for (y in y0 until y1) java.util.Arrays.fill(kind, y * cols + x0, y * cols + x1, k)
    }
}
