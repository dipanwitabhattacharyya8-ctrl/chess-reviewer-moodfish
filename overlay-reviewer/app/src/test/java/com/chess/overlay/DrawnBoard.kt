package com.chess.overlay

import android.graphics.Bitmap

/** Draws a plain chess board for the vision tests. */
object DrawnBoard {
    const val START = "rnbqkbnrpppppppp................................PPPPPPPPRNBQKBNR"

    /** [rows] is read from the top left of the screen: capital letters are white pieces, '.' is empty. */
    fun draw(rows: String, w: Int, h: Int, left: Int = 0, size: Int = w, top: Int = (h * 0.33).toInt(), light: Int = 0xFFEEEED2.toInt(), dark: Int = 0xFF769656.toInt()): Bitmap {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val px = b.raw()
        java.util.Arrays.fill(px, 0xFF302E2B.toInt())
        val s = size / 8f
        for (y in maxOf(0, top) until minOf(h, top + size)) for (x in left until minOf(w, left + size)) {
            val c = ((x - left) / s).toInt().coerceIn(0, 7)
            val r = ((y - top) / s).toInt().coerceIn(0, 7)
            var v = if ((r + c) % 2 == 0) light else dark
            val p = rows[r * 8 + c]
            if (p != '.') {
                val u = (x - left) / s - c - 0.5f
                val t = (y - top) / s - r - 0.5f
                val d = kotlin.math.sqrt(u * u + t * t)
                val wide = 0.24f + (p.lowercaseChar().code % 5) * 0.015f
                if (d < wide) v = if (p.isUpperCase()) 0xFFFAFAFA.toInt() else 0xFF545250.toInt()
                if (d in wide - 0.03f..wide || (t in 0.05f..0.09f && d < wide)) v = if (p.isUpperCase()) 0xFF707070.toInt() else 0xFFA0A0A0.toInt()
            }
            px[y * w + x] = v
        }
        return b
    }

    fun colors(d: DetectedBoard): String = d.squareColors.joinToString("") { r -> r.joinToString("") { when (it) { SquareColor.EMPTY -> "."; SquareColor.WHITE -> "W"; SquareColor.BLACK -> "B"; SquareColor.OCCLUDED -> "?" } } }

    fun expected(rows: String): String = rows.map { if (it == '.') '.' else if (it.isUpperCase()) 'W' else 'B' }.joinToString("")
}
