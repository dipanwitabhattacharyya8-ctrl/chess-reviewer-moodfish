package com.chess.overlay

import android.content.Context
import android.content.res.Resources
import android.graphics.Rect
import android.view.WindowManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** S6: a promotion to a rook, bishop or knight is named on its square, in a place the board reader never samples. */
class ArrowPromotionTest {
    private val board = Rect(0, 900, 1440, 2340)
    private fun square(s: String) = ChessBoardState.getSquareRect(s, board.left, board.top, board.right, board.bottom, true)

    private fun drawn(promotion: Char?): IntArray {
        Context.phone = Context.Phone().apply { res = Resources(1440, 3168, 560) }
        val window = WindowManager(1440, 3168)
        val view = BoardHighlightView(Context())
        window.addView(view, WindowManager.LayoutParams(-1, -1, 0, 0, 0).apply { gravity = 51 })
        window.layoutPass()
        view.showHighlight(square("b7"), square("b8"), promotion = promotion)
        return IntArray(1440 * 3168) { 0xFF8090A0.toInt() }.also { view.drawWindow(it, 1440, 3168) }
    }

    @Test fun thePieceIsNamedWhereTheReaderDoesNotLook() {
        val plain = drawn(null)
        val to = square("b8")
        val s = to.width().toFloat()
        val labels = "rbn".map { piece ->
            val named = drawn(piece)
            val changed = plain.indices.filter { plain[it] != named[it] }
            assertTrue("nothing names the $piece", changed.size > 100)
            for (i in changed) {
                val x = (i % 1440 - to.left) / s
                val y = (i / 1440 - to.top) / s
                // The reader samples the patch from 0.20 to 0.80 and the background at 0.08 and 0.92.
                assertTrue("$piece label at $x,$y of the square", x > 0.3f && x < 0.7f && y >= 0f && y < 0.2f)
            }
            named.toList()
        }
        assertEquals("the three pieces look different", 3, labels.distinct().size)
    }

    @Test fun aQueenNeedsNoName() = assertTrue(drawn('q').contentEquals(drawn(null)))
}
