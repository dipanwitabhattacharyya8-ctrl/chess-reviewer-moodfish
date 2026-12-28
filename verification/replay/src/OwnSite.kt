package replay

/**
 * The owner's own website, Moodfish Online, as its code writes it (online/static/game.js: statusText, resultText, fmtClock;
 * online/server.py ends a game by itself on mate, stalemate, too little material, a third repetition, fifty moves and an
 * empty clock). Every way a game ends there, whole games, with the page's exact words under the board, its status line above
 * them and its two buttons below. After each: what must be in the Game Log, once.
 *   python3 verification/replay/run_replay.py --what fixes --only OW
 */
object OwnSite {
    private const val WHY = "the owner's website, new code only"
    private const val N = "Harbor 472"

    const val SCHOLAR = "e2e4 e7e5 d1h5 b8c6 f1c4 g8f6 h5f7"
    const val FOOL = "f2f3 e7e5 g2g4 d8h4"
    const val STALEMATE = "e2e3 a7a5 d1h5 a8a6 h5a5 h7h5 h2h4 a6h6 a5c7 f7f6 c7d7 e8f7 d7b7 d8d3 b7b8 d3h7 b8c8 f7g6 c8e6"
    /** The server ends it here, after White's move: Black could now bring the position after 1...e5 back a third time. */
    const val REPEAT = "e2e4 e7e5 g1f3 b8c6 f3g1 c6b8 g1f3 b8c6 f3g1"
    /** King and knight against king. */
    const val BARE = "g2g4 b8c6 c2c3 a8b8 d2d4 c6d4 c3d4 e7e6 c1d2 d7d5 b1a3 f8a3 b2a3 c8d7 g1h3 e6e5 d4e5 d7g4 d2c3 b8a8 d1d5 g4e2 d5b7 e2f1 b7a7 f1h3 a7c7 f7f5 e5f6 d8c7 f6g7 c7c3 e1e2 c3a3 g7h8r a3a2 a1a2 a8a2 e2d3 a2f2 h8h7 f2h2 h1h2 h3f5 d3e3 f5h7 h2h7 e8d8 e3f4 g8f6 h7h8 d8c7 h8g8 f6g8"
    /** 99 half-moves of pieces only: the server ends it here, Black could claim with any move. */
    const val FIFTY = "b1c3 g8f6 g1f3 h8g8 f3e5 f6e4 c3a4 b8c6 a4b6 e4c5 b6d5 c5e4 e5f3 g8h8 d5f4 c6b4 f3g5 a8b8 f4g6 b8a8 h1g1 h8g8 g6e5 e4d6 g1h1 g8h8 e5d3 b4c6 g5e6 d6b5 e6g5 b5d4 g5h3 c6a5 d3b4 a5c6 b4d5 d4b3 d5c3 b3a5 h3g1 a8b8 c3a4 c6e5 a4b6 a5b3 g1f3 b8a8 b6d5 e5c6 f3h4 b3a5 h4f5 c6b4 d5e3 b4d5 e3c4 d5f4 f5g3 a5c6 c4e3 a8b8 e3d5 f4h5 h1g1 c6b4 g1h1 h5f6 d5f4 b8a8 g3e4 b4c6 f4h5 c6b8 e4g5 f6g8 h1g1 g8h6 h5g3 h6f5 g3e4 f5h4 e4c3 h4f5 c3a4 f5g3 g5e4 h8g8 a4c5 g3h5 c5a6 g8h8 e4g3 h5f4 g3e4 f4d5 g1h1 d5b4 a6c5"
    /** White is left with the king alone; then White moves once more, so it is Black's clock that runs. */
    const val WHITE_KING_ALONE = "a2a3 e7e5 e2e4 f8a3 c2c4 a3b2 h2h4 b2c1 a1a6 c1d2 d1d2 b7a6 f1d3 d8h4 g1h3 h4e4 d3e2 e4g2 d2d3 g2h1 h3g1 h1g1 e1d2 g1f2 d3e4 f2e2 d2c1 e2c4 c1b2 c4e4 b2c1 e4b1 c1b1"
    const val OPENING = "e2e4 e7e5 g1f3 b8c6"

    private fun s(name: String, clock: Long? = 300_000, white: Boolean = true, script: Game.() -> Unit, check: Game.() -> String?) =
        Spec("fix-OW-$name", 800 + name.hashCode().mod(90).toLong(), clockMs = clock, userWhite = white,
            script = { site = listOf("Your move"); status(); pass(1000); script() }, fix = "OW", check = check, noBase = WHY)

    private fun Game.log(): List<String> = synchronized(v.timedLog) { v.timedLog.map { it.second } }
    private fun Game.trackerMoves(): List<String> = (v.get(v.tracker, "moveList") as List<*>).map { it.toString() }

    /** The page's status line while the game runs (statusText). */
    private fun Game.status() { site = listOf(if (pos.white == userWhite) "Your move" else "Moodfish is thinking...") }

    /** Plays [moves] in turn; before each move of the owner's, waits for the arrow. The status line changes with every move. */
    private fun Game.go(moves: String) {
        for (m in moves.split(" ")) { if (pos.white == userWhite) { waitMove(); pass(400) } else pass(900); play(m); status() }
    }

    private var overAt = 0
    private var nextAt = Int.MAX_VALUE

    /**
     * The game is over on the page: the server's word comes with the answer to the owner's move or with the page's next
     * question (every 0.7 s), so the status line and the result box change together, a moment after the last move.
     */
    private fun Game.over(vararg box: String, status: String = "Game over", after: Long = 300, show: Long = 9000) {
        pass(after); running = false; overAt = log().size; nextAt = Int.MAX_VALUE; site = listOf(status) + box; pass(show)
    }

    /** The clock of the side to move runs out on the page; the server's word follows with the next question. */
    private fun Game.runOut(vararg box: String, show: Long = 9000) {
        val mine = pos.white == userWhite
        while (left(mine) > 0) tick()
        pass(500)
        if (mine) myMs = 0 else oppMs = 0
        over(*box, after = 0, show = show)
    }

    /** "New game" leads to the start page, which has no board, and from there to the next game's page. */
    private fun Game.nextGame(): String? {
        nextAt = log().size
        boardGone = true; pass(3000); boardGone = false; newGame(); site = listOf("Moodfish is getting ready..."); pass(1500); status()
        go("e2e4 e7e5 g1f3"); pass(1500)
        if (pos.white == userWhite) waitMove(6000)
        return if (trackerMoves() != moves) "the next game was not followed: the app has ${trackerMoves()}, the page has $moves" else null
    }

    private fun Game.results(): List<String> = log().filter { it.startsWith("GAME_LOG_ADDED ") }.map { it.substringAfter("result='").substringBefore("'") + "/" + it.substringAfter("endedBy='").substringBefore("'") }

    /** The Game Log holds exactly this result, once. [reason] empty: any reason. */
    private fun Game.noted(label: String, vararg reason: String): String? {
        val r = results()
        val arrow = log().let { it.subList(minOf(overAt, it.size), minOf(nextAt, it.size)) }.firstOrNull { it.startsWith("SHOW_MOVE ") }
        return when {
            r.size == 1 && r[0].substringBefore("/") == label && (reason.isEmpty() || r[0].substringAfter("/") in reason) ->
                if (arrow != null) "an arrow after the page said the game was over: ${arrow.take(60)}" else null
            else -> "the Game Log has ${if (r.isEmpty()) "nothing" else r.toString()}; the page said: $label${if (reason.isEmpty()) "" else " (" + reason.joinToString(" or ") + ")"}" +
                if (arrow != null) "; and an arrow came after the page said the game was over" else ""
        }
    }

    private var next: String? = null
    private fun Game.both(label: String, vararg reason: String) = noted(label, *reason) ?: next

    fun all(): List<Spec> = listOf(
        // ---- mate: the board shows it, the words are not needed
        s("mate-he-wins", script = { go(SCHOLAR); over("Checkmate. You win!") }, check = { noted("Moodfish won", "checkmate") }),
        s("mate-he-loses", script = { go(FOOL); over("Checkmate. $N wins.") }, check = { noted("Opponent won", "checkmate") }),
        s("mate-he-wins-as-black", white = false, clock = null, script = { go(FOOL); over("Checkmate. You win!") }, check = { noted("Moodfish won", "checkmate") }),
        s("mate-he-loses-as-black", white = false, script = { go(SCHOLAR); over("Checkmate. $N wins.") }, check = { noted("Opponent won", "checkmate") }),
        s("mate-then-new-game-soon", script = { go(SCHOLAR); over("Checkmate. You win!", show = 2000); next = nextGame() }, check = { both("Moodfish won", "checkmate") }),
        // ---- resigning: only the words say it
        s("they-resign", script = { go(OPENING); pass(600); over("$N resigned. You win!") }, check = { noted("Moodfish won", "resignation") }),
        s("they-resign-no-clock-black", clock = null, white = false, script = { go(OPENING + " f1b5"); pass(600); over("$N resigned. You win!") }, check = { noted("Moodfish won", "resignation") }),
        s("he-resigns", script = { go(OPENING); pass(1500); over("You resigned.") }, check = { noted("Opponent won", "resignation") }),
        s("he-resigns-no-clock", clock = null, script = { go(OPENING); pass(1500); over("You resigned.") }, check = { noted("Opponent won", "resignation") }),
        s("moodfish-resigns", script = { go(OPENING); pass(600); over("Moodfish resigns. You win.", status = "Moodfish resigns") }, check = { noted("Moodfish won", "resignation") }),
        s("they-resign-then-new-game-soon", script = { go(OPENING); pass(600); over("$N resigned. You win!", show = 2500); next = nextGame() }, check = { both("Moodfish won", "resignation") }),
        s("long-name-resigns-two-lines", clock = null, script = { siteNames = "Wilhelmina-Josephine" to "CalmOtter42 (you)"; go(OPENING); pass(600); over("Wilhelmina-Josephine resigned. You", "win!") },
            check = { noted("Moodfish won", "resignation") }),
        // ---- the clock: the page's clock stands at 0:00.0 first, the words follow
        s("they-run-out-of-time", clock = 40_000, script = { go(OPENING + " f1b5"); runOut("$N ran out of time. You win!") }, check = { noted("Moodfish won", "time out") }),
        s("he-runs-out-of-time", clock = 40_000, script = { go(OPENING); runOut("Your time ran out. $N wins.") }, check = { noted("Opponent won", "time out") }),
        s("he-runs-out-as-black-then-new-game-soon", clock = 40_000, white = false, script = { go(OPENING + " f1b5"); runOut("Your time ran out. $N wins.", show = 2500); next = nextGame() },
            check = { both("Opponent won", "time out") }),
        s("they-run-out-but-he-has-only-the-king", clock = 60_000, script = { go(WHITE_KING_ALONE); runOut("Time ran out, but the other side can't checkmate: draw.") }, check = { noted("Draw") }),
        s("he-runs-out-but-they-have-only-the-king", clock = 60_000, white = false, script = { go(WHITE_KING_ALONE); runOut("Time ran out, but the other side can't", "checkmate: draw.") }, check = { noted("Draw") }),
        // ---- draws the server declares by itself
        s("stalemate", script = { go(STALEMATE); over("Stalemate: draw.") }, check = { noted("Draw", "stalemate") }),
        s("stalemate-as-black-no-clock", clock = null, white = false, script = { go(STALEMATE); over("Stalemate: draw.") }, check = { noted("Draw", "stalemate") }),
        s("too-little-material", script = { go(BARE); over("Neither side can checkmate: draw.") }, check = { noted("Draw", "insufficient material") }),
        s("too-little-material-as-black-no-clock", clock = null, white = false, script = { go(BARE); over("Neither side can checkmate: draw.") }, check = { noted("Draw", "insufficient material") }),
        s("third-repetition", script = { go(REPEAT); over("The same position came up three times: draw.") }, check = { noted("Draw", "repetition") }),
        s("third-repetition-as-black-two-lines", white = false, script = { go(REPEAT); over("The same position came up three times:", "draw.") }, check = { noted("Draw", "repetition") }),
        s("third-repetition-no-clock-then-new-game-soon", clock = null, script = { go(REPEAT); over("The same position came up three times: draw.", show = 2500); next = nextGame() }, check = { both("Draw", "repetition") }),
        s("fifty-moves", clock = 900_000, script = { go(FIFTY); over("Fifty moves without a capture or pawn move: draw.") }, check = { noted("Draw") }),
        s("fifty-moves-as-black-no-clock-two-lines", clock = null, white = false, script = { go(FIFTY); over("Fifty moves without a capture or pawn", "move: draw.") }, check = { noted("Draw") }),
        // ---- no result at all: the page stops the game
        s("stopped-nobody-playing", script = { go(OPENING); pass(600); over("The game was stopped because nobody was playing.") }, check = { if (results().isEmpty()) null else "a result was noted for a stopped game: ${results()}" }),
        // ---- nothing here is a result: the page's own lines while a game runs
        s("status-lines-are-no-result", clock = null, script = {
            go(OPENING)
            for (l in listOf("Stockfish is thinking...", "Full power is thinking...", "White to move", "Draw to move", "Connection problem, retrying...", "That move isn't legal.", "It isn't your turn.")) { site = listOf(l); pass(2500) }
            status(); go("f1b5 a7a6"); pass(2500); waitMove()
        }, check = { if (results().isNotEmpty()) "a status line became a result: ${results()}" else if (trackerMoves() != moves) "the game was lost: ${trackerMoves()}" else if (shownMove() == null) "no arrow at the end" else null })
    )
}
