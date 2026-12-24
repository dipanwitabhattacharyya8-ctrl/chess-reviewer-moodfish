package replay

import java.io.File

/**
 * One test game for each 1.5 fix (memory/reports/CHECK-1.3.md). Each must fail on 1.3.0 and pass on the new code:
 *   python3 verification/replay/run_replay.py --what fixes
 */
object Fixes {
    private fun s(fix: String, name: String, clock: Long? = 600_000, white: Boolean = true, blink: Boolean = false, noBase: String? = null,
                  aiChip: Boolean = false, prepare: ((File) -> Unit)? = null, assets: ((File) -> File)? = null,
                  script: Game.() -> Unit, check: Game.() -> String?) =
        Spec("fix-$fix-$name", 700 + (fix + name).hashCode() % 90L, clockMs = clock, userWhite = white, script = { this.blink = blink; script() },
            fix = fix, check = check, noBase = noBase, aiChip = aiChip, prepare = prepare, assets = assets)

    /** Plays [ms] in turn, waiting for Moodfish's arrow before each of the user's moves. */
    private fun Game.line(vararg ms: String) {
        for (m in ms) { if (pos.white == userWhite) { waitMove(); pass(400) } else pass(900); play(m); pass(800) }
    }

    private fun Game.trackerMoves(): List<String> = (v.get(v.tracker, "moveList") as List<*>).map { it.toString() }
    private fun Game.log(): List<String> = synchronized(v.timedLog) { v.timedLog.map { it.second } }
    private fun Game.newGames(): Int = FakeEngine.trace.count { it.endsWith(" ucinewgame") }

    /** Where the arrow starts, against the middle of the square it should start from, at the board's place now. */
    private fun Game.arrowOffSquare(): String? {
        val mask = v.call(v.service, "getArrowMask") ?: return "no arrow"
        val move = shownMove() ?: return "no move"
        val sq = v.tracker.javaClass.getMethod("getSquareBounds", String::class.java).invoke(v.tracker, move.take(2)) as android.graphics.Rect
        val x0 = v.get(mask, "x0") as Float
        val y0 = v.get(mask, "y0") as Float
        val off = maxOf(kotlin.math.abs(x0 - sq.exactCenterX()), kotlin.math.abs(y0 - sq.exactCenterY()))
        return if (off > sq.width() / 4f) "arrow for $move starts at (${x0.toInt()},${y0.toInt()}), its square's middle is (${sq.exactCenterX().toInt()},${sq.exactCenterY().toInt()})" else null
    }

    fun all(): List<Spec> = listOf(
        // F1: the page scrolls one square while the arrow shows.
        s("F1", "page-scrolls", script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); pass(300)
            scroll(page.sq.toInt()); pass(1500)
        }, check = { arrowOffSquare() }),
        // F6: no clock and nothing else moving, so the opponent's move arrives as one picture.
        s("F6", "still-screen", clock = null, script = {
            // Something blinks while the user moves, so that move is seen; then the screen goes still.
            blink = true; pass(1000); line("e2e4"); pass(1500); blink = false; pass(600); play("e7e5"); pass(1500)
        }, check = { if (trackerMoves().size < 2) "the opponent's move e7e5 was not seen 1.5 s after it was played (moves: ${trackerMoves()})" else null })
    )
}
