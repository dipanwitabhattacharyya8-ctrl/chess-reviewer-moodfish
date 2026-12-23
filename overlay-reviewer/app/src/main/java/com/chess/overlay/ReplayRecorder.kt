package com.chess.overlay

import android.content.Context
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.Rect
import android.media.Image
import android.util.Log
import com.google.mlkit.vision.text.Text
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.Semaphore
import java.util.zip.CRC32
import java.util.zip.Deflater

/**
 * Debug-only recorder for the replay check (SILICON-MAP.md M6).
 *
 * Off unless the build is debuggable AND `files/replay_record` exists when the overlay starts. When off, every hook
 * is one read of [active]. When on, it writes `files/replay/<time>/`:
 *  - `session.json`: screen size, level, saved game at start, switches
 *  - `frames.bin`:   every processed frame, lossless, as the rows that differ from the frame before
 *  - `events.jsonl`: per tick the inputs (bubble, arrow, pill) and the outputs (board, signature), every ML Kit read
 *                    keyed by the CRC of its input picture, and every UCI log line (positions, go lines, results)
 *
 * `verification/replay` plays such a folder back on a computer through 1.3.0's code and the new code.
 * Recordings hold pictures of the whole screen: keep them off git.
 */
object ReplayRecorder {
    const val FLAG_FILE = "replay_record"
    const val FRAME_MAGIC = 0x4D464652 // "MFFR"
    private const val TAG = "ReplayRecorder"
    private const val DEFAULT_MAX_MB = 3000L
    private const val MAX_QUEUED_BYTES = 96 * 1024 * 1024

    @Volatile
    var active: Boolean = false
        private set

    private class Item(val frame: ByteArray?, val frameIndex: Int, val rows: IntArray?, val event: String?, val cost: Int)

    private val lock = Any()
    private var queue = LinkedBlockingQueue<Item>()
    private var room = Semaphore(MAX_QUEUED_BYTES)
    private var writer: Thread? = null
    private var prevFrame: ByteArray? = null
    private var rowBytes = 0
    private var height = 0
    private var frameIndex = -1
    private var maxBytes = 0L

    fun isRequested(context: Context): Boolean =
        (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0 &&
            File(context.filesDir, FLAG_FILE).exists()

    /** Call before the saved game is loaded, so the replay starts from the same state. */
    fun startIfRequested(context: Context, width: Int, heightPx: Int, dpi: Int, config: EngineConfig) {
        if (!isRequested(context)) return
        synchronized(lock) {
            if (active) return
            try {
                maxBytes = (File(context.filesDir, FLAG_FILE).readText().trim().toLongOrNull() ?: DEFAULT_MAX_MB) * 1024L * 1024L
                val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
                val dir = File(File(context.filesDir, "replay"), stamp).apply { mkdirs() }
                val saved = File(context.filesDir, "active_game.json")
                val session = JSONObject().apply {
                    put("format", 1)
                    put("startMs", System.currentTimeMillis())
                    put("width", width)
                    put("height", heightPx)
                    put("dpi", dpi)
                    put("elo", config.elo)
                    put("fullPower", config.fullPower)
                    put("mode", config.mode.uciValue)
                    if (saved.exists()) put("savedGame", saved.readText())
                }
                File(dir, "session.json").writeText(session.toString())
                rowBytes = width * 4
                height = heightPx
                prevFrame = null
                frameIndex = -1
                queue = LinkedBlockingQueue()
                room = Semaphore(MAX_QUEUED_BYTES)
                writer = Thread({ writeLoop(dir, queue, room) }, "ReplayRecorder").apply {
                    isDaemon = true
                    start()
                }
                active = true
                UciLogger.log("REPLAY_RECORD_START dir=replay/$stamp maxMb=${maxBytes / 1048576L}")
            } catch (e: Exception) {
                Log.e(TAG, "Could not start recording", e)
            }
        }
    }

    fun stop(reason: String = "overlay stopped") {
        if (!active) return
        UciLogger.log("REPLAY_RECORD_STOP reason=$reason frames=${frameIndex + 1}")
        val w = synchronized(lock) {
            active = false
            prevFrame = null
            queue.put(Item(null, 0, null, null, 0)) // end marker
            writer.also { writer = null }
        }
        if (w !== Thread.currentThread()) w?.join(3_000)
    }

    /** One captured frame, before any conversion. Only rows that changed since the last frame are kept. */
    fun onImage(image: Image) {
        val plane = image.planes.firstOrNull() ?: return
        if (plane.pixelStride != 4) return
        val src = plane.buffer.duplicate()
        val stride = plane.rowStride
        val first: Boolean
        val prev: ByteArray
        synchronized(lock) {
            if (!active) return
            first = prevFrame == null
            prev = prevFrame ?: ByteArray(rowBytes * height).also { prevFrame = it }
            frameIndex++
        }
        val row = ByteArray(rowBytes)
        val changed = IntArray(height)
        var n = 0
        var out = ByteArray(if (first) rowBytes * height else rowBytes * 64)
        for (y in 0 until height) {
            src.position(y * stride)
            src.get(row, 0, rowBytes)
            val off = y * rowBytes
            if (!first && rangeEquals(row, prev, off)) continue
            System.arraycopy(row, 0, prev, off, rowBytes)
            if ((n + 1) * rowBytes > out.size) out = out.copyOf(minOf(rowBytes * height, out.size * 2))
            System.arraycopy(row, 0, out, n * rowBytes, rowBytes)
            changed[n++] = y
        }
        enqueue(Item(out.copyOf(n * rowBytes), frameIndex, changed.copyOf(n), null, n * rowBytes))
    }

    private fun rangeEquals(row: ByteArray, all: ByteArray, off: Int): Boolean =
        ByteBuffer.wrap(row).equals(ByteBuffer.wrap(all, off, row.size))

    /** What the tick saw besides the picture. Call right after [onImage]. */
    fun onTick(bubble: Rect?, arrow: OverlayArrowMask?, pill: Rect?, assistanceOn: Boolean) {
        event("tick") {
            put("f", frameIndex)
            put("assist", assistanceOn)
            if (bubble != null) put("bubble", rect(bubble))
            if (pill != null) put("pill", rect(pill))
            if (arrow != null) {
                put(
                    "arrow",
                    JSONArray().put(arrow.x0.toDouble()).put(arrow.y0.toDouble()).put(arrow.x1.toDouble()).put(arrow.y1.toDouble())
                        .put(arrow.shaftHalfW.toDouble()).put(arrow.headLength.toDouble()).put(arrow.headHalfW.toDouble())
                )
            }
        }
    }

    fun onDetected(detected: DetectedBoard?, signature: String) {
        event("board") {
            if (detected != null) {
                put("bounds", rect(detected.bounds))
                put("sig", signature)
                put("crc", boardCrc(detected))
            }
        }
    }

    /** CRC over every number in a [DetectedBoard], so "same board" means bit for bit. */
    fun boardCrc(d: DetectedBoard): Long {
        val crc = CRC32()
        val b = ByteBuffer.allocate(4)
        fun add(v: Int) {
            b.putInt(0, v)
            crc.update(b.array(), 0, 4)
        }
        add(d.bounds.left); add(d.bounds.top); add(d.bounds.right); add(d.bounds.bottom)
        add(d.medianEvenBg); add(d.medianOddBg)
        for (r in 0..7) for (c in 0..7) {
            add(d.squareColors[r][c].ordinal)
            add(d.squareBgs[r][c])
            add(d.meanFgLuma[r][c].toRawBits())
            val p = d.patches[r][c]
            if (p == null) {
                add(-1)
            } else {
                for (v in p.diffVec) add(v.toRawBits())
                for (v in p.gradVec) add(v.toRawBits())
                add(p.fgFraction.toRawBits())
                add(p.meanFgLuma.toRawBits())
            }
        }
        return crc.value
    }

    /** CRC of a picture's R,G,B,A bytes: the key of an ML Kit read. */
    fun bitmapCrc(bitmap: Bitmap): Long {
        val buf = ByteBuffer.allocate(bitmap.width * bitmap.height * 4)
        bitmap.copyPixelsToBuffer(buf)
        return CRC32().apply { update(buf.array()) }.value
    }

    fun onOcr(crc: Long, width: Int, height: Int, result: Text) {
        event("ocr") {
            put("crc", crc)
            put("w", width)
            put("h", height)
            val blocks = JSONArray()
            for (block in result.textBlocks) {
                val lines = JSONArray()
                for (line in block.lines) {
                    val els = JSONArray()
                    for (e in line.elements) els.put(textBox(e.text, e.boundingBox))
                    lines.put(textBox(line.text, line.boundingBox).put("e", els))
                }
                blocks.put(lines)
            }
            put("blocks", blocks)
            put("text", result.text)
        }
    }

    fun onPendingConfig(config: EngineConfig) {
        event("config") {
            put("elo", config.elo)
            put("fullPower", config.fullPower)
            put("mode", config.mode.uciValue)
        }
    }

    fun onLog(msg: String) {
        event("log") { put("m", msg) }
    }

    private fun textBox(text: String, box: Rect?): JSONObject = JSONObject().apply {
        put("t", text)
        if (box != null) put("r", rect(box))
    }

    private fun rect(r: Rect): JSONArray = JSONArray().put(r.left).put(r.top).put(r.right).put(r.bottom)

    private inline fun event(kind: String, fill: JSONObject.() -> Unit) {
        if (!active) return
        try {
            val o = JSONObject()
            o.put("t", System.currentTimeMillis())
            o.put("k", kind)
            o.fill()
            val s = o.toString()
            enqueue(Item(null, 0, null, s, s.length * 2))
        } catch (e: Exception) {
            Log.w(TAG, "Lost one $kind event", e)
        }
    }

    /** Waits rather than drops when storage falls behind: a gap would make the recording useless. */
    private fun enqueue(item: Item) {
        val sem = room
        val q = queue
        sem.acquireUninterruptibly(item.cost.coerceAtMost(MAX_QUEUED_BYTES))
        q.put(item)
    }

    private fun writeLoop(dir: File, q: LinkedBlockingQueue<Item>, sem: Semaphore) {
        val framesFile = File(dir, "frames.bin")
        val frames = DataOutputStream(BufferedOutputStream(FileOutputStream(framesFile), 1 shl 20))
        val events = File(dir, "events.jsonl").bufferedWriter()
        val deflater = Deflater(1)
        var zipped = ByteArray(1 shl 20)
        var written = 0L
        try {
            while (true) {
                val item = q.take()
                if (item.event == null && item.frame == null) break
                if (item.frame != null) {
                    val rows = item.rows!!
                    deflater.reset()
                    deflater.setInput(item.frame)
                    deflater.finish()
                    var len = 0
                    while (!deflater.finished()) {
                        if (len == zipped.size) zipped = zipped.copyOf(zipped.size * 2)
                        len += deflater.deflate(zipped, len, zipped.size - len)
                    }
                    frames.writeInt(FRAME_MAGIC)
                    frames.writeInt(item.frameIndex)
                    frames.writeInt(rows.size)
                    frames.writeInt(len)
                    for (y in rows) frames.writeShort(y)
                    frames.write(zipped, 0, len)
                    written += 16 + rows.size * 2 + len
                } else {
                    events.write(item.event!!)
                    events.write("\n")
                    written += item.event.length
                }
                sem.release(item.cost.coerceAtMost(MAX_QUEUED_BYTES))
                if (q.isEmpty()) {
                    frames.flush()
                    events.flush()
                }
                if (written > maxBytes && active) {
                    active = false
                    Log.w(TAG, "Recording stopped at its size limit")
                    break
                }
            }
        } catch (e: Exception) {
            active = false
            Log.e(TAG, "Recording stopped", e)
        } finally {
            sem.release(MAX_QUEUED_BYTES) // never leave the capture loop waiting
            try { frames.close() } catch (_: Exception) {}
            try { events.close() } catch (_: Exception) {}
            deflater.end()
        }
    }
}
