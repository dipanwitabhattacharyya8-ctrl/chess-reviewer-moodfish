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
    /** OW-6, the end of the game he reported on 29 December: White Kb3, Black Kd3 and Bf4; Black's king has just taken the last pawn. */
    const val DEAD = "g1f3 c7c5 a2a4 b8a6 d2d3 g7g5 f3g5 e7e6 g5f7 e8f7 b2b4 f8g7 b4c5 a6c5 c2c3 c5a4 d1a4 g7c3 b1d2 c3d2 e1d1 d2c1 a4e4 d8f6 e4b7 f6f2 a1a7 f2f1 h1f1 c1f4 b7a8 c8a6 a7d7 f7f6 d7h7 a6d3 e2d3 h8h7 a8g8 h7h2 g8e6 f6e6 d1e1 h2g2 f1f2 g2f2 e1f2 e6e5 f2e2 e5d4 e2d1 f4b8 d1c2 b8f4 c2b3 d4d3"
    /** 99 half-moves of pieces only: the server ends it here, Black could claim with any move. */
    const val FIFTY = "b1c3 g8f6 g1f3 h8g8 f3e5 f6e4 c3a4 b8c6 a4b6 e4c5 b6d5 c5e4 e5f3 g8h8 d5f4 c6b4 f3g5 a8b8 f4g6 b8a8 h1g1 h8g8 g6e5 e4d6 g1h1 g8h8 e5d3 b4c6 g5e6 d6b5 e6g5 b5d4 g5h3 c6a5 d3b4 a5c6 b4d5 d4b3 d5c3 b3a5 h3g1 a8b8 c3a4 c6e5 a4b6 a5b3 g1f3 b8a8 b6d5 e5c6 f3h4 b3a5 h4f5 c6b4 d5e3 b4d5 e3c4 d5f4 f5g3 a5c6 c4e3 a8b8 e3d5 f4h5 h1g1 c6b4 g1h1 h5f6 d5f4 b8a8 g3e4 b4c6 f4h5 c6b8 e4g5 f6g8 h1g1 g8h6 h5g3 h6f5 g3e4 f5h4 e4c3 h4f5 c3a4 f5g3 g5e4 h8g8 a4c5 g3h5 c5a6 g8h8 e4g3 h5f4 g3e4 f4d5 g1h1 d5b4 a6c5"
    /** White is left with the king alone; then White moves once more, so it is Black's clock that runs. */
    const val WHITE_KING_ALONE = "a2a3 e7e5 e2e4 f8a3 c2c4 a3b2 h2h4 b2c1 a1a6 c1d2 d1d2 b7a6 f1d3 d8h4 g1h3 h4e4 d3e2 e4g2 d2d3 g2h1 h3g1 h1g1 e1d2 g1f2 d3e4 f2e2 d2c1 e2c4 c1b2 c4e4 b2c1 e4b1 c1b1"
    /** The last pawn becomes a knight: king and knight against king, the only dead draw that no capture makes. */
    const val KNIGHTED = "b2b4 c7c6 e2e4 b7b5 f1b5 c6b5 c1b2 b8a6 b2g7 f8g7 e1e2 f7f6 b1c3 a6b4 c3b5 b4c2 b5a7 c2a1 d1a1 a8a7 a1f6 a7a2 f6g7 a2d2 e2d2 d8c7 g7e7 g8e7 f2f3 c7h2 h1h2 h8f8 h2h7 f8f3 g1f3 d7d5 e4d5 e8d8 h7e7 d8e7 d2e2 c8f5 g2g4 f5g4 e2e1 g4f3 e1d2 e7d6 d2e1 f3e2 e1e2 d6e7 d5d6 e7f8 d6d7 f8g8 d7d8n"
    private val PLAYED_ON = "b3b4 d3d4 b4b5 d4d5 b5b6 f4e5 b6b7 d5d6".split(" ")
    const val OPENING = "e2e4 e7e5 g1f3 b8c6"

    private fun s(name: String, clock: Long? = 300_000, white: Boolean = true, script: Game.() -> Unit, check: Game.() -> String?) =
        // h: on his page the board ends at about 70 % of the phone's height, and the app's message window sits below the result box
        Spec("fix-OW-$name", 800 + name.hashCode().mod(90).toLong(), h = 1330, clockMs = clock, userWhite = white,
            script = { site = listOf("Your move"); status(); pass(1000); script() }, fix = "OW", check = check, noBase = WHY)

    private fun Game.log(): List<String> = synchronized(v.timedLog) { v.timedLog.map { it.second } }
    private fun Game.trackerMoves(): List<String> = (v.get(v.tracker, "moveList") as List<*>).map { it.toString() }

    /** The page's status line while the game runs (statusText). */
    private fun Game.status() { site = listOf(if (pos.white == userWhite) "Your move" else "Moodfish is thinking...") }

    /** Plays [moves] in turn; before each move of his own he waits for the arrow for the position on the board. The status line changes with every move. */
    private fun Game.go(moves: String) {
        for (m in moves.split(" ")) { if (pos.white == userWhite) { arrowNow(); pass(600) } else pass(900); play(m); status() }
    }

    /** Waits for the arrow that belongs to this position (an arrow still up from the move before is not it), at most [max] ms. */
    private fun Game.arrowNow(max: Long = 12_000) {
        val end = Sim.now + max
        val want = " plies=${moves.size} "
        while (Sim.now < end) { tick(); if (shownMove() != null && log().lastOrNull { it.startsWith("SHOW_MOVE ") }?.contains(want) == true) return }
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
    private fun Game.runOut(vararg box: String, show: Long = 9000, wordsAfter: Long = 500) {
        val mine = pos.white == userWhite
        while (left(mine) > 0) tick()
        pass(wordsAfter)
        if (mine) myMs = 0 else oppMs = 0
        over(*box, after = 0, show = show)
    }

    /** "New game" leads to the start page, which has no board, and from there to the next game's page. */
    private fun Game.nextGame(): String? {
        nextAt = log().size
        boardGone = true; pass(3000); boardGone = false; newGame(); site = listOf("Moodfish is getting ready..."); pass(1500); status()
        go("e2e4 e7e5 g1f3")
        val end = Sim.now + 4000 // a move of his own is believed after it stood for 1.5 s
        while (Sim.now < end && !same(trackerMoves(), moves)) tick()
        // the same position, not the same list: see same() below and fable-d-suspicions.md (the game kept from before)
        return if (!same(trackerMoves(), moves)) "the next game was not followed: the app has ${trackerMoves()}, the page has $moves" else null
    }

    private fun Game.results(): List<String> = log().filter { it.startsWith("GAME_LOG_ADDED ") }.map { it.substringAfter("result='").substringBefore("'") + "/" + it.substringAfter("endedBy='").substringBefore("'") }

    /** The Game Log holds exactly this result, once. [reason] empty: any reason. */
    private fun Game.noted(label: String, vararg reason: String): String? {
        val r = results()
        val all = synchronized(v.timedLog) { v.timedLog.toList() }
        val from = all.getOrNull(overAt)?.first ?: Long.MAX_VALUE
        // an arrow that was on its way when the page's word came says nothing; one more than 3 s later does
        val arrow = all.subList(minOf(overAt, all.size), minOf(nextAt, all.size)).firstOrNull { it.second.startsWith("SHOW_MOVE ") && it.first > from + 3000 }?.second
        return when {
            r.size == 1 && r[0].substringBefore("/") == label && (reason.isEmpty() || r[0].substringAfter("/") in reason) ->
                if (arrow != null) "an arrow after the page said the game was over: ${arrow.take(60)}" else null
            else -> "the Game Log has ${if (r.isEmpty()) "nothing" else r.toString()}; the page said: $label${if (reason.isEmpty()) "" else " (" + reason.joinToString(" or ") + ")"}" +
                (if (arrow != null) "; and an arrow came after the page said the game was over" else "") +
                " [the app's own windows at the end: bubble ${v.call(v.service, "getBubbleScreenRect")}, message ${v.call(v.service, "getStatusPillScreenRect")}]"
        }
    }

    /** Nothing on the page says that the game is over: a program that plays on, or words that are out of sight. */
    private fun Game.silent(show: Long = 9000) { overAt = log().size; nextAt = Int.MAX_VALUE; pass(show) }

    /** The board alone says it: the draw is in the Game Log once, and no arrow came from the last capture until the next game. */
    private fun Game.dead(): String? = noted("Draw", "insufficient material")
        ?: log().let { l -> l.subList(overAt, minOf(nextAt, l.size)) }.firstOrNull { it.startsWith("SHOW_MOVE ") }?.let { "an arrow in a dead draw: ${it.take(60)}" }

    /** The Game Log holds one game, with this result. */
    private fun Game.oneGame(want: String): String? = v.gameLog().let { if (it.startsWith(want) && !it.contains("|")) null else "Game Log: $it, wanted $want alone" }

    private var next: String? = null
    private fun Game.both(label: String, vararg reason: String) = noted(label, *reason) ?: next

    // ------------------------------------------------------------------------------------------------------------------
    // Whole games filmed on a copy of the page in a phone-sized Chrome (SiteFilm): real pixels, the page's real timing.

    private val frames = java.io.File(System.getenv("OWN_SITE_FRAMES") ?: "/home/amitava/projects/app-swarm/fable-d/frames")

    /** What each film must leave in the Game Log. */
    private val WANT = mapOf(
        "film_mate_white" to listOf("Moodfish won/checkmate"), "film_mate_black" to listOf("Moodfish won/checkmate"), "film_quick_replies" to emptyList(),
        "film_they_flag" to listOf("Moodfish won/time out"), "film_he_flags_black" to listOf("Opponent won/time out"), "film_he_resigns" to listOf("Opponent won/resignation"),
        "film_they_resign_black" to listOf("Moodfish won/resignation"), "film_repetition" to listOf("Draw/repetition"), "film_repetition_black" to listOf("Draw/repetition"),
        "film_scroll_and_hold" to emptyList(), "film_promotion" to emptyList(), "film_slow_line" to emptyList(),
        "film_they_flag_draw" to listOf("Draw/time out"), "film_he_flags_draw_black" to listOf("Draw/time out"),
        "film_long_bot_resigns" to listOf("Moodfish won/resignation"), "film_stockfish_repetition" to listOf("Draw/repetition")
    )

    /** One look per tick: what the page's game was and what the app had. */
    private class Look(val t: Long, val page: List<String>?, val board: Boolean, val hisTurn: Boolean, val app: List<String>, val arrow: String?, val arrowOff: Float?)
    private var looks = mutableListOf<Look>()

    private fun Game.watch(f: SiteFilm) {
        film = f
        looks = mutableListOf()
        onTick = {
            val fr = f.current
            val arrow = shownMove()
            var off: Float? = null
            if (arrow != null) {
                val mask = v.call(v.service, "getArrowMask")
                val mid = f.middle(arrow.take(2))
                if (mask != null && mid != null) off = maxOf(kotlin.math.abs((v.get(mask, "x0") as Float) - mid.first), kotlin.math.abs((v.get(mask, "y0") as Float) - mid.second))
            }
            looks.add(Look(Sim.now, fr?.moves, fr?.hasBoard == true, fr?.hisTurn == true, trackerMoves(), arrow, off))
        }
        pass(f.duration + 6000)
    }

    /**
     * The same position with the same side to move. The app's list may be shorter than the page's after a repetition (it takes
     * moves that lead back to an earlier position, seen two at a time, as a look back): the board and the arrow are then still
     * right, so that is not counted here; it is a line in fable-d-suspicions.md.
     */
    private fun same(a: List<String>, b: List<String>): Boolean = a == b || try {
        val x = Chess.replay(a); val y = Chess.replay(b); x.white == y.white && String(x.b) == String(y.b)
    } catch (_: Exception) { false }

    /** Null when the app followed the film: every game's moves, an arrow in each of his turns, the arrow on its square, the results. */
    private fun Game.filmVerdict(want: List<String>?): String? {
        val bad = mutableListOf<String>()
        // the games on the page, one after the other
        var i = 0
        var game = 0
        while (i < looks.size) {
            if (looks[i].page == null || !looks[i].board) { i++; continue }
            var j = i
            while (j + 1 < looks.size && looks[j + 1].page != null && looks[j + 1].board && looks[j + 1].page!!.take(looks[j].page!!.size) == looks[j].page) j++
            game++
            val last = looks[j]
            if (!same(last.app, last.page!!)) bad.add("game $game: the page has ${last.page}, the app has ${last.app}")
            // each move: how long after the page showed it did the app have it
            var late = 0L
            for (k in 1..last.page!!.size) {
                val shown = (i..j).firstOrNull { looks[it].page!!.size >= k } ?: continue
                val had = (shown..j).firstOrNull { l -> (looks[l].page!!.size downTo k).any { n -> same(looks[l].app, last.page.take(n)) } }
                late = maxOf(late, (if (had == null) looks[j].t else looks[had].t) - looks[shown].t)
            }
            if (late > 4000) bad.add("game $game: a move was followed ${late / 100 / 10.0} s late")
            // his turns that stood for 3 s or more: an arrow for that very position has to come
            var a = i
            while (a <= j) {
                var b = a
                while (b < j && looks[b + 1].page == looks[a].page && looks[b + 1].hisTurn == looks[a].hisTurn) b++
                if (looks[a].hisTurn && looks[b].t - looks[a].t >= 3000 && (a..b).none { looks[it].arrow != null && same(looks[it].app, looks[it].page!!) })
                    bad.add("game $game: no arrow in ${(looks[b].t - looks[a].t) / 100 / 10.0} s of his turn after ${looks[a].page!!.size} half-moves")
                a = b + 1
            }
            i = j + 1
        }
        val off = looks.filter { it.arrowOff != null && it.board && it.page != null && same(it.app, it.page) }.maxOfOrNull { it.arrowOff!! }
        if (off != null && off > 40f) bad.add("the arrow started ${off.toInt()} px off the middle of its square")
        val r = results()
        if (want != null && r != want) bad.add("the Game Log has ${if (r.isEmpty()) "nothing" else r.toString()}, the page's games ended: ${if (want.isEmpty()) "not at all" else want.toString()}")
        return bad.takeIf { it.isNotEmpty() }?.joinToString("; ")
    }

    fun films(): List<Spec> = (frames.listFiles { f -> f.isDirectory && f.name.startsWith("film_") && java.io.File(f, "frames.jsonl").isFile } ?: emptyArray()).sortedBy { it.name }.map { dir ->
        val f = SiteFilm(dir)
        val key = dir.name.substringBeforeLast("-").substringBeforeLast("-")
        Spec("fix-OWF-${dir.name}", 77, w = f.w, h = f.h, dpi = f.dpi, clockMs = null, script = { watch(SiteFilm(dir)) }, fix = "OWF", noBase = WHY, check = { filmVerdict(WANT[key]) })
    }

    /**
     * OW-2, the half that is NOT repaired: the app happens to look at the clocks in the 0 to 0.7 s in which the page shows 0:00.0 and
     * not yet its words. It then notes a win or a loss on time and reads no more. Not in all(): SUSPECTS=OW2 runs them, and they fail.
     */
    fun open(): List<Spec> = listOf(
        s("they-run-out-but-he-has-only-the-king", clock = 60_000, script = { go(WHITE_KING_ALONE); runOut("Time ran out, but the other side can't", "checkmate: draw.", wordsAfter = 100) }, check = { noted("Draw", "time out") })
    )

    fun all(): List<Spec> = films() + listOf(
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
        s("they-resign-then-new-game-soon", script = { go(OPENING); pass(600); over("$N resigned. You win!", show = 4500); next = nextGame() }, check = { both("Moodfish won", "resignation") }),
        s("long-name-resigns-two-lines", clock = null, script = { siteNames = "Wilhelmina-Josephine" to "CalmOtter42 (you)"; go(OPENING); pass(600); over("Wilhelmina-Josephine resigned. You", "win!") },
            check = { noted("Moodfish won", "resignation") }),
        // ---- the clock: the page's clock stands at 0:00.0 first, the words follow
        s("they-run-out-of-time", clock = 40_000, script = { go(OPENING + " f1b5"); runOut("$N ran out of time. You win!") }, check = { noted("Moodfish won", "time out") }),
        s("he-runs-out-of-time", clock = 40_000, script = { go(OPENING); runOut("Your time ran out. $N wins.") }, check = { noted("Opponent won", "time out") }),
        s("he-runs-out-as-black-then-new-game-soon", clock = 40_000, white = false, script = { go(OPENING + " f1b5"); runOut("Your time ran out. $N wins.", show = 2500); next = nextGame() },
            check = { both("Opponent won", "time out") }),
        // the box comes with the page's next question, before the app's next look at the clocks (it looks every 3 s)
        s("he-runs-out-but-they-have-only-the-king", clock = 60_000, white = false, script = { go(WHITE_KING_ALONE); runOut("Time ran out, but the other side can't", "checkmate: draw.", wordsAfter = 100) }, check = { noted("Draw", "time out") }),
        // ---- draws the server declares by itself
        s("stalemate", script = { go(STALEMATE); over("Stalemate: draw.") }, check = { noted("Draw", "stalemate") }),
        s("stalemate-as-black-no-clock", clock = null, white = false, script = { go(STALEMATE); over("Stalemate: draw.") }, check = { noted("Draw", "stalemate") }),
        s("too-little-material", script = { go(BARE); over("Neither side can checkmate: draw.") }, check = { noted("Draw", "insufficient material") }),
        s("too-little-material-as-black-no-clock", clock = null, white = false, script = { go(BARE); over("Neither side can checkmate: draw.") }, check = { noted("Draw", "insufficient material") }),
        // OW-6: the same end with nothing on the page that says so. The board shows it, as it shows a mate.
        s("dead-draw-no-words", script = { go(DEAD); silent() }, check = { dead() }),
        s("dead-draw-no-words-no-clock", clock = null, script = { go(DEAD); silent() }, check = { dead() }),
        s("dead-draw-no-words-as-black", white = false, script = { go(DEAD); silent() }, check = { dead() }),
        s("dead-draw-knight-no-words", script = { go(BARE); silent() }, check = { dead() }),
        s("dead-draw-with-words", script = { go(DEAD); over("Neither side can checkmate: draw.") }, check = { noted("Draw", "insufficient material") }),
        // ... the page lets them play on: still one game, no arrow; then the next game is followed
        s("dead-draw-played-on-then-new-game", script = { go(DEAD); silent(2500); for (m in PLAYED_ON) { play(m); pass(2500) }; next = nextGame() }, check = { dead() ?: next }),
        s("dead-draw-played-on-as-black-no-clock-then-new-game", clock = null, white = false, script = { go(DEAD); silent(2500); for (m in PLAYED_ON) { play(m); pass(2500) }; next = nextGame() }, check = { dead() ?: next }),
        // ... the last capture is taken back and the game ends another way: that result takes the draw's place
        s("dead-draw-taken-back", clock = null, script = { go(DEAD); pass(3000); setPosition(moves.dropLast(2)); pass(4000); go("c2b2 d4d5 b2c3"); over("$N resigned. You win!") }, check = { oneGame("Moodfish won/resignation") }),
        // ... they play on, and he goes back to an earlier position of the same dead draw, and forward again: still over
        s("dead-draw-played-on-then-back", clock = null, script = { go(DEAD); silent(2500); for (m in PLAYED_ON.take(4)) { play(m); pass(2500) }; val all = moves; setPosition(all.dropLast(2)); pass(8000); setPosition(all); pass(6000) }, check = { dead() }),
        s("dead-draw-played-on-then-back-as-black", white = false, script = { go(DEAD); silent(2500); for (m in PLAYED_ON.take(5)) { play(m); pass(2500) }; val all = moves; setPosition(all.dropLast(4)); pass(8000); setPosition(all); pass(6000) }, check = { dead() }),
        // ... and a king held over one square and put on another in it: still over
        s("dead-draw-played-on-and-held", clock = null, script = { go(DEAD); silent(2500); drag = "b3b4"; pass(3000); drag = null; play("b3a4"); pass(6000); play("d3d4"); pass(6000); play("a4b4"); pass(3000); play("d4d3"); pass(6000) }, check = { dead() }),
        // ... a pawn that became a knight: a queen read as a knight looks the same, so the board alone doesn't end it, the page's words do
        s("dead-draw-by-a-new-knight-no-words", clock = null, script = { go(KNIGHTED); silent(4000); play("g8f7"); arrowNow(); pass(2000) },
            check = { if (results().isNotEmpty()) "ended on a new knight alone: ${results()}" else if (shownMove() == null) "no arrow any more" else null }),
        s("dead-draw-by-a-new-knight", script = { go(KNIGHTED); over("Neither side can checkmate: draw.") }, check = { noted("Draw", "insufficient material") }),
        // ... he only holds his king over the last pawn and plays something else: the game goes on, with arrows
        s("dead-draw-only-held", clock = null, white = false, script = {
            go(DEAD.substringBeforeLast(" ")); arrowNow(); drag = "d4d3"; pass(3000); drag = null; pass(1500); play("d4d5"); pass(1500); play("b3c3"); arrowNow()
            next = if (shownMove() == null) "no arrow after the king was put back" else null
            play("d5c5"); pass(900); over("$N resigned. You win!")
        }, check = { next ?: oneGame("Moodfish won/resignation") }),
        s("third-repetition", script = { go(REPEAT); over("The same position came up three", "times: draw.") }, check = { noted("Draw", "repetition") }),
        s("third-repetition-as-black", white = false, script = { go(REPEAT); over("The same position came up three", "times: draw.") }, check = { noted("Draw", "repetition") }),
        // the next game starts with the same moves and ends too: both results, each once
        s("third-repetition-no-clock-then-a-whole-next-game", clock = null,
            script = { go(REPEAT); over("The same position came up three", "times: draw.", show = 4500); next = nextGame(); go("b8c6"); pass(600); over("$N resigned. You win!") },
            check = { if (results() == listOf("Draw/repetition", "Moodfish won/resignation")) next else "the Game Log has ${results()}; the page's two games ended [Draw/repetition, Moodfish won/resignation]" }),
        s("fifty-moves", clock = 900_000, script = { go(FIFTY); over("Fifty moves without a capture or", "pawn move: draw.") }, check = { noted("Draw") }),
        s("fifty-moves-as-black-no-clock", clock = null, white = false, script = { go(FIFTY); over("Fifty moves without a capture or", "pawn move: draw.") }, check = { noted("Draw") }),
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
