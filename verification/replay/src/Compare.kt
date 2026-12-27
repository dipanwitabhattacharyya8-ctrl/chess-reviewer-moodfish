package replay

/** What one run produced, split into the parts that must match. */
class Result(g: Game) {
    val state = g.trace.toList()
    val engine = FakeEngine.trace.toList()
    val uci = g.v.uciLog().map { it.replace(g.v.filesDir.path, "FILES") }
    /** Log lines with the virtual time they were written; engine chatter is left out (C9 holds it back from logcat). */
    val timed = synchronized(g.v.timedLog) { g.v.timedLog.filter { !chatter(it.second) }.map { it.first to it.second.replace(g.v.filesDir.path, "FILES") } }
    val games = g.v.gameLog()
    val pictures = g.v.ocr.seen.toList()
    val calls = g.v.ocr.calls
    val fullReads = g.v.ocr.fullCalls
    val ocrPixels = g.v.ocr.pixels
    val bytes = android.graphics.Bitmap.bytesMoved
    val ticks = g.ticks
    val frames = g.frames
    val endTime = Sim.now
    val failures = Sim.failures.map { it.toString() }
    val goLines = engine.count { it.contains(" go ") }

    private fun chatter(m: String) = m.startsWith("<<< info ") || m.startsWith("<<< option ") || m.startsWith("<<< id ")
}

/**
 * Lines that a 1.5 fix writes to the log at the moment its new behaviour starts, so that the replay check can tell a
 * difference the fix makes on purpose from one it does not explain. A difference is explained only when the first thing
 * that differs is one of these lines and nothing else differs before it was written.
 */
object Markers {
    val BY_FIX: Map<String, List<String>> = linkedMapOf(
        "F1" to listOf("ARROW_HIDDEN_BOARD_MOVED ", "ARROW_MOVED_WITH_BOARD "),
        "F6" to listOf("STILL_SCREEN_RECHECK "),
        "F2" to listOf("STARTPOS_SEEN_ONCE ", "STARTPOS_GUARD ", "STASHED_ON_NEW_GAME_AFTER_RESULT ", "RESIGNATION_PLAYED_ON "),
        "F3" to listOf("MOVE_PAIR_RECAPTURE "),
        "F4" to listOf("LOOKBACK_KEPT ", "LOOKBACK_FORWARD ", "LOOKBACK_ARROW_HELD "),
        "F7" to listOf("CLOCK_ESTIMATED "),
        "F10" to listOf("ARROW_WAITS_FOR_BOARD "),
        "F11" to listOf("RESUME_EVAL "),
        "F17" to listOf("ARROW_DROPPED_STALE "),
        "OLD" to listOf("OLD_AI_FILE_"),
        "CC1" to listOf("START_ABORTED_SHUTDOWN "),
        "CC2" to listOf("AI_CHIP_STOP_"),
        "CC3" to listOf("AI_CHIP_GRAPH_REFRESHED ", "AI_CHIP_CACHE_RETRY "),
        "F8" to listOf("RESULT_SEEN_ONCE ", "RESULT_BARE_SCORE_IGNORED ", "GAME_OVER_CLEARED ", "RESULT_IGNORED_PLAYED_ON ",
            "STILL_SCREEN_RECHECK why=result", "GAME_LOG_UPDATED ", "ARROW_WAITS_FOR_RESULT_CHECK "),
        "F5" to listOf("NEW_GAME_STARTPOS_CLOCKS_HELD ", "STILL_SCREEN_RECHECK why=startpos_clocks"),
        "F20" to listOf("STILL_SCREEN_RECHECK why=result_due"),
        "F22" to listOf("STILL_SCREEN_RECHECK why=arrow_place"),
        "F23" to listOf("RESULT_TEXT_ON_PAGE "),
        "F24" to listOf("STARTPOS_GUARD_OFF "),
        "F33" to listOf("RESULT_THEN_NEW_GAME "),
        "R3" to listOf("NEW_GAME_FROM_OPENING "),
        "R8" to listOf("NEW_GAME_OTHER_CLOCKS "),
        "R10" to listOf("RESUME_SHOW "),
        "G9" to listOf("RESULT_REOPENED "),
        "T3S4" to listOf("NEW_GAME_OTHER_START "),
        "T3S5" to listOf("UNKNOWN_BOARD_WAITS", "STILL_SCREEN_RECHECK why=unknown_board")
    )

    /** The fix whose marker matches the line, the longest marker winning (a fix may give F6's recheck its own reason). */
    fun fixOf(line: String): String? =
        BY_FIX.flatMap { (fix, ms) -> ms.filter { line.startsWith(it) }.map { it.length to fix } }.maxByOrNull { it.first }?.second
}

/** One difference, with the virtual time it first shows. */
class Diff(val text: String, val at: Long) {
    override fun toString() = text
}

object Compare {
    /** Lines a switch is allowed to change: how often text is read, not what comes out of it. */
    private val READ_LINES = listOf("CLOCK_OCR ", "RESULT_SCAN_STATS ", "BATTERY_SWITCHES ", "REPLAY_RECORD_", "RESULT_BARE_SCORE_IGNORED ")

    /** Said at every start since 1.6 (which engine and which brain play); 1.3.0 has neither. */
    private val START_LINES = listOf("ENGINE_UPDATE on=", "NEW_BRAIN on=")

    /** The text around a clock or a result is thrown away since the moods version, so it can't be compared: only what was read from it. */
    private fun readable(l: String): String = when {
        l.startsWith("CLOCK_OCR ") -> l.replace(Regex("""top=\[.*?] -> (?=opp=)"""), "").replace(Regex("""bot=\[.*?] -> (?=my=)"""), "")
        l.startsWith("RESULT_OCR_READ ") -> l.substringBefore(" raw='")
        else -> l
    }

    private fun lines(l: List<String>) = l.filter { m -> START_LINES.none { m.startsWith(it) } }.map { readable(it) }
    private fun timed(l: List<Pair<Long, String>>) = l.filter { m -> START_LINES.none { m.second.startsWith(it) } }.map { it.first to readable(it.second) }

    private fun stateTime(line: String?): Long? = line?.let { Regex(" t=(\\d+) ").find(it)?.groupValues?.get(1)?.toLong() }
    private fun engineTime(line: String?): Long? = line?.substringBefore(' ')?.toLongOrNull()
    private fun keep(strictLog: Boolean): (String) -> Boolean = if (strictLog) { _ -> true } else { l -> READ_LINES.none { l.startsWith(it) } }

    private fun firstDiff(x: List<String>, y: List<String>) = x.zip(y).indexOfFirst { it.first != it.second }.let { if (it < 0) minOf(x.size, y.size) else it }

    fun diff(a: Result, b: Result, strictLog: Boolean, sameReads: Boolean, arrowMayRound: Boolean): List<Diff> {
        val out = mutableListOf<Diff>()
        fun lines(what: String, x: List<String>, y: List<String>, time: (Int) -> Long?) {
            if (x == y) return
            val i = firstDiff(x, y)
            out.add(Diff("$what differs at $i of ${x.size}/${y.size}\n    old: ${x.getOrNull(i)?.take(900)}\n    new: ${y.getOrNull(i)?.take(900)}", time(i) ?: b.endTime))
        }
        lines("position, clocks and overlay per tick", a.state, b.state) { i -> listOfNotNull(stateTime(a.state.getOrNull(i)), stateTime(b.state.getOrNull(i))).minOrNull() }
        lines("commands to the engine", a.engine, b.engine) { i -> listOfNotNull(engineTime(a.engine.getOrNull(i)), engineTime(b.engine.getOrNull(i))).minOrNull() }
        if (a.games != b.games) out.add(Diff("game results differ\n    old: ${a.games}\n    new: ${b.games}", b.endTime))
        val keep = keep(strictLog)
        // The log file has real times, so it is compared as text and timed by the virtual-time copy of the same lines.
        val ta = timed(a.timed).filter { keep(it.second) }
        val tb = timed(b.timed).filter { keep(it.second) }
        val logAt = firstDiff(ta.map { it.second }, tb.map { it.second }).let { i -> listOfNotNull(ta.getOrNull(i)?.first, tb.getOrNull(i)?.first).minOrNull() }
        lines(if (strictLog) "log" else "log (without text-read lines)", lines(a.uci).filter(keep), lines(b.uci).filter(keep)) { logAt }
        // C1 reads fewer pictures, never other ones; everything else must read exactly the same ones. With C10 the arrow is
        // drawn in a smaller window, so its soft edges may round one shade differently.
        val equal: (Picture, Picture) -> Boolean = if (arrowMayRound) { x, y -> x.same(y) || x.nearly(y) } else { x, y -> x.same(y) }
        val pa = a.pictures
        val pb = b.pictures
        if (sameReads) {
            val i = pa.zip(pb).indexOfFirst { !equal(it.first, it.second) }
            if (i >= 0 || pa.size != pb.size) {
                val j = if (i >= 0) i else minOf(pa.size, pb.size)
                out.add(Diff("pictures read as text differ at $i of ${pa.size}/${pb.size}: ${pa.getOrNull(j)} and ${pb.getOrNull(j)}",
                    listOfNotNull(pa.getOrNull(j)?.at, pb.getOrNull(j)?.at).minOrNull() ?: b.endTime))
            }
        } else {
            val known = pa.map { it.toString() }.toSet()
            val other = pb.filter { p -> p.toString() !in known && pa.none { equal(it, p) } }
            if (other.isNotEmpty()) out.add(Diff("${other.size} pictures read as text that 1.3.0 never read: ${other.take(3)}", other.minOf { it.at }))
        }
        if (a.failures != b.failures) out.add(Diff("errors differ\n    old: ${a.failures}\n    new: ${b.failures}", Long.MIN_VALUE))
        return out
    }

    /**
     * Which fix made these differences, or null when no fix explains them: the new run's log must differ first, with one of
     * that fix's [Markers], and nothing may differ before that line was written.
     */
    fun explainedBy(a: Result, b: Result, diffs: List<Diff>, strictLog: Boolean): Pair<String, String>? {
        if (diffs.isEmpty()) return null
        val keep = keep(strictLog)
        val ta = timed(a.timed).filter { keep(it.second) }
        val tb = timed(b.timed).filter { keep(it.second) }
        val i = firstDiff(ta.map { it.second }, tb.map { it.second })
        val line = tb.getOrNull(i) ?: return null
        val fix = Markers.fixOf(line.second) ?: return null
        return if (diffs.all { it.at >= line.first }) fix to "t=${line.first} ${line.second.take(160)}" else null
    }
}
