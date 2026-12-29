package com.chess.overlay

/**
 * What the overlay followed when Android ended it (Android 15 and later stop the screen capture when the phone locks), so
 * that the next start goes on with the game, and the engine with its mood. In the app's memory only, for [KEEP_MS]; the
 * user's own stop keeps nothing.
 */
object KeptGame {
    const val KEEP_MS = 15 * 60_000L

    /**
     * [game] and [position] are null when no game was under way: then only the mood goes on. [engineKeep]: see `app keep` in
     * [AppContract]. [lookBack] (LR3): he was looking back; the moves that follow [position], each with the position after it.
     */
    data class Kept(
        val game: SavedGameState?, val position: BoardSnapshot?, val engineKeep: String?, val atMs: Long,
        val lookBack: List<Pair<String, BoardSnapshot>> = emptyList()
    )

    private var kept: Kept? = null

    @Synchronized
    fun keep(what: Kept) { kept = what }

    /** Whether something is there that the next start can still go on with. */
    @Synchronized
    fun isThere(nowMs: Long): Boolean {
        if (kept?.let { nowMs - it.atMs !in 0..KEEP_MS } == true) kept = null
        return kept != null
    }

    /** Handed out once. */
    @Synchronized
    fun take(nowMs: Long): Kept? = if (isThere(nowMs)) kept.also { kept = null } else null

    @Synchronized
    fun forget() { kept = null }
}
