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

    fun all(): List<Spec> = listOf<Spec>()
}
