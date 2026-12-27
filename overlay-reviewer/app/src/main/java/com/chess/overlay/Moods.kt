package com.chess.overlay

import java.util.Random
import kotlin.math.roundToInt

/**
 * Moodfish's mood over one sitting: this day's form, tiredness, and how the last games went. In memory only, for as long as
 * the overlay runs; every start of the overlay draws a new character. The engine gets it before each game as one UCI option.
 */
class Moods(private val random: Random = Random()) {
    companion object {
        const val FORM_SD = 100.0       // as [session] session_form_sd_elo in the engine's config.toml
        const val FIRST_GAME = -20.0
        const val TIRED_PER_GAME = 10.0 // from the third game on
        const val ONE_LOSS = 25.0
        const val TWO_LOSSES = 50.0
        const val WIN = 10.0
        const val LOWEST = -200
        const val HIGHEST = 150
        const val FASTEST = 0.10        // the most time saved, reached when tired and annoyed by [FASTEST_AT] Elo together
        const val FASTEST_AT = 100.0
        const val BREAK_MS = 5 * 60_000L
        const val AFRESH_MS = 30 * 60_000L

        /** Added to every game, so that a sitting of six games (the engine's session_length_games_mean) averages 0. */
        const val BALANCE = 32.0
    }

    /** What the engine is told for one game: Elo against the level, and percent of the usual thinking time. */
    data class Now(val elo: Int, val pacePercent: Int) {
        fun uci() = "$elo $pacePercent"
    }

    enum class Result { WIN, DRAW, LOSS }

    private data class State(
        val form: Double,
        val tires: Double,       // how fast he tires: 1 is usual
        val takesLoss: Double,   // how hard he takes a loss
        val game: Int = 0,
        val tired: Double = 0.0,
        val losses: Int = 0,
        val won: Boolean = false,
        val ease: Double = 1.0,  // what breaks have left of the last result
        val result: Result? = null,
        val lastActiveMs: Long = 0L
    )

    private var state = draw()
    private var before = state   // as it was before the game under way began

    private fun draw() = State(random.nextGaussian() * FORM_SD, 0.5 + random.nextDouble(), 0.5 + random.nextDouble())

    /** The next game begins. [barelyPlayed]: the one before had no move by both sides, so it doesn't count as a game. */
    @Synchronized
    fun startGame(nowMs: Long, barelyPlayed: Boolean = false): Now {
        var s = if (barelyPlayed && state.game > 0) before else state
        before = s
        if (s.game > 0) {
            when (s.result) {
                Result.WIN -> s = s.copy(losses = 0, won = true, ease = 1.0)
                Result.DRAW -> s = s.copy(losses = 0, won = false, ease = 1.0)
                Result.LOSS -> s = s.copy(losses = s.losses + 1, won = false, ease = 1.0)
                null -> {}
            }
            val gap = nowMs - s.lastActiveMs
            if (gap >= AFRESH_MS) s = draw()
            else if (gap >= BREAK_MS) s = s.copy(tired = s.tired / 2, ease = s.ease / 2)
        }
        val game = s.game + 1
        state = s.copy(game = game, tired = s.tired + if (game >= 3) TIRED_PER_GAME * s.tires else 0.0, result = null, lastActiveMs = nowMs)
        return now()
    }

    /** The "new game" was only a glimpse of the start position: the game before it goes on. */
    @Synchronized
    fun gameGoesOn(nowMs: Long): Now {
        if (state.game > 0 && before.game > 0) state = before.copy(result = null, lastActiveMs = nowMs)
        return now()
    }

    @Synchronized
    fun touch(nowMs: Long) { state = state.copy(lastActiveMs = nowMs) }

    /** How the game under way ended. The last word counts: a misread result may be put right until the next game begins. */
    @Synchronized
    fun ended(result: Result?, nowMs: Long) { state = state.copy(result = result, lastActiveMs = nowMs) }

    private fun annoyed(s: State) = s.ease * s.takesLoss * when (s.losses) { 0 -> 0.0; 1 -> ONE_LOSS; else -> TWO_LOSSES }

    @Synchronized
    fun now(): Now {
        val s = state
        val elo = s.form + BALANCE + (if (s.game <= 1) FIRST_GAME else 0.0) - s.tired - annoyed(s) + (if (s.won) WIN * s.ease else 0.0)
        val faster = FASTEST * ((s.tired + annoyed(s)) / FASTEST_AT).coerceIn(0.0, 1.0)
        return Now(elo.roundToInt().coerceIn(LOWEST, HIGHEST), (100 * (1 - faster)).roundToInt())
    }

    /** One line for the app's screen. */
    @Synchronized
    fun words(): String {
        val s = state
        val n = now()
        val parts = mutableListOf(when {
            s.form >= 60 -> "a very good day"
            s.form >= 20 -> "a good day"
            s.form > -20 -> "an ordinary day"
            s.form > -60 -> "a bad day"
            else -> "a very bad day"
        })
        if (s.game <= 1) parts.add("not warm yet")
        if (s.tired >= 25) parts.add("tired") else if (s.tired >= 5) parts.add("a little tired")
        if (annoyed(s) >= 30) parts.add("annoyed") else if (annoyed(s) >= 5) parts.add("a little annoyed")
        if (s.won) parts.add("pleased with the last win")
        val plays = when { n.elo > 0 -> "${n.elo} Elo above"; n.elo < 0 -> "${-n.elo} Elo below"; else -> "exactly at" }
        val pace = if (n.pacePercent < 100) ", ${100 - n.pacePercent}% faster" else ""
        return "${parts.joinToString(", ")}. Plays $plays the level$pace."
    }

    /** For dumpsys and the fault files: no results in it. */
    @Synchronized
    fun summary(): String = now().let { "elo=${it.elo} pace=${it.pacePercent}% game=${state.game}" }
}
