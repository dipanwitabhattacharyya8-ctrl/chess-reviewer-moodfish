package com.chess.overlay

import android.graphics.Bitmap
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Pictures of the owner's own site, Moodfish Online, as Chrome draws its code at the size of his two phones (a copy of
 * online/static, behind a stand-in server; see OW-PICTURES.md beside the findings for how they are made). Each picture comes with
 * what the page knew when it was taken: where the board is, which piece stands where, which squares are marked.
 *
 * The pictures are not in git (a few hundred megabytes). Without the folder the tests are skipped:
 *   OWN_SITE_FRAMES=/home/amitava/projects/app-swarm/fable-d/frames
 */
private fun JSONObject.num(k: String) = (get(k) as Number).toDouble()
private fun JSONObject.obj(k: String) = get(k) as? JSONObject
private fun JSONObject.arr(k: String) = get(k) as? JSONArray
private fun JSONObject.str(k: String) = get(k)?.toString() ?: ""

class OwnWebsitePicturesTest {
    private val root = File(System.getenv("OWN_SITE_FRAMES") ?: "/home/amitava/projects/app-swarm/fable-d/frames")

    class Shot(val set: String, val label: String, val bitmap: Bitmap, val dom: JSONObject, val game: JSONObject?, val top: Int, val dsf: Double) {
        fun px(a: JSONArray, i: Int, add: Int = 0) = a.getDouble(i) * dsf + add
        val board: JSONArray? get() = dom.arr("board")
        val flipped get() = dom.str("flip") == "1"
        /** Row and column on the screen of a square's name. */
        fun rc(sq: String): Pair<Int, Int> { val f = sq[0] - 'a'; val r = sq[1] - '1'; return if (flipped) r to 7 - f else 7 - r to f }
        fun names(key: String): List<String> = dom.arr(key)?.let { a -> (0 until a.length()).map { a.get(it).toString() } } ?: emptyList()
    }

    private fun sets(): List<File> = root.listFiles { f -> f.isDirectory && f.name.startsWith("stills-") && File(f, "frames.jsonl").isFile }?.sortedBy { it.name } ?: emptyList()

    private fun shots(dir: File): Sequence<Shot> = sequence {
        val lines = File(dir, "frames.jsonl").readLines().filter { it.isNotBlank() }
        val head = JSONObject(lines.first())
        val w = head.getInt("w"); val h = head.getInt("h"); val top = head.getInt("top"); val dark = head.getString("scheme") == "dark"
        for (l in lines.drop(1)) {
            val o = JSONObject(l)
            val img = javax.imageio.ImageIO.read(File(dir, o.getString("png")))
            val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val px = b.raw()
            // the phone's own bars: the status bar and Chrome's bar above the page, a strip below it
            java.util.Arrays.fill(px, if (dark) 0xFF1F1F1F.toInt() else 0xFFF1F3F4.toInt())
            val row = IntArray(img.width)
            for (y in 0 until minOf(img.height, h - top)) {
                img.getRGB(0, y, img.width, 1, row, 0, img.width)
                for (x in 0 until minOf(img.width, w)) px[(y + top) * w + x] = row[x] or 0xFF000000.toInt()
            }
            yield(Shot(dir.name, o.optString("label", "frame ${o.getInt("i")}"), b, o.obj("dom")!!, o.obj("game"), top, head.num("dsf")))
        }
    }

    private fun wanted(s: Shot): String {
        val pieces = s.dom.obj("pieces") ?: return ""
        val grid = Array(8) { CharArray(8) { '.' } }
        for (sq in pieces.keys()) { val (r, c) = s.rc(sq); grid[r][c] = if (pieces.getString(sq)[0] == 'w') 'W' else 'B' }
        return grid.joinToString("") { String(it) }
    }

    private fun seen(d: DetectedBoard) = d.squareColors.joinToString("") { r -> r.joinToString("") { when (it) { SquareColor.EMPTY -> "."; SquareColor.WHITE -> "W"; SquareColor.BLACK -> "B"; else -> "?" } } }

    /** What is wrong with this picture's reading, one line each. */
    private fun faults(s: Shot): List<String> {
        val out = mutableListOf<String>()
        val vision = BoardVisionEngine()
        val d = vision.detectBoard(s.bitmap, null)
        val b = s.board
        val vh = s.dom.num("vh")
        val whole = b != null && b.getDouble(1) >= 0 && b.getDouble(1) + b.getDouble(3) <= vh
        if (b == null || !whole) {
            if (d != null && b == null) out.add("a board was found on a page without one, at ${d.bounds}")
            return out
        }
        if (d == null) return listOf("the board was not found")
        val left = s.px(b, 0); val top = s.px(b, 1, s.top); val size = s.px(b, 2)
        val off = listOf(d.bounds.left - left, d.bounds.top - top, d.bounds.right - (left + size), d.bounds.bottom - (top + size)).maxOf { kotlin.math.abs(it) }
        // the Xiaomi's squares are 140.5 px wide and the app counts in whole pixels: its board is 4 px short at the far edges
        if (off > size / 8 / 20) out.add("the board is at ${d.bounds}, the page has it at (${left.toInt()}, ${top.toInt()}) with a side of ${size.toInt()}: off by ${off.toInt()} px")
        val want = wanted(s); val got = seen(d)
        if (want != got) {
            val diff = (0 until 64).filter { want[it] != got[it] }.joinToString(" ") { i ->
                val r = i / 8; val c = i % 8
                val name = if (s.flipped) "${'a' + (7 - c)}${'1' + r}" else "${'a' + c}${'1' + (7 - r)}"
                "$name:${got[i]}(is ${want[i]})"
            }
            out.add("pieces misread: $diff")
        }
        if (s.label.startsWith("start-")) {
            val white = s.game!!.str("you") == "white"
            val o = vision.detectStartingOrientation(d)
            if (o != white) out.add("the start position is taken as ${if (o == null) "nothing" else if (o) "White below" else "Black below"}")
        }
        // the page colours both squares of the last move; the app tells a reply from a held piece by that
        val last = s.names("last")
        if (last.size == 2 && !s.dom.optBoolean("promo", false)) {
            val white = !s.flipped
            val marked = (s.names("sel") + s.names("check") + last).toSet()
            val plain = listOf("a3", "b3", "a6", "b6", "h3", "g3", "h6", "g6").filter { it !in marked && !s.dom.obj("pieces")!!.has(it) }
            for (sq in last) for (other in plain.take(4)) {
                if (!vision.marksRather(sq, other, d, white)) out.add("the mark on $sq (last move) is not told from plain $other")
                if (vision.marksRather(other, sq, d, white)) out.add("plain $other counts as marked rather than $sq")
            }
        }
        // both clocks have to lie inside the strips the app cuts out above and below the board
        val strip = ClockReader.stripHeight(d.bounds.width())
        for ((key, above) in listOf("topClock" to true, "bottomClock" to false)) {
            val line = (0 until s.dom.getJSONArray("lines").length()).map { s.dom.getJSONArray("lines").getJSONObject(it) }.firstOrNull { it.getString("tag") == key } ?: continue
            val y0 = line.num("y") * s.dsf + s.top; val y1 = y0 + line.num("h") * s.dsf
            val from = (if (above) d.bounds.top - strip else d.bounds.bottom).toDouble()
            val ok = y0 >= from && y1 <= from + strip
            if (!ok) out.add("the ${if (above) "upper" else "lower"} clock '${line.getString("t")}' (${y0.toInt()}..${y1.toInt()}) is not inside its strip of $strip px ${if (above) "above ${d.bounds.top}" else "below ${d.bounds.bottom}"}")
        }
        return out
    }

    /**
     * Reported, not counted: states in which the page itself hides or covers pieces (a piece in the hand, the promotion choice),
     * and one that the site cannot show (a computer opponent with a name of twenty W's: the server gives those their names).
     */
    private fun covered(label: String) = label.startsWith("held-") || label.startsWith("promotion-choice-") || label.startsWith("long-bot-name-")

    @Test fun everyStillPictureIsReadRight() {
        assumeTrue("no pictures in $root", sets().isNotEmpty())
        val bad = mutableListOf<String>()
        var n = 0
        for (dir in sets()) for (s in shots(dir)) {
            n++
            val f = faults(s)
            for (line in f) println("PICTURE ${s.set} ${s.label}: $line")
            if (f.isNotEmpty() && !covered(s.label)) bad.add("${s.set} ${s.label}: ${f.first()}")
        }
        println("PICTURES $n read, ${bad.size} with faults")
        assertEquals("of $n pictures", emptyList<String>(), bad)
    }
}
