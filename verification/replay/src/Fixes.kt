package replay

import java.io.File
import kotlinx.coroutines.launch

/**
 * One test game for each 1.5 fix (memory/reports/CHECK-1.3.md). Each must fail on 1.3.0 and pass on the new code:
 *   python3 verification/replay/run_replay.py --what fixes
 */
object Fixes {
    private fun s(fix: String, name: String, clock: Long? = 600_000, white: Boolean = true, blink: Boolean = false, noBase: String? = null,
                  inc: Long = 0, aiChip: Boolean = false, prepare: ((File) -> Unit)? = null, assets: ((File) -> File)? = null,
                  engine: ((Long, Boolean) -> EngineScript)? = null, flags: List<String> = emptyList(), prefs: Map<String, Any> = emptyMap(), script: Game.() -> Unit, check: Game.() -> String?) =
        Spec("fix-$fix-$name", 700 + (fix + name).hashCode() % 90L, clockMs = clock, incMs = inc, userWhite = white, script = { this.blink = blink; script() },
            fix = fix, check = check, noBase = noBase, aiChip = aiChip, prepare = prepare, assets = assets, engine = engine, flags = flags, prefs = prefs)

    /** Plays [ms] in turn, waiting for Moodfish's arrow before each of the user's moves. */
    private fun Game.line(vararg ms: String) {
        for (m in ms) { if (pos.white == userWhite) { waitMove(); pass(400) } else pass(900); play(m); pass(800) }
    }

    private fun Game.trackerMoves(): List<String> = (v.get(v.tracker, "moveList") as List<*>).map { it.toString() }
    private fun Game.log(): List<String> = synchronized(v.timedLog) { v.timedLog.map { it.second } }
    private fun Game.events(): List<String> = v.loader.loadClass("com.chess.overlay.Events").let { c -> (c.getMethod("since", Long::class.java).invoke(c.getField("INSTANCE").get(null), 0L) as List<*>).map { e -> v.get(e!!, "text").toString() } }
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

    /** A start position glimpsed for [ms] while the clocks run, then the game again. */
    private fun Game.glimpseStart(ms: Long = 600, flipped: Boolean = false) {
        val k = moves
        val was = userWhite
        if (flipped) userWhite = true
        setPosition(emptyList()); pass(ms)
        userWhite = was
        setPosition(k); pass(1500)
    }

    /** F2's checks: the glimpse started no new game and the game went on with every move. */
    private fun Game.keptGame(newGamesBefore: Int): String? {
        val extra = newGames() - newGamesBefore
        val shown0 = log().drop(markLog).any { it.startsWith("SHOW_MOVE ") && it.contains(" plies=0 ") }
        return when {
            extra > 0 -> "the glimpse of the start position started $extra new game(s) (ucinewgame)"
            trackerMoves() != moves -> "the game was not kept: app has ${trackerMoves()}, page has $moves"
            shown0 -> "an arrow for the first move was shown"
            else -> null
        }
    }

    /** F8's check: no result was logged and Moodfish kept showing moves. */
    private fun Game.falseResult(): String? {
        val r = log().firstOrNull { it.startsWith("GAME_LOG_ADDED ") }
        return when {
            r != null -> "a result was logged: $r"
            shownMove() == null -> "no arrow at the end"
            else -> null
        }
    }

    /** A long-press on the bubble: pause, or resume. */
    private fun Game.togglePause() {
        v.service.javaClass.getDeclaredMethod("toggleAssistance").apply { isAccessible = true }.invoke(v.service)
        Sim.drain()
    }

    /** Runs a suspend function of an app object on the replay's clock and returns its result. */
    private fun Game.callSuspend(target: Any, name: String, vararg args: Any?): Any? {
        val m = target.javaClass.declaredMethods.first { it.name == name && it.parameterCount == args.size + 1 }.apply { isAccessible = true }
        var out: Any? = null
        kotlinx.coroutines.CoroutineScope(SimDispatcher).launch {
            out = kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn<Any?> { c -> m.invoke(target, *args, c) }
        }
        Sim.drain()
        return out
    }

    /** A second engine object in the app's own classes, like the one a restarted overlay makes. */
    private fun Game.newEngine(): Any {
        val c = v.loader.loadClass("com.chess.overlay.ChessEngine")
        val k = c.constructors.first { it.parameterCount == 2 }
        return k.newInstance(android.content.Context(), null)
    }

    /** The app's assets plus stand-in AI chip graphs, so the AI chip can start with the stand-in library. */
    private fun chipAssets(graph: ByteArray = ByteArray(4096) { (it * 7).toByte() }): (File) -> File = { dir ->
        dir.deleteRecursively()
        val src = File(System.getProperty("replay.assets") ?: error("replay.assets not set"))
        src.copyRecursively(dir, overwrite = true)
        File(dir, "maia3-79m-split-nopow.graph").writeBytes(graph)
        File(dir, "maia3-23m-ponder-split-nopow.graph").writeBytes(graph)
        dir
    }

    private fun Game.chip(): Any {
        val c = v.loader.loadClass("com.chess.overlay.MaiaQnnServer")
        return c.getField("INSTANCE").get(null)
    }

    private fun Game.chipSocket(): String? = chip().javaClass.getMethod("getActiveSocketPath").invoke(chip()) as String?
    private fun Game.stubLog(): List<String> = File(v.filesDir, "maia_stub.log").let { if (it.exists()) it.readLines() else emptyList() }

    private val GRAPH = ByteArray(200_000) { (it * 31 + it / 977).toByte() }

    private fun Game.pairSeen(take: String, back: String): String? {
        val t = (v.get(v.tracker, "moveList") as List<*>).map { it.toString() }
        return if (t.takeLast(2) != listOf(take, back)) "$take and $back came in one look: the app has $t (${log().filter { it.startsWith("NEEDS") || it.startsWith("TRANSIENT") || it.startsWith("MOVE_PAIR") }.takeLast(2).map { it.take(120) }})"
        else if (shownMove() == null) "no arrow after $back" else null
    }
    private val SHORT = arrayOf("e2e4", "e7e5", "g1f3", "b8c6", "f1c4", "f8c5", "d2d3", "g8f6", "c2c3")
    private val LONG = arrayOf("d2d4", "d7d5", "b1c3", "b8c6", "c1f4", "c8f5", "d1d2", "d8d7", "e2e3")
    /** FP-1: the bubble lies exactly over these squares, which stand side by side ("g8 h8"). */
    private fun Game.bubbleOver(squares: String) {
        val cells = squares.split(' ').map { val f = it[0] - 'a'; val r = it[1] - '1'; if (userWhite) f to 7 - r else 7 - f to r }
        val sq = spec.w / 8
        // The window's own numbers, so that no later layout pass puts it back.
        val p = v.windows.windows[v.bubble]!!
        p.gravity = 0x33; p.x = cells.minOf { it.first } * sq + 4; p.y = top + cells.minOf { it.second } * sq + 4
        p.width = cells.size * sq - 8; p.height = sq - 8
        v.windows.updateViewLayout(v.bubble, p)
    }
    private fun Game.followed(arrow: Boolean = true): String? {
        val t = (v.get(v.tracker, "moveList") as List<*>).map { it.toString() }
        return if (t != moves) "the page $moves, the app $t (${log().filter { it.startsWith("NEEDS") || it.startsWith("TRANSIENT") || it.startsWith("RESUME") }.takeLast(2).map { it.take(110) }})"
        else if (arrow && shownMove() == null) "no arrow at the end" else null
    }
    private fun appLines(): List<String> = FakeEngine.trace.map { it.substringAfter(' ') }.filter { it.startsWith("app ") }
    /** FB-5: the loss by Moodfish's resignation stays as the one game in the list, and the engine heard it once. */
    private fun Game.resignedOnce(): String? {
        val games = log().filter { it.startsWith("GAME_LOG_ADDED ") || it.startsWith("GAME_LOG_UPDATED ") }
        val told = appLines().filter { it.startsWith("app result") }
        return if (games.size == 1 && games[0].contains("endedBy='resignation'") && told == listOf("app result loss resignation")) null
        else "games list: $games; the engine heard $told"
    }
    private fun keepsTold(): List<String> = appLines().filter { it.startsWith("app restore") }
    private fun Game.playingNow(): String? = v.get(v.get(v.tracker, "engine")!!, "playing")?.let { v.get(it, "name") as String }
    private fun Game.engineLog(): List<String> = log().filter { l -> listOf("ERROR", "WARN", "LAUNCH", "ENGINE_", "TIMEOUT", "RETRY", "READY", "RESTART").any { l.startsWith(it) } }.takeLast(8)

    /** The app's files that hold a game, a move, a clock or a result. */
    private fun Game.filesWithGames(): List<String> = v.filesDir.walk().filter { it.isFile && !it.path.contains("/lib/") }.filter { f ->
        f.name in listOf("active_game.json", "game_log.json", "moodfish_uci.log") || Regex("""\b[a-h][1-8][a-h][1-8][qrbn]?\b|Moodfish won|Opponent won""").containsMatchIn(f.readText())
    }.map { it.name }.toList()

    private var known = listOf<String>()
    private var mark = 0
    private var launched: FakeEngine? = null
    private var benchResults = listOf<Boolean>()
    private var markLog = 0
    private fun Game.markNow() { mark = newGames(); markLog = log().size }
    private var shownAt = 0L

    /** Looks [n] plies back for [ms] while the clock of the side to move runs on, then returns to the live move. */
    private fun Game.lookBack(n: Int, ms: Long) {
        val full = moves; val mine = pos.white == userWhite; val m = left(true); val o = left(false)
        running = false; myMs = m; oppMs = o
        setPosition(full.dropLast(n)); pass(ms); setPosition(full)
        if (mine) myMs -= ms else oppMs -= ms
        running = true
    }

    /** F25: the game has no increment, so Moodfish must not be told one. */
    private fun Game.falseIncrement(): String? = FakeEngine.trace.lastOrNull { it.contains(" go ") && !it.contains("winc 0 binc 0") }?.let { "Moodfish was told an increment in a game without one: ${it.substringAfter(" go ")}" }

    private fun Game.learnedIncrement(secs: Int): String? {
        val go = FakeEngine.trace.lastOrNull { it.contains(" go ") }?.substringAfter(" go ") ?: return "no go line"
        return if (go.contains("winc ${secs * 1000} binc ${secs * 1000}")) null else "the increment of $secs s was not learned: $go"
    }

    /** A game in which the user takes [ms] over each move after Moodfish's arrow is there. */
    private fun Game.thinking(vararg ms: Long) {
        val game = listOf("e2e4", "e7e5", "g1f3", "b8c6", "f1c4", "f8c5", "d2d3", "d7d6", "c2c3", "a7a6",
            "b1d2", "h7h6", "h2h3", "g8f6", "d2f1", "c8e6", "f1g3", "d8d7", "c1e3", "a8d8")
        ms.forEachIndexed { i, think -> waitMove(); pass(think); play(game[2 * i]); pass(1500); play(game[2 * i + 1]) }
        waitMove(); pass(500)
    }

    /** Every search from the [from]th on was told the increment of [secs] s. */
    private fun Game.incrementSteady(secs: Int, from: Int): String? {
        val told = FakeEngine.trace.filter { it.contains(" go ") }.map { it.substringAfter(" winc ", "0").substringBefore(' ') }
        return if (told.size > from && told.drop(from).all { it == "${secs * 1000}" }) null else "the increment of $secs s did not stay; winc of each search: $told"
    }

    /** Lets the app's own reading loop run for [ms]; its first [errors] looks for a picture throw an Error. */
    private fun Game.loopErrors(errors: Int, ms: Long): Int {
        var calls = 0
        // The replay steps the app itself and has stopped its loop: start it for this part.
        if (!(v.get(v.tracker, "pollJob") as kotlinx.coroutines.Job).isActive) {
            v.tracker.javaClass.getDeclaredMethod("startPollLoop", Long::class.java).apply { isAccessible = true }.invoke(v.tracker, 0L)
        }
        android.media.ImageReader.source = java.util.function.Supplier { if (++calls <= errors) throw AssertionError("test fault"); null }
        val end = Sim.now + ms
        while (Sim.now < end) { Sim.advanceTo(Sim.now + 200); Sim.drain() }
        android.media.ImageReader.source = java.util.function.Supplier { null }
        if (errors == 0 || errors == 1) (v.get(v.tracker, "pollJob") as kotlinx.coroutines.Job).cancel()
        return calls
    }

    private fun Game.secondEnding(entry: String, told: String): String? {
        val g = v.gameLog()
        val last = appLines().lastOrNull { it.startsWith("app result") }
        return if (!g.startsWith(entry) || g.contains("|")) "Game Log: $g" else if (last != told) "the engine was last told $last" else null
    }

    /** F34: a clock ran out at [shownAt]; the loss on time must be in the Game Log within 5 s. */
    private fun Game.timeOut(): String? = resultWithin(5000) ?: if (log().none { it.startsWith("CLOCK_ZERO_TIMEOUT ") }) "no CLOCK_ZERO_TIMEOUT line" else null

    /** F24: the page's new game is tracked from its first move, and Moodfish answered. */
    private fun Game.newGameFound(): String? = when {
        trackerMoves() != moves -> "the new game is not tracked: app has ${trackerMoves()}, page has $moves" + (if (log().any { it.startsWith("NEEDS_NEW_GAME ") }) " (Needs a new game)" else "")
        shownMove() == null -> "no arrow in the new game"
        else -> null
    }

    /** Four or more moves of a game, then the overlay is restarted on another screen. */
    private fun Game.restartAfter(vararg ms: String) {
        pass(1000); line(*ms); waitMove(); pass(400); boardGone = true; pass(1000); restartOverlay(); pass(2500)
    }
    private var seenMoving = 0

    private fun Game.arrowNow(): String? = shownMove()?.takeIf { it in pos.legalMoves() }

    /** NXR: until the arrow stands that was asked for in this very position, and a moment longer, as he needs to see it. */
    private fun Game.newArrow() {
        val from = log().size; val end = Sim.now + 15_000
        if (arrowNow() == null) while (Sim.now < end && (arrowNow() == null || log().drop(from).none { it.startsWith("SHOW_MOVE ") })) tick()
        pass(400)
    }

    private fun Game.repeatTwice(vararg replies: String) {
        pass(900)
        for (n in 0..1) for (r in replies) { newArrow(); val m = arrowNow() ?: error("no arrow after $moves"); play(m); play(r); pass(1200) }
        newArrow()
    }

    /** He plays the arrow, then the page's back button three times: his move, the last reply, his move before. Then the live game again. */
    private fun Game.stepBackAfterTheArrow(seen: Boolean, oneByOne: Boolean, replied: Boolean) {
        play(arrowNow() ?: error("no arrow after $moves")); if (seen) pass(900)
        val live = moves; myMs = left(true); oppMs = left(false); running = false
        if (oneByOne) for (n in 1..2) { setPosition(live.dropLast(n)); pass(700) }
        setPosition(live.dropLast(3)); pass(6000)
        setPosition(live); running = true
        if (!replied) pass(2500)
        play("d7d6"); pass(2500); newArrow()
        wholeListTold()?.let { error("back at the live game: $it") }
    }

    /** The engine was last asked with every move of the page, the repeated ones too, and its arrow stands. */
    private fun Game.wholeListTold(): String? {
        val told = FakeEngine.trace.lastOrNull { it.contains("position ") }?.substringAfter("moves ", "")?.split(" ")
        return if (told != moves) "the engine was told $told, the page has $moves" else newGameFound()
    }

    private fun Game.boardRight(): String? {
        val told = FakeEngine.trace.lastOrNull { it.contains("position ") }?.substringAfter("moves ", "")?.split(" ") ?: return "never asked"
        return if (Chess.replay(told).b.toList() != pos.b.toList()) "the engine was asked about another board: $told, the page has $moves"
        else if (shownMove() == null) "no arrow" else if (log().any { it.startsWith("NEEDS_NEW_GAME ") }) "Needs a new game" else null
    }

    /** NX: the next game with the other colour, White's first move there as soon as the board is. */
    private fun Game.quickFirstMove() {
        markNow(); userWhite = !userWhite; newGame(); play("e2e4"); shownAt = Sim.now
        val end = Sim.now + 40_000 // not waitMove: the arrow of the resigned move may still be there
        while (Sim.now < end && log().drop(markLog).none { it.startsWith("SHOW_MOVE ") }) tick()
    }

    private fun Game.arrowWithin(ms: Long): String? {
        val at = synchronized(v.timedLog) { v.timedLog.toList() }.drop(markLog).firstOrNull { it.second.startsWith("SHOW_MOVE ") }?.let { it.first.toString().toLong() - shownAt }
        val lost = if (log().drop(markLog).any { it.startsWith("NEEDS_NEW_GAME ") }) " (Needs a new game)" else ""
        return if (at == null) "no arrow in the new game after 40 s$lost" else if (at > ms) "the first arrow of the new game came only after $at ms$lost" else null
    }

    private fun Game.finishedGameLeftAlone(): String? {
        val shown = log().drop(markLog).filter { it.startsWith("SHOW_MOVE ") }; val g = v.gameLog()
        return if (newGames() != mark || shown.isNotEmpty() || g.contains("|")) "looking at a finished game: ${newGames() - mark} new game(s) for the engine, ${shown.size} arrow(s), games list: $g, told: ${appLines()}" else null
    }

    /** Checks that a result shown at [shownAt] was logged within [ms]. */
    private fun Game.resultWithin(ms: Long): String? {
        val at = synchronized(v.timedLog) { v.timedLog.firstOrNull { it.second.startsWith("GAME_LOG_ADDED ") } }?.let { it.first.toString().toLong() - shownAt }
        return if (at == null) "the result was never logged" else if (at > ms) "the result was logged only after $at ms" else null
    }

    /** The game ends 1.2 s after the user's move, right after a text scan, and then nothing on the screen moves. */
    private fun Game.endsOnStillScreen() {
        pass(1000); line("e2e4", "e7e5"); waitMove(); pass(400); play("g1f3"); pass(1200)
        running = false; popup = Triple("White won by resignation", "top", 1); shownAt = Sim.now; pass(8000)
    }

    /** Scrolls the page slowly under the arrow, then leaves it still. */
    private fun Game.slowScroll() {
        pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); pass(600); seenMoving = 0
        repeat(12) { n -> scroll(-14); pass(200); if (n > 0 && v.call(v.service, "getArrowMask") != null) seenMoving++ }
        pass(1500)
    }

    private fun Game.scrolledArrow(): String? = when {
        seenMoving > 0 -> "the arrow showed at $seenMoving of 11 looks while the board moved"
        v.call(v.service, "getArrowMask") == null -> "no arrow 1.5 s after the board stopped"
        log().none { it.startsWith("ARROW_MOVED_WITH_BOARD ") } -> "no ARROW_MOVED_WITH_BOARD line"
        else -> arrowOffSquare()
    }

    /** Review part 2: whole-screen reads while a line that looks like a result stands on the page, and what gets logged. */
    private fun reviewTwo(): List<Spec> = buildList {
        val line = "White won by resignation"
        fun Game.bubbleAt(x: Int, y: Int) { v.bubble.screenX = x; v.bubble.screenY = y }
        for (how in listOf("no-text", "free", "touched")) for (place in listOf("top")) {
            add(s("RWA", "reads-$how-clocks-run", noBase = LAST, script = {
                pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove()
                if (how != "no-text") popup = Triple(line, place, 1)
                if (how == "touched") bubbleAt(300, (spec.h * 0.12).toInt() - 10) else bubbleAt(480, 20)
                pass(2000); val a = v.ocr.fullCalls; val b = v.ocr.calls; pass(60_000)
                println("RW reads $how clocks run: full=${v.ocr.fullCalls - a} all=${v.ocr.calls - b} in 60 s; log=[${v.gameLog()}] arrow=${shownMove()}")
            }, check = { if (v.gameLog().isNotEmpty()) "logged ${v.gameLog()}" else null }))
            add(s("RWA", "reads-$how-finished-page", blink = true, noBase = LAST, script = {
                pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); running = false
                if (how != "no-text") popup = Triple(line, place, 1)
                if (how == "touched") bubbleAt(300, (spec.h * 0.12).toInt() - 10) else bubbleAt(480, 20)
                pass(2000); val a = v.ocr.fullCalls; pass(60_000); val c = v.ocr.fullCalls
                blink = false; pass(5000); val d = v.ocr.fullCalls; pass(60_000); val e = v.ocr.fullCalls
                val before = v.gameLog()
                bubbleAt(480, 20); blink = true; pass(12_000)
                println("RW reads $how finished page: moving=${c - a} still=${e - d} in 60 s each; log=[$before] then with the bubble away=[${v.gameLog()}]")
                for (n in 1..3) { if (how == "touched") bubbleAt(300, (spec.h * 0.12).toInt() - 10); pass(6000); bubbleAt(480, 20); pass(6000) }
                setPosition(moves.dropLast(1)); pass(6000); setPosition(moves + "b8c6"); pass(8000)
                println("RW after moving the bubble back and forth and a takeback: log=[${v.gameLog()}]")
            }, check = { val n = v.gameLog().split("|").count { it.isNotBlank() }; if (n != (if (how == "no-text") 0 else 1)) "logged $n times: ${v.gameLog()}" else null }))
        }
        for (a in listOf("Last game: White won by resignation", "Friend 0 - 1 You"))
            add(s("RWA", "touched-line-alone-${a.length}", noBase = LAST, script = {
                pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove()
                popup = Triple(a, "top", 1); bubbleAt(300, (spec.h * 0.12).toInt() - 10); pass(30_000)
            }, check = { if (v.gameLog().isNotEmpty()) "logged ${v.gameLog()} from '$a' with running clocks" else null }))

        // Android takes the permission back between the yes and the first picture.
        add(s("RWA", "no-virtual-display", noBase = LAST, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); lockPhone(); awayFor(20_000)
            android.media.projection.MediaProjection.fail = true
            val threw = try { startAgain(); null } catch (e: Throwable) { e }
            android.media.projection.MediaProjection.fail = false
            Sim.drain()
            fun f(n: String) = v.get(v.tracker, n)
            println("RWP threw=$threw poll=${f("pollJob")} stats=${f("frameStatsJob")} display=${f("virtualDisplay")} stopSelf=${v.service.javaClass.superclass.declaredFields.map { it.name }}")
            v.call(v.service, "onDestroy"); Sim.drain()
            println("RWP after onDestroy: reader=${f("imageReader")} job=${(f("trackerJob") as kotlinx.coroutines.Job).isCancelled}")
            v.finish(); awayFor(10_000); startAgain(); pass(3000); waitMove()
        }, check = { if (trackerMoves() != moves || shownMove() == null) "the game did not go on: ${trackerMoves()} arrow ${shownMove()}" else null }))

        // The increment told, move by move, against the true one.
        val kinds = listOf("plain", "fast", "misread", "lock", "takeback")
        for (kind in kinds) for (inc in listOf(0, 1, 2, 3, 5, 10)) for (seed in 1..3)
            add(Spec("fix-RWI-$kind-inc$inc-$seed", 9000L + kinds.indexOf(kind) * 1000 + inc * 10 + seed, clockMs = if (kind == "fast") 60_000 else 300_000, incMs = inc * 1000L, userWhite = seed % 2 == 0,
                fix = "RWI", noBase = LAST, script = {
                    blink = true; pass(1000); val r = java.util.Random(spec.seed); var n = 0
                    while (n < 60 && pos.legalMoves().isNotEmpty()) {
                        val l = pos.legalMoves()
                        if (pos.white == userWhite) {
                            waitMove(9000); pass(if (kind == "fast") 100L + r.nextInt(900) else 200L + r.nextInt(6000))
                            if (left(true) < 3000) break
                            play(l[r.nextInt(l.size)])
                        } else {
                            pass(if (kind == "fast") 200L + r.nextInt(1200) else 300L + r.nextInt(6000))
                            if (left(false) < 3000) break
                            play(l.firstOrNull { pos.play(it).legalMoves().isNotEmpty() && r.nextInt(l.size) == 0 } ?: l[r.nextInt(l.size)])
                            if (kind == "misread" && (n in 14..18 || r.nextInt(9) == 0)) { myMs += 3000; pass(1600); myMs -= 3000 }
                        }
                        n++
                        if (kind == "lock" && n == 25) { pass(800); lockPhone(); awayFor(20_000); startAgain(); pass(2500) }
                        if (kind == "takeback" && (n == 21 || n == 22 || n == 40) && moves.size > 6) { pass(900); setPosition(moves.dropLast(2)); pass(1800) }
                    }
                }, check = {
                    val told = FakeEngine.trace.filter { it.contains(" go wtime ") }.map { it.substringAfter("winc ").substringBefore(' ').toInt() / 1000 }
                    println("RWI $kind $inc $seed ${told.joinToString(",")}"); null
                }))
    }

    private fun Game.heard() = appLines().filter { it.startsWith("app result") || it == "app noresult" || it.startsWith("app no") }
    private fun Game.listed() = log().filter { it.startsWith("GAME_LOG_") }.map { it.replace(Regex("id=\\S+ "), "").take(75) }

    /** Review part 3: FB-5, FB-6 and FB-7 pushed at. */
    private fun reviewThree(): List<Spec> = buildList {
        val resign: (File) -> Unit = { FakeEngine.install(it, Installed("fab1e5b", ResigningEngine(7, true, 4))) }
        fun Game.fix(label: String) { v.tracker.javaClass.getMethod("fixLoggedResult", String::class.java).invoke(v.tracker, label); Sim.drain() }
        fun Game.resigned() { pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); pass(3000); if (log().none { it.startsWith("RESIGN_SHOWN") }) error("no resignation: ${log().takeLast(4)}") }
        fun five(name: String, clock: Long? = 600_000, blink: Boolean = true, want: List<String>, or: List<String> = want, games: Int = 1, white: Boolean = true, prepare: (File) -> Unit = resign, script: Game.() -> Unit) =
            add(s("R3A", name, clock = clock, white = white, blink = blink, prepare = prepare, script = script, check = {
                val g = v.gameLog().split("|").count { it.isNotBlank() }
                println("R3 $name: heard=${heard()} list=${listed()} log=[${v.gameLog()}]")
                if (heard() != want && heard() != or || g != games) "engine heard ${heard()}, wanted $want; list=${v.gameLog()}" else null
            }))
        val loss = "app result loss resignation"
        // His own word, given before the page is read.
        five("manual-fix-then-page-says-draw", want = listOf(loss, "app result win unknown")) { resigned(); fix("Moodfish won"); pass(1000); running = false; popup = Triple("Draw by agreement", "strip", 1); pass(8000) }
        five("page-says-draw-then-manual-fix", want = listOf(loss, "app result draw agreement", "app result win unknown")) { resigned(); running = false; popup = Triple("Draw by agreement", "strip", 1); pass(8000); fix("Moodfish won"); pass(8000) }
        // A line of an older game stands on the page all the time.
        for (old in listOf("White won by resignation", "Black resigned", "Draw by agreement", "1-0 White wins"))
            five("old-line-'$old'-then-he-resigns", want = listOf(loss)) { topLine = old; resigned(); pass(5000); running = false; popup = Triple("White resigned", "strip", 1); pass(12_000) }
        five("old-line-no-clock-then-he-resigns", clock = null, want = listOf(loss)) { resigned(); topLine = "Last game: White won by resignation"; popup = Triple("White resigned", "strip", 1); pass(12_000) }
        for (chat in listOf("Friend offers a rematch", "White wins a piece", "Friend 1 - 0 You", "Rematch?", "You won't get away", "Draw offered"))
            five("then-'$chat'", want = listOf(loss)) { resigned(); running = false; popup = Triple(chat, "strip", 1); pass(12_000) }
        five("game-abandoned", want = listOf(loss)) { resigned(); running = false; popup = Triple("Game abandoned", "strip", 1); pass(12_000) }
        // The page's result while the engine is still thinking about the move it answers with a resignation.
        for (ms in listOf(200L, 400L, 800L, 1200L, 1600L, 2000L))
            five("result-${ms}ms-after-the-move", want = listOf(loss, "app result draw agreement")) {
                pass(1000); line("e2e4", "e7e5", "g1f3"); pass(900); play("b8c6"); pass(ms); running = false; popup = Triple("Draw by agreement", "strip", 1); pass(12_000) }
        // A slow engine, told to stop when the page's result is read; it answers the stop with its move and "resign".
        for (ms in listOf(200L, 1000L, 2500L)) five("slow-engine-result-$ms", want = listOf("app result draw agreement"), or = listOf(loss, "app result draw agreement"),
            prepare = { FakeEngine.install(it, Installed("fab1e5b", ResigningEngine(7, false, 4))) }) {
            pass(1000); line("e2e4", "e7e5", "g1f3"); pass(900); play("b8c6"); pass(ms); running = false; popup = Triple("Draw by agreement", "strip", 1); pass(15_000) }
        // As Black: the engine resigns after five plies.
        five("black-page-says-white-resigned", white = false, want = listOf(loss, "app result win resignation"), prepare = { FakeEngine.install(it, Installed("fab1e5b", ResigningEngine(7, true, 5))) }) {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6", "f1c4"); pass(4000); running = false; popup = Triple("White resigned", "strip", 1); pass(12_000) }
        five("black-page-says-black-resigned", white = false, want = listOf(loss), prepare = { FakeEngine.install(it, Installed("fab1e5b", ResigningEngine(7, true, 5))) }) {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6", "f1c4"); pass(4000); running = false; popup = Triple("Black resigned", "strip", 1); pass(12_000) }
        // Locked in between.
        five("lock-then-draw", want = emptyList()) { resigned(); lockPhone(); awayFor(20_000); running = false; popup = Triple("Draw by agreement", "strip", 1); startAgain(); pass(12_000) }
        // The next game at once, with and without the old result still on the page.
        // (Whether the text is looked at in time depends on the 3 s rhythm. The next game's engine resigns after 4 plies too.)
        for (gap in listOf(200L, 1000L, 1600L, 3000L)) for (stays in listOf(false, true))
            five("draw-$gap-then-next-game${if (stays) "-text-stays" else ""}", games = 2, want = listOf(loss, loss), or = listOf(loss, "app result draw agreement", loss)) {
                resigned(); running = false; popup = Triple("Draw by agreement", "strip", 1); pass(gap); val p = popup; newGame(); if (stays) popup = p; pass(3000); waitMove(); line("d2d4", "d7d5"); popup = null; line("c2c4", "e7e6"); pass(5000) }
        five("draw-read-then-taken-back-and-played-on-then-win", want = listOf(loss, "app result draw agreement", "app result win resignation")) {
            resigned(); running = false; popup = Triple("Draw by agreement", "strip", 1); pass(8000); popup = null; play("f1c4"); pass(3000); play("g8f6"); pass(5000)
            running = false; popup = Triple("Black resigned", "strip", 1); pass(12_000) }
        five("loss-read-then-looks-back-and-forward", want = listOf(loss, loss)) {
            resigned(); running = false; popup = Triple("White resigned", "strip", 1); pass(8000); val k = moves; setPosition(k.dropLast(2)); pass(5000); setPosition(k); pass(12_000) }
        // What stays switched on.
        for (how in listOf("clocks-run", "clocks-stand", "still", "blinks", "loss-on-page")) add(s("R3C", "cost-$how", blink = how == "blinks", prepare = resign, script = {
            resigned(); if (how != "clocks-run") running = false; if (how == "loss-on-page") { blink = true; popup = Triple("White resigned", "strip", 1) }
            pass(15_000); val a = v.ocr.fullCalls; val b = v.ocr.calls; pass(60_000); println("R3COST $how: whole=${v.ocr.fullCalls - a} all=${v.ocr.calls - b} in 60 s")
        }, check = { null }))
        add(s("R3C", "cost-whole-page-moves", prepare = resign, script = { resigned(); running = false; flicker = true; pass(15_000); val a = v.ocr.fullCalls; val b = v.ocr.calls; pass(60_000); println("R3COST flicker: whole=${v.ocr.fullCalls - a} all=${v.ocr.calls - b} in 60 s") }, check = { null }))
        add(s("R3C", "cost-normal-game-whole-page-moves", script = { pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); pass(3000); running = false; flicker = true; pass(15_000); val a = v.ocr.fullCalls; val b = v.ocr.calls; pass(60_000); println("R3COST normal flicker: whole=${v.ocr.fullCalls - a} all=${v.ocr.calls - b} in 60 s") }, check = { null }))

        for (w in listOf("resigned", "resigned-loss-read", "normal", "won-read")) add(s("R3M", "cost-mover-$w", prepare = if (w.startsWith("resigned")) resign else null, script = {
            if (w.startsWith("resigned")) resigned() else { pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); pass(3000) }
            running = false; mover = true; if (w == "resigned-loss-read") popup = Triple("White resigned", "strip", 1); if (w == "won-read") popup = Triple("Black resigned", "strip", 1)
            pass(15_000); val a = v.ocr.fullCalls; val b = v.ocr.calls; pass(60_000); println("R3COST mover $w: whole=${v.ocr.fullCalls - a} all=${v.ocr.calls - b} in 60 s")
        }, check = { null }))

        // FB-6: he steps back through the game move by move; one piece is seen halfway for [looks] looks.
        fun Game.looks(n: Int) { repeat(n) { tick() } }
        for (white in listOf(true, false)) for (clock in listOf(600_000L, null)) for (whose in listOf("w", "b")) for (n in listOf(1, 2, 3, 5)) for (dir in listOf("back", "forward"))
            add(s("R3B", "$dir-${if (white) "White" else "Black"}-${if (clock == null) "noclock" else "clock"}-bishop-$whose-$n-looks", clock = clock, white = white, script = {
                pass(1000); line("e2e4", "e7e5", "f1c4", "f8c5", "d2d3", "g8f6", "b1c3", "d7d6"); pass(2500); val k = moves; val at = if (whose == "w") 2 else 3
                val half = k.take(at) + if (whose == "w") "f1e2" else "f8e7"
                flicker = true
                for (m in k.size - 1 downTo at + 1) { setPosition(k.take(m)); pass(900) }
                if (dir == "back") { setPosition(half); looks(n); setPosition(k.take(at)); pass(900) }
                else { setPosition(k.take(at)); pass(900); setPosition(half); looks(n); setPosition(k.take(at + 1)); pass(900) }
                setPosition(k); pass(6000)
            }, check = { if (trackerMoves() != moves) "the app has ${trackerMoves()} (${log().filter { it.startsWith("MOVE_CORRECTED") || it.startsWith("NEEDS") || it.startsWith("LOOKBACK_FORWARD") }.map { it.take(60) }})" else null }))

        // ... or he touches a piece while the earlier position is shown: his own or the other side's, held over a square it can
        // reach or can't, and put back; then he jumps to the game.
        for (white in listOf(true, false)) for (clock in listOf(600_000L, null)) for (at in listOf(3, 4, 5, 6)) for ((n, d) in listOf("Bc4-e2" to "c4e2", "Bc4-c6" to "c4c6", "Bc5-e7" to "c5e7", "Bc5-d6" to "c5d6", "Bc5-c3" to "c5c3")) {
            if (at == 3 && n.startsWith("Bc5")) continue
            add(s("R3G", "drag-$n-at-ply-$at-${if (white) "White" else "Black"}-${if (clock == null) "noclock" else "clock"}", clock = clock, white = white, script = {
                pass(1000); line("e2e4", "e7e5", "f1c4", "f8c5", "d2d3", "g8f6", "b1c3", "d7d6"); pass(2500); val k = moves
                for (m in k.size - 1 downTo at) { setPosition(k.take(m)); pass(900) }
                pass(1000); drag = d; pass(2400); drag = null; pass(900); setPosition(k); pass(6000)
            }, check = { if (trackerMoves() != moves) "the app has ${trackerMoves()} (${log().filter { it.startsWith("MOVE_") || it.startsWith("NEEDS") }.takeLast(3).map { it.take(60) }})" else null }))
        }

        // FB-7: other squares coloured too.
        val red = 0xFFEB6150.toInt(); val blue = 0xFF5A78C8.toInt(); val faint = 0xFFD8D080.toInt()
        for ((take, back, wrong) in listOf(Triple("g6f8", "e8f8", "e7"), Triple("g6e7", "e8e7", "f8"))) for ((cn, col) in listOf("red" to red, "blue" to blue, "faint" to faint)) for (um in listOf(false, true))
            add(s("R3D", "$take-with-$wrong-$cn${if (um) "-unmarked" else ""}", blink = true, script = {
                unmarked = um; pass(1000); line("g1f3", "a7a6", "f3e5", "a6a5", "e5g6", "a5a4"); waitMove(); pass(300)
                marks = mapOf(Chess.sq(wrong) to col); play(take); play(back); pass(7000); waitMove()
            }, check = { pairSeen(take, back)?.let { (if (trackerMoves().size == 8) "WRONG GUESS " else "no guess ") + it } }))
        for ((sq, wrong) in listOf("c6" to "e6", "e6" to "c6")) for ((cn, col) in listOf("red" to red, "faint" to faint)) for (um in listOf(false, true))
            add(s("R3D", "same-kind-$sq-with-$wrong-$cn${if (um) "-unmarked" else ""}", blink = true, script = {
                unmarked = um; pass(1000); line("g1f3", "c7c6", "a2a3", "e7e6", "f3d4", "a7a6"); waitMove(); pass(300)
                marks = mapOf(Chess.sq(wrong) to col); play("d4$sq"); play("d7$sq"); pass(7000); waitMove()
            }, check = { pairSeen("d4$sq", "d7$sq")?.let { (if (trackerMoves().size == 8) "WRONG GUESS " else "no guess ") + it } }))
        // The bubble anywhere near the two squares.
        for ((take, back) in listOf("g6f8" to "e8f8", "g6e7" to "e8e7")) for (um in listOf(false, true)) for (dx in -1..3) for (dy in -1..3)
            // Known and left as it is (older than 2.0's repairs, and very rare): most of these fail, the wrong pair is taken.
            add(s("R3S", "$take-bubble-$dx-$dy${if (um) "-unmarked" else ""}", blink = true, script = {
                unmarked = um; pass(1000); line("g1f3", "a7a6", "f3e5", "a6a5", "e5g6", "a5a4"); waitMove(); pass(300)
                v.bubble.screenX = (page.left + (3.5f + dx * 0.5f) * page.sq).toInt(); v.bubble.screenY = (top + (-0.5f + dy * 0.5f) * page.sq).toInt()
                pass(500); play(take); play(back); pass(7000); waitMove()
            }, check = { pairSeen(take, back)?.let { (if (trackerMoves().size == 8) "WRONG GUESS " else "no guess ") + it } }))
        // Legal-move dots of a piece he touches at once on the other square, and the bubble or the arrow on one of the two.
        for ((take, back, wrong) in listOf(Triple("g6f8", "e8f8", "e7"), Triple("g6e7", "e8e7", "f8"))) for (um in listOf(false, true)) for (what in listOf("dots", "dots-both", "bubble-wrong", "bubble-right", "arrow-wrong", "arrow-right"))
            add(s("R3D", "$take-$what${if (um) "-unmarked" else ""}", blink = true, engine = { seed, quick -> IllegalMoveEngine(seed, quick, 6, if (what == "arrow-wrong") "g6$wrong" else take, if (what.startsWith("arrow")) 99 else 0) }, script = {
                unmarked = um; pass(1000); line("g1f3", "a7a6", "f3e5", "a6a5", "e5g6", "a5a4"); waitMove(); pass(300)
                val right = back.substring(2, 4)
                if (what.startsWith("dots")) dots = listOf(Chess.sq(wrong)) + if (what == "dots-both") listOf(Chess.sq(right)) else emptyList()
                if (what.startsWith("bubble")) { val i = Chess.sq(if (what.endsWith("wrong")) wrong else right); v.bubble.screenX = (page.left + i % 8 * page.sq).toInt() - 10; v.bubble.screenY = (top + (7 - i / 8) * page.sq).toInt() - 10 }
                play(take); play(back); pass(7000); waitMove()
            }, check = { pairSeen(take, back)?.let { (if (trackerMoves().size == 8) "WRONG GUESS " else "no guess ") + it } }))
    }

    fun all(): List<Spec> = if (System.getenv("SUSPECTS") == "OW2") OwnSite.open() else if (System.getenv("REVIEW3") != null) reviewThree() else if (System.getenv("REVIEW2") != null) reviewTwo() else if (System.getenv("SUSPECTS") != null) suspects() else listOf(
        // SC-4: the last line of a stalemate text sits where the status message is while it is first read. With the battery
        // savings on (the normal way) the still screen was then never read again, and the result was lost.
        Spec("fix-SC4-result-touching-the-status-message", 571, w = 610, h = 1328, theme = 1, userWhite = true, clockMs = null, plies = 59,
            ending = "Stalemate", resultPlace = "below", followMoodfish = 0.8321164432314571, quick = true, margin = 0,
            fix = "SC4", noBase = LAST, check = { if (v.gameLog().isEmpty()) "the stalemate on the still screen was never noted: the Game Log is empty" else null }),
        // SC-1: an increment of 5 s, once learned, is still 5 s on the later moves (think times of a fraction of a second).
        s("SC1", "increment-of-5-stays-5", clock = 300_000, inc = 5_000, blink = true, noBase = LAST, script = {
            pass(1000)
            for (m in ("e2e4 e7e5 g1f3 b8c6 f1b5 a7a6 b5a4 g8f6 e1g1 f8e7 f1e1 b7b5 a4b3 d7d6 c2c3 e8g8 h2h3 c6a5 b3c2 c7c5 " +
                    "d2d4 d8c7 b1d2 c5d4 c3d4 a5c6 d2b3 a6a5 c1e3 a5a4 b3d2 c8d7 a1c1 c7b7 d2f1 f8e8 f1g3 h7h6 d4d5 c6b4").split(" ")) {
                if (pos.white == userWhite) { waitMove(); pass(300L + rnd.nextInt(2500)) } else pass(200L + rnd.nextInt(3500))
                play(m); pass(800)
            }
        }, check = {
            val told = FakeEngine.trace.filter { it.contains(" go wtime ") }.map { it.substringAfter("winc ").substringBefore(' ').toInt() / 1000 }.dropWhile { it == 0 }
            if (told.isNotEmpty() && told.all { it == 5 }) null else "${told.count { it != 5 }} of ${told.size} moves after the first learning were told another increment than 5: $told"
        }),
        // F1: the page scrolls one square while the arrow shows.
        s("F1", "page-scrolls", script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); pass(300)
            scroll(page.sq.toInt()); pass(1500)
        }, check = { arrowOffSquare() }),
        // F6: no clock and nothing else moving, so the opponent's move arrives as one picture.
        s("F6", "still-screen", clock = null, script = {
            // Something blinks while the user moves, so that move is seen; then the screen goes still.
            blink = true; pass(1000); line("e2e4"); pass(1500); blink = false; pass(600); play("e7e5"); pass(1500)
        }, check = { if (trackerMoves().size < 2) "the opponent's move e7e5 was not seen 1.5 s after it was played (moves: ${trackerMoves()})" else null }),
        // Since the moods version a stopped overlay forgets everything (this was F2 "after-restart", which wanted the game back).
        s("MEM", "restart-forgets-the-game", blink = true, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); pass(400)
            restartOverlay(); pass(3000); known = trackerMoves()
            newGame(); pass(3000); line("d2d4", "d7d5"); waitMove()
        }, check = { if (known.isNotEmpty()) "after the restart the app still has $known" else if (v.gameLog().isNotEmpty()) "it still lists ${v.gameLog()}" else newGameFound() }),
        // F2 (b): the user plays Black and the page draws the start position from White's side for a moment.
        s("F2", "flipped", white = false, blink = true, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6", "f1c4"); waitMove(); pass(400); markNow()
            glimpseStart(flipped = true); line("g8f6", "d2d3"); waitMove()
        }, check = { keptGame(mark) }),
        // F2 (c): Moodfish resigned, but the user plays on; then a start position flashes.
        s("F2", "after-resignation", blink = true, engine = { seed, quick -> ResigningEngine(seed, quick, 4) }, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); pass(400)
            if (!log().any { it.startsWith("RESIGN_SHOWN ") }) error("Moodfish did not resign")
            play("f1c4"); pass(900); play("f8c5"); pass(800); waitMove(); pass(400); markNow()
            glimpseStart(); line("d2d3", "d7d6"); waitMove()
        }, check = { keptGame(mark) }),
        // F2 (d): the page showed another position for a while, so the app says "Needs a new game" and keeps the game
        // aside; a start position flashes, then the game is back.
        s("F2", "needs-new-game", blink = true, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); pass(400)
            val k = moves
            setPosition(k + listOf("f1c4", "f8c5", "d2d3")); pass(14000)
            if (!log().any { it.startsWith("NEEDS_NEW_GAME ") }) error("no Needs a new game: " + log().takeLast(8))
            markNow()
            setPosition(emptyList()); pass(600); setPosition(k); pass(1500)
            line("f1c4", "f8c5"); waitMove()
        }, check = { keptGame(mark) }),
        // F3: the user captures and the opponent retakes on the same square before the next look.
        s("F3", "recapture", blink = true, script = {
            pass(1000); line("e2e4", "d7d5"); waitMove(); pass(400)
            play("e4d5"); play("d8d5"); pass(1500)
        }, check = { if (trackerMoves() != moves) "after exd5 Qxd5 the app has ${trackerMoves()}" else null }),
        // F4: at ply 8 the user looks back to ply 4 for a moment, then jumps to the live position.
        s("F4", "look-back", blink = true, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6", "f1c4", "f8c5", "d2d3", "d7d6"); waitMove(); pass(400)
            val full = moves
            var oldArrow: String? = null
            onTick = { if (oldArrow == null && trackerMoves().size == 4 && shownMove() != null) oldArrow = shownMove() }
            setPosition(full.take(4)); pass(1500); setPosition(full); pass(1500)
            onTick = null
            markLog = log().size
            if (oldArrow != null) error("arrow $oldArrow shown for the earlier position")
            waitMove()
        }, check = {
            when {
                trackerMoves() != moves -> "after jumping back to the live position the app has ${trackerMoves()}"
                log().drop(markLog).any { it.startsWith("NEEDS_NEW_GAME ") } -> "the app said Needs a new game"
                shownMove() == null -> "no arrow for the live position"
                else -> null
            }
        }),
        // F5: a game stops after a move each (aborted, no result shown), and the next 10+0 game starts.
        s("F5", "after-short-game", script = {
            pass(1000); line("e2e4", "e7e5"); running = false; pass(1000)
            markNow(); newGame(); pass(5000)
        }, check = {
            when {
                newGames() == mark -> "no new game 5 s after the new start position (log: ${log().drop(markLog).filter { !it.startsWith("CLOCK_OCR") }.takeLast(3)})"
                shownMove() == null -> "no arrow for White's first move"
                else -> null
            }
        }),
        // F7: a 1-minute game; the opponent's clock can't be read when the user's turn starts with 30 s left.
        s("F7", "one-clock-unread", clock = 60_000, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); pass(400)
            myMs = 30_000; play("f1c4"); pass(900)
            oppClockHidden = true; play("f8c5"); pass(600); waitMove()
        }, check = {
            val go = FakeEngine.trace.lastOrNull { it.contains(" go ") } ?: ""
            if (" wtime " !in go) "with one clock unread Moodfish was told: ${go.substringAfter(' ')}" else null
        }),
        // F8 (a): a series score under the board while the game runs.
        s("F8", "series-score", script = {
            pass(1000); line("e2e4", "e7e5"); popup = Triple("Friend 1 - 0 You", "top", 1)
            line("g1f3", "b8c6", "f1c4", "f8c5"); waitMove()
        }, check = { falseResult() }),
        // F8 (b): an engine bar's "White wins 54%" while the clocks run.
        s("F8", "eval-text", script = {
            pass(1000); line("e2e4", "e7e5"); popup = Triple("White wins 54%", "top", 1)
            line("g1f3", "b8c6", "f1c4", "f8c5"); waitMove()
        }, check = { falseResult() }),
        // F8 (c): a result was read while the clocks stood still, but play goes on; then a start position flashes.
        s("F8", "play-goes-on", blink = true, script = {
            pass(1000); line("e2e4", "e7e5")
            running = false; popup = Triple("White won by resignation", "top", 1); pass(4000); popup = null; running = true
            if (!log().any { it.startsWith("GAME_LOG_ADDED ") }) error("the result was not read")
            line("g1f3", "b8c6"); waitMove(); pass(400); markNow()
            glimpseStart(); line("f1c4", "f8c5"); waitMove()
        }, check = { if (v.get(v.tracker, "gameOver") == true) "the game still counts as over after play went on" else keptGame(mark) }),
        // F10 (a): the notification shade covers the board for a second while the arrow shows.
        s("F10", "shade-over-arrow", blink = true, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); pass(400)
            boardGone = true; pass(1000); boardGone = false; pass(1500)
        }, check = { if (v.call(v.service, "getArrowMask") == null) "no arrow 1.5 s after the board came back (move ${shownMove()})" else null }),
        // F10 (b): Moodfish's move arrives while the shade is down.
        s("F10", "move-while-covered", blink = true, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3"); pass(900); play("b8c6"); pass(250)
            boardGone = true; pass(4000); boardGone = false; pass(1500)
        }, check = { if (v.call(v.service, "getArrowMask") == null) "no arrow 1.5 s after the board came back (move ${shownMove()})" else null }),
        // F11: the user pauses with a long-press, the opponent moves, the user resumes.
        s("F11", "resume-on-my-turn", blink = true, script = {
            pass(1000); line("e2e4", "e7e5"); waitMove(); pass(400); play("g1f3"); pass(800)
            togglePause(); pass(500); play("b8c6"); pass(1500); togglePause(); pass(2500)
        }, check = {
            when {
                trackerMoves() != moves -> "the app has ${trackerMoves()}"
                shownMove() == null -> "no move 2.5 s after resuming on the user's turn"
                else -> null
            }
        }),
        // Claude Code's fix 1: a stop arrives at the moment the engine process is launched. The app always cancels the
        // start along with the stop, which already ends such an engine in 1.3.0; this test uses a start that is not
        // cancelled, to check the new guard itself.
        s("CC1", "stop-during-launch", script = {
            pass(1000)
            val e = newEngine()
            val cfg = v.get(v.tracker, "activeConfig")
            SimProcessBuilder.onStart = Runnable { e.javaClass.getMethod("stopEngine").invoke(e) }
            callSuspend(e, "startEngine", cfg)
            pass(500)
            launched = SimProcessBuilder.last
        }, check = { if (launched?.isAlive == true) "an engine launched during the stop is still running" else null }),
        // Claude Code's fix 2 (CHECK-1.3 F19, second half): the overlay is stopped and started again quickly, and the old
        // engine's shutdown runs after the new engine has started the AI chip's server.
        s("CC2", "old-engine-stops-new-chip", aiChip = true, assets = chipAssets(), script = {
            pass(1500)
            if (chipSocket() == null) error("the AI chip did not start with the stand-in library: ${stubLog()} ${log().filter { it.startsWith("AI_CHIP") }}")
            val old = v.get(v.tracker, "engine")!!
            val e = newEngine()
            callSuspend(e, "startEngine", v.get(v.tracker, "activeConfig"))
            old.javaClass.getMethod("stopEngine").invoke(old)
            pass(500)
        }, check = { if (chipSocket() == null) "the old engine's shutdown stopped the new engine's AI chip server (stand-in log: ${stubLog()})" else null }),
        // Claude Code's fix 3 (a): a cut-off copy of the AI chip's graph from an interrupted first start.
        s("CC3", "cut-off-graph", aiChip = true, assets = chipAssets(GRAPH),
            prepare = { File(it, "maia3-79m-split-nopow.graph").writeBytes(GRAPH.copyOf(GRAPH.size / 2)) }, script = { pass(1500) },
            check = {
                val f = File(v.filesDir, "maia3-79m-split-nopow.graph")
                if (!f.readBytes().contentEquals(GRAPH)) "the graph in the app's files has ${f.length()} of ${GRAPH.size} bytes" else null
            }),
        // Claude Code's fix 3 (b): a damaged compiled cache.
        s("CC3", "damaged-cache", aiChip = true, assets = chipAssets(GRAPH),
            prepare = { File(it, "maia3-79m-split-nopow.graph").writeBytes(GRAPH); File(it, "maia79_snp_htp_fp16.onnx").writeText("BAD") },
            script = { pass(1500) },
            check = { if (chipSocket() == null) "the AI chip fell back to the CPU (${log().filter { it.startsWith("AI_CHIP") }})" else null }),
        // F17: Moodfish's move reaches the screen's thread only after the user's own move was seen, as when the user moves
        // in the instant between the tracker's last check and the drawing. The replay runs one step at a time, so the
        // test hands the overlay that late move itself, the way the search's last step does.
        s("F17", "arrow-after-move", blink = true, script = {
            pass(1000); line("e2e4", "e7e5"); waitMove(); pass(400)
            val rev = v.call(v.service, "getCurrentReview") ?: error("no arrow to start with")
            play(shownMove()!!); pass(600)
            if (trackerMoves().size != 3) error("the user's move was not seen")
            v.service.javaClass.methods.first { it.name == "setLatestReview" }.invoke(v.service, rev, true)
            Sim.drain(); pass(600)
        }, check = { v.call(v.service, "getArrowMask")?.let { "an arrow for the move just played (${shownMove()}) is drawn after the move" } }),
        // F6 with the 1.4 switch C2+C3 on: a result shows on a still screen. The second look (F8) must come from the
        // picture kept for F6. 1.3.0 logs a result on the first read and has no C2+C3, so this fails only on the 1.5
        // code before the fix (checked by putting back ScreenBoardTracker.kt from a530d02 and running it as "new").
        s("F6", "result-still-in-place", flags = listOf("battery_c2c3"),
            noBase = "1.3.0 has no second look to lose; fails on a530d02's code", script = {
            pass(1000); line("e2e4", "e7e5"); running = false
            popup = Triple("White won by resignation", "top", 1); pass(6000)
        }, check = {
            if (log().none { it.startsWith("GAME_LOG_ADDED ") }) "the result on the still screen was not logged" else null
        }),
        // F20: a result that comes less than 3 s after the last text scan, on a screen that then stays still.
        s("F20", "result-on-still-screen", script = { endsOnStillScreen() }, check = { resultWithin(5000) }),
        s("F20", "result-on-still-screen-switches", flags = listOf("battery_c1", "battery_c9", "battery_c10", "battery_c2c3"), script = { endsOnStillScreen() }, check = { resultWithin(5000) }),
        // F20: the owner leaves the page right after a result was first seen. The home screen must not be searched for a board forever.
        s("F20", "leaves-after-first-look", blink = true, noBase = "1.3.0 has no second look; fails on cec18a9's code", script = {
            pass(1000); line("e2e4", "e7e5"); running = false; popup = Triple("White won by resignation", "top", 1)
            var n = 0; while (log().none { it.startsWith("RESULT_SEEN_ONCE ") } && n++ < 40) pass(200)
            if (log().none { it.startsWith("RESULT_SEEN_ONCE ") }) error("the result was not seen")
            blink = false; boardGone = true; pass(20000)
        }, check = {
            val looks = (v.get(v.tracker, "framesNoBoard") as java.util.concurrent.atomic.AtomicLong).get()
            if (looks > 20) "a still home screen was searched for a board $looks times in 20 s" else null
        }),
        // F21: with C1 on, something covers the result at the second look, then goes away.
        s("F21", "covered-at-second-look", blink = true, flags = listOf("battery_c1"), noBase = "1.3.0 has no second look and no C1; fails on cec18a9's code", script = {
            pass(1000); line("e2e4", "e7e5"); running = false
            val result = Triple("White won by resignation", "top", 1)
            popup = result; var n = 0
            while (log().none { it.startsWith("RESULT_SEEN_ONCE ") } && n++ < 40) pass(200)
            popup = Triple("New message", "top", 2); n = 0
            while (log().none { it.startsWith("RESULT_NOT_CONFIRMED ") } && n++ < 30) pass(200)
            popup = result; shownAt = Sim.now; pass(10000)
        }, check = { resultWithin(6000) }),
        // F22: a slow scroll, with a running clock and on a page where nothing else moves.
        s("F22", "slow-scroll", script = { slowScroll() }, check = { scrolledArrow() }),
        s("F22", "slow-scroll-still-page", clock = null, script = { slowScroll() }, check = { scrolledArrow() }),
        s("F22", "slow-scroll-switches", clock = null, flags = listOf("battery_c1", "battery_c9", "battery_c10", "battery_c2c3"), script = { slowScroll() }, check = { scrolledArrow() }),
        // F23: the page always shows a result-like text. It may hold the first arrow back for a moment, no later one.
        s("F23", "text-on-the-page", script = {
            pass(1000); line("e2e4", "e7e5"); popup = Triple("White wins 54%", "top", 1)
            line("g1f3", "b8c6"); markLog = log().size; line("f1c4", "f8c5", "d2d3", "d7d6"); waitMove(); pass(600)
        }, check = {
            falseResult() ?: log().drop(markLog).firstOrNull { it.startsWith("ARROW_WAITS_FOR_RESULT_CHECK ") }?.let { "an arrow waited for the page's own text: $it" }
        }),
        // F24: a real new game while an older, unfinished one is kept. Without clocks: a bot moves first within 5 s.
        s("F24", "bot-game-after-restart", clock = null, blink = true, noBase = "1.3.0 gets this right; fails on cec18a9's code", script = {
            restartAfter("e2e4", "e7e5", "g1f3", "b8c6")
            userWhite = false; newGame(); boardGone = false; pass(1500); play("e2e4"); pass(1000); waitMove(); pass(400)
        }, check = { newGameFound() }),
        s("F24", "bot-game-after-needs-new-game", clock = null, white = false, blink = true, noBase = "1.3.0 gets this right; fails on cec18a9's code", script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6", "f1c4"); waitMove(); pass(400)
            setPosition(moves + listOf("f8c5", "d2d3", "d7d6")); pass(14000)
            if (log().none { it.startsWith("NEEDS_NEW_GAME ") }) error("the old game was not lost")
            newGame(); pass(1500); play("d2d4"); pass(1000); waitMove(); pass(400)
        }, check = { if (trackerMoves() != moves) "app has ${trackerMoves()}, page has $moves" else if (shownMove() == null) "no arrow in the new game" else null }),
        s("F24", "other-colour-without-clocks", clock = null, blink = true, noBase = "1.3.0 gets this right; fails on cec18a9's code", script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); pass(400)
            userWhite = false; newGame(); pass(1500); play("e2e4"); pass(1000); waitMove(); pass(400)
        }, check = { newGameFound() }),
        // F24: with clocks, and White's clock already running when the board is first seen.
        s("F24", "clock-running-after-restart", blink = true, noBase = "1.3.0 gets this right; fails on cec18a9's code", script = {
            restartAfter("e2e4", "e7e5", "g1f3", "b8c6", "f1c4", "f8c5")
            newGame(); running = true; pass(3000); boardGone = false; pass(3000); play("e2e4"); pass(900); play("e7e5"); pass(600); waitMove(); pass(400)
        }, check = { newGameFound() }),
        s("F24", "shorter-game-clock-running", blink = true, noBase = "1.3.0 gets this right; fails on cec18a9's code", script = {
            restartAfter("e2e4", "e7e5", "g1f3", "b8c6", "f1c4", "f8c5")
            newGame(); myMs = 300_000; oppMs = 300_000; running = true; pass(3000); boardGone = false; pass(3000); play("e2e4"); pass(900); play("e7e5"); pass(600); waitMove(); pass(400)
        }, check = { newGameFound() }),
        s("F24", "other-colour-after-short-game", blink = true, noBase = "1.3.0 gets this right; fails on cec18a9's code", script = {
            pass(1000); waitMove(); pass(1200); play("e2e4"); pass(900); play("e7e5"); pass(500)
            userWhite = false; newGame(); running = true; pass(6000); play("e2e4"); pass(1000); waitMove(); pass(400)
        }, check = { newGameFound() }),
        // Since the moods version (this was F24 "glimpse-before-saved-game", which wanted the saved game back): no file has the game.
        s("MEM", "no-game-in-any-file", clock = null, blink = true, script = {
            restartAfter("e2e4", "e7e5", "g1f3", "b8c6"); known = trackerMoves()
            userWhite = false; newGame(); boardGone = false; pass(1500); play("e2e4"); pass(1000); waitMove(); pass(400)
        }, check = { filesWithGames().let { if (it.isNotEmpty()) "these files hold a game: $it" else if (known.isNotEmpty()) "the app still has $known" else newGameFound() } }),
        // R6: here only the app's own engine is there, and it dies at every try of this turn. A tap on the red bubble asks again.
        s("S8", "engine-gives-no-move", blink = true, noBase = "2.0.0, new code only", engine = { seed, quick -> DyingEngine(seed, quick, 4, times = 2) }, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3"); pass(900); play("b8c6"); pass(10_000); mark = if (shownMove() == null) 0 else 1
            v.service.javaClass.getDeclaredMethod("onBubbleClicked").apply { isAccessible = true }.invoke(v.service); Sim.drain(); pass(8000)
        }, check = { if (mark != 0) "the engine was meant to fail here" else if (shownMove() == null) "no arrow 8 s after the tap; status '${v.get(v.tracker, "lastGameStatus")}'; ${engineLog()}" else null }),
        // Engine files (LAST-APP.md, section 4): the engine before takes over in the same turn, then the app's own.
        s("H1", "engine-dies-twice", blink = true, noBase = "2.0.0, new code only", prepare = { FakeEngine.install(it, Installed("bbbbbbb", DyingEngine(7, true, 4)), Installed("aaaaaaa", ThinkingEngine(7, true))) }, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3"); pass(900); play("b8c6"); pass(8000); mark = if (shownMove() == null) 1 else 0
            line("f1c4", "f8c5", "b1c3", "g8f6"); waitMove(); pass(400)
        }, check = {
            val gone = File(v.filesDir, "engine/1-bbbbbbb-000000/strikes")
            when {
                mark == 1 -> "no arrow 8 s after the engine died twice: ${engineLog()}"
                playingNow() != "1-aaaaaaa-000000" -> "the engine before doesn't play: ${playingNow()}"
                !gone.exists() || gone.readText() != "1" -> "the failed engine has no strike"
                v.get(v.call(v.service, "getCurrentStatus")!!, "standIn") == null -> "the screen doesn't say that another engine plays"
                keepsTold().isEmpty() || keepsTold().last() != "app restore game" -> "the engine that took over wasn't given what the other one kept: ${keepsTold()}"
                trackerMoves() != moves -> "the change of engines lost the game"
                else -> null
            }
        }),
        // The engine that takes over has no mood to say, so it says nothing: the lost engine's line must not stay on the screen.
        s("NZ", "mood-of-a-lost-engine", blink = true, noBase = "2.0.0, new code only", prepare = { FakeEngine.install(it, Installed("bbbbbbb", DyingEngine(7, true, 4))) }, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3"); mark = if (v.get(v.call(v.service, "getCurrentStatus")!!, "mood") == null) 1 else 0
            pass(900); play("b8c6"); pass(8000); line("f1c4", "f8c5"); waitMove(); pass(400)
        }, check = {
            when {
                mark == 1 -> "the first engine's mood was meant to show"
                playingNow() != "own" -> "the app's own engine was meant to take over: ${playingNow()}"
                else -> v.get(v.call(v.service, "getCurrentStatus")!!, "mood")?.let { "the mood on the screen is the lost engine's: '$it'" }
            }
        }),
        s("H2", "engine-names-another-commit", blink = true, noBase = "2.0.0, new code only", prepare = { FakeEngine.install(it, Installed("bbbbbbb", ThinkingEngine(7, true), names = "ccccccc"), Installed("aaaaaaa", ThinkingEngine(7, true))) }, script = {
            pass(3000); line("e2e4", "e7e5"); waitMove(); pass(400)
        }, check = { if (playingNow() != "1-aaaaaaa-000000") "an engine that isn't the one meant plays: ${playingNow()} ${engineLog()}" else newGameFound() }),
        s("H3", "engine-hangs-twice", blink = true, noBase = "2.0.0, new code only", prepare = { FakeEngine.install(it, Installed("bbbbbbb", DeafEngine(7, true, 4)), Installed("aaaaaaa", ThinkingEngine(7, true))) }, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3"); pass(900); play("b8c6"); pass(6000); shownAt = Sim.now
            while (shownMove() == null && Sim.now < shownAt + 560_000) pass(1000)
            markLog = (left(true) / 1000).toInt()
        }, check = { if (shownMove() == null || markLog < 120) "an engine that hung twice left $markLog s; arrow ${shownMove()}; ${v.timedLog.filter { l -> listOf("TIMEOUT", "RETRY", "LAUNCH", "ENGINE_", "RESTART", "READY").any { l.second.startsWith(it) } }.takeLast(9).map { "${(it.first - shownAt) / 1000}s ${it.second.take(60)}" }}" else if (playingNow() != "1-aaaaaaa-000000") "wrong engine: ${playingNow()}" else null }),
        // FA-3: an engine that says its `app keep` line before `uciok` as well. After a restart the app must give back what
        // it held from before the restart, not what the new process said while it started.
        s("FA-3", "keep-said-before-uciok-is-not-what-comes-back", blink = true, noBase = "2.0.0, new code only", prepare = { FakeEngine.install(it, Installed("bbbbbbb", ThinkingEngine(7, true), keepBeforeUciok = true)) }, script = {
            pass(1000); line("e2e4", "e7e5"); waitMove(); pass(400)
            SimProcessBuilder.last.destroyForcibly(); pass(500); line("g1f3", "b8c6"); waitMove(); pass(400)
        }, check = {
            when {
                newGames() != 1 -> "one game was meant to be played, the engine heard ${newGames()}"
                keepsTold().isEmpty() -> "after its restart the engine was given nothing back"
                keepsTold() != listOf("app restore game") -> "only 'app restore game' was due, once, after the restart (what the engine kept of the game begun); the engine was told ${keepsTold()}"
                trackerMoves() != moves -> "the game was lost"
                else -> null
            }
        }),
        s("H4", "engine-says-more-than-the-app-knows", blink = true, noBase = "2.0.0, new code only", prepare = { FakeEngine.install(it, Installed("bbbbbbb", ThinkingEngine(7, true), alsoSays = "info string app dance 5\ninfo string app\ninfo string app brain perhaps\ninfo string app keep\n")) }, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); pass(400)
        }, check = { if (playingNow() != "1-bbbbbbb-000000") "the engine was given up: ${engineLog()}" else newGameFound() }),
        s("H5", "kept-over-a-restart-and-a-lock", blink = true, noBase = "2.0.0, new code only", prepare = { FakeEngine.install(it, Installed("bbbbbbb", ThinkingEngine(7, true))) }, script = {
            pass(1000); line("e2e4", "e7e5"); waitMove(); pass(400)
            SimProcessBuilder.last.destroyForcibly(); pass(500); line("g1f3", "b8c6"); waitMove(); pass(400)
            Thread.sleep(300) // the fault file is written on a real thread
            known = keepsTold(); lockPhone(); awayFor(30_000); startAgain(); pass(3000); waitMove(); pass(400)
            mark = keepsTold().size // each start begins a new list
            v.call(v.service, "onDestroy"); v.finish(); awayFor(30_000); startAgain(); pass(5000)
        }, check = {
            val faults = v.filesDir.listFiles()!!.filter { it.name.startsWith("fault-") }
            when {
                known != listOf("app restore game") -> "after its restart the engine was told $known"
                mark != 1 -> "after the phone was locked the engine wasn't given its memory back"
                keepsTold().isNotEmpty() -> "the user stopped the overlay, and the engine still got its memory back"
                faults.none { it.readText().contains("ENGINE_ENDED what=died") } -> "no fault file says the engine died"
                filesWithGames().isNotEmpty() -> "these files hold a move: ${filesWithGames()}"
                else -> null
            }
        }),
        s("H6", "result-and-a-glimpse-of-a-new-game", blink = true, noBase = "2.0.0, new code only", prepare = { FakeEngine.install(it, Installed("bbbbbbb", ThinkingEngine(7, true))) }, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); pass(400); known = moves; val mine = left(true); val his = left(false)
            newGame(); pass(7000); setPosition(known); myMs = mine; oppMs = his; running = true; pass(3000); waitMove(); pass(400)
            line("f1c4", "f8c5"); waitMove(); mark = appLines().size
            newGame(); play("f2f3"); play("e7e5"); play("g2g4"); play("d8h4"); newGame(); pass(8000)
        }, check = {
            if (newGames() < 2) "the start position started no new game, so this shows nothing" else if (appLines().take(mark) != listOf("app resumed")) "after the glimpse the engine was told ${appLines().take(mark)}" else null
        }),
        s("H7", "mate-is-told-before-the-next-game", blink = true, noBase = "2.0.0, new code only", prepare = { FakeEngine.install(it, Installed("bbbbbbb", ThinkingEngine(7, true))) }, script = {
            pass(1000); line("f2f3", "e7e5", "g2g4", "d8h4"); pass(5000); newGame(); pass(8000); waitMove()
        }, check = {
            val told = FakeEngine.trace.map { it.substringAfter(' ') }.filter { it.startsWith("app result") || it == "ucinewgame" }
            val seen = v.loader.loadClass("com.chess.overlay.Events").let { c -> (c.getMethod("since", Long::class.java).invoke(c.getField("INSTANCE").get(null), 0L) as List<*>).map { e -> v.get(e!!, "text").toString() } }
            if (told != listOf("ucinewgame", "app result loss checkmate", "ucinewgame")) "the engine was told $told"
            else if (seen.any { it.contains("result loss") || it.contains("keep game") }) "the events hold the result" else null
        }),
        // FA-1: an engine file whose engine answers once with a move that isn't legal (the queen jumps over her own pawn).
        // The square it starts from holds a piece of his, so today's check lets it through.
        s("FA-1", "engine-plays-an-illegal-move-once", blink = true, noBase = "2.0.0, new code only", prepare = { FakeEngine.install(it, Installed("bbbbbbb", IllegalMoveEngine(7, true, 4, "d1d3")), Installed("aaaaaaa", ThinkingEngine(7, true))) }, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3"); pass(900); play("b8c6"); pass(12_000)
        }, check = {
            val shown = shownMove()
            when {
                FakeEngine.trace.none { it.contains(" go ") } -> "the engine was never asked, so this shows nothing"
                shown == "d1d3" -> "the arrow shows d1d3, which isn't legal after ${moves.joinToString(" ")}; playing ${playingNow()}; ${engineLog()}"
                shown == null -> "no arrow 12 s after an illegal answer, though the same engine or the one before could have been asked again: status '${v.get(v.tracker, "lastGameStatus")}'"
                shown !in pos.legalMoves() -> "the arrow shows $shown, which isn't legal"
                trackerMoves() != moves -> "the game was lost"
                else -> null
            }
        }),
        // F25: looking back at an earlier move must not teach an increment.
        s("F25", "look-back-on-my-turn", blink = true, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); pass(6000); play("f1c4"); pass(800); play("f8c5"); pass(600); waitMove(); pass(1500)
            lookBack(2, 1500); pass(600); waitMove(); pass(500)
        }, check = { falseIncrement() ?: if (trackerMoves() != moves) "the game was not kept" else null }),
        s("F25", "look-back-on-their-turn", blink = true, noBase = "1.3.0 gets this right; fails on cec18a9's code", script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); pass(5000); play("f1c4"); pass(800)
            lookBack(1, 1200); pass(800); play("f8c5"); pass(600); waitMove(); pass(500)
            play("d2d3"); pass(900); play("d7d6"); pass(600); waitMove(); pass(500)
        }, check = { falseIncrement() ?: if (trackerMoves() != moves) "the game was not kept" else null }),
        // F26: the opponent moves while the owner looks back three plies, on a running clock and on a still page.
        s("F26", "opponent-moves-during-look-back", blink = true, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6", "f1c4", "f8c5"); waitMove(); pass(400); play("d2d3"); pass(800)
            val full = moves; setPosition(full.dropLast(3)); pass(1500); setPosition(full + "d7d6"); pass(2500); waitMove()
        }, check = { newGameFound() }),
        s("F26", "opponent-moves-during-look-back-still", clock = null, script = {
            blink = true; pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6", "f1c4", "f8c5"); waitMove(); pass(400); play("d2d3"); pass(800)
            val full = moves; setPosition(full.dropLast(3)); pass(1500); blink = false; pass(400); setPosition(full + "d7d6"); pass(2500); waitMove()
        }, check = { newGameFound() }),
        // F27: a game aborted after one move, then a new one that starts with the same move and ends with a result.
        s("F27", "same-first-move-after-abort", white = false, blink = true, noBase = "1.3.0 gets this right; fails on cec18a9's code", script = {
            pass(1000); play("e2e4"); pass(600); waitMove(); pass(400); running = false
            popup = Triple("Game aborted", "top", 1); pass(5000); popup = null
            newGame(); pass(2500); line("e2e4", "e7e5", "g1f3", "b8c6"); running = false
            popup = Triple("White won by resignation", "top", 1); pass(6000)
        }, check = { val n = log().count { it.startsWith("GAME_LOG_ADDED ") }; if (n != 2) "$n of 2 games are in the Game Log" else null }),
        // F28: paused for two of the owner's turns of 20 s, then resumed while the owner's clock can't be read.
        s("F28", "unread-clock-after-pause", clock = 300_000, blink = true, noBase = "1.3.0 gets this right; fails on cec18a9's code", script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); pass(400); play("f1c4"); pass(800)
            togglePause(); play("f8c5"); pass(20000); play("d2d3"); pass(900); play("d7d6"); pass(20000); play("c2c3"); pass(900)
            shownAt = left(true); myClockHidden = true; play("g8f6"); pass(500); togglePause(); pass(2500)
        }, check = {
            val go = FakeEngine.trace.last { it.contains(" go ") }.substringAfter(" go ")
            val told = Regex("wtime (\\d+)").find(go)?.let { it.groupValues[1].toLong() + 2000 }
            if (told != null && kotlin.math.abs(told - shownAt) > 5000) "Moodfish was told $told ms, the clock showed $shownAt ms" else null
        }),
        // F29: the same with C1 on, which leaves out clock reads that can't find a 0:00.
        s("F29", "text-on-the-page-c1", flags = listOf("battery_c1"), script = {
            pass(1000); line("e2e4", "e7e5"); popup = Triple("White wins 54%", "top", 1); line("g1f3", "b8c6", "f1c4", "f8c5"); waitMove()
        }, check = { falseResult() }),
        s("F29", "text-on-the-page-all", flags = listOf("battery_c1", "battery_c9", "battery_c10", "battery_c2c3"), script = {
            pass(1000); line("e2e4", "e7e5"); popup = Triple("White wins 54%", "top", 1); line("g1f3", "b8c6", "f1c4", "f8c5"); waitMove()
        }, check = { falseResult() }),
        // F29: the three texts the OnePlus test of 25 Dec saw taken for results with C1 on, each on the page long enough for two looks.
        s("F29", "phone-test-texts-all", flags = listOf("battery_c1", "battery_c9", "battery_c10", "battery_c2c3"), script = {
            pass(1000); line("e2e4", "e7e5"); waitMove()
            for (text in listOf("White wins 54%", "Puzzle: White wins", "Last game: aborted")) { popup = Triple(text, "top", 1); pass(8000); popup = null; pass(4000) }
            line("g1f3", "b8c6"); waitMove()
        }, check = { falseResult() }),
        // F30: with C2+C3 on, a slow text read ends after newer pictures came. The kept picture must be the newest one.
        s("F30", "text-gone-before-the-read-ends", clock = null, blink = true, flags = listOf("battery_c2c3"), noBase = "1.3.0 has no second look; fails on cec18a9's code", script = {
            pass(1000); line("e2e4", "e7e5"); waitMove(); pass(400); blink = false; pass(4500)
            v.ocr.delayMs = 500; popup = Triple("White won by resignation", "top", 1); pass(200); popup = null; pass(6000)
        }, check = { if (log().any { it.startsWith("GAME_LOG_ADDED ") }) "a text that had gone was logged as the result" else null }),
        s("F30", "move-during-a-slow-read", clock = null, blink = true, flags = listOf("battery_c2c3"), noBase = "1.3.0 has no second look; fails on cec18a9's code", script = {
            pass(1000); line("e2e4", "e7e5"); waitMove(); pass(400); play("g1f3"); pass(900); blink = false; pass(4500)
            v.ocr.delayMs = 1500; popup = Triple("White wins 54%", "top", 1); pass(200); v.ocr.delayMs = 0; popup = null; play("b8c6"); pass(8000)
        }, check = { log().firstOrNull { it.startsWith("UNDO ") }?.let { "a played move was taken back: $it" } }),
        // F31: the board is covered in the instant between Moodfish's answer and its arrow reaching the screen's thread.
        s("F31", "covered-as-the-move-comes", blink = true, script = {
            pass(1000); line("e2e4", "e7e5"); waitMove(); pass(400)
            val rev = v.call(v.service, "getCurrentReview") ?: error("no arrow to start with")
            v.call(v.service, "clearReview"); Sim.drain()
            v.service.javaClass.methods.first { it.name == "setLatestReview" }.invoke(v.service, rev, true)
            v.service.javaClass.methods.first { it.name == "setBoardVisible" }.invoke(v.service, false)
            Sim.drain(); boardGone = true; pass(1200); boardGone = false; pass(1500)
        }, check = { if (v.call(v.service, "getArrowMask") == null) "no arrow 1.5 s after the board came back" else null }),
        // F32: Moodfish's clock is misread as 0:00 when its turn starts, and the game goes on.
        s("F32", "clock-misread-as-zero", blink = true, script = {
            pass(1000); line("e2e4", "e7e5"); waitMove(); pass(400); play("g1f3"); pass(900)
            val m = myMs; myMs = 0; play("b8c6"); pass(700); myMs = m
            if (log().none { it.startsWith("CLOCK_ZERO_TIMEOUT ") }) error("the clock was not read as 0:00")
            play("f1c4"); pass(900); play("f8c5"); pass(600); waitMove(); pass(400)
            if (shownMove() == null || trackerMoves() != moves) error("the game did not go on")
            running = false; popup = Triple("White won by resignation", "top", 1); pass(6000)
        }, check = {
            if (log().none { it.startsWith("GAME_LOG_") && it.contains("endedBy='resignation'") }) "the Game Log still has the misread time out, not the real result" else null
        }),
        // G1: Moodfish's 10:00 clock is misread as l0:00 for one read, then normal again.
        s("G1", "own-l000", blink = true, noBase = "Gemini bug check", script = {
            pass(1000); line("e2e4", "e7e5"); waitMove(); pass(400); play("g1f3"); pass(900)
            myClockHidden = true; pass(250)
            val size = (page.sq * 0.42).toInt().coerceAtLeast(20)
            page.text(spec.w - (page.sq * 1.75).toInt(), top + boardSize + (page.sq * 0.35).toInt(), size, "l0:00", 0xFF101010.toInt(), 0xFFF5F5F5.toInt())
            play("b8c6"); pass(700); myClockHidden = false; waitMove(); pass(400)
        }, check = {
            val to = log().firstOrNull { it.startsWith("CLOCK_ZERO_TIMEOUT ") }
            val ocr = log().firstOrNull { it.startsWith("CLOCK_OCR ") && it.contains("my=0ms('0:00')") }
            when {
                to != null -> "false timeout on l0:00: $to (ocr: $ocr)"
                log().any { it.startsWith("GAME_LOG_ADDED ") } -> "game logged on l0:00: ${log().first { it.startsWith("GAME_LOG_ADDED ") }}"
                shownMove() == null -> "no arrow in that turn after l0:00"
                else -> null
            }
        }),
        // G1: opponent's 10:00 clock is misread as I0:00 for one read, then normal again.
        s("G1", "opp-I000", blink = true, noBase = "Gemini bug check", script = {
            pass(1000); line("e2e4", "e7e5"); waitMove(); pass(400); play("g1f3"); pass(900)
            oppClockHidden = true; pass(250)
            val size = (page.sq * 0.42).toInt().coerceAtLeast(20)
            page.text(spec.w - (page.sq * 1.75).toInt(), top - (page.sq * 0.8).toInt(), size, "I0:00", 0xFF101010.toInt(), 0xFFF5F5F5.toInt())
            play("b8c6"); pass(700); oppClockHidden = false; waitMove(); pass(400)
        }, check = {
            val to = log().firstOrNull { it.startsWith("CLOCK_ZERO_TIMEOUT ") }
            val ocr = log().firstOrNull { it.startsWith("CLOCK_OCR ") && it.contains("opp=0ms('0:00')") }
            when {
                to != null -> "false timeout on I0:00: $to (ocr: $ocr)"
                log().any { it.startsWith("GAME_LOG_ADDED ") } -> "game logged on I0:00: ${log().first { it.startsWith("GAME_LOG_ADDED ") }}"
                shownMove() == null -> "no arrow in that turn after I0:00"
                else -> null
            }
        }),
        // G5: chat line "You won't get away with that!" stays on screen for 6 s without clocks.
        s("G5", "chat-you-wont", clock = null, blink = true, noBase = "Gemini bug check", script = {
            pass(1000); line("e2e4", "e7e5"); waitMove(); pass(400)
            popup = Triple("You won't get away with that!", "top", 1); pass(6000)
        }, check = {
            val r = log().firstOrNull { it.startsWith("GAME_LOG_ADDED ") }
            when {
                r != null -> "false result logged: $r"
                v.get(v.tracker, "gameOver") == true -> "game marked over on chat text"
                shownMove() == null -> "arrow disappeared on chat text"
                else -> null
            }
        }),
        // G5: eval line "White wins 54%" stays on screen for 6 s without clocks.
        s("G5", "white-wins-54", clock = null, blink = true, noBase = "Gemini bug check", script = {
            pass(1000); line("e2e4", "e7e5"); waitMove(); pass(400)
            popup = Triple("White wins 54%", "top", 1); pass(6000)
        }, check = {
            val r = log().firstOrNull { it.startsWith("GAME_LOG_ADDED ") }
            when {
                r != null -> "false result logged: $r"
                v.get(v.tracker, "gameOver") == true -> "game marked over on eval text"
                shownMove() == null -> "arrow disappeared on eval text"
                else -> null
            }
        }),
        // G7: 410 plies via knight repetitions (off startpos), then take back 1 ply and check move list and next position command.
        s("G7", "undo-after-400-plies", clock = null, blink = true, noBase = "Gemini bug check", script = {
            pass(1000)
            // Stay off startpos (e2e4 e7e5 first) so the mid-game startpos guard never fires during knight repeats.
            val seq = buildList {
                add("e2e4"); add("e7e5")
                repeat(102) { add("g1f3"); add("g8f6"); add("f3g1"); add("f6g8") }
            }
            for ((i, m) in seq.withIndex()) {
                play(m)
                var w = 0
                while (trackerMoves().size < i + 1 && w++ < 15) pass(200)
            }
            if (trackerMoves().size != 410) error("setup expected 410 plies, app has ${trackerMoves().size} (last log: ${log().takeLast(5)})")
            setPosition(moves.dropLast(1)); pass(1500)
            known = trackerMoves()
            mark = FakeEngine.trace.size
            play("b8c6"); pass(1000); waitMove(5000)
        }, check = {
            val posCmd = FakeEngine.trace.drop(mark).lastOrNull { it.contains(" position startpos moves ") }
            val sent = posCmd?.substringAfter(" moves ")?.split(" ")?.filter { it.isNotEmpty() }?.size
            when {
                known.size != 409 -> "after 1-ply undo from 410 app has ${known.size} plies (expected 409); next position had $sent moves"
                sent != 410 -> "next position command had $sent moves (expected 410): $posCmd"
                else -> null
            }
        }),
        // G9, with what 2.0.0 has instead of the app's own moods: the Game Log and what the engine is told.
        s("G9a", "taken-back-mate-then-the-other-side-mates", clock = null, blink = true, noBase = LAST, prepare = { FakeEngine.install(it, Installed("bbbbbbb", ThinkingEngine(7, true))) }, script = {
            pass(1000); for (m in listOf("f2f3", "e7e5", "g2g4", "d8h4")) { play(m); pass(550) }
            if (log().none { it.startsWith("GAME_LOG_ADDED ") && it.contains("Opponent won") }) error("first mate not logged")
            setPosition(moves.dropLast(2)); pass(1500)
            for (m in listOf("f3f4", "e5f4", "e2e4", "h7h6", "f1c4", "h6h5", "d1f3", "h5h4", "f3f4", "h4h3", "f4f7")) { play(m); pass(550) }
            pass(1000)
        }, check = { secondEnding("Moodfish won/checkmate", "app result win checkmate") }),
        s("G9b", "taken-back-mate-then-a-draw-on-the-page", clock = null, blink = true, noBase = LAST, prepare = { FakeEngine.install(it, Installed("bbbbbbb", ThinkingEngine(7, true))) }, script = {
            pass(1000); for (m in listOf("f2f3", "e7e5", "g2g4", "d8h4")) { play(m); pass(550) }
            if (log().none { it.startsWith("GAME_LOG_ADDED ") && it.contains("Opponent won") }) error("first mate not logged")
            setPosition(moves.dropLast(2)); pass(1500)
            popup = Triple("Draw by agreement", "top", 1); pass(5000)
        }, check = { secondEnding("Draw/agreement", "app result draw agreement") }),
        // G9's other side: looking back at a mate and forward again stays one game in the list.
        s("G9c", "mate-looked-back-at", clock = null, blink = true, noBase = LAST, script = {
            pass(1000); for (m in listOf("f2f3", "e7e5", "g2g4", "d8h4")) { play(m); pass(550) }
            lookBack(2, 1500); pass(3000)
        }, check = { val g = v.gameLog(); if (g.startsWith("Opponent won/checkmate") && !g.contains("|")) null else "Game Log: $g" }),
        // G10: the game is still followed, so no new game is asked for: the bubble is red and a tap on it asks again.
        s("G10a", "impossible-move-from-the-engine", clock = null, blink = true, noBase = LAST,
            engine = { seed, quick -> object : EngineScript {
                private val inner = ThinkingEngine(seed, quick)
                private var fired = false
                override fun onGo(position: String, go: String): List<Pair<Long, String>> {
                    val n = position.substringAfter("moves ", "").split(" ").count { it.isNotEmpty() }
                    if (!fired && n == 2) { fired = true; return listOf(150L to "bestmove e5e6") }
                    return inner.onGo(position, go)
                }
            } },
            script = {
                pass(1000); line("e2e4", "e7e5"); pass(3000)
                known = listOf(v.get(v.bubble, "bubbleState").toString(), shownMove().toString())
                v.service.javaClass.getDeclaredMethod("onBubbleClicked").apply { isAccessible = true }.invoke(v.service)
                Sim.drain(); waitMove(5000); pass(500)
            },
            check = {
                val now = v.get(v.bubble, "bubbleState").toString()
                if (known != listOf("PROBLEM", "null")) "after the impossible move the bubble and arrow were $known"
                else if (now != "MOVE_READY" || trackerMoves() != moves) "after the tap: bubble $now, arrow ${shownMove()}, app has ${trackerMoves()}"
                else null
            }),
        // T3's S4: a new game of the same colour after one in which nobody moved. Only the clocks tell.
        s("T3S4", "another-time-control-before-any-move", blink = true, noBase = LAST, script = {
            pass(1000); waitMove(); pass(2000); markNow()
            boardGone = true; pass(1500); myMs = 300_000; oppMs = 300_000; boardGone = false; pass(3000); waitMove(); pass(500)
        }, check = {
            val go = FakeEngine.trace.lastOrNull { it.contains(" go ") }?.substringAfter(" go ")
            if (newGames() != mark + 1) "no new game: the engine was last asked $go" else if (go?.startsWith("wtime 298000 btime 300000") != true) "asked with the old clocks: $go" else if (shownMove() == null) "no arrow" else null
        }),
        s("T3S4b", "same-game-after-a-look-away-before-any-move", blink = true, noBase = LAST, script = {
            pass(1000); waitMove(); pass(2000); markNow()
            running = true; boardGone = true; pass(9000); boardGone = false; pass(3000)
        }, check = { if (newGames() != mark) "a new game was started from the same one" else if (shownMove() == null) "no arrow" else null }),
        // T3's S5: the first pictures after the overlay starts can show the screen still changing.
        s("T3S5", "odd-picture-as-the-overlay-starts", blink = true, noBase = LAST, script = {
            setPosition(listOf("e2e4", "e7e5", "g1f3", "b8c6")); pass(900); newGame(); pass(4000); waitMove()
        }, check = { if (log().any { it.startsWith("NEEDS_NEW_GAME ") }) "a new game was asked for at the start" else newGameFound() }),
        s("T3S5b", "unknown-game-that-stays-is-still-said", clock = null, noBase = LAST, script = {
            setPosition(listOf("e2e4", "e7e5", "g1f3", "b8c6")); pass(5000)
        }, check = { if (v.get(v.tracker, "needsNewGame") != true) "5 s on an unknown still position nothing says it needs a new game" else null }),
        // F33: the owner starts the next game right after the result was first read, or leaves the page and starts it later.
        s("F33", "quick-rematch", blink = true, noBase = "1.3.0 gets this right; fails on cec18a9's code", script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); running = false; popup = Triple("White won by resignation", "top", 1)
            var n = 0; while (log().none { it.startsWith("RESULT_SEEN_ONCE ") } && n++ < 40) pass(200)
            newGame(); pass(6000)
        }, check = { val n = log().count { it.startsWith("GAME_LOG_ADDED ") }; if (n != 1) "$n of 1 finished games are in the Game Log" else if (shownMove() == null) "no arrow in the new game" else null }),
        s("F33", "leaves-then-new-game", blink = true, noBase = "1.3.0 gets this right; fails on cec18a9's code", script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); running = false; popup = Triple("White won by resignation", "top", 1)
            var n = 0; while (log().none { it.startsWith("RESULT_SEEN_ONCE ") } && n++ < 40) pass(200)
            boardGone = true; pass(40000); newGame(); boardGone = false; pass(6000)
        }, check = { val n = log().count { it.startsWith("GAME_LOG_ADDED ") }; if (n != 1) "$n of 1 finished games are in the Game Log" else if (shownMove() == null) "no arrow in the new game" else null }),
        // F24: the start position flashes from the other side while the kept game's clocks happen to look like the start of a 5-minute game.
        s("F24", "glimpse-at-five-minutes", white = false, blink = true, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); myMs = 282_000; oppMs = 301_400; line("f1c4"); waitMove(); pass(400); markNow()
            glimpseStart(flipped = true); line("g8f6", "d2d3"); waitMove()
        }, check = { keptGame(mark) }),
        // F28: the opponent's clock can't be read for the rest of the game, and one of the owner's turns passes while paused.
        s("F28", "opponent-clock-unread-and-a-pause", clock = 300_000, blink = true, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); pass(400); oppClockHidden = true
            play("f1c4"); pass(900); play("f8c5"); pass(600); waitMove(); pass(400)
            play("d2d3"); pass(800); togglePause(); play("d7d6"); pass(3000); play("c2c3"); pass(900); play("g8f6"); pass(500); togglePause(); pass(2500)
            waitMove(); pass(400); play("b1d2"); pass(900); play("e8g8"); pass(600); waitMove(); pass(400)
        }, check = { FakeEngine.trace.lastOrNull { it.contains(" go movetime") }?.let { "Moodfish was told to think 3 s whatever its clock says: ${it.substringAfter(" go ")}" } }),
        // F33 and F27 together: an abort read once, then a new game with the same first move.
        s("F33", "abort-read-once-same-first-move", white = false, blink = true, noBase = "1.3.0 gets this right; fails on cec18a9's code, which loses the result", script = {
            pass(1000); play("e2e4"); pass(600); waitMove(); pass(400); running = false
            popup = Triple("Game aborted", "top", 1)
            var n = 0; while (log().none { it.startsWith("RESULT_SEEN_ONCE ") } && n++ < 40) pass(200)
            newGame(); pass(4500); play("e2e4"); pass(1500)
        }, check = {
            if (log().count { it.startsWith("GAME_LOG_ADDED ") } != 1) "the aborted game is not in the Game Log"
            else log().firstOrNull { it.startsWith("RESUMED_FROM_STASH") }?.let { "the new game was taken for the aborted one: $it" }
        }),
        // F33: the next game is found while the second look at the old result is still reading the clocks (each read takes 0.6 s).
        s("F33", "rematch-during-the-second-look", blink = true, noBase = "1.3.0 has no second look; on cec18a9 the new game is ended by the old result", script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); running = false; popup = Triple("White won by resignation", "top", 1)
            var n = 0; while (log().none { it.startsWith("RESULT_SEEN_ONCE ") } && n++ < 40) pass(200)
            v.ocr.delayMs = 600; n = 0; while (v.get(v.tracker, "resultScanInFlight") != true && n++ < 20) pass(200)
            newGame(); markLog = log().size; pass(3000); v.ocr.delayMs = 0; pass(5000)
        }, check = {
            val logged = log().count { it.startsWith("GAME_LOG_ADDED ") }
            val games = log().drop(markLog).count { it.startsWith("NEW_GAME count") }
            if (logged != 1) "the old game was logged $logged times" else if (games != 1) "the new game was started $games times" else if (shownMove() == null) "no arrow in the new game" else null
        }),
        // F33: after a result was read once the page shows the start position for 6 s, then the finished game again.
        s("F33", "back-from-the-start-position", clock = null, blink = true, noBase = "1.3.0 logs it once at the first look; fails when the old game is kept as unfinished", script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); pass(3200)
            val k = moves; popup = Triple("White won by resignation", "top", 1)
            var n = 0; while (log().none { it.startsWith("RESULT_SEEN_ONCE ") } && n++ < 40) pass(200)
            setPosition(emptyList()); pass(6500); setPosition(k); pass(6000)
        }, check = { val n = log().count { it.startsWith("GAME_LOG_ADDED ") }; if (n != 1) "the game was logged $n times" else null }),
        // F34: with C1 on, a clock that jumps down (a page reload, as the phone test does it) and then runs out.
        s("F34", "opponent-time-out-after-a-jump", flags = listOf("battery_c1"), noBase = "C1 only", script = {
            pass(1000); line("e2e4", "e7e5"); waitMove(); pass(400); play("g1f3"); pass(900);
            oppMs = 2_000L + (oppMs - left(false)); pass(2100); running = false; oppMs = 0; shownAt = Sim.now; pass(8000)
        }, check = { timeOut() }),
        s("F34", "own-time-out-after-a-jump", flags = listOf("battery_c1"), noBase = "C1 only", script = {
            pass(1000); line("e2e4", "e7e5"); waitMove(); pass(400);
            myMs = 2_000L + (myMs - left(true)); pass(2100); running = false; myMs = 0; shownAt = Sim.now; pass(8000)
        }, check = { timeOut() }),
        s("F34", "opponent-time-out-after-a-jump-all", flags = listOf("battery_c1", "battery_c9", "battery_c10", "battery_c2c3"), noBase = "C1 only", script = {
            pass(1000); line("e2e4", "e7e5"); waitMove(); pass(400); play("g1f3"); pass(900);
            oppMs = 2_000L + (oppMs - left(false)); pass(2100); running = false; oppMs = 0; shownAt = Sim.now; pass(8000)
        }, check = { timeOut() }),
        // F34: with C1 on, clocks that run down in the usual way, on a page where nothing else moves.
        s("F34", "opponent-time-out", clock = 40_000, flags = listOf("battery_c1"), noBase = "C1 only", script = {
            pass(1000); line("e2e4", "e7e5"); waitMove(); pass(400); play("g1f3"); pass(left(false)); running = false; oppMs = 0; shownAt = Sim.now; pass(8000)
        }, check = { timeOut() }),
        s("F34", "own-time-out", clock = 40_000, flags = listOf("battery_c1"), noBase = "C1 only", script = {
            pass(1000); line("e2e4", "e7e5"); pass(left(true)); running = false; myMs = 0; shownAt = Sim.now; pass(8000)
        }, check = { timeOut() }),
        // F18: another app opens the main screen with the bench extras. 1.3.0 starts the server for anyone, by reading:
        // MainActivity.onCreate() calls MaiaQnnServer.startEx() for bench_gpu_server with no check.
        s("F18", "bench-hook-needs-switch", noBase = "1.3.0 runs these hooks inside its main screen, which can't run on this computer", script = {
            pass(500)
            val hooks = v.loader.loadClass("com.chess.overlay.BenchHooks").let { it.getField("INSTANCE").get(null) }
            val handle = hooks.javaClass.methods.first { it.name == "handle" }
            val intent = android.content.Intent().putExtra("bench_gpu_server", true).putExtra("bench_dev", "qnn-gpu" as Any)
            benchResults = listOf(handle.invoke(hooks, android.content.Context(), intent) as Boolean)
            File(v.filesDir, "bench_hooks").writeText("")
            benchResults = benchResults + (handle.invoke(hooks, android.content.Context(), intent) as Boolean)
            Thread.sleep(300)
        }, check = {
            when {
                benchResults[0] -> "the hook ran without the switch file"
                !log().any { it.startsWith("BENCH_HOOK_REFUSED ") } -> "no BENCH_HOOK_REFUSED line"
                !benchResults[1] -> "the hook did not run with the switch file"
                else -> null
            }
        }),
        // Old AI files from 1.0/1.1 left in the app's storage after the update.
        s("OLD", "old-ai-files", prepare = { File(it, "maia_gpu_ctx.onnx").writeBytes(ByteArray(3000)); File(it, "maia3-23m-noeinsum.graph").writeBytes(ByteArray(5000)) },
            script = { pass(1000) },
            check = {
                val left = listOf("maia_gpu_ctx.onnx", "maia3-23m-noeinsum.graph").filter { File(v.filesDir, it).exists() }
                if (left.isNotEmpty()) "still in the app's files: $left" else null
            }),
        // ---- Fable's bug check, 27/28 December 2026. Each of these FAILS because of the fault it is named after. ----
        // FB1: no clocks and nothing else moving on the page, so each move arrives as ONE picture. The opponent takes the
        // piece the owner has just moved: only 3 squares differ from the arrow's position, the arrow is not taken away,
        // so no second picture ever comes and the app stays two moves behind with the old arrow still drawn.
        s("FB1", "still-page-moved-piece-taken-white", clock = null, noBase = NB, script = {
            pass(1000); waitMove(); pass(400); play("e2e4"); pass(1500); play("d7d5"); pass(800); waitMove(); pass(400)
            if (trackerMoves() != moves) error("setup: the first two moves were not followed: ${trackerMoves()}")
            awayFromMinute(14_000); play("f1c4"); pass(1500); play("d5c4"); pass(8000)
        }, check = { behindOnStillPage() }),
        s("FB1", "still-page-moved-piece-taken-black", clock = null, white = false, noBase = NB, script = {
            pass(1000); play("e2e4"); pass(800); waitMove(); pass(400)
            if (trackerMoves() != moves) error("setup: White's first move was not followed: ${trackerMoves()}")
            awayFromMinute(14_000); play("d7d5"); pass(1500); play("e4d5"); pass(8000)
        }, check = { behindOnStillPage() }),
        // FB1, what follows: from that state he plays on. (a) he drags his next move, the opponent answers; (b) he taps the piece first.
        s("FB1", "still-page-then-he-drags-on", clock = null, white = false, noBase = NB, script = {
            pass(1000); play("e2e4"); pass(800); waitMove(); pass(400)
            awayFromMinute(30_000); play("d7d5"); pass(1500); play("e4d5"); pass(4000)
            drag = "d8d5"; pass(700); drag = null; play("d8d5"); pass(2500); play("b1c3"); pass(1500)
            drag = "d5a5"; pass(700); drag = null; play("d5a5"); pass(2500); play("g1f3"); pass(8000)
        }, check = {
            if (trackerMoves() != moves) "three of his moves later the app has ${trackerMoves()}, the page has $moves; needs a new game: ${v.get(v.tracker, "needsNewGame")}; arrow drawn: ${v.call(v.service, "getArrowMask") != null} (${shownMove()}); log: ${log().filter { it.startsWith("NEEDS_NEW") || it.startsWith("MOVE_") || it.startsWith("UNRECOG") || it.startsWith("LOOK") }.takeLast(5)}" else null
        }),
        s("FB1", "still-page-drags-on-two-minutes-later", clock = null, white = false, noBase = NB, script = {
            pass(1000); play("e2e4"); pass(800); waitMove(); pass(400)
            awayFromMinute(30_000); play("d7d5"); pass(1500); play("e4d5"); pass(4000)
            drag = "d8d5"; pass(700); drag = null; play("d8d5"); pass(2500); play("b1c3"); pass(1500)
            drag = "d5a5"; pass(700); drag = null; play("d5a5"); pass(2500); play("g1f3"); pass(120_000)
        }, check = {
            if (trackerMoves() != moves) "two minutes later the app has ${trackerMoves()}, the page has $moves; needs a new game: ${v.get(v.tracker, "needsNewGame")}; arrow drawn: ${v.call(v.service, "getArrowMask") != null}; log: ${log().filter { it.startsWith("NEEDS_NEW") || it.startsWith("MOVE_") || it.startsWith("GAME_LOST") || it.startsWith("STASH") }.takeLast(4)}" else null
        }),
        s("FS1", "still-page-then-he-taps-a-piece", clock = null, white = false, noBase = NB, script = {
            pass(1000); play("e2e4"); pass(800); waitMove(); pass(400)
            awayFromMinute(30_000); play("d7d5"); pass(1500); play("e4d5"); pass(4000)
            dots = listOf(Chess.sq("d7"), Chess.sq("d6"), Chess.sq("d5")); pass(3000); dots = emptyList(); pass(300)
        }, check = { behindOnStillPage() }),
        // FA1 (agreed on 2026-12-25 as left alone, shown here for what it looks like): he takes, the opponent takes back.
        s("FA1", "still-page-capture-recapture", clock = null, noBase = NB, script = {
            pass(1000); waitMove(); pass(400); play("e2e4"); pass(1500); play("d7d5"); pass(800); waitMove(); pass(400)
            if (trackerMoves() != moves) error("setup: the first two moves were not followed: ${trackerMoves()}")
            awayFromMinute(14_000); play("e4d5"); pass(1500); play("d8d5"); pass(8000)
        }, check = { behindOnStillPage() }),
        // FA1 (agreed on 2026-12-24, F6 never looks again on his own move): the arrow he has just followed stays drawn.
        s("FA1", "still-page-own-move-keeps-arrow", clock = null, noBase = NB, script = {
            pass(1000); waitMove(); pass(400); awayFromMinute(14_000)
            play(shownMove() ?: error("setup: no arrow")); pass(8000)
        }, check = {
            if (v.call(v.service, "getArrowMask") != null && trackerMoves() != moves) "8 s after his own move the arrow for the position before it is still drawn (${shownMove()}); the app has ${trackerMoves()}, the page has $moves" else null
        }),
        // FS: sound. An ordinary move and answer on the same still page is followed (the arrow is hidden at 4 changed squares, which makes a new picture).
        s("FS1", "still-page-plain-moves-white", clock = null, noBase = NB, script = {
            pass(1000); waitMove(); pass(400); awayFromMinute(14_000)
            play("e2e4"); pass(1500); play("e7e5"); pass(8000)
        }, check = { behindOnStillPage() }),
        s("FS1", "still-page-plain-moves-black", clock = null, white = false, noBase = NB, script = {
            pass(1000); play("e2e4"); pass(800); waitMove(); pass(400)
            if (trackerMoves() != moves) error("setup: White's first move was not followed: ${trackerMoves()}")
            awayFromMinute(14_000); play("e7e5"); pass(1500); play("g1f3"); pass(8000)
        }, check = { behindOnStillPage() }),
        // FB2: a 5+0 game. Right after the owner's move the board is covered for 6 s (the shade, another app).
        s("FB2", "increment-from-a-covered-board", clock = 300_000, blink = true, noBase = NB, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); pass(3000)
            play("f1c4"); boardGone = true; pass(6000); boardGone = false; pass(900); play("f8c5"); pass(600); waitMove(); pass(500)
            line("d2d3", "d7d6"); waitMove(); pass(500)
        }, check = { falseIncrement() ?: if (trackerMoves() != moves) "the game was not kept: ${trackerMoves()}" else null }),
        // FB2: the same game; he moves, looks at another app for 20 s, the opponent answers meanwhile.
        s("FB2", "increment-after-looking-away", clock = 300_000, blink = true, noBase = NB, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); pass(3000)
            play("f1c4"); boardGone = true; pass(5000); play("f8c5"); pass(15_000); boardGone = false; pass(1500); waitMove(); pass(500)
            line("d2d3", "d7d6"); waitMove(); pass(500)
        }, check = { falseIncrement() ?: if (trackerMoves() != moves) "the game was not kept: ${trackerMoves()}" else null }),
        // FB4: he pauses the arrows with a long press while one is shown, and switches them on again in the same position.
        s("FB4", "no-arrow-after-pause-and-resume", blink = true, noBase = NB, script = {
            pass(1000); line("e2e4", "e7e5"); waitMove(); pass(1000)
            if (v.call(v.service, "getArrowMask") == null) error("setup: no arrow before the pause")
            togglePause(); pass(3000); togglePause(); pass(5000)
        }, check = { if (v.call(v.service, "getArrowMask") == null) "5 s after switching the arrows back on there is none (the move is ready: ${shownMove()})" else null }),
        // FB3: a 10+0 game; the engine hangs once while thinking (it answers neither the search nor "stop").
        s("FB3", "engine-hangs-once", blink = true, noBase = NB, engine = { seed, quick -> DeafEngine(seed, quick, 2) }, script = {
            pass(1000); waitMove(); pass(400); play("e2e4"); pass(900); play("e7e5"); pass(6000)
            play("g1f3"); pass(900); play("b8c6"); shownAt = Sim.now; markLog = log().size; pass(60_000)
        }, check = {
            val state = v.get(v.get(v.tracker, "engine")!!, "currentState")
            if (shownMove() == null) "60 s after the next turn began there is still no arrow (engine state $state, my clock ${left(true) / 1000} s; log since: ${log().drop(markLog).filter { !it.startsWith("CLOCK_OCR") && !it.startsWith("<<< info") && !it.startsWith("FRAME_STATS") }.take(6)})" else null
        }),
        s("S7", "engine-hangs", blink = true, noBase = "repaired for 2.0.0, new code only", engine = { seed, quick -> HangingEngine(seed, quick, 4, deaf = true) }, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3"); pass(900); play("b8c6"); shownAt = Sim.now; val n = log().size
            var t = 0L; while (t < 620_000 && log().drop(n).none { it.startsWith("TIMEOUT/EOF") }) { pass(1000); t += 1000 }
            markLog = (t / 1000).toInt()
        }, check = { if (markLog > 235) "a hung engine was noticed after $markLog s, clock then: ${left(true) / 1000} s; last: ${log().takeLast(2)}" else null }),
        // An engine that still thinks at the time limit is told to stop, and its move counts.
        s("S7b", "slow-engine-answers-the-stop", blink = true, noBase = LAST, engine = { seed, quick -> HangingEngine(seed, quick, 4) }, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3"); pass(900); play("b8c6"); shownAt = Sim.now
            while (shownMove() == null && Sim.now < shownAt + 300_000) pass(1000)
            mark = if (shownMove() == null) 0 else 1
            pass(400); play("f1c4"); pass(900); play("f8c5"); waitMove(); pass(400)
        }, check = {
            when {
                mark == 0 -> "no arrow 300 s after the engine began to think: ${engineLog()}"
                log().none { it.startsWith(">>> stop (time limit)") } -> "no stop at the time limit: ${engineLog()}"
                events().any { it.startsWith("ENGINE_ENDED") } || log().any { it.startsWith("TIMEOUT/EOF") } -> "the engine was given up: ${engineLog()}"
                else -> newGameFound()
            }
        }),
        // Deaf to the stop too, once: restarted as before, and the next engine's move is shown.
        s("S7c", "engine-deaf-to-the-stop", blink = true, noBase = LAST,
            engine = { seed, quick -> object : EngineScript {
                private val inner = ThinkingEngine(seed, quick)
                private var fired = false
                override fun onGo(position: String, go: String): List<Pair<Long, String>> {
                    val n = position.substringAfter("moves ", "").split(" ").count { it.isNotEmpty() }
                    if (!fired && n == 4) { fired = true; return listOf(86_400_000L to "info string still thinking") }
                    return inner.onGo(position, go)
                }
            } }, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3"); pass(900); play("b8c6"); shownAt = Sim.now
            while (shownMove() == null && Sim.now < shownAt + 300_000) pass(1000)
            markLog = ((Sim.now - shownAt) / 1000).toInt()
        }, check = {
            when {
                log().none { it.startsWith("TIMEOUT/EOF") } || events().none { it.startsWith("ENGINE_ENDED what=hung") } -> "the hang was not noticed: ${engineLog()}"
                markLog > 250 -> "the arrow came only after $markLog s"
                shownMove() == null -> "no arrow after the restart: ${engineLog()}"
                else -> null
            }
        }),
        // R4: the phone locks in mid-game, and Android ends the overlay.
        s("R4a", "locked-in-mid-game", noBase = "repaired for 2.0.0, new code only", script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); pass(400); lockPhone(); awayFor(60_000); startAgain(); pass(3000); waitMove(); pass(400)
            play("f1b5"); pass(900); play("a7a6"); pass(3000); waitMove()
        }, check = { newGameFound() }),
        s("R4b", "both-moved-while-it-was-locked", noBase = "repaired for 2.0.0, new code only", script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); pass(400); lockPhone(); play("f1b5"); play("a7a6"); awayFor(60_000); startAgain(); pass(3000); waitMove(); pass(400)
        }, check = { newGameFound() }),
        s("R4c", "locked-for-too-long", noBase = "repaired for 2.0.0, new code only", script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); pass(400); lockPhone(); awayFor(16 * 60_000L); startAgain(); pass(5000)
        }, check = { if (trackerMoves().isNotEmpty()) "a game from 16 minutes ago was kept: ${trackerMoves()}" else null }),
        // Without a clock, he takes and is taken back; and a piece held still over the wrong square (LAST-APP.md, R1 and R2).
        s("S12a", "still-page-capture-and-recapture", clock = null, noBase = "repaired on 28 December 2026, new code only", script = {
            pass(1000); line("e2e4", "d7d5"); waitMove(); pass(400); play("e4d5"); pass(2000); play("d8d5"); pass(9000)
        }, check = { newGameFound() }),
        s("S12b", "still-page-own-move-only", clock = null, noBase = "repaired on 28 December 2026, new code only", script = {
            pass(1000); line("e2e4", "e7e5"); waitMove(); pass(400); play("g1f3"); pass(9000)
        }, check = { if (trackerMoves() != moves) "his move isn't noticed after 9 s: app has ${trackerMoves()}, page has $moves" else null }),
        s("S12c", "same-capture-with-a-clock", noBase = "repaired on 28 December 2026, new code only", script = {
            pass(1000); line("e2e4", "d7d5"); waitMove(); pass(400); play("e4d5"); pass(2000); play("d8d5"); pass(9000)
        }, check = { newGameFound() }),
        s("S12d", "still-page-capture-and-recapture-battery-switches", clock = null, noBase = "repaired on 28 December 2026, new code only", flags = listOf("battery_c1", "battery_c9", "battery_c10", "battery_c2c3"), script = {
            pass(1000); line("e2e4", "d7d5"); waitMove(); pass(400); play("e4d5"); pass(2000); play("d8d5"); pass(9000)
        }, check = { newGameFound() }),
        // A piece held still over one square, then dropped on another one.
        s("S13a", "held-over-another-square-clock", noBase = "repaired on 28 December 2026, new code only", script = {
            pass(1000); waitMove(); pass(300); drag = "e2e4"; pass(3000); drag = null; play("e2e3"); pass(1500); play("e7e5"); pass(5000); waitMove(6000); pass(300)
        }, check = { newGameFound() }),
        s("S13b", "held-over-another-square-still-page", clock = null, noBase = "repaired on 28 December 2026, new code only", script = {
            pass(1000); waitMove(); pass(300); drag = "e2e4"; pass(3000); drag = null; play("e2e3"); pass(1500); play("e7e5"); pass(5000); waitMove(6000); pass(300)
        }, check = { newGameFound() }),
        s("S13c", "held-and-put-back-still-page", clock = null, noBase = "repaired on 28 December 2026, new code only", script = {
            pass(1000); waitMove(); pass(300); drag = "e2e4"; pass(3000); drag = null; pass(1500); play("d2d4"); pass(1500); play("e7e5"); pass(5000); waitMove(6000); pass(300)
        }, check = { newGameFound() }),
        s("S13d", "held-over-another-square-running-clock", noBase = "repaired on 28 December 2026, new code only", script = {
            pass(1000); line("e2e4", "e7e5"); waitMove(); pass(300); drag = "g1f3"; pass(3000); drag = null; play("g1h3"); pass(1500); play("d7d5"); pass(5000); waitMove(6000); pass(300)
        }, check = { newGameFound() }),
        s("S13e", "held-and-put-back-running-clock", noBase = "repaired on 28 December 2026, new code only", script = {
            pass(1000); line("e2e4", "e7e5"); waitMove(); pass(300); drag = "g1f3"; pass(3000); drag = null; pass(1500); play("b1c3"); pass(1500); play("d7d5"); pass(5000); waitMove(6000); pass(300)
        }, check = { newGameFound() }),
        // The same with the other side's piece, which is dragged on this screen too in a local game.
        s("S13f", "their-piece-held-over-another-square-clock", noBase = LAST, script = {
            pass(1000); waitMove(); play("e2e4"); pass(1500); drag = "e7e6"; pass(3000); drag = null; play("e7e5"); pass(5000); waitMove(6000); pass(300)
        }, check = { newGameFound() }),
        s("S13g", "their-piece-held-over-another-square-still-page", clock = null, noBase = LAST, script = {
            pass(1000); waitMove(); play("e2e4"); pass(1500); drag = "e7e6"; pass(3000); drag = null; play("e7e5"); pass(5000); waitMove(6000); pass(300)
        }, check = { newGameFound() }),
        s("S13h", "their-piece-held-and-put-back", noBase = LAST, script = {
            pass(1000); waitMove(); play("e2e4"); pass(1500); drag = "e7e6"; pass(3000); drag = null; pass(1500); play("d7d5"); pass(5000); waitMove(6000); pass(300)
        }, check = { newGameFound() }),
        s("S13i", "their-piece-held-then-my-quick-reply", noBase = LAST, script = {
            pass(1000); waitMove(); play("e2e4"); pass(1500); drag = "e7e6"; pass(3000); drag = null; play("e7e5"); pass(900); play("g1f3"); pass(3000); play("b8c6"); pass(5000); waitMove(6000); pass(300)
        }, check = { newGameFound() }),
        // Fable B, FB-1: a piece held over a square on its way and put down further along the same line, and the reply is on the
        // board at the same look (a premove, a quick bot). R2 puts a held piece right, R1/F3 read two moves in one look: together
        // they read the reply and "the rest of the way" as two moves, and the game has a move too many.
        s("FBB1", "held-on-the-way-then-reply-at-once", noBase = LAST, script = {
            pass(1000); line("e2e4", "e7e5"); waitMove(); pass(300); drag = "f1c4"; pass(1500); drag = null; play("f1b5"); play("a7a6"); pass(5000); waitMove(6000); pass(300)
        }, check = { newGameFound() }),
        s("FBB1", "held-on-the-way-then-reply-after-200ms", noBase = LAST, script = {
            pass(1000); line("e2e4", "e7e5"); waitMove(); pass(300); drag = "f1c4"; pass(1500); drag = null; play("f1b5"); pass(200); play("a7a6"); pass(5000); waitMove(6000); pass(300)
        }, check = { newGameFound() }),
        s("FBB1", "held-on-the-way-then-reply-after-400ms", noBase = LAST, script = {
            pass(1000); line("e2e4", "e7e5"); waitMove(); pass(300); drag = "f1c4"; pass(1500); drag = null; play("f1b5"); pass(400); play("a7a6"); pass(5000); waitMove(6000); pass(300)
        }, check = { newGameFound() }),
        s("FBB1", "held-on-the-way-then-reply-at-once-no-clock", clock = null, noBase = LAST, script = {
            pass(1000); line("e2e4", "e7e5"); waitMove(); pass(300); drag = "f1c4"; pass(2500); drag = null; play("f1b5"); play("a7a6"); pass(5000); waitMove(6000); pass(300)
        }, check = { newGameFound() }),
        s("FBB1", "pawn-held-on-the-third-rank-then-reply-at-once", noBase = LAST, script = {
            pass(1000); waitMove(); pass(300); drag = "e2e3"; pass(1500); drag = null; play("e2e4"); play("e7e5"); pass(5000); waitMove(6000); pass(300)
        }, check = { newGameFound() }),
        s("FBB1", "their-piece-held-on-the-way-then-my-premove", noBase = LAST, script = {
            pass(1000); waitMove(); play("e2e4"); pass(1500); drag = "e7e6"; pass(1500); drag = null; play("e7e5"); play("g1f3"); pass(3000); play("b8c6"); pass(5000); waitMove(6000); pass(300)
        }, check = { newGameFound() }),
        // The same pictures from honest games: the piece really stood there, and moved on at once after the reply.
        s("FBB1", "their-bishop-moves-twice-the-second-time-at-once", noBase = LAST, script = {
            pass(1000); line("d2d4", "d7d6"); waitMove(); play("g1f3"); pass(1200); play("c8g4"); waitMove(); pass(300); play("h2h3"); play("g4d7"); pass(5000); waitMove(6000); pass(300)
        }, check = { newGameFound() }),
        s("FBB1", "my-bishop-moves-twice-the-second-time-as-a-premove", noBase = LAST, script = {
            pass(1000); line("e2e4", "e7e5"); waitMove(); pass(300); play("f1c4"); pass(1500); play("a7a6"); play("c4b5"); pass(1500); play("a6b5"); pass(5000); waitMove(6000); pass(300)
        }, check = { newGameFound() }),
        s("FBB1", "their-bishop-moves-twice-seen-as-black", white = false, noBase = LAST, script = {
            pass(1000); play("e2e4"); pass(500); line("e7e5"); pass(500); play("f1c4"); waitMove(); pass(300); play("a7a6"); play("c4b3"); pass(5000); waitMove(6000); pass(300)
        }, check = { newGameFound() }),
        // The judge's game: a bot moves the same piece again at once.
        s("JFB", "bot-moves-the-same-piece-again-at-once", noBase = LAST, script = {
            pass(1000); line("e2e4", "e7e5"); waitMove(); play("b1c3"); pass(1500); play("d8g5"); pass(600); waitMove(6000); pass(300)
            play("a2a3"); play("g5h4"); pass(5000); waitMove(6000); pass(300)
        }, check = { newGameFound() }),
        // Fable B, FB-2: a page without clocks. He leaves a game unfinished ("New game", no result on the page) and plays the
        // next one as Black again; White's first move, another than last time, is there before the start position has stood
        // for 5 s (a bot moves at once). The start position was still "held", and R3 doesn't look while a game is unfinished.
        s("FBB2", "no-clock-unfinished-then-black-again-first-move-after-1500ms", clock = null, white = false, noBase = LAST, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6", "f1c4"); waitMove(); pass(600)
            newGame(); pass(1500); play("d2d4"); pass(5000); waitMove(6000); pass(300); play("d7d5"); pass(900); play("c2c4"); pass(5000); waitMove(6000)
        }, check = { newGameFound() }),
        s("FBB2", "no-clock-unfinished-then-black-again-first-move-after-4000ms", clock = null, white = false, noBase = LAST, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6", "f1c4"); waitMove(); pass(600)
            newGame(); pass(4000); play("d2d4"); pass(5000); waitMove(6000); pass(300); play("d7d5"); pass(900); play("c2c4"); pass(5000); waitMove(6000)
        }, check = { newGameFound() }),
        s("FBB2", "no-clock-unfinished-then-black-again-first-move-at-once", clock = null, white = false, noBase = LAST, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6", "f1c4"); waitMove(); pass(600)
            newGame(); pass(300); play("d2d4"); pass(5000); waitMove(6000); pass(300); play("d7d5"); pass(900); play("c2c4"); pass(5000); waitMove(6000)
        }, check = { newGameFound() }),
        // The border: after 6.5 s the start position has been taken for a new game, and all is well.
        s("FBB2", "no-clock-unfinished-then-black-again-first-move-after-6500ms", clock = null, white = false, noBase = LAST, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6", "f1c4"); waitMove(); pass(600)
            newGame(); pass(6500); play("d2d4"); pass(5000); waitMove(6000); pass(300); play("d7d5"); pass(900); play("c2c4"); pass(5000); waitMove(6000)
        }, check = { newGameFound() }),
        // The same first move as last time: it looks like a look back at move 1, and the arrow comes all the same.
        s("FBB2", "no-clock-unfinished-then-black-again-same-first-move", clock = null, white = false, noBase = LAST, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6", "f1c4"); waitMove(); pass(600)
            newGame(); pass(1500); play("e2e4"); pass(5000); waitMove(6000); pass(300); play("d7d5"); pass(900); play("e4d5"); pass(5000); waitMove(6000)
        }, check = { newGameFound() }),
        // NY-1: the same, and the board is away for a moment between the start position and White's first move (shade, page loaded again).
        s("NYA", "no-clock-unfinished-then-black-again-shade-before-the-first-move", clock = null, white = false, noBase = LAST, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6", "f1c4"); waitMove(); pass(600)
            newGame(); pass(1500); boardGone = true; pass(1200); play("d2d4"); boardGone = false; pass(5000); waitMove(6000); pass(300); play("d7d5"); pass(900); play("c2c4"); pass(5000); waitMove(6000)
        }, check = { newGameFound() }),
        s("NYA", "no-clock-unfinished-then-black-again-page-loaded-again-before-the-first-move", clock = null, white = false, noBase = LAST, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6", "f1c4"); waitMove(); pass(600)
            newGame(); pass(2500); boardGone = true; pass(400); play("d2d4"); boardGone = false; pass(5000); waitMove(6000); pass(300); play("d7d5"); pass(900); play("c2c4"); pass(5000); waitMove(6000)
        }, check = { newGameFound() }),
        // The same picture from his own game: he looked at its start, the shade came, and he steps forward again.
        s("NYA", "no-clock-unfinished-looked-at-from-its-start-with-the-shade", clock = null, white = false, blink = true, noBase = LAST, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6", "f1c4"); waitMove(); pass(600); markNow(); val k = moves
            setPosition(emptyList()); pass(900); boardGone = true; pass(900); boardGone = false
            for (n in 1..5) { setPosition(k.take(n)); pass(900) }; pass(3000); waitMove(6000); pass(300)
        }, check = { if (newGames() != mark) "looking at the game's start began a new one" else newGameFound() }),
        // With clocks the new game is known by them.
        s("FBB2", "clock-unfinished-then-black-again-first-move-after-1500ms", white = false, noBase = LAST, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6", "f1c4"); waitMove(); pass(6000)
            newGame(); pass(1500); play("d2d4"); pass(5000); waitMove(6000); pass(300); play("d7d5"); pass(900); play("c2c4"); pass(5000); waitMove(6000)
        }, check = { newGameFound() }),
        // He only looks at the start of his unfinished game and steps forward through its first moves.
        s("FBB2", "no-clock-unfinished-looked-at-from-its-start", clock = null, white = false, blink = true, noBase = LAST, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6", "f1c4"); waitMove(); pass(600); markNow(); val k = moves
            for (n in 0..5) { setPosition(k.take(n)); pass(900) }; pass(3000); waitMove(6000); pass(300)
        }, check = { if (newGames() != mark) "looking at the game's start began a new one" else newGameFound() }),
        // FB-5: the engine's own resignation is written down at once, and the page's text is not read after it.
        // (In the "strip" under the board: the "Moodfish resigns" label lies over the line "below", and a line under it isn't used.)
        s("FBB5", "resigns-then-a-draw-is-agreed-without-a-move", blink = true, noBase = LAST, prepare = { FakeEngine.install(it, Installed("fab1e5b", ResigningEngine(7, true, 4))) }, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); pass(4000)
            running = false; popup = Triple("Draw by agreement", "strip", 1); pass(8000)
        }, check = { if (appLines().lastOrNull { it.startsWith("app result") } != "app result draw agreement") "the page says draw by agreement, the engine heard ${appLines().filter { it.startsWith("app result") }}" else null }),
        s("FBB5", "resigns-then-the-other-side-resigns-without-a-move", blink = true, noBase = LAST, prepare = { FakeEngine.install(it, Installed("fab1e5b", ResigningEngine(7, true, 4))) }, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); pass(4000)
            running = false; popup = Triple("Black resigned", "strip", 1); pass(8000)
        }, check = { if (appLines().lastOrNull { it.startsWith("app result") } != "app result win resignation") "the page says Black resigned (he is White), the engine heard ${appLines().filter { it.startsWith("app result") }}" else null }),
        // The other side of it: with one more move of his the page's result takes the place of the resignation (R9).
        s("FBB5", "resigns-then-plays-on-and-a-draw-is-agreed", blink = true, noBase = LAST, prepare = { FakeEngine.install(it, Installed("fab1e5b", ResigningEngine(7, true, 4))) }, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); pass(2000); play("f1c4"); pass(2500)
            running = false; popup = Triple("Draw by agreement", "strip", 1); pass(8000)
        }, check = { if (appLines().lastOrNull { it.startsWith("app result") } != "app result draw agreement") "he played on and the page says draw by agreement, the engine heard ${appLines().filter { it.startsWith("app result") }}" else null }),
        // FB-5, the ordinary case: he resigns on the page too. One game in the list, and the engine hears it once.
        s("FBB5", "resigns-then-he-resigns-on-the-page", blink = true, noBase = LAST, prepare = { FakeEngine.install(it, Installed("fab1e5b", ResigningEngine(7, true, 4))) }, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); pass(4000)
            running = false; popup = Triple("White resigned", "strip", 1); pass(30_000)
        }, check = { resignedOnce() ?: if (log().none { it.startsWith("RESULT_AS_RESIGNED ") }) "the page was not read" else null }),
        s("FBB5", "resigns-then-the-page-says-only-you-lost", blink = true, noBase = LAST, prepare = { FakeEngine.install(it, Installed("fab1e5b", ResigningEngine(7, true, 4))) }, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); pass(4000)
            running = false; popup = Triple("You lost", "strip", 1); pass(30_000)
        }, check = { resignedOnce() }),
        s("FBB5", "resigns-then-nothing-is-read", blink = true, noBase = LAST, prepare = { FakeEngine.install(it, Installed("fab1e5b", ResigningEngine(7, true, 4))) }, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); pass(30_000)
        }, check = { resignedOnce() }),
        // FB-5 with F33: the draw shows, and the next game is there before a second look.
        s("FBB5", "resigns-then-a-draw-and-at-once-the-next-game", blink = true, noBase = LAST, prepare = { FakeEngine.install(it, Installed("fab1e5b", ResigningEngine(7, true, 4))) }, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); pass(4000)
            running = false; popup = Triple("Draw by agreement", "strip", 1)
            var n = 0; while (log().none { it.startsWith("RESULT_SEEN_ONCE ") } && n++ < 40) pass(200)
            newGame(); pass(8000)
        }, check = {
            val games = log().filter { it.startsWith("GAME_LOG_ADDED ") || it.startsWith("GAME_LOG_UPDATED ") }
            if (games.size != 2 || !games[1].startsWith("GAME_LOG_UPDATED ") || !games[1].contains("result='Draw'")) "games list: $games" else null
        }),
        // FB-6: two plies taken back, one played again, then that one taken back and another played within 1.5 s on a still page.
        *listOf(700L, 2500L).flatMap { gap -> listOf("captures", "plain").map { kind ->
            s("FBB6", "$kind-two-takebacks-one-forward-then-takeback-and-another-move-after-${gap}ms-still-page", noBase = LAST, script = {
                val first = if (kind == "captures") listOf("e2e4", "d7d5", "e4d5", "d8d5", "d2d4", "d5a2") else listOf("e2e4", "e7e5", "g1f3", "b8c6")
                val mine = if (kind == "captures") "a1a2" else "f1c4"; val other = if (kind == "captures") "e7e5" else "g8f6"
                pass(1000); line(*first.toTypedArray()); waitMove(); pass(300); play(mine); pass(900)
                setPosition(moves.dropLast(1)); pass(1300) // his move back
                setPosition(moves.dropLast(1)); pass(2300) // their move back
                play(first.last()); pass(1500); waitMove(); pass(300) // the same move again, and the arrow for it
                running = false; pass(400)
                setPosition(moves.dropLast(1)); pass(gap); play(other); pass(8000)
            }, check = {
                val t = (v.get(v.tracker, "moveList") as List<*>).map { it.toString() }
                if (t.size != moves.size || t.last() != moves.last()) "two takebacks, the same move again, then it is taken back and another played $gap ms later: the app has $t, the page $moves (${log().filter { it.startsWith("UNDO") || it.startsWith("NEEDS") || it.startsWith("TRANSIENT") || it.startsWith("LOOKBACK") || it.startsWith("MOVE_CORRECTED") }.takeLast(4).map { it.take(70) }})"
                else if (shownMove() == null) "no arrow after the other move" else null
            })
        } }.toTypedArray(),
        // FB-6, the other side of it: a piece caught halfway while he steps back looks like "the last move replaced by another".
        // It must not be taken for one, or the kept moves are forgotten and the jump back to the game finds nothing.
        *listOf("mine" to 2, "theirs" to 3).map { (whose, at) ->
            s("FBB6", "looks-back-and-$whose-bishop-is-seen-halfway", noBase = LAST, script = {
                pass(1000); line("e2e4", "e7e5", "f1c4", "f8c5", "d2d3", "g8f6", "b1c3"); pass(2500); running = false; markNow(); val k = moves
                for (n in k.size - 1 downTo at + 1) { setPosition(k.take(n)); pass(2200) }
                setPosition(k.take(at) + if (whose == "mine") "f1e2" else "f8e7"); pass(700); setPosition(k.take(at)); pass(2200)
                setPosition(k); pass(6000)
            }, check = {
                val t = (v.get(v.tracker, "moveList") as List<*>).map { it.toString() }
                if (t != moves) "back at the game the app has $t, the page $moves (${log().filter { it.startsWith("MOVE_CORRECTED") || it.startsWith("NEEDS") || it.startsWith("LOOKBACK_FORWARD") }.map { it.take(70) }})" else null
            })
        }.toTypedArray(),
        // FB-7
        // His capture and the recapture in one look, where two capture squares look the same: Nxf8 Kxf8 or Nxe7 Kxe7 both
        // empty g6 and e8 and leave a black piece on e7 and on f8.
        *listOf(true, false).map { clocks ->
            s("FBB7", "capture-and-recapture-at-once-two-squares-look-the-same${if (clocks) "" else "-no-clock"}", clock = if (clocks) 600_000 else null, blink = clocks, noBase = LAST, script = {
                pass(1000); line("g1f3", "a7a6", "f3e5", "a6a5", "e5g6", "a5a4"); waitMove(); pass(300); play("g6f8"); play("e8f8"); pass(7000); waitMove()
            }, check = {
                val t = (v.get(v.tracker, "moveList") as List<*>).map { it.toString() }
                if (t.takeLast(2) != listOf("g6f8", "e8f8")) "Nxf8 and Kxf8 came in one look: the app has $t (${log().filter { it.startsWith("NEEDS") || it.startsWith("TRANSIENT") || it.startsWith("MOVE_PAIR") }.takeLast(2).map { it.take(120) }})"
                else if (shownMove() == null) "no arrow after Kxf8" else null
            })
        }.toTypedArray(),
        // The other side of it: only one square fits (the rook on h8 can't be taken back by the king).
        s("FBB7", "capture-and-recapture-at-once-one-reading", blink = true, noBase = LAST, script = {
            pass(1000); line("g1f3", "g8f6", "f3e5", "a7a6", "e5g6", "a6a5"); waitMove(); pass(300); play("g6f8"); play("h8f8"); pass(7000); waitMove()
        }, check = {
            val t = (v.get(v.tracker, "moveList") as List<*>).map { it.toString() }
            if (t.takeLast(2) != listOf("g6f8", "h8f8")) "Nxf8 and Rxf8 came in one look: the app has $t" else if (shownMove() == null) "no arrow after Rxf8" else null
        }),
        // FB-7, the other ways of telling: without a marked last move the piece that now stands there says which square.
        *listOf("g6f8" to "e8f8", "g6e7" to "e8e7").map { (take, back) ->
            s("FBB7", "unmarked-$take-$back-told-by-the-pieces", blink = true, noBase = LAST, script = {
                unmarked = true; pass(1000); line("g1f3", "a7a6", "f3e5", "a6a5", "e5g6", "a5a4"); waitMove(); pass(300); play(take); play(back); pass(7000); waitMove()
            }, check = { pairSeen(take, back) })
        }.toTypedArray(),
        // A pawn takes back where a pawn stood: the pictures say nothing, so only the mark can tell Nxc6 dxc6 from Nxe6 dxe6.
        *listOf("c6", "e6").map { sq ->
            s("FBB7", "same-kind-on-$sq-told-by-the-mark", blink = true, noBase = LAST, script = {
                pass(1000); line("g1f3", "c7c6", "a2a3", "e7e6", "f3d4", "a7a6"); waitMove(); pass(300); play("d4$sq"); play("d7$sq"); pass(7000); waitMove()
            }, check = { pairSeen("d4$sq", "d7$sq") })
        }.toTypedArray(),
        s("FBB7", "same-kind-and-no-mark-gives-up-without-a-guess", blink = true, noBase = LAST, script = {
            unmarked = true; pass(1000); line("g1f3", "c7c6", "a2a3", "e7e6", "f3d4", "a7a6"); waitMove(); pass(300); play("d4c6"); play("d7c6"); pass(9000)
        }, check = { if (log().any { it.startsWith("MOVE_PAIR") } || log().none { it.startsWith("NEEDS_NEW_GAME") }) "nothing tells the two squares apart, yet: ${log().filter { it.startsWith("MOVE_PAIR") || it.startsWith("NEEDS") }.map { it.take(100) }}" else null }),
        // The arrow showed one capture and he plays the other.
        *listOf(false, true).map { unmarkedPage ->
            s("FBB7", "he-takes-another-piece-than-the-arrow-showed${if (unmarkedPage) "-unmarked" else ""}", blink = true, noBase = LAST, engine = { seed, quick -> IllegalMoveEngine(seed, quick, 6, "g6f8", 99) }, script = {
                unmarked = unmarkedPage; pass(1000); line("g1f3", "a7a6", "f3e5", "a6a5", "e5g6", "a5a4"); waitMove(); pass(300)
                if (shownMove() != "g6f8") error("the arrow is ${shownMove()}, not g6f8")
                play("g6e7"); play("e8e7"); pass(7000)
            }, check = { val t = (v.get(v.tracker, "moveList") as List<*>).map { it.toString() }; if (t.takeLast(2) != listOf("g6e7", "e8e7")) "Nxe7 and Kxe7 played against the arrow Nxf8: the app has $t" else null })
        }.toTypedArray(),
        // FP-1: castling while the bubble lies on one or two of its squares. The game goes on under it.
        *listOf("f8", "g8", "h8", "e8", "g8 h8", "e8 f8", "f8 g8").map { cover ->
            s("FP1", "their-castling-under-${cover.replace(' ', '-')}", blink = true, noBase = LAST, script = {
                pass(1000); line(*SHORT); pass(1500); bubbleOver(cover); pass(1500)
                play("e8g8"); pass(4000); waitMove(); pass(300); play("b1d2"); pass(1500); play("d7d6"); pass(4000); waitMove()
            }, check = { followed() })
        }.toTypedArray(),
        *listOf("f1", "g1 h1", "e1 f1", "h1", "e1").map { cover ->
            s("FP1", "my-castling-under-${cover.replace(' ', '-')}-the-reply-seen", blink = true, noBase = LAST, script = {
                pass(1000); line(*SHORT.copyOfRange(0, 6)); waitMove(); bubbleOver(cover); pass(1500)
                play("e1g1"); pass(1500); play("g8f6"); pass(4000); waitMove(); pass(300); play("d2d3"); pass(1500); play("d7d6"); pass(4000); waitMove()
            }, check = { followed() })
        }.toTypedArray(),
        *listOf("f8", "e8", "g8 h8").map { cover ->
            s("FP1", "their-castling-under-${cover.replace(' ', '-')}-and-my-move-in-one-look", blink = true, noBase = LAST, script = {
                pass(1000); line(*SHORT); pass(1500); bubbleOver(cover); pass(1500)
                play("e8g8"); play("b1d2"); pass(5000); play("d7d6"); pass(4000); waitMove()
            }, check = { followed() })
        }.toTypedArray(),
        *listOf("d8", "c8", "a8", "e8", "c8 d8", "a8 b8").map { cover ->
            s("FP1", "their-long-castling-under-${cover.replace(' ', '-')}", blink = true, noBase = LAST, script = {
                pass(1000); line(*LONG); pass(1500); bubbleOver(cover); pass(1500)
                play("e8c8"); pass(4000); waitMove(); pass(300); play("f1d3"); pass(1500); play("e7e6"); pass(4000); waitMove()
            }, check = { followed() })
        }.toTypedArray(),
        s("FP1", "my-long-castling-under-d8-as-black", white = false, blink = true, noBase = LAST, script = {
            pass(1000); line(*LONG); waitMove(); bubbleOver("d8"); pass(1500)
            play("e8c8"); pass(1500); play("f1d3"); pass(4000); waitMove()
        }, check = { followed() }),
        s("FP1", "their-castling-under-f1-as-black", white = false, blink = true, noBase = LAST, script = {
            pass(1000); line(*SHORT.copyOfRange(0, 6)); pass(1500); bubbleOver("f1"); pass(1500)
            play("e1g1"); pass(4000); waitMove(); pass(300); play("g8f6"); pass(4000)
        }, check = { followed(arrow = false) }),
        // A king or rook move that really is one stays what it is under the same bubble.
        *listOf("e8f8" to "g8 h8", "h8g8" to "e8 f8", "e8f8" to "h8", "h8g8" to "e8", "h8f8" to "e8").map { (move, cover) ->
            s("FP1", "$move-really-played-under-${cover.replace(' ', '-')}", blink = true, noBase = LAST, script = {
                pass(1000); line(*SHORT); pass(1500); bubbleOver(cover); pass(1500)
                play(move); pass(4000); waitMove(); pass(300); play("b1d2"); pass(1500); play("d7d6"); pass(4000); waitMove()
            }, check = { followed() })
        }.toTypedArray(),
        // FP-6: the page pushed up until the board stands just under the status bar (40 px here), where the time of day is.
        *listOf(false, true).map { noTopClock ->
            s("FP6", "pushed-up-under-the-status-bar${if (noTopClock) "-no-clock-above" else ""}", noBase = LAST, script = {
                oppClockHidden = noTopClock; pass(1000); line("e2e4", "e7e5"); waitMove(); scroll(90 - top); pass(3000)
                play("g1f3"); pass(1500); play("b8c6"); pass(4000); waitMove()
            }, check = { followed() ?: log().firstOrNull { it.startsWith("CLOCK_OCR") && it.contains("('14:") }?.let { "the time of day was read as a clock: $it" } })
        }.toTypedArray(),
        s("FP6", "pushed-half-out-and-back", noBase = LAST, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); val was = top
            scroll(spec.h - spec.w + 100 - was); pass(6000); scroll(was - top); pass(3000); play("f1c4"); pass(1500); play("g8f6"); pass(4000); waitMove()
        }, check = { followed() ?: log().firstOrNull { it.startsWith("NEEDS_NEW_GAME") }?.let { "while half out: $it" } }),
        s("S1a", "black-first-move-already-there", white = false, blink = true, noBase = LAST, script = {
            setPosition(listOf("e2e4")); running = true; pass(5000); waitMove(6000); pass(300)
        }, check = { newGameFound() }),
        s("S1b", "rematch-as-black-first-move-at-once", white = false, blink = true, noBase = LAST, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); running = false; popup = Triple("White won by resignation", "top", 1); pass(6000)
            if (log().none { it.startsWith("GAME_LOG_ADDED ") }) error("result not read")
            newGame(); play("d2d4"); pass(5000); waitMove(6000); pass(300)
        }, check = { newGameFound() }),
        s("S1c", "rematch-as-black-first-move-after-300ms", white = false, blink = true, noBase = LAST, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); running = false; popup = Triple("White won by resignation", "top", 1); pass(6000)
            newGame(); pass(200); play("d2d4"); pass(5000); waitMove(6000); pass(300)
        }, check = { newGameFound() }),
        s("S1d", "overlay-started-after-both-first-moves", blink = true, noBase = LAST, script = {
            setPosition(listOf("e2e4", "e7e5")); running = true; pass(5000); waitMove(6000); pass(300)
        }, check = { newGameFound() }),
        // R3's guards: a position a move or two old is no new game while a game is followed, from one look, or with clocks
        // that can't be a new game's.
        s("S5", "takeback-gives-time-back", blink = true, noBase = LAST, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); pass(8000)
            val mine = left(true) + 8000 // the page gives back what the taken-back move cost
            play("f1c4"); pass(1500)
            setPosition(moves.dropLast(1)); myMs = mine; pass(4500); waitMove(); pass(500)
            play("d2d3"); pass(900); play("d7d6"); pass(900); waitMove(); pass(400); play("c2c3"); pass(900); play("a7a6"); pass(900); waitMove(); pass(400)
        }, check = { falseIncrement() }),
        s("S5b", "one-misread-clock-teaches-an-increment", blink = true, noBase = LAST, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); pass(3000); play("f1c4"); pass(1200)
            val m = myMs; myMs = m - 40_000; play("f8c5"); pass(700); myMs = m; waitMove(); pass(2500)
            play("d2d3"); pass(900); play("d7d6"); pass(900); waitMove(); pass(400); play("c2c3"); pass(900); play("a7a6"); pass(900); waitMove(); pass(400)
        }, check = { falseIncrement() }),
        // R7's other side: an increment the game does have is still learned.
        s("R7a", "increment-of-2-is-learned", clock = 180_000, inc = 2_000, blink = true, noBase = LAST, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6", "f1c4", "f8c5", "d2d3", "d7d6", "c2c3", "a7a6"); waitMove(); pass(500)
        }, check = { learnedIncrement(2) }),
        // The phone's page: White's clock already runs on the first move, so that turn shows 1 s of a 2 s increment, and the
        // clocks show whole seconds, so every turn after it is a second off either way.
        s("R7b", "increment-of-2-not-learned-as-1", clock = 180_000, inc = 2_000, blink = true, noBase = LAST, script = {
            pass(1000); waitMove(); pass(600); setPosition(emptyList()); running = true; thinking(0, 2100, 2100, 2100, 2100, 2100, 2100)
        }, check = { learnedIncrement(2) }),
        // The same with 5 s, the night's games: a first turn that shows 4 s, and turns of 5 s after it.
        s("R7c", "increment-of-5-not-learned-as-4", clock = 300_000, inc = 5_000, blink = true, noBase = LAST, script = {
            pass(1000); waitMove(); pass(600); setPosition(emptyList()); running = true; thinking(0, 2100, 2100, 2100, 2100, 2100, 2100)
        }, check = { incrementSteady(5, from = 4) }),
        // R8: S3a and S3b with a check that can pass (theirs returns the text "null" when all is well).
        s("R8b", "next-game-white-clock-already-runs", blink = true, noBase = LAST, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6", "f1c4", "f8c5"); waitMove(); pass(20000)
            boardGone = true; pass(1500); newGame(); running = true; pass(2500); boardGone = false; pass(4000); waitMove(6000); pass(300)
            play("d2d4"); pass(900); play("d7d5"); pass(5000); waitMove(6000); pass(300)
        }, check = { newGameFound() }),
        s("R8c", "next-game-as-black-white-clock-already-runs", white = false, blink = true, noBase = LAST, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6", "f1c4", "f8c5"); pass(20000)
            boardGone = true; pass(1500); newGame(); running = true; pass(2500); boardGone = false; pass(6000)
            play("d2d4"); pass(5000); waitMove(6000); pass(300)
        }, check = { newGameFound() }),
        // R8's other side: the start position looked back at while the game's clock runs on is no new game.
        s("R8a", "start-looked-back-at-while-the-clock-runs", blink = true, noBase = LAST, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6", "f1c4", "f8c5"); waitMove(); pass(20000); markNow()
            lookBack(6, 8000); pass(3000)
        }, check = { if (newGames() != mark) "a new game was started from a look back at the start" else newGameFound() }),
        // R9: S2 with a check that can pass (theirs only prints the Game Log).
        s("R9a", "resigned-but-played-on-and-won", blink = true, noBase = LAST, engine = { seed, quick -> ResigningEngine(seed, quick, 4) }, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); pass(400)
            if (!log().any { it.startsWith("RESIGN_SHOWN ") }) error("Moodfish did not resign")
            play("f1c4"); pass(900); play("f8c5"); pass(800); waitMove(); pass(400); play("d2d3"); pass(900); play("d7d6"); pass(900); waitMove()
            running = false; popup = Triple("White won by resignation", "top", 1); pass(8000)
        }, check = { val g = v.gameLog(); if (g.startsWith("Moodfish won/resignation") && !g.contains("|")) null else "Game Log: $g" }),
        // R11: an Error in the reading loop (here from asking for a picture) is noted and the loop starts again.
        s("R11a", "error-in-the-reading-loop", blink = true, noBase = LAST, script = {
            pass(1000); val calls = loopErrors(1, 2000)
            if (calls < 3) error("after one error the reading loop asked for a picture only ${calls} times in 2 s")
            pass(1000); line("e2e4", "e7e5"); waitMove()
        }, check = { newGameFound() }),
        s("R11b", "error-again-and-again-in-the-reading-loop", blink = true, noBase = LAST, script = {
            pass(1000); seenMoving = loopErrors(1000, 30_000); shownAt = loopErrors(0, 70_000).toLong()
        }, check = { if (seenMoving !in 2..4) "$seenMoving restarts in 30 s of errors" else if (shownAt < 100) "the reading loop did not come back: $shownAt looks in 70 s" else null }),
        s("R3a", "opening-position-during-an-unfinished-game", blink = true, noBase = LAST, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); pass(20_000); markNow()
            val k = moves; running = false; setPosition(listOf("d2d4")); pass(3000); setPosition(k); pass(3000)
        }, check = { if (newGames() != mark) "a new game was started over an unfinished one" else newGameFound() }),
        s("R3e", "opening-position-after-a-game-was-lost-early", blink = true, noBase = LAST, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); pass(400); markNow()
            running = false; setPosition(listOf("d2d4")); pass(12_000)
        }, check = { if (newGames() != mark) "the lost game was given up for a new one although its clocks could go on" else null }),
        s("R3b", "opening-position-seen-once", white = false, blink = true, noBase = LAST, script = {
            setPosition(listOf("e2e4")); running = true; tick(); boardGone = true; pass(3000)
        }, check = { if (newGames() != 0 || shownMove() != null) "a game was started from a single look" else null }),
        s("R3c", "opening-position-with-clocks-of-a-long-game", white = false, blink = true, noBase = LAST, script = {
            myMs = 313_000; oppMs = 461_000; setPosition(listOf("e2e4")); running = true; pass(6000)
        }, check = { if (newGames() != 0 || shownMove() != null) "a game was started although the clocks are those of a long game" else null }),
        s("R3d", "finished-game-looked-back-at", blink = true, noBase = LAST, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); pass(70_000); running = false; popup = Triple("White won by resignation", "top", 1); pass(6000)
            if (log().none { it.startsWith("GAME_LOG_ADDED ") }) error("result not read")
            markNow(); popup = null; clockHidden = true; setPosition(moves.take(2)); pass(5000)
        }, check = { if (newGames() != mark) "looking back at a finished game started a new one" else null }),
        // Opus G, OG-2.
        s("OGF", "engine-hangs-and-hangs-again-as-it-starts", clock = 120_000, blink = true, noBase = LAST,
            prepare = { FakeEngine.install(it, Installed("bbbbbbb", DeafEngine(7, true, 4), silentFromStart = 2), Installed("aaaaaaa", ThinkingEngine(7, true))) }, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3"); pass(900); play("b8c6"); shownAt = Sim.now; waitMove(300_000)
        }, check = { if (shownMove() == null || left(true) == 0L) "no arrow before his clock ran out (${(Sim.now - shownAt) / 1000} s, clock ${left(true) / 1000} s): ${engineLog().takeLast(4)}" else null }),
        // Opus G, OG-10.
        s("OGG", "clock-told-after-a-lock-while-the-engine-loads", clock = 60_000, blink = true, noBase = LAST, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); pass(400); lockPhone(); awayFor(20_000); FakeEngine.loadMs = 3_000; startAgain(); pass(8000); waitMove()
            val go = FakeEngine.trace.last { it.contains(" go ") }; val told = Regex("wtime (\\d+)").find(go)!!.groupValues[1].toLong()
            shownAt = told + 2000 - (left(true) + Sim.now - go.substringBefore(' ').toLong())
        }, check = { if (shownAt > 1500) "the engine was told ${shownAt} ms more than was on his clock" else null }),
        // GE-6: he went back to the app's own engine; when that one fails, the one that takes over is the newer one.
        s("GE6", "the-older-engine-fails-after-going-back", blink = true, noBase = LAST, engine = { seed, quick -> DyingEngine(seed, quick, 4, times = 2) }, prepare = {
            FakeEngine.install(it, Installed("aaaaaaa", ThinkingEngine(7, true)))
            File(it, "engine/current").writeText("own\n"); File(it, "engine/previous").writeText("1-aaaaaaa-000000\n")
        }, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3"); pass(900); play("b8c6"); pass(8000); waitMove()
        }, check = {
            val said = v.get(v.call(v.service, "getCurrentStatus")!!, "standIn")?.toString()
            when {
                playingNow() != "1-aaaaaaa-000000" -> "the newer engine doesn't play: ${playingNow()} ${engineLog()}"
                said == null -> "the screen doesn't say that another engine plays"
                said.contains("newer") -> "the older engine failed, and the screen says: $said"
                else -> null
            }
        }),
        // Opus G, OG-3.
        s("OGK", "engine-lost-between-two-games", blink = true, noBase = LAST, prepare = { FakeEngine.install(it, Installed("bbbbbbb", DyingEngine(7, true, 2, times = 1)), Installed("aaaaaaa", ThinkingEngine(7, true))) }, script = {
            pass(1000); line("e2e4", "e7e5"); waitMove(); pass(400); play("g1f3"); pass(900); running = false
            popup = Triple("White won by resignation", "top", 1); pass(6000); SimProcessBuilder.last.destroyForcibly(); pass(500); newGame(); pass(3000); waitMove()
        }, check = { if (playingNow() != "1-aaaaaaa-000000") "after two failures within 20 moves ${playingNow()} still plays; ${engineLog()}" else null }),
        // RV: the review of the repairs.
        // A mate taken back (two plies): his turn again. Then he is away for a while / locks the phone / another board covers it.
        s("RVA", "mate-taken-back-then-40s-away", noBase = LAST, clock = null, blink = true, script = {
            pass(1000); for (m in listOf("f2f3", "e7e5", "g2g4", "d8h4")) { play(m); pass(550) }
            if (log().none { it.startsWith("GAME_LOG_ADDED ") }) error("mate not logged")
            setPosition(moves.dropLast(2)); pass(5000); if (waitMove() == null) error("no arrow after the takeback itself")
            elsewhere(40_000); pass(5000); waitMove()
        }, check = { newGameFound() }),
        s("RVA", "mate-taken-back-then-locked", noBase = LAST, clock = null, blink = true, script = {
            pass(1000); for (m in listOf("f2f3", "e7e5", "g2g4", "d8h4")) { play(m); pass(550) }
            if (log().none { it.startsWith("GAME_LOG_ADDED ") }) error("mate not logged")
            setPosition(moves.dropLast(2)); pass(5000); if (waitMove() == null) error("no arrow after the takeback itself")
            lockPhone(); awayFor(60_000); startAgain(); pass(5000); waitMove()
        }, check = { newGameFound() }),
        s("RVA", "mate-taken-back-then-another-board-for-4s", noBase = LAST, clock = null, blink = true, script = {
            pass(1000); for (m in listOf("f2f3", "e7e5", "g2g4", "d8h4")) { play(m); pass(550) }
            if (log().none { it.startsWith("GAME_LOG_ADDED ") }) error("mate not logged")
            setPosition(moves.dropLast(2)); pass(5000); if (waitMove() == null) error("no arrow after the takeback itself")
            val k = moves; setPosition(listOf("d2d4", "d7d5", "c2c4", "e7e6", "b1c3", "g8f6")); pass(4000); setPosition(k); pass(5000); waitMove()
        }, check = { newGameFound() }),
        s("RVA", "mate-taken-back-then-another-board-for-9s", noBase = LAST, clock = null, blink = true, script = {
            pass(1000); for (m in listOf("f2f3", "e7e5", "g2g4", "d8h4")) { play(m); pass(550) }
            if (log().none { it.startsWith("GAME_LOG_ADDED ") }) error("mate not logged")
            setPosition(moves.dropLast(2)); pass(5000); if (waitMove() == null) error("no arrow after the takeback itself")
            val k = moves; setPosition(listOf("d2d4", "d7d5", "c2c4", "e7e6", "b1c3", "g8f6")); pass(9000); setPosition(k); pass(5000); waitMove()
        }, check = { newGameFound() }),
        s("RVA", "mate-taken-back-then-40s-away-then-a-draw", noBase = LAST, clock = null, blink = true, script = {
            pass(1000); for (m in listOf("f2f3", "e7e5", "g2g4", "d8h4")) { play(m); pass(550) }
            setPosition(moves.dropLast(2)); pass(5000); elsewhere(40_000); pass(5000); play("e2e4"); pass(900); play("d7d6"); pass(1500)
            popup = Triple("Draw by agreement", "top", 1); pass(8000)
        }, check = { val g = v.gameLog(); if (g.startsWith("Draw/agreement") && !g.contains("|")) null else "Game Log: $g" }),
        // Moodfish resigned and he plays on; later an ordinary takeback, then away.
        s("RVB", "resigned-played-on-takeback-then-40s-away", noBase = LAST, blink = true, engine = { seed, quick -> ResigningEngine(seed, quick, 4) }, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); pass(400)
            if (!log().any { it.startsWith("RESIGN_SHOWN ") }) error("Moodfish did not resign")
            play("f1c4"); pass(900); play("f8c5"); pass(800); waitMove(); pass(400); play("d2d3"); pass(900); play("d7d6"); pass(900); waitMove(); pass(400)
            running = false; setPosition(moves.dropLast(2)); pass(5000); if (waitMove() == null) error("no arrow after the takeback itself")
            elsewhere(40_000); pass(5000); waitMove()
        }, check = { newGameFound() }),
        // Moodfish resigned, he is away, comes back in the same position and wants to play on.
        s("RVC", "resigned-then-40s-away", noBase = LAST, blink = true, engine = { seed, quick -> ResigningEngine(seed, quick, 4) }, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); pass(400)
            if (!log().any { it.startsWith("RESIGN_SHOWN ") }) error("Moodfish did not resign")
            running = false; elsewhere(40_000); pass(5000); waitMove()
        }, check = { newGameFound() }),
        // A kept game was given up (another board stood there), then the next game begins with its first clock already running.
        s("RVD", "given-up-game-then-shorter-new-game", noBase = LAST, clock = 180_000, blink = true, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); pass(400); running = false; myMs = 85_000; oppMs = 80_000; running = true; play("f1c4"); pass(900); play("f8c5"); pass(900); waitMove(); pass(400)
            running = false; elsewhere(40_000)
            clockHidden = true; setPosition(listOf("d2d4", "d7d5", "c2c4", "e7e6", "b1c3", "g8f6")); pass(9000); clockHidden = false
            setPosition(emptyList()); myMs = 58_000; oppMs = 60_000; running = true; pass(8000)
        }, check = { newGameFound() }),
        // The same without clocks, as Black, the next game's first move there at once: the given-up game doesn't stand in its way.
        s("RVH", "given-up-game-then-black-with-the-first-move-made", clock = null, blink = true, noBase = LAST, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); pass(400); elsewhere(40_000)
            setPosition(listOf("d2d4", "d7d5", "c2c4", "e7e6", "b1c3", "g8f6")); pass(9000)
            userWhite = false; newGame(); play("c2c4"); pass(9000); waitMove(6000)
        }, check = { newGameFound() }),
        // The clocks of the finished game stay for 3 s in the next game.
        s("RVE", "old-clocks-stay-3s-in-the-next-game", noBase = LAST, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); pass(20_000); myMs = left(true); running = false; popup = Triple("White won by resignation", "top", 1); pass(8000)
            val a = myMs; val b = oppMs; newGame(); myMs = a; oppMs = b; pass(3000); myMs = 600_000; oppMs = 600_000; pass(4000); waitMove()
        }, check = { newGameFound() }),
        *(0..2).flatMap { th -> listOf(0, 200, 400).map { ms ->
            Spec("fix-RVF-bot-again-at-once-after-the-arrows-move-theme$th-$ms", 700L + th * 7 + ms, theme = th, fix = "RVF", noBase = LAST, script = {
                pass(1000); line("e2e4", "e7e5"); waitMove(); play("b1c3"); pass(1500); play("d8g5"); pass(600)
                val m = waitMove(6000) ?: error("no arrow"); pass(300); play(m); if (ms > 0) pass(ms.toLong()); play("g5h4"); pass(5000); waitMove(6000); pass(300)
            }, check = { newGameFound() })
        } }.toTypedArray()
    ) + attack() + planted() + lastRead()

    /** Answers [answer] the first time it is asked at each ply of [plies], or dies there when [answer] is null. */
    private class FailsOnceAt(private val plies: Set<Int>, private val answer: String? = null) : EngineScript {
        private val inner = ThinkingEngine(7, true)
        private val done = HashSet<Int>()
        override fun onGo(position: String, go: String): List<Pair<Long, String>> {
            val n = position.substringAfter("moves ", "").split(" ").count { it.isNotEmpty() }
            if (n !in plies || !done.add(n)) return inner.onGo(position, go)
            if (answer != null) return listOf(500L to answer)
            Sim.at(Sim.now + 500, Runnable { SimProcessBuilder.last?.destroy() })
            return listOf(1_000_000_000L to "bestmove a2a3")
        }
    }

    /** DUET-JOB.md: faults found after bd21754. */
    private fun attack(): List<Spec> = listOf(
        s("D1", "engine-fails-again-in-a-later-turn", blink = true, noBase = LAST, prepare = { FakeEngine.install(it, Installed("bbbbbbb", FailsOnceAt(setOf(4, 6))), Installed("aaaaaaa", ThinkingEngine(7, true))) }, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6", "f1c4", "f8c5"); waitMove(); pass(400)
        }, check = { if (playingNow() != "1-aaaaaaa-000000") "after its second failure the same engine was started again: ${playingNow()} ${engineLog()}" else newGameFound() }),
        s("D2", "engine-is-told-something-as-it-dies", blink = true, noBase = LAST, prepare = { FakeEngine.install(it, Installed("bbbbbbb", ThinkingEngine(7, true))) }, script = {
            var crash: Throwable? = null
            Thread.setDefaultUncaughtExceptionHandler { _, e -> crash = e }
            pass(1000); line("f2f3", "e7e5", "g2g4")
            v.set(v.get(v.tracker, "engine")!!, "writer", java.io.OutputStreamWriter(object : java.io.OutputStream() { override fun write(b: Int) = throw java.io.IOException("Broken pipe") }))
            play("d8h4"); pass(5000); Thread.setDefaultUncaughtExceptionHandler(null)
            if (crash != null) error("the app went down: $crash")
            // The same with the settings of the next game.
            val e = v.get(v.tracker, "engine")!!; val cfg = v.get(v.tracker, "activeConfig")!!
            v.set(e, "writer", java.io.OutputStreamWriter(java.io.OutputStream.nullOutputStream()).apply { close() })
            val other = cfg.javaClass.constructors.first { it.parameterCount == 3 }.newInstance(900, false, emptyMap<String, String>())
            if (callSuspend(e, "startEngine", other) != true) error("no engine after a start with other settings: ${engineLog()}")
            newGame(); pass(8000); waitMove()
        }, check = { newGameFound() }),
        // Duet, 66fa5f9.
        s("D4", "locked-while-the-clocks-are-read", blink = true, noBase = LAST, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); pass(20_000)
            v.ocr.delayMs = 5000; setPosition(emptyList()); while ((v.get(v.tracker, "scanMutex") as kotlinx.coroutines.sync.Mutex).isLocked.not() && ticks < 900) tick()
            if (ticks >= 900) error("no clock read under way")
            v.set(v.tracker, "pollJob", v.lastTick)
            // The app's main thread asks what to keep; the text reader's answer would have to come through that same thread.
            val main = Thread { v.call(v.tracker, "whatToKeep") }.apply { isDaemon = true; start() }
            repeat(20) { main.join(100); Sim.drain() }
            mark = if (main.isAlive) 1 else 0
        }, check = { if (mark == 1) "the main thread waits for ever for a text read that it has to finish itself" else null }),
        // Opus G, OG-4.
        s("OGA", "capture-ended-while-the-clocks-are-read", noBase = LAST, script = {
            pass(1000); line("e2e4", "e7e5"); running = false; pass(1000); newGame(); pass(1200)
            if (log().none { it.startsWith("STARTPOS_IGNORED_CLOCKS ") }) error("the start position isn't being waited on")
            shownAt = endedByAndroidWhileReading()
        }, check = { if (shownAt < 0) "Android ended the capture while the clocks were being read: 10 s later onDestroy still holds the main thread" else null }),
        // Opus G, OG-1.
        s("OGB", "held-over-a-mating-square", blink = true, noBase = LAST, prepare = { FakeEngine.install(it, Installed("bbbbbbb", ThinkingEngine(7, true))) }, script = {
            pass(1000); line("e2e4", "f7f6", "d2d4", "g7g5"); waitMove(); pass(400)
            drag = "d1h5"; pass(1500); drag = null; play("d1g4"); pass(1500); known = listOf("${v.get(v.tracker, "gameOver")}")
            play("d7d5"); pass(1000); waitMove(); pass(400); play("g4f3"); pass(900); play("e7e5"); pass(900); waitMove(); pass(400)
            running = false; popup = Triple("Black won by resignation", "top", 1); pass(8000)
        }, check = {
            val g = v.gameLog(); val told = appLines().filter { it.startsWith("app result") }
            if (trackerMoves() != moves) "app has ${trackerMoves()}" else if (known != listOf("false") || !g.startsWith("Opponent won/resignation") || g.contains("|") || told.lastOrNull() != "app result loss resignation")
                "a queen held over a mating square and dropped elsewhere: game over=$known, Game Log: $g, engine told: $told" else null
        }),
        // Opus G, OG-5.
        s("OGC1", "control-mate-then-next-game-as-black", white = false, clock = null, blink = true, noBase = LAST, script = { mateThenNextGame(false) }, check = { newGameFound() }),
        s("OGC2", "mate-looked-back-at-then-next-game-as-black", white = false, clock = null, blink = true, noBase = LAST, script = { mateThenNextGame(true) }, check = { newGameFound() }),
        s("OGC4", "control-the-same-with-clocks", white = false, blink = true, noBase = LAST, script = { mateThenNextGame(true) }, check = { newGameFound() }),
        s("OGC3", "mate-looked-back-at-then-next-game-other-colour", clock = null, blink = true, noBase = LAST, script = {
            pass(1000); line("f2f3", "e7e5", "g2g4", "d8h4"); pass(3000); setPosition(moves.take(3)); pass(1000); setPosition(moves.take(2)); pass(3000)
            userWhite = false; newGame(); play("d2d4"); pass(20_000); waitMove(6000); pass(300)
        }, check = { newGameFound() }),
        // Duet, 066bff2.
        s("D6", "something-over-the-board-after-a-lock", noBase = LAST, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); pass(400); lockPhone(); awayFor(30_000)
            val k = moves; blink = true; setPosition(listOf("d2d4", "d7d5", "c2c4", "e7e6", "b1c3", "g8f6")); startAgain(); pass(6000); setPosition(k); pass(3000); waitMove()
        }, check = { newGameFound() }),
        // Opus G, OG-6.
        s("OGD1", "next-game-on-a-still-page-after-35s-away", white = false, clock = null, noBase = LAST, script = { awayThenNextGame(35_000) }, check = { newGameFound() }),
        s("OGD5", "control-same-colour-lobby-only", white = false, clock = null, blink = true, noBase = LAST, script = { awayThenNextGame(35_000); blink = true; pass(8000); waitMove(6000) }, check = { newGameFound() }),
        s("OGD2", "control-next-game-on-a-still-page-after-5s-away", white = false, clock = null, noBase = LAST, script = { awayThenNextGame(5_000) }, check = { newGameFound() }),
        // Duet, 6b19ece.
        s("D7", "finished-game-seen-again-after-a-while", blink = true, noBase = LAST, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); pass(400); running = false; popup = Triple("White won by resignation", "top", 1); pass(8000)
            if (log().none { it.startsWith("GAME_LOG_ADDED ") }) error("result not read")
            boardGone = true; pass(130_000); boardGone = false; pass(6000)
        }, check = { if (shownMove() != null) "an arrow ${shownMove()} is shown in a finished game" else null }),
        s("D8", "wrong-result-left-and-played-on", blink = true, noBase = LAST, script = {
            pass(1000); line("e2e4", "e7e5", "f1c4", "b8c6"); waitMove(); pass(400); running = false; popup = Triple("White won by resignation", "top", 1); pass(8000)
            if (log().none { it.startsWith("GAME_LOG_ADDED ") }) error("result not read")
            popup = null; boardGone = true; pass(130_000); boardGone = false; pass(3000); running = true
            play("d1h5"); pass(900); play("g8f6"); pass(2000); play("h5f7"); pass(3000)
        }, check = { val g = v.gameLog(); if (g.startsWith("Moodfish won/checkmate") && !g.contains("|")) null else "Game Log: $g" }),
        // Opus G, OG-7.
        s("OGD3", "back-to-the-finished-game-then-the-next-one", white = false, clock = null, noBase = LAST, script = { awayThenNextGame(35_000, backFirst = true) }, check = { newGameFound() }),
        s("OGD4", "finished-game-again-after-another-page", noBase = LAST, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); running = false; popup = Triple("White won by resignation", "top", 1); pass(6000)
            if (log().none { it.startsWith("GAME_LOG_ADDED ") }) error("result not read")
            elsewhere(35_000); markLog = log().size; pass(3000); waitMove(5000)
        }, check = { log().drop(markLog).firstOrNull { it.startsWith("SHOW_MOVE ") }?.let { "an arrow in a finished game: $it, status over=${v.get(v.tracker, "gameOver")}" } }),
        s("OGD6", "wrong-result-and-played-on-while-away", blink = true, noBase = LAST, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3"); running = false; popup = Triple("White won by resignation", "top", 1); pass(6000)
            if (log().none { it.startsWith("GAME_LOG_ADDED ") }) error("result not read")
            elsewhere(35_000); play("b8c6"); pass(5000); waitMove(6000); pass(300); newGameFound()?.let { error(it) }
            running = false; popup = Triple("Black won by resignation", "top", 1); pass(8000)
        }, check = { val g = v.gameLog(); if (g.startsWith("Opponent won/resignation") && !g.contains("|")) null else "Game Log: $g" }),
        // Opus G, OG-8.
        s("OGR", "finished-game-stepped-through-from-its-start", blink = true, noBase = LAST, prepare = { FakeEngine.install(it, Installed("bbbbbbb", ThinkingEngine(7, true))) }, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6", "f1c4", "f8c5"); waitMove(); pass(20_000); myMs = left(true); running = false; popup = Triple("White won by resignation", "top", 1); pass(6000)
            if (log().none { it.startsWith("GAME_LOG_ADDED ") }) error("result not read")
            markNow(); val k = moves; for (n in 0..6) { setPosition(k.take(n)); pass(1500) }; pass(6000)
        }, check = {
            val shown = log().drop(markLog).filter { it.startsWith("SHOW_MOVE ") }; val g = v.gameLog()
            if (newGames() != mark || shown.isNotEmpty() || g.contains("|")) "looking at a finished game: ${newGames() - mark} new game(s) for the engine, ${shown.size} arrow(s), games list: $g, told: ${appLines()}" else null
        }),
        // NX: what the app does after Moodfish resigned and he resigned on the page too. The NXC games are the same with the other side
        // resigning, which already worked.
        s("NXA", "resigned-game-stepped-through-from-its-start", blink = true, noBase = LAST, prepare = { FakeEngine.install(it, Installed("bbbbbbb", ResigningEngine(7, true, 6))) }, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6", "f1c4", "f8c5"); waitMove(); pass(20_000); myMs = left(true); running = false; popup = Triple("White resigned", "strip", 1); pass(8000)
            resignedOnce()?.let { error(it) }
            markNow(); val k = moves; for (n in 0..6) { setPosition(k.take(n)); pass(1500) }; pass(8000)
        }, check = { finishedGameLeftAlone() }),
        s("NXB", "resigned-game-again-after-another-page", blink = true, noBase = LAST, prepare = { FakeEngine.install(it, Installed("bbbbbbb", ResigningEngine(7, true, 6))) }, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6", "f1c4", "f8c5"); waitMove(); pass(2000); myMs = left(true); running = false; popup = Triple("White resigned", "strip", 1); pass(8000)
            resignedOnce()?.let { error(it) }
            elsewhere(35_000); popup = Triple("White resigned", "strip", 1); markNow(); pass(8000)
        }, check = { finishedGameLeftAlone() }),
        s("NXD", "resigned-then-as-black-against-a-quick-first-move", blink = false, noBase = LAST, prepare = { FakeEngine.install(it, Installed("bbbbbbb", ResigningEngine(7, true, 6))) }, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6", "f1c4", "f8c5"); waitMove(); pass(2000); myMs = left(true); running = false; popup = Triple("White resigned", "strip", 1); pass(8000)
            resignedOnce()?.let { error(it) }
            quickFirstMove()
        }, check = { arrowWithin(5000) }),
        s("NXE", "resigned-then-as-black-against-a-quick-first-move-no-clock", clock = null, blink = false, noBase = LAST, prepare = { FakeEngine.install(it, Installed("bbbbbbb", ResigningEngine(7, true, 6))) }, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6", "f1c4", "f8c5"); waitMove(); pass(2000); popup = Triple("White resigned", "strip", 1); pass(8000)
            resignedOnce()?.let { error(it) }
            quickFirstMove()
        }, check = { arrowWithin(5000) }),
        // The page says nothing that is read as a result (a local game).
        s("NXF", "resigned-nothing-on-the-page-then-as-black-against-a-quick-first-move", blink = false, noBase = LAST, prepare = { FakeEngine.install(it, Installed("bbbbbbb", ResigningEngine(7, true, 6))) }, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6", "f1c4", "f8c5"); waitMove(); pass(4000); myMs = left(true); running = false; pass(4000)
            resignedOnce()?.let { error(it) }
            quickFirstMove()
        }, check = { arrowWithin(5000) }),
        s("NXG", "resigned-nothing-on-the-page-then-as-black-against-a-quick-first-move-no-clock", clock = null, blink = false, noBase = LAST, prepare = { FakeEngine.install(it, Installed("bbbbbbb", ResigningEngine(7, true, 6))) }, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6", "f1c4", "f8c5"); waitMove(); pass(8000)
            resignedOnce()?.let { error(it) }
            quickFirstMove()
        }, check = { arrowWithin(5000) }),
        // Moodfish resigned, he doesn't, his clock runs: a look back at the game's first move is no new game, whatever the clocks say.
        s("NXI", "resigned-not-given-up-and-looked-back-at-the-first-move", blink = true, noBase = LAST, prepare = { FakeEngine.install(it, Installed("bbbbbbb", ResigningEngine(7, true, 6))) }, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6", "f1c4", "f8c5"); waitMove(); pass(12_000); oppMs = 600_000; pass(3000)
            markNow(); lookBack(5, 2500); pass(4000); play("d2d3"); pass(900); play("d7d6"); pass(4000); waitMove(6000); pass(300)
        }, check = { if (newGames() != mark) "a look back at the first move began a new game" else newGameFound() }),
        // NX-2: he looked back, then left the page for more than 30 s of changing pictures.
        s("NXJ", "looked-back-then-away-and-back-at-the-live-game", blink = true, noBase = LAST, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6", "f1c4", "f8c5"); waitMove(); pass(400); play("d2d3"); pass(2500)
            val k = moves; setPosition(k.dropLast(3)); pass(5000); elsewhere(40_000); setPosition(k); play("d7d6"); markNow(); pass(20_000)
        }, check = { if (log().drop(markLog).none { it.startsWith("SHOW_MOVE ") }) "no arrow in 20 s after coming back" else newGameFound() }),
        s("NXJ", "control-away-and-back-at-the-live-game", blink = true, noBase = LAST, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6", "f1c4", "f8c5"); waitMove(); pass(400); play("d2d3"); pass(2500)
            val k = moves; pass(5000); elsewhere(40_000); setPosition(k); play("d7d6"); markNow(); pass(20_000)
        }, check = { if (log().drop(markLog).none { it.startsWith("SHOW_MOVE ") }) "no arrow in 20 s after coming back" else newGameFound() }),
        s("NXJ", "looked-back-then-away-and-back-there-then-to-the-live-move", blink = true, noBase = LAST, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6", "f1c4", "f8c5"); waitMove(); pass(400); play("d2d3"); pass(2500)
            val k = moves; setPosition(k.dropLast(3)); pass(5000); elsewhere(40_000); pass(5000); setPosition(k); pass(3000); play("d7d6"); markNow(); pass(20_000)
        }, check = { if (log().drop(markLog).none { it.startsWith("SHOW_MOVE ") }) "no arrow in 20 s after coming back" else newGameFound() }),
        // NX-3: NXA without a word on the page. Arrows may come here: nothing says that he gave up.
        s("NXK", "resigned-nothing-on-the-page-stepped-through-from-its-start", blink = true, noBase = LAST, prepare = { FakeEngine.install(it, Installed("bbbbbbb", ResigningEngine(7, true, 6))) }, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6", "f1c4", "f8c5"); waitMove(); pass(20_000); myMs = left(true); running = false; pass(8000)
            resignedOnce()?.let { error(it) }
            markNow(); val k = moves; for (n in 0..6) { setPosition(k.take(n)); pass(1500) }; pass(8000)
        }, check = { val g = v.gameLog(); if (newGames() != mark || g.contains("|")) "${newGames() - mark} new game(s) for the engine, games list: $g, told: ${appLines()}" else null }),
        // NX-4: a real repetition, and what only looks like one. He plays the arrow; the bot's reply is there at the same look.
        s("NXR", "bot-replies-at-once-and-repeats-twice-as-white", blink = true, noBase = LAST, engine = { a, q -> ShuttleEngine(a, q, "g1f3", "f3g1") }, script = {
            pass(1000); play("e2e4"); pass(900); play("e7e5"); repeatTwice("b8c6", "c6b8")
        }, check = { wholeListTold() }),
        s("NXR", "bot-replies-at-once-and-repeats-twice-as-black", white = false, blink = true, noBase = LAST, engine = { a, q -> ShuttleEngine(a, q, "b8c6", "c6b8") }, script = {
            pass(1000); play("e2e4"); pass(900); play("e7e5"); pass(900); play("d2d4"); repeatTwice("g1f3", "f3g1")
        }, check = { wholeListTold() }),
        s("NXR", "bot-replies-at-once-and-repeats-twice-no-clock-no-marks", clock = null, blink = true, noBase = LAST, engine = { a, q -> ShuttleEngine(a, q, "g1f3", "f3g1") }, script = {
            unmarked = true; pass(1000); play("e2e4"); pass(900); play("e7e5"); repeatTwice("b8c6", "c6b8")
        }, check = { wholeListTold() }),
        s("NXR", "opponent-repeats-slowly", blink = true, noBase = LAST, engine = { a, q -> ShuttleEngine(a, q, "g1f3", "f3g1") }, script = {
            pass(1000); play("e2e4"); pass(900); play("e7e5"); pass(900)
            for (r in listOf("b8c6", "c6b8", "b8c6", "c6b8")) { newArrow(); play(arrowNow()!!); pass(2500); play(r); pass(900) }; newArrow()
        }, check = { wholeListTold() }),
        // The bot loses a move on the way: the same picture as before, but now it is his turn and not the bot's.
        s("NXR", "same-picture-with-the-other-side-to-move", blink = true, noBase = LAST, engine = { a, q -> ShuttleEngine(a, q, "g1f3", "f3g1") }, script = {
            pass(1000); play("e2e4"); pass(900); play("e7e5"); pass(900); newArrow(); play("g1f3"); pass(900)
            for (r in listOf("f8e7", "e7d6")) { play(r); newArrow(); play(arrowNow()!!); if (r == "f8e7") Unit else { play("d6f8"); pass(900) } }
            newArrow()
        }, check = { wholeListTold() }),
        // The arrow points back the way he came, and he looks back by two moves: the page marks the earlier position's own last move.
        s("NXR", "really-looks-back-by-two-where-the-arrow-points-back", blink = true, noBase = LAST, engine = { a, q -> ShuttleEngine(a, q, "g1f3", "f3g1") }, script = {
            pass(1000); play("e2e4"); pass(900); play("e7e5"); pass(900); newArrow(); play("g1f3"); pass(900); play("b8c6"); pass(900); newArrow()
            lookBack(2, 6000); pass(3000); lookBack(2, 1000); pass(3000); play("f1c4"); pass(900); play("f8c5"); pass(900); newArrow()
        }, check = { if (log().any { it.startsWith("POSITION_REPEATED ") }) "a look back was taken for a repetition" else wholeListTold() }),
        s("NXR", "really-takes-back-two-where-the-arrow-points-back", clock = null, blink = true, noBase = LAST, engine = { a, q -> ShuttleEngine(a, q, "g1f3", "f3g1") }, script = {
            pass(1000); play("e2e4"); pass(900); play("e7e5"); pass(900); newArrow(); play("g1f3"); pass(900); play("b8c6"); pass(900); newArrow()
            setPosition(moves.dropLast(2)); pass(6000); play("f1c4"); pass(900); play("f8c5"); pass(900); newArrow()
        }, check = { wholeListTold() }),
        // The same on a page without marks: nothing tells the two apart there, but the game goes on with the right board.
        s("NXR", "really-looks-back-by-two-where-the-arrow-points-back-no-marks", blink = true, noBase = LAST, engine = { a, q -> ShuttleEngine(a, q, "g1f3", "f3g1") }, script = {
            unmarked = true; pass(1000); play("e2e4"); pass(900); play("e7e5"); pass(900); newArrow(); play("g1f3"); pass(900); play("b8c6"); pass(900); newArrow()
            lookBack(2, 6000); pass(3000); lookBack(2, 1000); pass(3000); play("f1c4"); pass(900); play("f8c5"); pass(900); newArrow()
        }, check = { boardRight() }),
        // He plays the arrow and at once steps back with the page's own buttons, to the very position a reply would have brought
        // back, on a page without marks. The app takes it for that reply; back at the live game it finds the right moves again.
        // Left out: his move not seen yet, back one by one, the reply there meanwhile (findings/NX-4-left.patch): lost, before NX-4 too.
        s("NXR", "arrow-played-and-seen-then-stepped-back-one-by-one-and-the-reply-came-meanwhile", blink = true, noBase = LAST, engine = { a, q -> ShuttleEngine(a, q, "g1f3", "f3g1") }, script = {
            unmarked = true; pass(1000); play("e2e4"); pass(900); play("e7e5"); pass(900); newArrow(); play("g1f3"); pass(900); play("b8c6"); pass(900); newArrow()
            stepBackAfterTheArrow(seen = true, oneByOne = true, replied = true); play("f1c4"); pass(900); play("g8f6"); pass(900); newArrow()
        }, check = { wholeListTold() }),
        s("NXR", "arrow-played-and-seen-then-stepped-back-one-by-one-and-back-before-the-reply", blink = true, noBase = LAST, engine = { a, q -> ShuttleEngine(a, q, "g1f3", "f3g1") }, script = {
            unmarked = true; pass(1000); play("e2e4"); pass(900); play("e7e5"); pass(900); newArrow(); play("g1f3"); pass(900); play("b8c6"); pass(900); newArrow()
            stepBackAfterTheArrow(seen = true, oneByOne = true, replied = false); play("f1c4"); pass(900); play("g8f6"); pass(900); newArrow()
        }, check = { wholeListTold() }),
        s("NXR", "arrow-played-not-seen-yet-then-stepped-back-one-by-one-and-back-before-the-reply", blink = true, noBase = LAST, engine = { a, q -> ShuttleEngine(a, q, "g1f3", "f3g1") }, script = {
            unmarked = true; pass(1000); play("e2e4"); pass(900); play("e7e5"); pass(900); newArrow(); play("g1f3"); pass(900); play("b8c6"); pass(900); newArrow()
            stepBackAfterTheArrow(seen = false, oneByOne = true, replied = false); play("f1c4"); pass(900); play("g8f6"); pass(900); newArrow()
        }, check = { wholeListTold() }),
        s("NXR", "arrow-played-and-seen-then-stepped-back-at-once-and-the-reply-came-meanwhile", blink = true, noBase = LAST, engine = { a, q -> ShuttleEngine(a, q, "g1f3", "f3g1") }, script = {
            unmarked = true; pass(1000); play("e2e4"); pass(900); play("e7e5"); pass(900); newArrow(); play("g1f3"); pass(900); play("b8c6"); pass(900); newArrow()
            stepBackAfterTheArrow(seen = true, oneByOne = false, replied = true); play("f1c4"); pass(900); play("g8f6"); pass(900); newArrow()
        }, check = { wholeListTold() }),
        s("NXR", "arrow-played-not-seen-yet-then-stepped-back-at-once-and-the-reply-came-meanwhile", blink = true, noBase = LAST, engine = { a, q -> ShuttleEngine(a, q, "g1f3", "f3g1") }, script = {
            unmarked = true; pass(1000); play("e2e4"); pass(900); play("e7e5"); pass(900); newArrow(); play("g1f3"); pass(900); play("b8c6"); pass(900); newArrow()
            stepBackAfterTheArrow(seen = false, oneByOne = false, replied = true); play("f1c4"); pass(900); play("g8f6"); pass(900); newArrow()
        }, check = { wholeListTold() }),
        s("NXR", "arrow-played-and-seen-then-stepped-back-at-once-and-back-before-the-reply", blink = true, noBase = LAST, engine = { a, q -> ShuttleEngine(a, q, "g1f3", "f3g1") }, script = {
            unmarked = true; pass(1000); play("e2e4"); pass(900); play("e7e5"); pass(900); newArrow(); play("g1f3"); pass(900); play("b8c6"); pass(900); newArrow()
            stepBackAfterTheArrow(seen = true, oneByOne = false, replied = false); play("f1c4"); pass(900); play("g8f6"); pass(900); newArrow()
        }, check = { wholeListTold() }),
        s("NXR", "arrow-played-not-seen-yet-then-stepped-back-at-once-and-back-before-the-reply", blink = true, noBase = LAST, engine = { a, q -> ShuttleEngine(a, q, "g1f3", "f3g1") }, script = {
            unmarked = true; pass(1000); play("e2e4"); pass(900); play("e7e5"); pass(900); newArrow(); play("g1f3"); pass(900); play("b8c6"); pass(900); newArrow()
            stepBackAfterTheArrow(seen = false, oneByOne = false, replied = false); play("f1c4"); pass(900); play("g8f6"); pass(900); newArrow()
        }, check = { wholeListTold() }),
        // The page said he lost, but he took that back or it was no result: play goes on, and the real end takes the place of the loss.
        s("NXH", "resigned-the-page-says-so-too-but-play-goes-on-and-he-wins", blink = true, noBase = LAST, prepare = { FakeEngine.install(it, Installed("bbbbbbb", ResigningEngine(7, true, 6))) }, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6", "f1c4", "f8c5"); waitMove(); pass(2000); myMs = left(true); running = false; popup = Triple("White resigned", "strip", 1); pass(8000)
            resignedOnce()?.let { error(it) }
            popup = null; running = true; play("d2d3"); pass(900); play("d7d6"); pass(5000); waitMove(6000); pass(300); newGameFound()?.let { error(it) }
            running = false; popup = Triple("Black resigned", "strip", 1); pass(8000)
        }, check = { val g = v.gameLog(); if (!g.startsWith("Moodfish won/resignation") || g.contains("|")) "Game Log: $g" else if (appLines().lastOrNull { it.startsWith("app result") } != "app result win resignation") "the engine heard ${appLines()}" else null }),
        s("NXC", "other-side-resigned-then-as-black-against-a-quick-first-move", blink = false, noBase = LAST, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6", "f1c4", "f8c5"); waitMove(); pass(2000); myMs = left(true); running = false; popup = Triple("Black resigned", "strip", 1); pass(8000)
            if (log().none { it.startsWith("GAME_LOG_ADDED ") }) error("result not read")
            quickFirstMove()
        }, check = { arrowWithin(5000) }),
        s("NXC", "other-side-resigned-then-as-black-against-a-quick-first-move-no-clock", clock = null, blink = false, noBase = LAST, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6", "f1c4", "f8c5"); waitMove(); pass(2000); popup = Triple("Black resigned", "strip", 1); pass(8000)
            if (log().none { it.startsWith("GAME_LOG_ADDED ") }) error("result not read")
            quickFirstMove()
        }, check = { arrowWithin(5000) }),
        // Opus G, OG-9.
        s("OGI", "glimpse-of-a-start-position-then-30s-away", blink = true, noBase = LAST, prepare = { FakeEngine.install(it, Installed("bbbbbbb", ThinkingEngine(7, true))) }, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); pass(400); known = moves; val mine = left(true); val his = left(false)
            newGame(); pass(7000); mark = newGames(); elsewhere(40_000)
            setPosition(known); myMs = mine - 42_000; oppMs = his; running = true; pass(3000); waitMove(); pass(400)
        }, check = { if (mark != 2) "the start position started no new game, so this shows nothing" else if (trackerMoves() != moves) "app has ${trackerMoves()}" else if ("app resumed" !in appLines()) "back in the old game the engine wasn't told that its ucinewgame was none: ${appLines()}" else null }),
        // Duet, 6585a54.
        s("D9", "glimpse-of-a-new-game-while-the-engine-is-slow", blink = true, noBase = LAST, prepare = { FakeEngine.install(it, Installed("bbbbbbb", DeafEngine(7, true, 4))) }, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); pass(1000); val k = moves; val mine = left(true); val his = left(false)
            newGame(); pass(1500); setPosition(k); myMs = mine; oppMs = his; running = true; pass(20_000)
        }, check = {
            val told = FakeEngine.trace.map { it.substringAfter(' ') }.filter { it.startsWith("app res") || it == "ucinewgame" }
            if (newGames() < 2) "the start position started no new game, so this shows nothing: $told" else if (told.last() != "app resumed") "the engine was told $told" else null
        }),
        // Duet, d9ccf5d.
        s("D5", "no-memory-for-one-text-read", blink = true, noBase = LAST, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); pass(4000)
            val frame = java.lang.reflect.Proxy.newProxyInstance(v.loader, arrayOf(v.loader.loadClass("com.chess.overlay.ScreenFrame"))) { _, _, _ -> throw OutOfMemoryError("test") }
            v.set(v.tracker, "resultGate", null)
            val scan = v.tracker.javaClass.declaredMethods.first { it.name == "triggerScreenResultScan" }.apply { isAccessible = true }
            try { scan.invoke(v.tracker, frame, null, null, "test") } catch (_: java.lang.reflect.InvocationTargetException) {}
            pass(1000); running = false; popup = Triple("White won by resignation", "top", 1); shownAt = Sim.now; pass(12_000)
        }, check = { resultWithin(8000) })
    ) + OwnSite.all()

    /** 42 plies of one game. */
    private val PLANTED_LINE = ("e2e4 e7e5 g1f3 b8c6 f1b5 a7a6 b5a4 g8f6 e1g1 f8e7 f1e1 b7b5 a4b3 d7d6 c2c3 e8g8 h2h3 c6a5 b3c2 c7c5 " +
        "d2d4 d8c7 b1d2 c5d4 c3d4 a5c6 d2b3 a6a5 c1e3 a5a4 b3d2 c8d7 a1c1 c7b7 d2f1 f8e8 f1g3 h7h6 d4d5 c6b4 c2b1 d7c8").split(" ").toTypedArray()

    /** Three moves each of a game with 5 s a move, so that both clocks stand above the start; its end is never read. */
    private fun Game.shortGameWithIncrement() {
        pass(1000)
        for (m in listOf("e2e4", "e7e5", "g1f3", "b8c6", "f1c4", "g8f6")) { if (pos.white == userWhite) waitMove(); pass(900); play(m) }
        pass(1500); newGame()
    }

    /** A game with added seconds, his turn, both clocks read well above the start. */
    private fun Game.clocksAboveTheStart() {
        pass(1000)
        for (m in listOf("e2e4", "e7e5", "g1f3", "b8c6", "f1c4", "g8f6") + (if (userWhite) emptyList() else listOf("d2d3"))) {
            if (pos.white == userWhite) waitMove(); pass(900); play(m); running = false
            if (moves.size >= 4) { myMs = 70_000; oppMs = 70_000 } // the app has read the start value before
        }
        pass(900); waitMove(); pass(400)
    }

    private fun Game.stepsBackToTheStart() {
        clocksAboveTheStart(); val k = moves
        for (n in 1..5) { setPosition(k.dropLast(n)); pass(700) }
        myMs = 60_000; oppMs = 60_000; setPosition(emptyList()); pass(1500)
        myMs = 70_000; oppMs = 70_000; setPosition(k); pass(4500); waitMove(6000)
    }

    /** He looks four moves back when the phone locks; [meanwhile] is played before the overlay starts again. */
    private fun Game.lockedWhileBack(vararg meanwhile: String) {
        pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6", "f1c4", "g8f6"); if (!userWhite) { play(meanwhile[0]); pass(900) }
        waitMove(); pass(400); val k = moves
        setPosition(k.dropLast(4)); pass(2500); lockPhone(); awayFor(20_000)
        setPosition(k + meanwhile.drop(if (userWhite) 0 else 1)); startAgain(); pass(4000); waitMove(6000)
    }

    /** The last read before the app is frozen. */
    private fun lastRead(): List<Spec> = listOf(
        // LR1: with added seconds both clocks can stand above their start, so in the next game they fall instead of rising.
        s("LR1", "next-game-after-added-seconds-black", clock = 60_000, inc = 5000, white = false, blink = true, noBase = "x", script = {
            shortGameWithIncrement(); pass(2100)
            play("d2d4"); pass(900); play("d7d5"); pass(900); play("c2c4"); pass(4000); waitMove(6000)
        }, check = { newGameFound() }),
        s("LR1", "next-game-after-added-seconds-white-clock-runs", clock = 60_000, inc = 5000, blink = true, noBase = "x", script = {
            shortGameWithIncrement(); pass(300); running = true; pass(8000)
        }, check = { newGameFound() }),
        s("LR1", "look-back-to-the-start-keeps-the-game", clock = 60_000, inc = 5000, blink = true, noBase = "x", script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6", "f1c4", "g8f6"); waitMove(); val n = newGames(); markLog = log().size
            glimpseStart(1500); pass(4000); waitMove(6000); known = listOf(keptGame(n) ?: "ok")
        }, check = { known[0].takeIf { it != "ok" } }),
        // LR3: he looks back at an earlier position when the phone locks. After the lock the page shows the live game again.
        s("LR3", "locked-while-looking-back", blink = true, noBase = "x", script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6", "f1c4", "g8f6"); waitMove(); pass(400); val k = moves
            setPosition(k.dropLast(4)); pass(2500); lockPhone(); awayFor(20_000); setPosition(k); startAgain(); pass(4000); waitMove(6000)
        }, check = { newGameFound() }),
        s("LR3", "locked-while-looking-back-and-the-page-still-does", blink = true, noBase = "x", script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6", "f1c4", "g8f6"); waitMove(); pass(400); val k = moves
            setPosition(k.dropLast(4)); pass(2500); lockPhone(); awayFor(20_000); startAgain(); pass(4000); setPosition(k); pass(3000); waitMove(6000)
        }, check = { newGameFound() }),
        // LR4: on a page without a clock he moves, looks back at once, and the reply is there when he returns.
        s("LR4", "looks-back-right-after-his-move", clock = null, white = false, noBase = "x", script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6", "f1c4", "g8f6", "d2d3"); waitMove(); pass(300); play("f8c5"); pass(1200)
            val k = moves; setPosition(k.dropLast(3)); pass(2100); setPosition(k); pass(100); play("c2c3"); pass(5000); waitMove(6000)
        }, check = { newGameFound() }),
        // LR1: he steps back to the start on a page that shows the clocks of that moment: both stand at the start, but it is no new game.
        s("LR1", "steps-back-to-the-start-white", clock = 60_000, inc = 5000, blink = true, noBase = "x", script = { stepsBackToTheStart() }, check = { newGameFound() }),
        s("LR1", "steps-back-to-the-start-black", clock = 60_000, inc = 5000, white = false, blink = true, noBase = "x", script = { stepsBackToTheStart() }, check = { newGameFound() }),
        s("LR1", "next-game-after-steps-back", clock = 60_000, inc = 5000, blink = true, noBase = "x", script = {
            clocksAboveTheStart(); val k = moves; for (n in 1..3) { setPosition(k.dropLast(n)); pass(700) }
            newGame(); pass(5000); waitMove(6000)
        }, check = { newGameFound() }),
        // LR3: both sides moved while the phone was locked and he had been looking back.
        s("LR3", "locked-while-looking-back-and-two-moves", blink = true, noBase = "x", script = { lockedWhileBack("d2d3", "f8c5") }, check = { newGameFound() }),
        s("LR3", "locked-while-looking-back-and-two-moves-black", white = false, blink = true, noBase = "x", script = { lockedWhileBack("d2d3", "f8c5", "c2c3") }, check = { newGameFound() }),
        // LR2: b4xa5 answered by c4xb3 has the colours of Nxa5 answered by c4xb3 en passant, which only a pawn's double step allows.
        s("LR2", "pair-that-looks-like-en-passant", clock = null, blink = true, noBase = "x", script = {
            pass(1000)
            line(*"g1f3 c7c5 f3d4 c5c4 b2b4 a7a5 d4b3 h7h6".split(" ").toTypedArray())
            waitMove(); pass(400); play("b4a5"); pass(100); play("c4b3"); pass(3000); waitMove(6000)
        }, check = { newGameFound() })
    )

    /** Each catches a mistake that was planted into the app and that no test noticed: verification/planted-mistakes.md. */
    private fun planted(): List<Spec> = listOf(
        // M009: an engine that failed now and then over weeks must not be put aside, so 20 good moves in a row clear its strikes.
        s("M009", "good-moves-clear-the-strikes", blink = true, noBase = PLANTED, prepare = {
            FakeEngine.install(it, Installed("bbbbbbb", ThinkingEngine(7, true))); File(it, "engine/1-bbbbbbb-000000/strikes").writeText("2")
        }, script = { pass(1000); line(*PLANTED_LINE); waitMove(); pass(400) }, check = {
            if (playingNow() != "1-bbbbbbb-000000") "another engine plays: ${engineLog()}"
            else if (File(v.filesDir, "engine/1-bbbbbbb-000000/strikes").exists()) "its strikes are still there after 21 good moves" else null
        }),
        // M019: the engine has to be asked whether it is ready before every new search.
        s("M019", "isready-between-two-searches", blink = true, noBase = PLANTED, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6", "f1c4", "f8c5"); waitMove(); pass(400)
        }, check = {
            val said = FakeEngine.trace.map { it.substringAfter(' ').substringBefore(' ') }.filter { it == "go" || it == "isready" }
            if (said.count { it == "go" } < 4) "only $said" else if (said.zipWithNext().any { it == "go" to "go" }) "two searches without an isready between them: $said" else null
        }),
        // M020: twice the board is out of sight for a move of his and the reply. How long each thought isn't known then.
        s("M020", "no-increment-from-turns-out-of-sight", blink = true, noBase = PLANTED, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); pass(400)
            for ((mine, his) in listOf("f1c4" to "f8c5", "d2d3" to "d7d6", "c2c3" to "a7a6")) {
                boardGone = true; pass(3000); play(mine); pass(4000); play(his); pass(500); boardGone = false; pass(1500); waitMove(); pass(400)
            }
            play("b1d2"); pass(900); play("h7h6"); pass(900); waitMove(); pass(400)
        }, check = { falseIncrement() ?: newGameFound() }),
        // M039: words like a result stand on the page while his clock runs on; the other clock stands still, as it does in any turn.
        s("M039", "result-text-while-one-clock-runs", noBase = PLANTED, script = {
            pass(1000); line("e2e4", "e7e5"); waitMove(); popup = Triple("White won by resignation", "top", 1); pass(9000); popup = null
            line("g1f3", "b8c6"); waitMove(); pass(400)
        }, check = { falseResult() }),
        // M049: `info string resign` may give a reason.
        s("M049", "resignation-with-a-reason", blink = true, noBase = PLANTED, engine = { seed, quick -> object : EngineScript {
            private val inner = ResigningEngine(seed, quick, 4)
            override fun onGo(position: String, go: String) = inner.onGo(position, go).map { (at, l) -> at to if (l == "info string resign") "$l the game is lost" else l }
        } }, script = { pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); pass(400) }, check = {
            if (log().none { it.startsWith("RESIGN_SHOWN ") }) "the resignation was not shown: ${v.gameLog()}" else null
        }),
        // M061: by the starting time a new game is told from this one, so a lock must not make a later reading the start.
        s("M061", "starting-time-after-a-lock", noBase = PLANTED, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); pass(20_000); lockPhone(); awayFor(30_000); startAgain(); pass(3000); waitMove(); pass(400)
        }, check = { newGameFound() ?: v.get(v.tracker, "clockInitialMs").let { if (it == 600_000L) null else "a 10-minute game counts as one of $it ms after the lock" } }),
        // M068: in a 10-minute game both clocks pass 5:00 together, just as he looks at the start position for a moment.
        s("M068", "start-looked-at-with-both-clocks-at-5-minutes", blink = true, noBase = PLANTED, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3"); pass(900); myMs = 301_500; oppMs = 306_000; play("b8c6"); waitMove(); play("f1c4")
            while (left(false) > 300_900) tick(); oppMs = left(false)
            markNow(); glimpseStart(); pass(1000); line("f8c5"); waitMove(); pass(400)
        }, check = { keptGame(mark) ?: if (log().drop(markLog).none { it.startsWith("STARTPOS_IGNORED_CLOCKS my=300000 opp=300000 ") }) "the clocks were not what this test needs" else null }),
        // M075: words like a result flash by once. When the next game starts, they must not end the one before.
        s("M075", "result-text-flashes-by-then-a-new-game", clock = null, blink = true, noBase = PLANTED, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); pass(400); popup = Triple("White won by resignation", "top", 1)
            var n = 0; while (log().none { it.startsWith("RESULT_SEEN_ONCE ") } && n++ < 40) tick()
            popup = null; if (n > 40) error("the text was not read"); pass(9000); newGame(); pass(8000); waitMove(); pass(400)
        }, check = { if (v.gameLog().isNotEmpty()) "Game Log: ${v.gameLog()}" else newGameFound() }),
        // M080: he moves while the board is out of sight, and it comes back before the reply. The app sees his move seconds late.
        s("M080", "no-increment-from-moves-seen-late", blink = true, noBase = PLANTED, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); pass(400)
            for ((mine, his) in listOf("f1c4" to "f8c5", "d2d3" to "d7d6", "c2c3" to "a7a6")) {
                boardGone = true; pass(800); play(mine); pass(5000); boardGone = false; pass(1200); play(his); pass(900); waitMove(); pass(400)
            }
            play("b1d2"); pass(900); play("h7h6"); pass(900); waitMove(); pass(400)
        }, check = { falseIncrement() ?: newGameFound() }),
        // M090: both knights go out and back, so the game stands at the start position again, and goes on.
        s("M090", "knights-out-and-back-then-on", blink = true, noBase = PLANTED, script = {
            pass(1000); line("g1f3", "g8f6"); pass(4000); line("f3g1", "f6g8"); pass(1000); if (waitMove() == null) error("no arrow at the repeated start position"); line("e2e4", "e7e5"); waitMove(); pass(400)
        }, check = { newGameFound() ?: if (newGames() > 1) "a new game was started from the repeated start position" else null }),
        // M096: an engine says what it remembers as it starts, and then its start fails. The next one still gets what was kept before.
        s("M096", "kept-mood-survives-a-failed-start", noBase = PLANTED, prepare = {
            FakeEngine.install(it, Installed("bbbbbbb", ThinkingEngine(7, true), names = "ccccccc", keepBeforeUciok = true), Installed("aaaaaaa", ThinkingEngine(7, true)))
        }, script = {
            pass(1000); val e = newEngine(); v.set(e, "keep", "the old mood")
            if (callSuspend(e, "startEngine", v.get(v.tracker, "activeConfig")) != true) error("no engine started: ${engineLog()}")
        }, check = { if (keepsTold().lastOrNull() == "app restore the old mood") null else "the engine that took over was given ${keepsTold()}" }),
        // M098: his flag has fallen when the clocks of his turn are read: the game is over, and no arrow may follow.
        s("M098", "flag-fallen-as-his-turn-begins", blink = true, noBase = PLANTED, script = {
            pass(1000); line("e2e4", "e7e5"); waitMove(); pass(400); play("g1f3"); pass(3000); myMs = 0; markLog = log().size; play("b8c6"); pass(6000)
        }, check = {
            val shown = log().drop(markLog).firstOrNull { it.startsWith("SHOW_MOVE ") }
            if (!v.gameLog().startsWith("Opponent won/time out")) "Game Log: ${v.gameLog()}" else if (shown != null || shownMove() != null) "an arrow after the loss on time: $shown" else null
        }),
        // M112: the overlay is stopped, and its engine must not think on.
        s("M112", "the-engine-ends-with-the-overlay", blink = true, noBase = PLANTED, script = {
            pass(1000); line("e2e4", "e7e5"); waitMove(); pass(400); launched = SimProcessBuilder.last; lockPhone()
            val end = System.nanoTime() + 5_000_000_000; while (launched!!.isAlive && System.nanoTime() < end) Thread.sleep(20) // its shutdown has a thread of its own
        }, check = { if (launched!!.isAlive) "the engine still runs after the overlay's end" else null }),
        // M134: without clocks, a board with one or two moves on it shows for a moment in mid-game. Only after a start position is that a new game.
        s("M134", "another-opening-glimpsed-without-clocks", clock = null, blink = true, noBase = PLANTED, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6", "f1c4", "f8c5"); waitMove(); pass(400); markNow()
            val k = moves; setPosition(listOf("d2d4", "d7d5")); pass(1200); setPosition(k); pass(2000); line("d2d3", "d7d6"); waitMove(); pass(400)
        }, check = { keptGame(mark) }),
        // M149: the board changes at the very last look before the search is sent. Nothing was asked, so nothing may be waited for.
        s("M149", "board-changes-as-the-search-is-sent", blink = true, noBase = PLANTED, script = {
            pass(1000); line("e2e4", "e7e5"); waitMove(); pass(400); play("g1f3"); pass(900)
            val e = v.get(v.tracker, "engine")!!; var looks = 0
            callSuspend(e, "searchMove", listOf("e2e4", "e7e5"), v.get(v.tracker, "activeConfig"), null, 30_000L, { ++looks >= 5 })
            if (looks != 5) error("the search looked $looks times whether the board changed, this test needs 5")
            pass(500); play("b8c6"); pass(900); waitMove(); pass(400)
        }, check = { events().firstOrNull { it.startsWith("ENGINE_ENDED") } ?: newGameFound() }),
        // M150: the opponent's clock reads 0:00, but the game goes on. What it really ends with takes the place of that win on time.
        s("M150", "their-clock-misread-as-zero", blink = true, noBase = PLANTED, script = {
            pass(1000); line("e2e4", "e7e5"); waitMove(); pass(400); play("g1f3"); pass(900); val his = left(false); running = false; oppMs = 0
            var n = 0; while (log().none { it.startsWith("CLOCK_ZERO_TIMEOUT side=OPP") } && n++ < 60) tick()
            if (n > 60) error("0:00 was not read"); oppMs = his; running = true; pass(600); play("b8c6"); pass(900); waitMove(); pass(400)
            newGameFound()?.let { error(it) }; running = false; popup = Triple("Black won by resignation", "top", 1); pass(8000)
        }, check = { val g = v.gameLog(); if (g.startsWith("Opponent won/resignation") && !g.contains("|")) null else "Game Log: $g" }),
        // M160: words like a result stood there while the clocks ran, so they belong to the page, also when the next game starts.
        s("M160", "text-of-the-page-then-a-new-game", noBase = PLANTED, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); pass(400); popup = Triple("White won by resignation", "top", 1); pass(8000)
            if (log().none { it.startsWith("RESULT_TEXT_ON_PAGE ") }) error("the text was not taken for the page's"); newGame(); pass(8000); waitMove(); pass(400)
        }, check = { if (v.gameLog().isNotEmpty()) "Game Log: ${v.gameLog()}" else newGameFound() }),
        // M176: a line that one of the app's own windows only touches is half hidden. What it says is looked at again, not believed.
        s("M176", "half-hidden-result", clock = null, noBase = PLANTED, script = {
            pass(1000); line("e2e4", "e7e5"); waitMove(); popup = Triple("White won by resignation", "top", 1); pass(300)
            val picture = android.graphics.Bitmap.createBitmap(spec.w, spec.h, android.graphics.Bitmap.Config.ARGB_8888).apply { setPixels(page.px, 0, spec.w, 0, 0, spec.w, spec.h) }
            val at = FakeOcr.read(picture).textBlocks.flatMap { it.lines }.first { it.text.startsWith("White won") }.boundingBox!!
            val reader = v.get(v.tracker, "resultReader")!!
            fun read(window: android.graphics.Rect) = "${callSuspend(reader, "scanFullScreen", picture, listOf(window), true, false) != null} ${v.get(reader, "lastReadFailed")}"
            known = listOf(read(android.graphics.Rect(0, 0, 1, 1)), read(android.graphics.Rect(at.left, at.bottom - 4, at.right, at.bottom + 40)))
        }, check = { if (known == listOf("true false", "false true")) null else "found and failed, in the open and half hidden: $known" }),
        // M182: the text reader fails just as the result appears on a still page. The picture has to be read again.
        s("M182", "text-read-fails-as-the-result-appears", clock = null, noBase = PLANTED, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3"); pass(6000); v.ocr.failures = 1; popup = Triple("White won by resignation", "top", 1); shownAt = Sim.now; pass(15_000)
            if (v.ocr.failures > 0) error("no read of the text failed")
        }, check = { resultWithin(12_000) }),
        // M183: two short looks at a start position, far apart, are not one long one.
        s("M183", "two-glimpses-of-a-start-position-without-clocks", clock = null, blink = true, noBase = PLANTED, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6", "f1c4", "f8c5"); waitMove(); pass(400); markNow()
            glimpseStart(); pass(6000); glimpseStart(); waitMove(); pass(400)
        }, check = { if (log().count { it.startsWith("STARTPOS_HOLDING_NO_CLOCK ") } != 2) "the start position was not held back twice" else keptGame(mark) }),
        // M239: something covers the board for a second, again and again. Each time the game is there afterwards.
        s("M239", "short-disturbances-do-not-add-up", blink = true, noBase = PLANTED, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); pass(400); markNow(); val k = moves
            repeat(8) { setPosition(listOf("d2d4", "d7d5", "c2c4", "e7e6", "b1c3", "g8f6")); pass(1000); setPosition(k); pass(1500) }
            waitMove(); pass(400)
        }, check = { log().drop(markLog).firstOrNull { it.startsWith("NEEDS_NEW_GAME ") } ?: if (log().drop(markLog).none { it.startsWith("TRANSIENT_DIFF ") }) "the disturbances were not noticed" else keptGame(mark) }),
        // M240: Moodfish resigned, he was away, and the game went on to another end: one game in the list, with that end.
        s("M240", "resigned-then-away-then-another-end", noBase = PLANTED, blink = true, engine = { seed, quick -> ResigningEngine(seed, quick, 4) }, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); pass(400)
            if (!log().any { it.startsWith("RESIGN_SHOWN ") }) error("Moodfish did not resign")
            running = false; elsewhere(40_000); pass(3000); running = true; line("f1c4", "f8c5"); waitMove(); pass(400)
            running = false; popup = Triple("White won by checkmate", "top", 1); pass(8000)
        }, check = { val g = v.gameLog(); if (g.startsWith("Moodfish won/checkmate") && !g.contains("|")) null else "Game Log: $g" }),
        // M246: his capture and the recapture come as one picture, and the recapture is taken back. It is still the opponent's turn then.
        s("M246", "pair-of-moves-then-one-taken-back", blink = true, noBase = PLANTED, script = {
            pass(1000); line("e2e4", "d7d5"); waitMove(); pass(400); play("e4d5"); play("d8d5"); pass(1500); waitMove(); pass(400)
            setPosition(moves.dropLast(1)); pass(6000); shownMove()?.let { error("the arrow $it is shown on the opponent's turn") }
            play("g8f6"); pass(900); waitMove(); pass(400)
        }, check = { newGameFound() }),
        // M255: the overlay starts while he looks at the first move of a long game. One clock near a usual starting time is not enough.
        s("M255", "opening-position-with-clocks-of-another-long-game", white = false, blink = true, noBase = PLANTED, script = {
            myMs = 315_000; oppMs = 322_000; setPosition(listOf("e2e4")); running = true; pass(6000)
        }, check = { if (newGames() != 0 || shownMove() != null) "a game was started although the clocks are those of a long game" else null }),
        // M287: with another brain the AI chip isn't wanted any more: the next game needs an engine that is started anew.
        s("M287", "other-brain-then-a-new-game", noBase = PLANTED, blink = true, script = {
            pass(1000); line("e2e4", "e7e5"); waitMove(); pass(400)
            v.set(v.get(v.tracker, "engine")!!, "startedForChip", true)
            markNow(); newGame(); pass(4000); waitMove(); pass(400)
        }, check = { if (log().drop(markLog).none { it.startsWith("LAUNCH ") }) "the engine of the old brain goes on" else if (shownMove() == null) "no arrow" else null }),
        // M329: the app has lost sight of the game and Android ends the overlay. The next start still knows the unfinished game.
        s("M329", "locked-while-it-needs-a-new-game", noBase = PLANTED, blink = true, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); pass(400); val k = moves
            setPosition(k + listOf("f1c4", "f8c5", "d2d3")); pass(14000)
            if (log().none { it.startsWith("NEEDS_NEW_GAME ") }) error("the game was not lost")
            lockPhone(); setPosition(k); awayFor(60_000); startAgain(); pass(3000); waitMove(); pass(400); line("f1c4", "f8c5"); waitMove(); pass(400)
        }, check = { newGameFound() }),
        // M362: Moodfish resigned, he looks at the start position for a while without a clock, and then plays on.
        s("M362", "resigned-then-a-long-look-at-the-start-then-on", clock = null, blink = true, noBase = PLANTED, engine = { seed, quick -> ResigningEngine(seed, quick, 4) }, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); pass(400); val k = moves
            if (log().none { it.startsWith("RESIGN_SHOWN ") }) error("Moodfish did not resign")
            setPosition(emptyList()); pass(9000); setPosition(k); pass(3000); play("f1c4"); pass(900); play("f8c5"); pass(900); waitMove(); pass(400)
        }, check = { if (newGames() != 2) "the start position was not taken for a new game" else newGameFound() }),
        // M367: a game ends with mate on the board. In the next one a wrong result is read, and play goes on.
        s("M367", "mate-then-a-game-with-a-wrong-result", blink = true, noBase = PLANTED, script = {
            pass(1000); line("f2f3", "e7e5", "g2g4", "d8h4"); pass(5000); newGame(); pass(4000); line("e2e4", "e7e5")
            running = false; popup = Triple("White won by resignation", "top", 1); pass(4000); popup = null; running = true
            if (log().count { it.startsWith("GAME_LOG_ADDED ") } != 2) error("the result was not read")
            line("g1f3", "b8c6"); waitMove(); pass(400)
        }, check = { if (v.get(v.tracker, "gameOver") == true) "the game still counts as over after play went on" else newGameFound() }),
        // M380: his own time runs out. The game is over then.
        s("M380", "his-own-time-runs-out", clock = 60_000, blink = true, noBase = PLANTED, script = {
            pass(1000); line("e2e4", "e7e5"); waitMove(); pass(400); myMs = 4_000; running = true; pass(6000); running = false; pass(5000)
        }, check = { val g = v.gameLog(); if (!g.startsWith("Opponent won/time out") || g.contains("|")) "Game Log: $g" else if (v.get(v.tracker, "gameOver") != true) "the game doesn't count as over" else null }),
        // M402: an unfinished game, a new one, and that one is lost from sight for a while. The engine is not told to go back.
        s("M402", "second-game-out-of-sight-is-not-the-first", blink = true, noBase = PLANTED, prepare = { FakeEngine.install(it, Installed("bbbbbbb", ThinkingEngine(7, true))) }, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); pass(400)
            newGame(); pass(7000); line("d2d4", "d7d5", "c2c4", "e7e6"); waitMove(); pass(400); val k = moves; mark = appLines().size
            setPosition(k + listOf("b1c3", "g8f6", "c1g5")); pass(14000)
            if (log().none { it.startsWith("NEEDS_NEW_GAME ") }) error("the game was not lost")
            setPosition(k); pass(3000); line("b1c3", "g8f6"); waitMove(); pass(400)
        }, check = { newGameFound() ?: appLines().drop(mark).let { if (it.any { l -> l == "app resumed" }) "the engine was told $it" else null } }),
        // M403: an engine that doesn't listen to `quit` is killed, or it would go on using the phone's processor.
        s("M403", "engine-that-stays-after-quit-is-killed", blink = true, noBase = PLANTED, prepare = { FakeEngine.install(it, Installed("bbbbbbb", ThinkingEngine(7, true), staysAfterQuit = true)) }, script = {
            pass(1000); line("e2e4", "e7e5"); waitMove(); pass(400); launched = SimProcessBuilder.last; lockPhone()
            val end = System.nanoTime() + 5_000_000_000; while (launched!!.isAlive && System.nanoTime() < end) Thread.sleep(20) // its shutdown has a thread of its own
        }, check = { if (launched!!.isAlive) "the engine still runs after the overlay's end" else null }),
        // M405: Android ended the overlay, and at its next start he looks at the start position of the same game first.
        s("M405", "started-again-on-a-look-at-the-start", blink = true, noBase = PLANTED, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); pass(400); running = false; val k = moves; markNow()
            lockPhone(); setPosition(emptyList()); awayFor(60_000); startAgain(); pass(4000); setPosition(k); pass(3000); waitMove(); pass(400)
        }, check = { keptGame(mark) }),
        // M387: the same after some moves that nobody saw, with both clocks at 9:01. Equal clocks alone are no new game.
        s("M387", "started-again-on-a-look-at-the-start-with-equal-clocks", blink = true, noBase = PLANTED, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); pass(400); running = false; val k = moves; markNow()
            lockPhone(); setPosition(emptyList()); myMs = 541_000; oppMs = 541_000; awayFor(60_000); startAgain(); pass(4000)
            setPosition(k + listOf("f1c4", "f8c5")); pass(3000); waitMove(); pass(400)
        }, check = { keptGame(mark) }),
        // M423: no board anywhere on the screen. The app has to say so, or he waits for nothing.
        s("M423", "no-board-is-said", blink = true, noBase = PLANTED, script = {
            boardGone = true; pass(8000); known = listOf(v.get(v.tracker, "boardNotFound").toString()); boardGone = false; pass(3000); waitMove(); pass(400)
        }, check = { if (known != listOf("true")) "nothing says that there is no board" else if (v.get(v.tracker, "boardNotFound") != false) "it still says that there is no board" else if (shownMove() == null) "no arrow" else null }),
    )

    private val PLANTED = "a planted mistake, new code only"

    /** The page's status bar shows the minute; let it change now rather than inside the part that must stay still. */
    private fun Game.awayFromMinute(needMs: Long) { val toNext = 60_000 - Sim.now % 60_000; if (toNext < needMs) pass(toNext + 1500) }

    private fun Game.behindOnStillPage(): String? =
        if (trackerMoves() != moves) "8 s after the answer on a still page the app has ${trackerMoves()}, the page has $moves; old arrow still drawn: ${v.call(v.service, "getArrowMask") != null} (${shownMove()})" else null

    /**
     * The reading loop is in the middle of reading the clocks when Android ends the capture. The text reader answers on the
     * main thread, which is in onDestroy then; everything else runs on. How long onDestroy took; -1 when it never came back.
     */
    private fun Game.endedByAndroidWhileReading(): Long {
        var mainBusy = false
        val waiting = java.util.concurrent.ConcurrentLinkedQueue<Runnable>()
        val posted = java.util.concurrent.ConcurrentHashMap<Runnable, Runnable>()
        android.os.Looper.queue = object : android.os.Looper.Queue {
            override fun post(r: Runnable, delayMs: Long) {
                val gate = Runnable { posted.remove(r); if (mainBusy) waiting.add(r) else r.run() }
                posted[r] = gate; Sim.mainQueue.post(gate, delayMs)
            }
            override fun remove(r: Runnable) { posted.remove(r)?.let { Sim.remove(it) }; waiting.remove(r) }
            override fun removeAll() {}
        }
        v.ocr.delayMs = 50 // the OnePlus needs about 100 ms for both clocks
        v.tracker.javaClass.getDeclaredMethod("startPollLoop", Long::class.java).apply { isAccessible = true }.invoke(v.tracker, 0L)
        android.media.ImageReader.source = java.util.function.Supplier { null } // the screen stands still
        val lock = v.get(v.tracker, "scanMutex") as kotlinx.coroutines.sync.Mutex
        var n = 0; while (!lock.isLocked && n++ < 100) Sim.advanceTo(Sim.now + 10)
        if (!lock.isLocked) error("the loop read no clocks")
        v.set(v.service, "endedByAndroid", true)
        mainBusy = true
        val from = Sim.now
        val main = Thread { v.call(v.service, "onDestroy") }.apply { isDaemon = true; start() }
        for (i in 1..100) { main.join(20); if (!main.isAlive) break; Sim.advanceTo(Sim.now + 100) }
        val took = if (main.isAlive) -1 else Sim.now - from
        mainBusy = false
        waiting.forEach { Sim.enqueue(it) }
        for (i in 1..100) { Sim.advanceTo(Sim.now + 100); main.join(20); if (!main.isAlive) break }
        if (took < 0 && main.isAlive) error("onDestroy hangs even with the text reader's answer")
        android.os.Looper.queue = Sim.mainQueue
        return took
    }

    /** Mated without any text on the page, [review]: then two steps back; the next game's first move is there at once. */
    private fun Game.mateThenNextGame(review: Boolean) {
        pass(1000); line("e2e4", "f7f6", "d2d4"); pass(15_000); line("g7g5"); pass(15_000); line("d1h5"); running = false; pass(3000)
        if (log().none { it.startsWith("TERMINAL_BOARD ") }) error("the mate was not seen")
        if (review) { val k = moves; setPosition(k.take(4)); pass(1000); setPosition(k.take(3)); pass(3000) }
        newGame(); play("c2c4"); pass(20_000); waitMove(6000); pass(300)
    }

    /** Another page without a board, on which something moves all the time. */
    private fun Game.elsewhere(ms: Long) { boardGone = true; val end = Sim.now + ms; var n = 0; while (Sim.now < end) { popup = Triple("page ${n++}", "top", n); tick() }; popup = null; boardGone = false }

    /** A finished game, [ms] without a board, then the next game with its first move made; nothing else moves on the page. */
    private fun Game.awayThenNextGame(ms: Long, backFirst: Boolean = false) {
        blink = true; pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); popup = Triple("White won by resignation", "top", 1); pass(6000)
        if (log().none { it.startsWith("GAME_LOG_ADDED ") }) error("result not read")
        popup = null; elsewhere(ms); boardGone = true; awayFromMinute(20_000)
        if (backFirst) { boardGone = false; pass(3000) }
        newGame(); setPosition(listOf("c2c4")); blink = false; boardGone = false; pass(9000); waitMove(3000)
    }

    private val LAST = "repaired for the last version, new code only"

    private val NB: String? = if (System.getenv("FB_BASE") != null) null else "Fable's bug check: new code only"

    /**
     * Test games for the last version (LAST-APP.md, step 2): each check says what goes wrong, null when all is well. Run with
     * SUSPECTS=1. On 28 December 2026 all fail but S6. A game moves into the list above when its repair is in.
     * S4 and S11 stay as they are by decision.
     */
    fun suspects(): List<Spec> = listOf(
        s("S2", "resigned-but-played-on-and-won", blink = true, noBase = "x", engine = { seed, quick -> ResigningEngine(seed, quick, 4) }, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); pass(400)
            if (!log().any { it.startsWith("RESIGN_SHOWN ") }) error("Moodfish did not resign")
            play("f1c4"); pass(900); play("f8c5"); pass(800); waitMove(); pass(400); play("d2d3"); pass(900); play("d7d6"); pass(900); waitMove()
            running = false; popup = Triple("White won by resignation", "top", 1); pass(8000)
        }, check = { "Game Log: " + v.gameLog() }),
        s("S3a", "next-game-white-clock-already-runs", blink = true, noBase = "x", script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6", "f1c4", "f8c5"); waitMove(); pass(20000)
            boardGone = true; pass(1500); newGame(); running = true; pass(2500); boardGone = false; pass(4000); waitMove(6000); pass(300)
            play("d2d4"); pass(900); play("d7d5"); pass(5000); waitMove(6000); pass(300)
        }, check = { (if (log().any { it.startsWith("STARTPOS_IGNORED_CLOCKS") }) "start position ignored " + log().count { it.startsWith("STARTPOS_IGNORED_CLOCKS") } + " times; " else "") + newGameFound() }),
        s("S3b", "next-game-as-black-white-clock-already-runs", white = false, blink = true, noBase = "x", script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6", "f1c4", "f8c5"); pass(20000)
            boardGone = true; pass(1500); newGame(); running = true; pass(2500); boardGone = false; pass(6000)
            play("d2d4"); pass(5000); waitMove(6000); pass(300)
        }, check = { (if (log().any { it.startsWith("STARTPOS_IGNORED_CLOCKS") }) "start position ignored " + log().count { it.startsWith("STARTPOS_IGNORED_CLOCKS") } + " times; " else "") + newGameFound() }),
        // G9: Fool's mate logged, last 2 plies undone, play goes on to White checkmating Black.
        s("G9", "undo-after-mate-other-mate", clock = null, blink = true, prefs = mapOf("moodfish_moods" to true), noBase = "x", script = {
            pass(1000)
            for (m in listOf("f2f3", "e7e5", "g2g4", "d8h4")) { play(m); pass(550) }
            if (log().none { it.startsWith("GAME_LOG_ADDED ") && it.contains("Opponent won") }) error("first mate not logged")
            setPosition(moves.dropLast(2)); pass(1500)
            for (m in listOf("f3f4", "e5f4", "e2e4", "h7h6", "f1c4", "h6h5", "d1f3", "h5h4", "f3f4", "h4h3", "f4f7")) { play(m); pass(550) }
            pass(1000)
        }, check = {
            val entries = v.gameLog()
            val moods = v.get(v.tracker, "moods")!!
            val moodState = v.get(moods, "state")!!
            val moodRes = v.get(moodState, "result")?.toString()
            when {
                !entries.contains("Moodfish won") -> "Game Log still has [$entries], mood result=$moodRes (expected Moodfish won / WIN)"
                moodRes != "WIN" -> "Moods still has result=$moodRes (expected WIN); Game Log=$entries"
                else -> null
            }
        }),
        // G9: Fool's mate logged, last 2 plies undone, then "Draw by agreement" text ends the game.
        s("G9", "undo-after-mate-draw-text", clock = null, blink = true, prefs = mapOf("moodfish_moods" to true), noBase = "x", script = {
            pass(1000)
            for (m in listOf("f2f3", "e7e5", "g2g4", "d8h4")) { play(m); pass(550) }
            if (log().none { it.startsWith("GAME_LOG_ADDED ") && it.contains("Opponent won") }) error("first mate not logged")
            setPosition(moves.dropLast(2)); pass(1500)
            popup = Triple("Draw by agreement", "top", 1); pass(5000)
        }, check = {
            val entries = v.gameLog()
            val moods = v.get(v.tracker, "moods")!!
            val moodState = v.get(moods, "state")!!
            val moodRes = v.get(moodState, "result")?.toString()
            when {
                !entries.contains("Draw") -> "Game Log still has [$entries], mood result=$moodRes (expected Draw / DRAW)"
                moodRes != "DRAW" -> "Moods still has result=$moodRes (expected DRAW); Game Log=$entries"
                else -> null
            }
        }),
        // G10: engine returns a move from an empty square; app must enter real needsNewGame state with red bubble.
        s("G10", "bad-arrow-move", clock = null, blink = true, noBase = "x",
            engine = { seed, quick ->
                object : EngineScript {
                    private val inner = ThinkingEngine(seed, quick)
                    private var fired = false
                    override fun onGo(position: String, go: String): List<Pair<Long, String>> {
                        val n = position.substringAfter("moves ", "").split(" ").count { it.isNotEmpty() }
                        if (!fired && n == 2) { fired = true; return listOf(150L to "bestmove e5e6") }
                        return inner.onGo(position, go)
                    }
                }
            },
            script = {
                pass(1000); line("e2e4", "e7e5"); pass(1500)
            },
            check = {
                val nng = v.get(v.tracker, "needsNewGame")
                val status = v.get(v.tracker, "lastGameStatus")
                val bv = v.get(v.service, "bubbleView")
                val bState = bv?.let { v.get(it, "bubbleState")?.toString() }
                when {
                    log().none { it.startsWith("REJECT_BAD_ARROW ") } -> "bad move was not rejected: ${log().takeLast(6)}"
                    nng != true -> "status='$status' but needsNewGame=$nng bubbleState=$bState"
                    bState != "PROBLEM" -> "needsNewGame=true but bubbleState=$bState (expected PROBLEM)"
                    else -> null
                }
            }),
        s("S4", "first-move-taken-back", white = false, blink = true, noBase = "x", script = {
            pass(1000); play("e2e4"); pass(1500); waitMove(); pass(3000); setPosition(emptyList()); pass(3500); play("d2d4"); pass(5000); waitMove(6000); pass(300)
        }, check = { newGameFound() }),
        s("S6", "finished-game-after-35s-away", blink = true, noBase = "x", script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); running = false; popup = Triple("White won by resignation", "top", 1); pass(6000)
            if (log().none { it.startsWith("GAME_LOG_ADDED ") }) error("result not read")
            boardGone = true; pass(35000); boardGone = false; popup = null; markLog = log().size; pass(3000); waitMove(5000)
        }, check = { log().drop(markLog).firstOrNull { it.startsWith("SHOW_MOVE ") }?.let { "an arrow in a finished game: $it" } }),
        s("S11", "promotion-and-reply-after-restart", blink = true, noBase = "x", script = {
            pass(1000); line("a2a4", "b7b5", "a4b5", "a7a6", "b5a6", "c8b7", "a6b7", "h7h6"); waitMove(); pass(400)
            restartOverlay(); pass(3000); waitMove(); pass(400)
            play("b7a8q"); play("h6h5"); pass(6000); waitMove(6000)
        }, check = { newGameFound() })
    )
}
