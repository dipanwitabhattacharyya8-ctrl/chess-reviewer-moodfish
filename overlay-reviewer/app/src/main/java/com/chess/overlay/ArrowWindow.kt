package com.chess.overlay

import android.graphics.Rect
import android.view.WindowManager

/** C10. Where the arrow's window goes: the board plus room for the outlines, inside the screen. */
object ArrowWindow {
    /** The current place, or null while it still covers the whole screen. */
    fun of(p: WindowManager.LayoutParams): Rect? =
        if (p.width <= 0 || p.height <= 0) null else Rect(p.x, p.y, p.x + p.width, p.y + p.height)

    /** The new place, or null when [current] already fits. A board found a few pixels off doesn't move the window. */
    fun fit(board: Rect, screenW: Int, screenH: Int, density: Float, current: Rect?): Rect? {
        if (board.isEmpty) return null
        // The widest things drawn past a square's edge: half the 3 dp outline, and half an arrow head at the rim.
        val need = around(board, board.width() / 32 + (4 * density).toInt(), screenW, screenH)
        val roomy = around(board, board.width() / 16 + (8 * density).toInt(), screenW, screenH)
        if (current != null && contains(current, need) && area(current) <= area(roomy) * 5 / 4) return null
        return roomy
    }

    private fun around(r: Rect, pad: Int, w: Int, h: Int) =
        Rect((r.left - pad).coerceIn(0, w), (r.top - pad).coerceIn(0, h), (r.right + pad).coerceIn(0, w), (r.bottom + pad).coerceIn(0, h))

    private fun contains(a: Rect, b: Rect) = a.left <= b.left && a.top <= b.top && a.right >= b.right && a.bottom >= b.bottom
    private fun area(r: Rect) = r.width().toLong() * r.height()
}
