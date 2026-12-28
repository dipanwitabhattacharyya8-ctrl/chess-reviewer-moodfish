package replay

import java.io.File
import java.util.Random

/** What one drawn game looks like and what happens in it. Everything random comes from the seed. */
class Spec(
    val name: String,
    val seed: Long,
    val w: Int = 544,
    val h: Int = 1170,
    val dpi: Int = if (w < 600) 200 else 240,
    val rowPad: Int = 0,
    val theme: Int = 0,
    val userWhite: Boolean = true,
    val clockMs: Long? = 600_000,
    val incMs: Long = 0,
    val plies: Int = 40,
    val moveList: Boolean = true,
    /** Chance per ply of something that is not a plain move. */
    val trouble: Double = 0.0,
    val ending: String = "none",
    val resultPlace: String = "below",
    val followMoodfish: Double = 0.8,
    val quick: Boolean = true,
    val margin: Int = 0,
    val ocrDelayMs: Long = 0,
    /** Named steps run instead of the random game. */
    val script: (Game.() -> Unit)? = null,
    val prefs: Map<String, Any> = emptyMap(),
    /** For a fix test: which fix, and what must hold at the end (null when it holds, else what went wrong). */
    val fix: String? = null,
    val check: (Game.() -> String?)? = null,
    /** Why the test can't run on the base version at all, if it can't (then it runs on the new code only). */
    val noBase: String? = null,
    /** The app's AI chip setting. On only in fix tests, with the stand-in chip library. */
    val aiChip: Boolean = false,
    /** Hidden switch files a fix test turns on (as in SETS). */
    val flags: List<String> = emptyList(),
    /** Runs on the app's files folder before the app starts, for fix tests. */
    val prepare: ((java.io.File) -> Unit)? = null,
    /** Another engine for fix tests (default: [ThinkingEngine]). */
    val engine: ((Long, Boolean) -> EngineScript)? = null,
    /** Another assets folder for the app, made in the given work folder, for fix tests. */
    val assets: ((java.io.File) -> java.io.File)? = null
)

/** Runs one [Spec] against one [Variant] and writes down everything that must be equal between versions. */
class Game(val spec: Spec, val classes: File, private val dir: File, private val flags: List<String>, private val assets: File) {
    val rnd = Random(spec.seed)
    val boardSize = spec.w - 2 * spec.margin
    var top = (spec.h * 0.33).toInt()
        private set
    val page = Screen(spec.w, spec.h, top, Theme.ALL[spec.theme], spec.margin, boardSize)
    private val sq = page.sq
    private val stride = (spec.w + spec.rowPad) * 4
    private val buf = SimImage.alloc(spec.w, spec.h, stride)
    private val comp = IntArray(spec.w * spec.h)
    lateinit var v: Variant
    private var assetDir = assets
    val trace = mutableListOf<String>()
    var ticks = 0
    var frames = 0

    // The game on the page
    var pos = Chess.start()
    var moves = listOf<String>()
    var myMs = spec.clockMs ?: 0L
    var oppMs = spec.clockMs ?: 0L
    var running = false
    var clockHidden = false
    /** Only the opponent's clock can't be read (covered or misread). */
    var oppClockHidden = false
    /** Only the owner's clock can't be read. */
    var myClockHidden = false
    private var turnStart = 0L
    var popup: Triple<String, String, Int>? = null // text, place, id
    var boardGone = false
    /** Something small that keeps changing, so frames keep coming after both clocks stop. */
    var blink = false
    var drag: String? = null
    var dots = listOf<Int>()
    /** A page that doesn't colour the squares of the last move. */
    var unmarked = false
    /** REVIEW-3: a second line at the top of the page, other squares the page colours, and a picture that changes at every tick. */
    var topLine: String? = null
    var marks = mapOf<Int, Int>()
    var flicker = false
    /** Something that moves below the board, where a result could stand. */
    var mover = false
    var userWhite = spec.userWhite
    private var lastKey = ""
    private var lastState = ""
    private val drawn = HashMap<String, String>()

    private fun region(key: String, content: String, draw: () -> Unit) { if (drawn.put(key, content) != content) draw() }

    fun left(mine: Boolean): Long {
        val base = if (mine) myMs else oppMs
        val myTurn = pos.white == userWhite
        return (if (running && myTurn == mine) base - (Sim.now - turnStart) else base).coerceAtLeast(0)
    }

    /**
     * Moodfish Online's own page (online/static/game.js): its status line, then the lines of its result box, drawn under the
     * board with its two buttons, as on a phone. Null: the harness's own page.
     */
    var site: List<String>? = null
    /** The names in the two bars of that page: the other side's (with its "computer" tag), then the owner's. */
    var siteNames = "Harbor 472 computer: Moodfish, level 1600" to "CalmOtter42 (you)"

    private fun clockText(ms: Long): String {
        if (site != null) { // fmtClock: tenths under 20 s, else whole seconds rounded up
            if (ms < 20_000) { val t = (ms + 50) / 100; return "%d:%02d.%d".format(t / 600, t / 10 % 60, t % 10) }
            val t = (ms + 999) / 1000
            return "%d:%02d".format(t / 60, t % 60)
        }
        val s = ms / 1000
        return if (s < 20) "0:%02d.%d".format(s, ms % 1000 / 100) else "%d:%02d".format(s / 60, s % 60)
    }

    private fun y(mine: Boolean, yTop: Int, yBot: Int) = if (mine) yBot else yTop

    /** Scrolls the page: the board and everything around it move down by [dy] pixels. */
    fun scroll(dy: Int) {
        top += dy
        page.boardTop = top
        drawn["shape"] = "scrolled $top"
        page.fill(0, 0, spec.w, spec.h, page.theme.page)
        drawn.keys.retainAll(setOf("shape"))
    }

    /** Stops the overlay and starts it again on the same files and settings, like the user would. */
    fun restartOverlay() {
        val prefs = HashMap(android.content.Context.phone.prefs)
        prefs.remove("moodfish_ai_chip")
        (v.get(v.tracker, "trackerJob") as kotlinx.coroutines.Job).cancel()
        Sim.drain()
        v.finish()
        v = Variant(spec.name, classes, dir, spec.w, spec.h, spec.dpi, flags, assetDir, spec.prefs + prefs, spec.aiChip)
        lastKey = ""
    }

    /** The phone locks: Android ends the screen capture, and with it the overlay; the app's process lives on. */
    fun lockPhone() {
        v.call(v.get(v.tracker, "projectionCallback")!!, "onStop")
        Sim.drain()
        v.call(v.service, "onDestroy")
        Sim.drain()
        v.finish()
    }

    /** The next start of the overlay in the same process, after [lockPhone]. */
    fun startAgain() {
        v = Variant(spec.name, classes, dir, spec.w, spec.h, spec.dpi, flags, assetDir, spec.prefs, spec.aiChip, sameProcess = v)
        lastKey = ""
    }

    /** Real pictures of the owner's site with their times, shown instead of the drawn page. */
    var film: SiteFilm? = null

    private fun drawPage() {
        film?.let { it.show(page); return }
        val th = page.theme
        val shape = "$boardGone|$popup|$userWhite|$topLine"
        if (drawn["shape"] != shape) { drawn.clear(); drawn["shape"] = shape; page.fill(0, 0, spec.w, spec.h, th.page) }
        val small = maxOf(12, (sq * 0.3).toInt())
        val white = if (spec.theme == 2) 0xFF202020.toInt() else 0xFFE8E8E8.toInt()
        val minute = (Sim.now / 60_000 % 60).toString()
        region("status", minute) { page.text(8, 4, small, "14:%02d".format(minute.toInt()), white, th.page) }
        if (blink) region("blink", (Sim.now / 700 % 2).toString()) { page.fill(spec.w - 30, 6, spec.w - 22, 14, if (Sim.now / 700 % 2 == 0L) white else th.page) }
        if (flicker) region("flicker", ticks.toString()) { page.fill(spec.w - 60, 6, spec.w - 40, 14, 0xFF000000.toInt() or (ticks * 40503 and 0xFFFFFF)) }
        if (mover) region("mover", ticks.toString()) { page.fill(40, spec.h - 60, 120, spec.h - 30, 0xFF000000.toInt() or (ticks * 40503 and 0xFFFFFF)) }
        topLine?.let { region("topLine", it) { page.text(12, (spec.h * 0.06).toInt(), (sq * 0.4).toInt().coerceAtLeast(18), it, white, th.page) } }
        if (boardGone) { region("home", "x") { page.text(40, 400, small, "Home screen", white, th.page) }; return }
        val last = moves.lastOrNull()?.let { listOf(Chess.sq(it.substring(0, 2)), Chess.sq(it.substring(2, 4))) } ?: emptyList()
        val held = drag?.let { Chess.sq(it.substring(0, 2)) }
        for (r in 0..7) for (c in 0..7) {
            val i = if (userWhite) (7 - r) * 8 + c else r * 8 + (7 - c)
            val even = (r + c) % 2 == 0
            val hl = (!unmarked && i in last) || i == held
            val bg = if (even) (if (hl) th.hlLight else th.light) else (if (hl) th.hlDark else th.dark)
            val p = if (i == held) '.' else pos.b[i]
            val dot = i in dots
            val shown = marks[i] ?: bg
            region("sq$i", "$shown$p$dot$drag") { page.square(c, r, shown, p, dot) }
        }
        drag?.let { d ->
            val t = Chess.sq(d.substring(2, 4)); val tc = if (userWhite) t % 8 else 7 - t % 8; val tr = if (userWhite) 7 - t / 8 else t / 8
            region("drag", d) { page.pieceAt((spec.margin + tc * sq + sq * 0.2f).toInt(), (top + tr * sq + sq * 0.3f).toInt(), pos.b[held!!]) }
        }
        val size = (sq * 0.42).toInt().coerceAtLeast(20)
        val yTop = top - (sq * 0.8).toInt()
        val yBot = top + boardSize + (sq * 0.35).toInt()
        region("names", "${site != null}$siteNames") {
            page.text(12, yTop, small, if (site != null) siteNames.first else "Friend 1480", white, th.page)
            page.text(12, yBot, small, if (site != null) siteNames.second else "Me 1510", white, th.page)
        }
        if (spec.clockMs != null && !clockHidden) for (mine in listOf(false, true)) {
            if (if (mine) myClockHidden else oppClockHidden) { region("clock$mine", "hidden") { page.fill(spec.w - (sq * 1.9).toInt(), y(mine, yTop, yBot) - size / 4, spec.w, y(mine, yTop, yBot) + size + size / 4, th.page) }; continue }
            val t = clockText(left(mine)); val y = if (mine) yBot else yTop
            val on = running && (pos.white == userWhite) == mine
            region("clock$mine", "$t$on") {
                val bg = if (on) 0xFFF5F5F5.toInt() else 0xFF9A9A9A.toInt()
                val bx = spec.w - (sq * 1.9).toInt()
                page.fill(bx, y - size / 4, spec.w - 8, y + size + size / 4, bg)
                page.text(spec.w - (sq * 1.75).toInt(), y, size, t, 0xFF101010.toInt(), bg)
            }
        }
        val yList = yBot + (sq * 1.1).toInt()
        if (spec.moveList && site == null) region("list", moves.size.toString()) {
            page.fill(0, yList, spec.w, yList + small + 4, th.page)
            page.text(12, yList, small, moves.takeLast(4).joinToString(" ").ifEmpty { "Good luck" }, white, th.page)
        }
        region("site", site?.joinToString("|") ?: "") {
            val y0 = yList
            page.fill(0, y0, spec.w, spec.h, th.page)
            site?.let { lines ->
                val s = minOf((sq * 0.28).toInt(), (spec.w - 24) * 5 / (3 * lines.maxOf { it.length })).coerceAtLeast(10)
                var y = y0
                for (l in lines) { page.text(12, y, s, l, white, th.page); y += s * 3 / 2 }
                y += s / 2
                page.text(12, y, s, "Resign", white, th.page)
                page.text(12 + s * 6, y, s, "New game", white, th.page)
            }
        }
        popup?.let { (text, place, _) ->
            region("popup", text + place) {
                val s = (sq * 0.4).toInt().coerceAtLeast(18)
                when (place) {
                    "below" -> page.text(12, yList + (sq * 0.8).toInt(), s, text, white, th.page)
                    "strip" -> page.text(12, top + boardSize + 4, small, text, white, th.page)
                    "board" -> { // over the four empty-ish middle ranks, like a result box
                        page.fill((sq * 1.2).toInt(), top + (sq * 2.6).toInt(), (sq * 6.8).toInt(), top + (sq * 5.2).toInt(), 0xFF2B2B2B.toInt())
                        page.text((sq * 1.4).toInt(), top + (sq * 3.6).toInt(), s, text, white, 0xFF2B2B2B.toInt())
                    }
                    "top" -> page.text(12, (spec.h * 0.12).toInt(), s, text, white, th.page)
                }
            }
        }
    }

    /** One 200 ms step of the capture loop. */
    fun tick() {
        ticks++
        val shown = if (spec.clockMs != null && !clockHidden) clockText(left(true)) + (if (oppClockHidden) "" else clockText(left(false))) + myClockHidden else ""
        Sim.advanceTo(Sim.now + 200 + ticks * 7 % 23)
        drawPage()
        val key = "${page.version}|$shown|${v.overlayKey()}"
        var img: SimImage? = null
        if (key != lastKey) {
            lastKey = key
            frames++
            System.arraycopy(page.px, 0, comp, 0, comp.size)
            v.drawOverlays(comp, spec.w, spec.h)
            SimImage.put(comp, spec.w, spec.h, stride, buf)
            img = SimImage(buf, spec.w, spec.h, stride, poison = spec.w < 800)
            onFrame?.invoke(this)
        }
        v.tick(img)
        val s = v.state()
        if (s != lastState) { trace.add("tick $ticks t=${Sim.now} $s"); lastState = s }
        onTick?.invoke(this)
    }

    var onFrame: ((Game) -> Unit)? = null
    var onTick: ((Game) -> Unit)? = null

    /** Nobody looks at the screen for a while. */
    fun awayFor(ms: Long) = Sim.advanceTo(Sim.now + ms)

    fun pass(ms: Long) { val end = Sim.now + ms; while (Sim.now < end) tick() }

    /** Waits for Moodfish's arrow, at most [max] ms. */
    fun waitMove(max: Long = 12_000): String? {
        val end = Sim.now + max
        while (Sim.now < end) { tick(); shownMove()?.let { return it } }
        return null
    }

    fun shownMove(): String? = v.call(v.service, "getCurrentReview")?.let { v.get(it, "moveUci") as String }

    fun play(m: String) {
        if (running) { if (pos.white == userWhite) myMs = left(true) + spec.incMs else oppMs = left(false) + spec.incMs }
        pos = pos.play(m)
        moves = moves + m
        turnStart = Sim.now
        if (spec.clockMs != null && moves.size >= 1) running = true
    }

    fun setPosition(ms: List<String>) { pos = Chess.replay(ms); moves = ms; turnStart = Sim.now }
    fun newGame() { setPosition(emptyList()); myMs = spec.clockMs ?: 0; oppMs = spec.clockMs ?: 0; running = false; popup = null }

    fun run(): Game {
        Sim.reset(1_766_000_000_000L + spec.seed * 1000)
        dir.deleteRecursively()
        FakeEngine.installed = emptyMap()
        FakeEngine.loadMs = 0L
        FakeEngine.script = spec.engine?.invoke(spec.seed, spec.quick) ?: ThinkingEngine(spec.seed, spec.quick)
        assetDir = spec.assets?.invoke(File(dir.parentFile, "assets-${spec.name}")) ?: assets
        spec.prepare?.invoke(dir.also { it.mkdirs() })
        v = Variant(spec.name, classes, dir, spec.w, spec.h, spec.dpi, flags, assetDir, spec.prefs, spec.aiChip)
        v.ocr.delayMs = spec.ocrDelayMs
        val s = spec.script
        if (s != null) s() else randomGame()
        v.finish()
        return this
    }

    private fun randomGame() {
        pass(1200)
        while (moves.size < spec.plies) {
            if (pos.legalMoves().isEmpty()) break
            if (rnd.nextDouble() < spec.trouble) trouble()
            val legal = pos.legalMoves() // after the trouble: a takeback changes whose turn it is
            if (legal.isEmpty()) break
            if (pos.white == userWhite) {
                if (rnd.nextInt(5) != 0) pass(600) // else act on what is still on screen, like a hasty player
                val shown = waitMove(9000)
                pass(300L + rnd.nextInt(2500))
                if (spec.clockMs != null && left(true) == 0L) break
                val m = if (shown != null && shown in legal && rnd.nextDouble() < spec.followMoodfish) shown else legal[rnd.nextInt(legal.size)]
                if (rnd.nextInt(4) == 0) { dots = legal.filter { it.startsWith(m.take(2)) }.map { Chess.sq(it.substring(2, 4)) }; pass(500); dots = emptyList() }
                play(m)
                // now and then the reply is already on the board at the next look
                if (rnd.nextInt(12) == 0) { val r = pos.legalMoves(); if (r.isNotEmpty()) play(r[rnd.nextInt(r.size)]) }
            } else {
                pass(200L + rnd.nextInt(3500))
                if (spec.clockMs != null && left(false) == 0L) break
                val best = legal.firstOrNull { pos.play(it).let { n -> n.legalMoves().isEmpty() } }
                play(best ?: legal[rnd.nextInt(legal.size)])
            }
        }
        blink = rnd.nextInt(3) != 0
        if (spec.ending == "flag") { running = true; pass(minOf(left(true).coerceAtLeast(1), 60_000) + 1500); running = false; pass(5000) }
        if (spec.ending != "none" && spec.ending != "flag") {
            running = false
            popup = Triple(spec.ending, spec.resultPlace, 1)
            pass(9000)
            popup = null
            pass(2000)
        }
        pass(1500)
        if (spec.ending != "none") { newGame(); pass(4000); waitMove(3000)?.let { if (it in pos.legalMoves()) play(it) }; pass(2500) }
    }

    private fun trouble() {
        when (rnd.nextInt(9)) {
            0 -> { popup = Triple("Settings", "board", 2); pass(600L + rnd.nextInt(1500)); popup = null; pass(600) }
            1 -> { popup = Triple("Chat with Friend", "board", 3); pass(4500); popup = null; pass(1500) }
            2 -> { boardGone = true; pass(500L + rnd.nextInt(3000)); boardGone = false; pass(700) }
            3 -> { val l = pos.legalMoves(); drag = l[rnd.nextInt(l.size)].take(4); pass(1200); drag = null; pass(300) }
            4 -> if (moves.size > 3) { setPosition(moves.dropLast(1 + rnd.nextInt(2))); pass(1500) }
            5 -> { popup = Triple("Friend says hello", "below", 4); pass(2500); popup = null }
            6 -> { popup = Triple("Draw offered", "top", 5); pass(2500); popup = null }
            7 -> { val keep = moves; val p = pos; setPosition(emptyList()); pass(700); pos = p; moves = keep; pass(800) }
            8 -> { clockHidden = true; pass(1500); clockHidden = false }
        }
    }
}
