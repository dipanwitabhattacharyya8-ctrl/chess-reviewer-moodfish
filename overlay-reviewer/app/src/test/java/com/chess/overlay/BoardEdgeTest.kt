package com.chess.overlay

import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import android.graphics.Rect
import kotlin.math.abs

/** FP-6: a board near the screen's edge is found where it stands, and never one row off. */
class BoardEdgeTest {
    private val start = DrawnBoard.START

    private fun foundAt(w: Int, h: Int, top: Int, left: Int = 0, size: Int = w) {
        val d = BoardVisionEngine().detectBoard(DrawnBoard.draw(start, w, h, left = left, size = size, top = top), null)
        assertTrue("The board stands at y $top; the app found it at ${d?.bounds?.top}", d != null && abs(d.bounds.top - top) <= 4)
    }

    @Test fun closeToTheTop() { for (top in listOf(400, 320, 241, 170, 110, 0)) foundAt(1440, 3168, top) }

    @Test fun closeToTheBottom() { for (top in listOf(1400, 1500, 1650, 3168 - 1440)) foundAt(1440, 3168, top) }

    @Test fun withSideMarginsCloseToTheTopAndBottom() {
        for (top in listOf(170, 110, 2656 - 1148 - 40)) foundAt(1220, 2656, top, left = 36, size = 1148)
    }

    @Test fun halfOutOfTheScreenIsNoBoard() {
        for (out in listOf(50, 100, 170)) for (top in listOf(-out, 3168 - 1440 + out)) {
            val d = BoardVisionEngine().detectBoard(DrawnBoard.draw(start, 1440, 3168, top = top), null)
            assertNull("A board at y $top is cut off; the app took ${d?.bounds}", d)
        }
    }

    @Test fun cutOffUnderTheStatusOrNavigationBarIsNeverOneRowOff() {
        for (out in 15..180 step 5) for (atTop in listOf(true, false)) {
            val top = if (atTop) 110 - out else 3168 - 110 - 1440 + out
            val b = DrawnBoard.draw(start, 1440, 3168, top = top)
            java.util.Arrays.fill(b.raw(), if (atTop) 0 else (3168 - 110) * 1440, if (atTop) 110 * 1440 else 3168 * 1440, 0xFF000000.toInt())
            val d = BoardVisionEngine().detectBoard(b, null)
            // A few pixels under a bar leave the right frame; anything else is no board.
            assertTrue("$out px of the board lie under the ${if (atTop) "status" else "navigation"} bar; the app took ${d?.bounds}", d == null || abs(d.bounds.top - top) <= 4)
        }
    }

    @Test fun aChequeredPageAroundItDoesNotHideABoard() {
        val b = DrawnBoard.draw(start, 1440, 3168, top = 900)
        val px = b.raw()
        // Squares above and below that line up with the board's, in other colours.
        for (rowTop in listOf(900 - 180, 900 + 1440)) for (y in rowTop until rowTop + 180) for (x in 0 until 1440)
            px[y * 1440 + x] = if ((x / 180) % 2 == (if (rowTop < 900) 1 else 0)) 0xFFDDDDDD.toInt() else 0xFF444444.toInt()
        val d = BoardVisionEngine().detectBoard(b, null)
        assertTrue("The app found it at ${d?.bounds}", d != null && abs(d.bounds.top - 900) <= 4)
    }

    /** REVIEW-5: a page whose colour lies between the two squares' is no row of the board, also where the board has little contrast. */
    @Test fun aPageOfOneColourIsNoRowOfTheBoard() {
        for ((light, dark, page) in listOf(Triple(0x5a5a5a, 0x464646, 0x505050), Triple(0xebecd0, 0xdadbb8, 0xe3e4c4))) {
            fun c(x: Int) = x or 0xFF000000.toInt()
            val b = DrawnBoard.draw(start, 1440, 3168, top = 900, light = c(light), dark = c(dark))
            val px = b.raw(); for (i in px.indices) if (px[i] == 0xFF302E2B.toInt()) px[i] = c(page)
            val d = BoardVisionEngine().detectBoard(b, null)
            assertTrue("page ${Integer.toHexString(page)}: the app found it at ${d?.bounds}", d != null && abs(d.bounds.top - 900) <= 4)
        }
    }
}

/** FP-6: the clock strip of a board close to the top stops at the status bar, where the time of day stands. */
class ClockStripTest {
    @Test fun theStripAboveStaysBelowTheStatusBar() {
        val frame = BitmapFrame(DrawnBoard.draw(DrawnBoard.START, 1440, 3168, top = 248)) { null }
        val strips = ClockReader.cutStrips(frame, Rect(0, 248, 1440, 1688), null, statusBar = 110)
        assertTrue("strip ${strips.topRange}", strips.topRange.first == 110 && strips.topRange.last == 248)
    }
}
