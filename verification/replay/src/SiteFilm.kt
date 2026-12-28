package replay

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

// the harness's stand-in for org.json knows only a few calls
internal fun JSONObject.num(k: String) = (get(k) as Number).toDouble()
internal fun JSONObject.obj(k: String) = get(k) as? JSONObject
internal fun JSONObject.arr(k: String) = get(k) as? JSONArray
internal fun JSONObject.str(k: String) = get(k)?.toString() ?: ""

/**
 * Pictures of the owner's own site, Moodfish Online, taken in real time while a game was played on a copy of its page in a
 * phone-sized Chrome (a stand-in server behind it; made by fable-d/site/drive.py, see OW-PICTURES.md beside the findings). Each
 * picture has the time it was taken, the text that stood on it line by line with each line's box, and what the page's game was.
 * Shown to the app instead of the drawn page, at the times they were taken.
 *
 * Real here: every pixel of the page. A stand-in, as everywhere in this harness: the text reader (it gets the page's own text, so
 * it never misreads) and the phone's bars above and below the page (plain colours).
 */
class SiteFilm(val dir: File) {
    class Frame(val t: Long, val png: String, val dom: JSONObject, val game: JSONObject?) {
        private val onServer: List<String>? = game?.arr("moves")?.let { a -> (0 until a.length()).map { a.get(it).toString() } }
        /** The moves the page shows: it learns of the other side's move with its next question, up to 0.7 s after the server. */
        val moves: List<String>? = onServer?.let { a ->
            val pieces = dom.obj("pieces") ?: return@let a
            (a.size downTo maxOf(0, a.size - 2)).map { a.take(it) }.firstOrNull { same(Chess.replay(it), pieces) } ?: a
        }
        private fun same(p: Chess, pieces: JSONObject): Boolean {
            for (i in 0 until 64) {
                val c = p.b[i]
                val have = if (c == '.') null else (if (c.isUpperCase()) "w" else "b") + c.uppercaseChar()
                if (pieces.opt(Chess.name(i))?.toString() != have) return false
            }
            return true
        }
        val hasBoard get() = dom.arr("board") != null
        val status get() = game?.str("status") ?: ""
        val hisTurn get() = game != null && status == "playing" && game.str("turn") == game.str("you") && moves == onServer
    }

    private val lines = File(dir, "frames.jsonl").readLines().filter { it.isNotBlank() }
    private val head = JSONObject(lines.first())
    val w = head.getInt("w"); val h = head.getInt("h"); val dpi = head.getInt("dpi")
    private val top = head.getInt("top"); private val dsf = head.num("dsf"); private val dark = head.getString("scheme") == "dark"
    val frames: List<Frame> = lines.drop(1).map { JSONObject(it) }.let { all ->
        val t0 = all.first().getLong("t")
        all.map { Frame(it.getLong("t") - t0, it.getString("png"), it.obj("dom")!!, it.obj("game")) }
    }
    val duration get() = frames.last().t
    private var shown = -1
    private var startedAt = -1L
    /** The picture on the screen now. */
    val current: Frame? get() = frames.getOrNull(shown)

    /** The middle of square [sq] on the screen in the picture shown now, as the page laid it out. */
    fun middle(sq: String): Pair<Float, Float>? {
        val f = current ?: return null
        val b = f.dom.arr("board") ?: return null
        val file = sq[0] - 'a'; val rank = sq[1] - '1'
        val flip = f.dom.str("flip") == "1"
        val col = if (flip) 7 - file else file; val row = if (flip) rank else 7 - rank
        val side = b.getDouble(2) / 8
        return ((b.getDouble(0) + (col + 0.5) * side) * dsf).toFloat() to ((b.getDouble(1) + (row + 0.5) * side) * dsf + top).toFloat()
    }

    fun show(page: Screen) {
        if (startedAt < 0) startedAt = Sim.now
        val t = Sim.now - startedAt
        var i = shown
        while (i + 1 < frames.size && frames[i + 1].t <= t) i++
        if (i == shown || i < 0) return
        shown = i
        paint(page, frames[i])
    }

    private fun mark(page: Screen, x: Int, y: Int, w: Int, h: Int, text: String) {
        if (x < 0 || y < 0 || x + 3 >= page.w || y >= page.h || w < 2 || h < 2) return
        val at = y * page.w + x
        page.px[at] = Texts.MARK_A; page.px[at + 1] = Texts.MARK_B; page.px[at + 2] = 0xFF000000.toInt() or Texts.id(text, w, h)
    }

    private fun paint(page: Screen, f: Frame) {
        val px = page.px
        java.util.Arrays.fill(px, if (dark) 0xFF1F1F1F.toInt() else 0xFFF1F3F4.toInt())
        val img = javax.imageio.ImageIO.read(File(dir, f.png))
        val row = IntArray(img.width)
        for (y in 0 until minOf(img.height, h - top)) {
            img.getRGB(0, y, img.width, 1, row, 0, img.width)
            val at = (y + top) * w
            for (x in 0 until minOf(img.width, w)) px[at + x] = row[x] or 0xFF000000.toInt()
        }
        // the phone's own text above the page: the time in the status bar, the address in Chrome's bar
        mark(page, 60, top / 6, 150, 44, "21:07")
        mark(page, 180, top * 6 / 10, 620, 48, "moodfish-online.example/g/Jq3vT8mW2xYz")
        val b = f.dom.arr("board")
        val ls = f.dom.getJSONArray("lines")
        for (i in 0 until ls.length()) {
            val l = ls.getJSONObject(i)
            val x = l.num("x"); val y = l.num("y")
            // the little letters and numbers inside the board stay unmarked: no pixel of the board is touched
            if (b != null && x >= b.getDouble(0) && x <= b.getDouble(0) + b.getDouble(2) && y >= b.getDouble(1) && y <= b.getDouble(1) + b.getDouble(3)) continue
            mark(page, (x * dsf).toInt(), (y * dsf).toInt() + top, Math.ceil(l.num("w") * dsf).toInt(), Math.ceil(l.num("h") * dsf).toInt(), l.getString("t"))
        }
        page.version++
    }
}
