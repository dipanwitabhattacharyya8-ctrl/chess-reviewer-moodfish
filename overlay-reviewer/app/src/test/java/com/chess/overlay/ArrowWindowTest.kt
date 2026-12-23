package com.chess.overlay

import android.content.Context
import android.content.res.Resources
import android.graphics.Rect
import android.view.WindowManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * C10: with the smaller window, every pixel the board reader can use must be the one 1.3.0 draws. Only the arrow's own
 * smooth edges may round one shade differently, and the reader masks the whole arrow out (with 4 px to spare).
 */
class ArrowWindowTest {
    private val phones = listOf(Triple(1440, 3168, 560), Triple(1220, 2656, 520))
    private val moves = listOf("a1" to "h8", "h1" to "a1", "a8" to "a1", "h8" to "h1", "g1" to "f3", "e2" to "e4", "b7" to "b8")

    private fun window(w: Int, h: Int, r: Rect?) = if (r == null) WindowManager.LayoutParams(-1, -1, 0, 0, 0).apply { gravity = 51 }
    else WindowManager.LayoutParams(r.width(), r.height(), 0, 0, 0).apply { gravity = 51; x = r.left; y = r.top }

    @Test fun samePixelsAsTheWholeScreenWindow() {
        for ((w, h, dpi) in phones) {
            Context.phone = Context.Phone().apply { res = Resources(w, h, dpi) }
            val density = dpi / 160f
            for (board in listOf(Rect(0, 900, w, 900 + w), Rect(31, 700, w - 40, 700 + w - 71), Rect(0, 0, w, w))) for (white in listOf(true, false)) {
                val full = WindowManager(w, h)
                val fullView = BoardHighlightView(Context())
                full.addView(fullView, window(w, h, null))
                full.layoutPass()
                val small = WindowManager(w, h)
                val smallView = BoardHighlightView(Context()).apply { placeWhenDrawn = true; onArrowOutsideWindow = { throw AssertionError("arrow outside its window") } }
                small.addView(smallView, window(w, h, ArrowWindow.fit(board, w, h, density, null)))
                for ((from, to) in moves) {
                    fun r(s: String) = ChessBoardState.getSquareRect(s, board.left, board.top, board.right, board.bottom, white)
                    fullView.showHighlight(r(from), r(to))
                    smallView.showHighlight(r(from), r(to)) // the first time, before the window has a place
                    small.layoutPass()
                    val a = IntArray(w * h) { 0xFF8090A0.toInt() }
                    val b = a.copyOf()
                    fullView.drawWindow(a, w, h)
                    smallView.drawWindow(b, w, h)
                    assertTrue(a.any { it != 0xFF8090A0.toInt() })
                    val mask = fullView.getScreenArrowMask()!!
                    assertEquals(mask, smallView.getScreenArrowMask())
                    for (i in a.indices) if (a[i] != b[i]) {
                        assertTrue("$from$to on $board at ${i % w},${i / w}", mask.contains((i % w).toFloat(), (i / w).toFloat()))
                        for (s in listOf(0, 8, 16)) assertTrue(kotlin.math.abs((a[i] shr s and 255) - (b[i] shr s and 255)) <= 1)
                    }
                }
            }
        }
    }

    @Test fun theWindowStaysPutUntilTheBoardMoves() {
        val board = Rect(0, 900, 1440, 2340)
        val at = ArrowWindow.fit(board, 1440, 3168, 3.5f, null)!!
        assertTrue(at.contains(board) && at.left == 0 && at.right == 1440 && at.height() < 1700)
        assertNull(ArrowWindow.fit(board, 1440, 3168, 3.5f, at))
        assertNull(ArrowWindow.fit(Rect(0, 903, 1440, 2343), 1440, 3168, 3.5f, at))
        assertNotNull(ArrowWindow.fit(Rect(0, 1100, 1440, 2540), 1440, 3168, 3.5f, at))
        assertNotNull(ArrowWindow.fit(Rect(300, 1200, 1140, 2040), 1440, 3168, 3.5f, at)) // a much smaller board
        assertNull(ArrowWindow.fit(Rect(), 1440, 3168, 3.5f, null))
    }

    @Test fun aWindowThatMissesTheArrowIsReported() {
        Context.phone = Context.Phone().apply { res = Resources(400, 900, 320) }
        val m = WindowManager(400, 900)
        var told = 0
        val v = BoardHighlightView(Context()).apply { placeWhenDrawn = true; onArrowOutsideWindow = { told++ } }
        m.addView(v, window(400, 900, Rect(0, 300, 400, 500)))
        v.showHighlight(Rect(0, 200, 50, 250), Rect(100, 400, 150, 450))
        m.layoutPass()
        v.drawWindow(IntArray(400 * 900), 400, 900)
        assertEquals(1, told)
    }
}
