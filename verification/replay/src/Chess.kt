package replay

/** A small legal move generator, separate from the app's own rules. Squares are 0..63 with a1 = 0. */
class Chess private constructor(val b: CharArray, var white: Boolean, var castle: String, var ep: Int, val last: String?) {
    companion object {
        fun start() = Chess("RNBQKBNRPPPPPPPP................................pppppppprnbqkbnr".toCharArray(), true, "KQkq", -1, null)
        fun replay(moves: List<String>): Chess = moves.fold(start()) { p, m -> p.play(m) }
        fun sq(s: String) = (s[1] - '1') * 8 + (s[0] - 'a')
        fun name(i: Int) = "${'a' + i % 8}${'1' + i / 8}"
        private val KN = listOf(1 to 2, 2 to 1, -1 to 2, -2 to 1, 1 to -2, 2 to -1, -1 to -2, -2 to -1)
        private val DIAG = listOf(1 to 1, 1 to -1, -1 to 1, -1 to -1)
        private val ORTH = listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)
    }

    fun play(m: String): Chess {
        val f = sq(m.substring(0, 2)); val t = sq(m.substring(2, 4)); val n = b.copyOf(); val p = b[f]
        n[f] = '.'
        n[t] = if (m.length > 4) (if (p.isUpperCase()) m[4].uppercaseChar() else m[4]) else p
        var e = -1
        if (p.lowercaseChar() == 'p') {
            if (t == ep) n[t + if (white) -8 else 8] = '.'
            if (kotlin.math.abs(t - f) == 16) e = (t + f) / 2
        }
        if (p.lowercaseChar() == 'k' && kotlin.math.abs(t - f) == 2) {
            val rf = if (t > f) f + 3 else f - 4
            n[(t + f) / 2] = n[rf]; n[rf] = '.'
        }
        var c = castle
        for ((s, k) in listOf(0 to "Q", 7 to "K", 4 to "KQ", 56 to "q", 63 to "k", 60 to "kq")) if (f == s || t == s) c = c.filter { it !in k }
        return Chess(n, !white, c, e, m)
    }

    private fun attacked(t: Int, byWhite: Boolean): Boolean {
        val tx = t % 8; val ty = t / 8
        fun at(x: Int, y: Int) = if (x in 0..7 && y in 0..7) b[y * 8 + x] else ' '
        fun mine(c: Char, k: String) = c != ' ' && c != '.' && c.isUpperCase() == byWhite && c.lowercaseChar() in k
        val d = if (byWhite) -1 else 1
        if (mine(at(tx - 1, ty + d), "p") || mine(at(tx + 1, ty + d), "p")) return true
        if (KN.any { mine(at(tx + it.first, ty + it.second), "n") }) return true
        if ((DIAG + ORTH).any { mine(at(tx + it.first, ty + it.second), "k") }) return true
        for ((dirs, k) in listOf(DIAG to "bq", ORTH to "rq")) for ((dx, dy) in dirs) {
            var x = tx + dx; var y = ty + dy
            while (at(x, y) == '.') { x += dx; y += dy }
            if (mine(at(x, y), k)) return true
        }
        return false
    }

    fun inCheck(side: Boolean = white) = attacked(b.indexOf(if (side) 'K' else 'k'), !side)

    fun legalMoves(): List<String> {
        val out = mutableListOf<String>()
        for (f in 0..63) {
            val p = b[f]
            if (p == '.' || p.isUpperCase() != white) continue
            val x = f % 8; val y = f / 8
            fun add(tx: Int, ty: Int) {
                val base = name(f) + name(ty * 8 + tx)
                if (p.lowercaseChar() == 'p' && (ty == 0 || ty == 7)) "qrbn".forEach { out.add(base + it) } else out.add(base)
            }
            fun free(tx: Int, ty: Int) = tx in 0..7 && ty in 0..7 && b[ty * 8 + tx] == '.'
            fun foe(tx: Int, ty: Int) = tx in 0..7 && ty in 0..7 && b[ty * 8 + tx].let { it != '.' && it.isUpperCase() != white }
            fun slide(dirs: List<Pair<Int, Int>>) = dirs.forEach { (dx, dy) ->
                var tx = x + dx; var ty = y + dy
                while (free(tx, ty)) { add(tx, ty); tx += dx; ty += dy }
                if (foe(tx, ty)) add(tx, ty)
            }
            when (p.lowercaseChar()) {
                'p' -> {
                    val d = if (white) 1 else -1
                    if (free(x, y + d)) { add(x, y + d); if (y == (if (white) 1 else 6) && free(x, y + 2 * d)) add(x, y + 2 * d) }
                    for (dx in listOf(-1, 1)) if (foe(x + dx, y + d) || (ep >= 0 && x + dx in 0..7 && (y + d) * 8 + x + dx == ep)) add(x + dx, y + d)
                }
                'n' -> KN.forEach { (dx, dy) -> if (free(x + dx, y + dy) || foe(x + dx, y + dy)) add(x + dx, y + dy) }
                'b' -> slide(DIAG)
                'r' -> slide(ORTH)
                'q' -> slide(DIAG + ORTH)
                'k' -> {
                    (DIAG + ORTH).forEach { (dx, dy) -> if (free(x + dx, y + dy) || foe(x + dx, y + dy)) add(x + dx, y + dy) }
                    val r = if (white) 0 else 56
                    if (f == r + 4 && !inCheck()) {
                        if ((if (white) 'K' else 'k') in castle && b[r + 5] == '.' && b[r + 6] == '.' && !attacked(r + 5, !white)) add(6, y)
                        if ((if (white) 'Q' else 'q') in castle && b[r + 1] == '.' && b[r + 2] == '.' && b[r + 3] == '.' && !attacked(r + 3, !white)) add(2, y)
                    }
                }
            }
        }
        return out.filter { !play(it).inCheck(white) }
    }
}
