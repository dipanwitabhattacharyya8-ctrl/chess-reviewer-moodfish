package replay

import android.graphics.Bitmap
import android.graphics.Rect
import com.google.mlkit.vision.text.Text
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Text the drawn screens show. Its id is written into two pixels, so the fake reader's answer depends only on pixels. */
object Texts {
    const val MARK_A = 0xFF4D4F31.toInt()
    const val MARK_B = 0xFF31464D.toInt()
    class Item(val text: String, val w: Int, val h: Int)
    private val items = mutableListOf<Item>()
    private val ids = HashMap<String, Int>()
    @Synchronized fun id(text: String, w: Int, h: Int): Int = ids.getOrPut("$text|$w|$h") { items.add(Item(text, w, h)); items.size - 1 }
    @Synchronized fun get(id: Int): Item? = items.getOrNull(id)
}

/** Stand-in for ML Kit: finds the marked text in a picture. Counts what it was asked to read. */
/** A picture kept as its checksum, plus the sum of the colors in every 16x16 block. */
class Picture(b: Bitmap, val crc: Long) {
    /** When it was read, on the virtual clock. */
    val at = Sim.now
    val size = "${b.width}x${b.height}"
    private val blocks = IntArray((b.width / 16 + 1) * (b.height / 16 + 1))
    init {
        val px = b.raw()
        for (y in 0 until b.height) for (x in 0 until b.width) {
            val v = px[y * b.width + x]
            blocks[(y / 16) * (b.width / 16 + 1) + x / 16] += (v shr 16 and 255) + (v shr 8 and 255) + (v and 255)
        }
    }

    fun same(o: Picture) = crc == o.crc && size == o.size
    /** The same but for rounding: no block is off by more than one shade a pixel. */
    fun nearly(o: Picture) = size == o.size && blocks.indices.all { kotlin.math.abs(blocks[it] - o.blocks[it]) <= 16 * 16 * 3 }
    override fun toString() = "$size crc=$crc"
}

class FakeOcr : com.google.mlkit.vision.text.TextRecognizer {
    var delayMs = 0L
    var calls = 0
    var fullCalls = 0
    var pixels = 0L
    /** For recorded games: answers by the CRC of the picture. */
    var recorded: Map<Long, Text>? = null
    val unknown = mutableListOf<String>()
    /** So many of the next reads of a whole screen fail. */
    var failures = 0
    /** Every picture sent to be read. */
    val seen = mutableListOf<Picture>()

    override fun process(i: com.google.mlkit.vision.common.InputImage): com.google.android.gms.tasks.Task<Text> {
        val b = i.bitmap
        calls++
        pixels += b.width.toLong() * b.height
        if (b.height > b.width) fullCalls++
        val crc = bitmapCrc(b)
        seen.add(Picture(b, crc))
        if (failures > 0 && b.height > b.width) { failures--; return com.google.android.gms.tasks.Task(null, RuntimeException("test"), delayMs) }
        val rec = recorded
        if (rec != null) {
            val t = rec[crc]
            if (t == null) unknown.add("${b.width}x${b.height} crc=$crc")
            return com.google.android.gms.tasks.Task(t ?: Text("", emptyList()), null, delayMs)
        }
        return com.google.android.gms.tasks.Task(read(b), null, delayMs)
    }

    override fun close() {}

    companion object {
        fun bitmapCrc(b: Bitmap): Long {
            val buf = ByteBuffer.allocate(b.width * b.height * 4)
            b.copyPixelsToBuffer(buf)
            return java.util.zip.CRC32().apply { update(buf.array()) }.value
        }

        fun read(b: Bitmap): Text {
            val px = b.raw()
            val w = b.width
            val blocks = mutableListOf<Text.TextBlock>()
            val all = StringBuilder()
            var i = 0
            while (i < px.size - 2) {
                if (px[i] == Texts.MARK_A && px[i + 1] == Texts.MARK_B) {
                    val item = Texts.get(px[i + 2] and 0xFFFFFF)
                    val x = i % w
                    val y = i / w
                    if (item != null && x + item.w <= w && y + item.h <= b.height) {
                        val r = Rect(x, y, x + item.w, y + item.h)
                        val line = Text.Line(item.text, r, listOf(Text.Element(item.text, r)))
                        blocks.add(Text.TextBlock(item.text, r, listOf(line)))
                        if (all.isNotEmpty()) all.append('\n')
                        all.append(item.text)
                    }
                    i += 2
                }
                i++
            }
            return Text(all.toString(), blocks)
        }
    }
}

class Theme(val light: Int, val dark: Int, val hlLight: Int, val hlDark: Int, val whitePiece: Int, val blackPiece: Int, val page: Int) {
    companion object {
        private fun c(r: Int, g: Int, b: Int) = 0xFF000000.toInt() or (r shl 16) or (g shl 8) or b
        val ALL = listOf(
            Theme(c(238, 238, 210), c(118, 150, 86), c(245, 246, 130), c(185, 202, 67), c(250, 250, 250), c(84, 82, 80), c(48, 46, 43)),
            Theme(c(240, 217, 181), c(181, 136, 99), c(205, 210, 106), c(170, 162, 58), c(255, 255, 255), c(10, 10, 10), c(22, 21, 18)),
            Theme(c(222, 227, 230), c(140, 162, 173), c(195, 216, 135), c(146, 177, 102), c(255, 255, 255), c(30, 30, 30), c(237, 235, 233))
        )
    }
}

/** A page with a chess board, drawn pixel by pixel. */
class Screen(val w: Int, val h: Int, var boardTop: Int, val theme: Theme, val left: Int = 0, val board: Int = w) {
    val px = IntArray(w * h)
    val sq = board / 8f
    var version = 0

    fun fill(x0: Int, y0: Int, x1: Int, y1: Int, c: Int) {
        val a = x0.coerceIn(0, w); val b = x1.coerceIn(0, w)
        for (y in y0.coerceIn(0, h) until y1.coerceIn(0, h)) java.util.Arrays.fill(px, y * w + a, y * w + b, c)
        version++
    }

    fun text(x: Int, y: Int, size: Int, s: String, fg: Int, bg: Int): Rect {
        val cw = size * 3 / 5
        val tw = maxOf(4, cw * s.length)
        fill(x, y, x + tw, y + size, bg)
        val dot = maxOf(1, size / 9)
        for ((i, ch) in s.withIndex()) {
            if (ch == ' ') continue
            var bits = java.util.Random(ch.code * 7919L).nextLong() or 0x21L
            for (r in 0 until 7) for (c in 0 until 4) {
                if (bits and 1L != 0L) fill(x + i * cw + c * dot, y + dot + r * dot, x + i * cw + (c + 1) * dot, y + dot + (r + 1) * dot, fg)
                bits = bits ushr 1
            }
        }
        val id = Texts.id(s, tw, size)
        val at = y * w + x
        if (x >= 0 && x + 2 < w && y in 0 until h) { px[at] = Texts.MARK_A; px[at + 1] = Texts.MARK_B; px[at + 2] = 0xFF000000.toInt() or id }
        return Rect(x, y, x + tw, y + size)
    }

    private fun inside(p: Char, u: Float, v: Float): Boolean {
        val dx = u - 0.5f
        fun disc(cx: Float, cy: Float, r: Float) = (u - cx) * (u - cx) + (v - cy) * (v - cy) < r * r
        val base = v in 0.66f..0.80f && kotlin.math.abs(dx) < 0.27f
        return base || when (p.lowercaseChar()) {
            'p' -> disc(0.5f, 0.38f, 0.17f) || (v in 0.38f..0.7f && kotlin.math.abs(dx) < 0.13f)
            'r' -> v in 0.24f..0.7f && kotlin.math.abs(dx) < (if (v < 0.36f) 0.25f else 0.18f)
            'n' -> v in 0.22f..0.7f && dx in (-0.30f + (v - 0.22f) * 0.25f)..0.22f
            'b' -> v in 0.18f..0.7f && kotlin.math.abs(dx) < 0.10f + (v - 0.18f) * 0.35f
            'q' -> v in 0.20f..0.7f && kotlin.math.abs(dx) < 0.33f - (v - 0.20f) * 0.25f && !(v < 0.27f && ((u * 12).toInt() % 2 == 0))
            'k' -> (v in 0.14f..0.7f && kotlin.math.abs(dx) < 0.07f) || (v in 0.22f..0.30f && kotlin.math.abs(dx) < 0.17f) || (v in 0.40f..0.7f && kotlin.math.abs(dx) < 0.25f)
            else -> false
        }
    }

    /** One square: background, then piece, then an optional legal-move dot. */
    fun square(col: Int, row: Int, bg: Int, piece: Char, dot: Boolean) {
        val x0 = (left + col * sq).toInt(); val x1 = (left + (col + 1) * sq).toInt()
        val y0 = (boardTop + row * sq).toInt(); val y1 = (boardTop + (row + 1) * sq).toInt()
        fill(x0, y0, x1, y1, bg)
        if (piece != '.') pieceAt(x0, y0, piece)
        if (dot) {
            val r = 0.16f * sq; val cx = (x0 + x1) / 2f; val cy = (y0 + y1) / 2f
            for (y in maxOf(0, y0) until minOf(h, y1)) for (x in x0 until x1) if ((x - cx) * (x - cx) + (y - cy) * (y - cy) < r * r) px[y * w + x] = blend(px[y * w + x], 0xFF000000.toInt(), 0.14f)
        }
        version++
    }

    fun pieceAt(x0: Int, y0: Int, piece: Char) {
        val c = if (piece.isUpperCase()) theme.whitePiece else theme.blackPiece
        val edge = if (piece.isUpperCase()) blend(c, 0xFF000000.toInt(), 0.55f) else blend(c, 0xFFFFFFFF.toInt(), 0.45f)
        val n = sq.toInt()
        for (y in 0 until n) for (x in 0 until n) {
            val u = (x + 0.5f) / n; val v = (y + 0.5f) / n
            if (!inside(piece, u, v)) continue
            val px1 = x0 + x; val py = y0 + y
            if (px1 !in 0 until w || py !in 0 until h) continue
            val e = 1.6f / 60f
            val rim = !inside(piece, u - e, v) || !inside(piece, u + e, v) || !inside(piece, u, v - e) || !inside(piece, u, v + e)
            px[py * w + px1] = if (rim || v in 0.62f..0.66f) edge else c
        }
        version++
    }

    fun blend(a: Int, b: Int, t: Float): Int {
        fun m(s: Int) = (((a shr s) and 255) * (1 - t) + ((b shr s) and 255) * t).toInt()
        return 0xFF000000.toInt() or (m(16) shl 16) or (m(8) shl 8) or m(0)
    }
}

/** One captured picture: a direct buffer with the row padding of a real capture. After close() its memory is overwritten. */
class SimImage(private val buf: ByteBuffer, private val w: Int, private val h: Int, private val stride: Int, private val poison: Boolean) : android.media.Image() {
    private var open = true
    private val plane = object : Plane() {
        override fun getRowStride() = stride
        override fun getPixelStride() = 4
        override fun getBuffer(): ByteBuffer { check(open) { "image is closed" }; return buf }
    }
    override fun getPlanes(): Array<Plane> { check(open) { "image is closed" }; return arrayOf(plane) }
    override fun getWidth() = w
    override fun getHeight() = h
    override fun getTimestamp() = Sim.now * 1_000_000
    override fun close() {
        if (open && poison) {
            val ib = buf.duplicate().order(ByteOrder.LITTLE_ENDIAN).apply { clear() }.asIntBuffer()
            for (i in 0 until ib.capacity()) ib.put(i, 0x7A5A3A1A)
        }
        open = false
    }

    companion object {
        /** Bytes up to the last pixel only: a real buffer has no padding after its last row. */
        fun alloc(w: Int, h: Int, stride: Int): ByteBuffer = ByteBuffer.allocateDirect(stride * h)
        fun put(px: IntArray, w: Int, h: Int, stride: Int, buf: ByteBuffer) {
            val ib = buf.duplicate().order(ByteOrder.LITTLE_ENDIAN).apply { clear() }.asIntBuffer()
            val row = IntArray(w)
            for (y in 0 until h) {
                for (x in 0 until w) row[x] = Bitmap.swap(px[y * w + x] or 0xFF000000.toInt())
                ib.position(y * stride / 4)
                ib.put(row, 0, w)
            }
        }
    }
}
