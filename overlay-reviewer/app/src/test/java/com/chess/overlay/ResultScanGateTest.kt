package com.chess.overlay

import android.graphics.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ResultScanGateTest {
    private val w = 400
    private val h = 900
    private val board = Rect(0, 200, 400, 600)
    private val px = IntArray(w * h) { 0xFF202020.toInt() }
    private val gate = ResultScanGate(statusBarPx = 24)
    private var now = 1_000L

    private fun paint(r: Rect, color: Int = 0xFFFFFFFF.toInt()) {
        for (y in r.top until r.bottom) for (x in r.left until r.right) px[y * w + x] = color
    }

    private fun check(covered: List<Rect> = emptyList(), moved: List<Rect> = emptyList(), arrowSquares: List<Rect> = emptyList(), arrow: OverlayArrowMask? = null, still: Boolean = false) =
        gate.check({ x, y -> px[y * w + x] }, w, h, board, covered, arrow, arrowSquares, moved, now, still)

    private fun readNothing(covered: List<Rect> = emptyList()) {
        assertTrue(check(covered).readText)
        gate.onNoResultText()
    }

    private fun clocks(my: Long?, opp: Long?, at: Long = now) = ClockReading(
        my, opp, "", "", "", "",
        topClockBox = Rect(320, 170, 390, 190), botClockBox = Rect(320, 610, 390, 630), capturedAtMs = at
    )

    @Test fun firstScanReadsAndSameScreenDoesNot() {
        readNothing()
        assertFalse(check().readText)
        assertEquals(1L, gate.textReads)
        assertEquals(1L, gate.textSkips)
    }

    @Test fun aReadThatFailedIsRepeated() {
        assertTrue(check().readText) // no onNoResultText: it failed
        assertTrue(check().readText)
    }

    @Test fun smallTextAnywhereIsSeen() {
        // A word at 7 sp on a 200 dpi screen is about 8 px high and 30 px wide.
        for (y in 30 until 880 step 37) for (x in 5 until 360 step 41) {
            px.fill(0xFF202020.toInt())
            readNothingOrSame()
            for (gx in x until x + 30 step 3) paint(Rect(gx, y, gx + 2, y + 8), 0xFFE0E0E0.toInt())
            assertTrue("text at $x,$y was missed", check().readText)
            px.fill(0xFF202020.toInt())
        }
    }

    private fun readNothingOrSame() {
        if (check().readText) gate.onNoResultText()
    }

    @Test fun oneShadeOfChangeCounts() {
        readNothing()
        paint(Rect(100, 300, 116, 312), 0xFF212020.toInt())
        assertTrue(check().readText)
    }

    @Test fun textThatWentAndCameBackChangedIsRead() {
        readNothing()
        paint(Rect(100, 700, 200, 720))
        readNothing()
        px.fill(0xFF202020.toInt())
        assertTrue(check().readText)
    }

    @Test fun statusBarAndLastMovesDoNotCount() {
        readNothing()
        paint(Rect(0, 0, 400, 24))
        paint(Rect(50, 250, 100, 300))
        assertFalse(check(moved = listOf(Rect(50, 250, 100, 300))).readText)
        // Accepted for good: still no read once later moves push the square out of the list.
        assertFalse(check().readText)
    }

    @Test fun newThingsOnTheRestOfTheBoardCount() {
        readNothing()
        paint(Rect(50, 250, 350, 400))
        assertTrue(check(moved = listOf(Rect(50, 250, 100, 300))).readText)
    }

    @Test fun whatTheBubbleHidIsReadWhenItMovesAway() {
        val bubble = Rect(300, 800, 380, 870)
        readNothing(covered = listOf(bubble))
        paint(bubble)
        assertFalse(check(covered = listOf(bubble)).readText)
        assertTrue(check().readText)
    }

    @Test fun whatTheArrowOutlineHidIsReadWhenItGoes() {
        val sq = Rect(100, 300, 150, 350)
        assertTrue(check(arrow = OverlayArrowMask(125f, 325f, 125f, 225f, 20f, 6f, 40f, 40f), arrowSquares = listOf(sq)).readText)
        gate.onNoResultText()
        assertTrue(check().readText)
    }

    @Test fun clockDigitsDoNotTriggerAWholeScreenRead() {
        readNothing()
        gate.onClocksRead(clocks(60_000, 50_000), ofCheckedFrame = false)
        paint(Rect(320, 170, 390, 190))
        paint(Rect(320, 610, 390, 630))
        assertFalse(check().readText)
        gate.forgetClocks()
        assertTrue(check().readText)
    }

    @Test fun clocksAreReadOnlyWhenOneCouldBeAtZero() {
        assertTrue(check().readClocks)
        gate.onClocksRead(clocks(20_000, 15_000), ofCheckedFrame = false)
        now += 11_900
        assertFalse(check().readClocks)
        now += 200
        assertTrue(check().readClocks) // 15 s left, less the 3 s margin
    }

    @Test fun lowClocksAreAlwaysRead() {
        gate.onClocksRead(clocks(2_900, 60_000), ofCheckedFrame = false)
        assertTrue(check().readClocks)
    }

    @Test fun aLongClockIsStillReadEvery30Seconds() {
        gate.onClocksRead(clocks(600_000, 600_000), ofCheckedFrame = false)
        now += 29_999
        assertFalse(check().readClocks)
        now += 1
        assertTrue(check().readClocks)
    }

    @Test fun clocksThatStandStillAreReadOnceMore() {
        check()
        gate.onClocksRead(clocks(600_000, 600_000), ofCheckedFrame = true)
        paint(Rect(320, 612, 390, 630)) // it jumped, and may still run
        now += 3_000
        assertFalse(check().readClocks)
        now += 3_000
        assertTrue(check().readClocks) // the strips look as they did 3 s ago
        gate.onClocksRead(clocks(600_000, 600_000), ofCheckedFrame = true)
        now += 3_000
        assertFalse(check().readClocks)
    }

    @Test fun onAStillScreenNoClockRuns() {
        gate.onClocksRead(clocks(600_000, 600_000), ofCheckedFrame = false)
        now += 3_000
        assertTrue(check(still = true).readClocks)
        gate.onClocksRead(clocks(600_000, 600_000), ofCheckedFrame = true)
        now += 3_000
        assertFalse(check(still = true).readClocks)
    }

    @Test fun aClockMovedBackIsNotTrusted() {
        gate.onClocksRead(clocks(600_000, 600_000), ofCheckedFrame = false)
        now -= 5
        assertTrue(check().readClocks)
    }

    @Test fun unreadableClocksAreReadAgainWhenTheirStripChanges() {
        check()
        gate.onClocksRead(clocks(null, 50_000), ofCheckedFrame = true)
        assertFalse(check().readClocks)
        paint(Rect(0, 400, 400, 420)) // on the board, not in a strip
        assertFalse(check().readClocks)
        paint(Rect(320, 612, 390, 630))
        assertTrue(check().readClocks)
    }

    @Test fun unreadableClocksFromAnotherFrameAreAlwaysReadAgain() {
        check()
        gate.onClocksRead(clocks(null, null), ofCheckedFrame = false)
        assertTrue(check().readClocks)
    }

    @Test fun aNewScreenSizeStartsAgain() {
        readNothing()
        assertTrue(gate.check({ _, _ -> 0 }, 900, 400, Rect(200, 0, 600, 400), emptyList(), null, emptyList(), emptyList(), now).readText)
    }
}
