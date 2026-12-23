package com.chess.overlay

import android.content.Context
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Rect
import android.view.WindowManager
import org.junit.Assert.assertEquals
import org.junit.Test

/** The arrow is in every captured picture. The mask must hide it from board reading completely. */
class ArrowTest {
    @Test fun arrowNeverReadsAsAPiece() {
        for ((w, h, dpi) in listOf(Triple(1440, 3168, 560), Triple(1220, 2656, 520))) {
            Context.phone = Context.Phone().apply { res = Resources(w, h, dpi) }
            WindowManager(w, h)
            val empty = DrawnBoard.draw(".".repeat(64), w, h)
            val top = (h * 0.33).toInt()
            for ((from, to) in listOf("e2" to "e4", "g1" to "f3", "a1" to "h8", "h1" to "a1", "d8" to "h4", "b7" to "b8")) {
                val view = BoardHighlightView(Context()).apply { laidOutW = w; laidOutH = h }
                fun r(s: String): Rect = ChessBoardState.getSquareRect(s, 0, top, w, top + w, true)
                view.showHighlight(r(from), r(to))
                val seen = empty.copy(Bitmap.Config.ARGB_8888, true)
                view.drawWindow(seen.raw(), w, h)
                val d = BoardVisionEngine().detectBoard(seen, null, view.getScreenArrowMask())!!
                assertEquals("$from$to at $w", "", DrawnBoard.colors(d).filter { it == 'W' || it == 'B' })
            }
        }
    }
}
