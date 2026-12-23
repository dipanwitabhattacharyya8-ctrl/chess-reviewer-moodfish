package replay

/** What one run produced, split into the parts that must match. */
class Result(g: Game) {
    val state = g.trace.toList()
    val engine = FakeEngine.trace.toList()
    val uci = g.v.uciLog().map { it.replace(g.v.filesDir.path, "FILES") }
    val games = g.v.gameLog()
    val pictures = g.v.ocr.seen.toList()
    val calls = g.v.ocr.calls
    val fullReads = g.v.ocr.fullCalls
    val ocrPixels = g.v.ocr.pixels
    val bytes = android.graphics.Bitmap.bytesMoved
    val ticks = g.ticks
    val frames = g.frames
    val failures = Sim.failures.map { it.toString() }
    val goLines = engine.count { it.contains(" go ") }
}

object Compare {
    /** Lines a switch is allowed to change: how often text is read, not what comes out of it. */
    private val READ_LINES = listOf("CLOCK_OCR ", "RESULT_SCAN_STATS ", "BATTERY_SWITCHES ", "REPLAY_RECORD_")

    fun diff(a: Result, b: Result, strictLog: Boolean, sameReads: Boolean, arrowMayRound: Boolean): List<String> {
        val out = mutableListOf<String>()
        fun lines(what: String, x: List<String>, y: List<String>) {
            if (x == y) return
            val i = x.zip(y).indexOfFirst { it.first != it.second }.let { if (it < 0) minOf(x.size, y.size) else it }
            out.add("$what differs at $i of ${x.size}/${y.size}\n    old: ${x.getOrNull(i)?.take(900)}\n    new: ${y.getOrNull(i)?.take(900)}")
        }
        lines("position, clocks and overlay per tick", a.state, b.state)
        lines("commands to the engine", a.engine, b.engine)
        lines("game results", listOf(a.games), listOf(b.games))
        if (strictLog) lines("log", a.uci, b.uci)
        else lines("log (without text-read lines)", a.uci.filter { l -> READ_LINES.none { l.startsWith(it) } }, b.uci.filter { l -> READ_LINES.none { l.startsWith(it) } })
        // C1 reads fewer pictures, never other ones; everything else must read exactly the same ones. With C10 the arrow is
        // drawn in a smaller window, so its soft edges may round one shade differently.
        val equal: (Picture, Picture) -> Boolean = if (arrowMayRound) { x, y -> x.same(y) || x.nearly(y) } else { x, y -> x.same(y) }
        val pa = a.pictures
        val pb = b.pictures
        if (sameReads) {
            val i = pa.zip(pb).indexOfFirst { !equal(it.first, it.second) }
            if (i >= 0 || pa.size != pb.size) out.add("pictures read as text differ at $i of ${pa.size}/${pb.size}: ${pa.getOrNull(i)} and ${pb.getOrNull(i)}")
        } else {
            val known = pa.map { it.toString() }.toSet()
            val other = pb.filter { p -> p.toString() !in known && pa.none { equal(it, p) } }
            if (other.isNotEmpty()) out.add("${other.size} pictures read as text that 1.3.0 never read: ${other.take(3)}")
        }
        lines("errors", a.failures, b.failures)
        return out
    }
}
