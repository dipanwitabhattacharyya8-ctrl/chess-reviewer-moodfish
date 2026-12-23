package replay

import android.graphics.Rect
import com.google.mlkit.vision.text.Text
import org.json.JSONArray
import org.json.JSONObject
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.util.zip.Inflater

/** A folder written by ReplayRecorder on a phone: the screens, what ML Kit read in them and what the engine answered. */
class Recording(val dir: File) {
    val session = JSONObject(File(dir, "session.json").readText())
    val w = session.getInt("width")
    val h = session.getInt("height")
    val dpi = session.getInt("dpi")
    val startMs = session.getLong("startMs")
    val events: List<JSONObject> = File(dir, "events.jsonl").readLines().filter { it.endsWith("}") }.map { JSONObject(it) }
    val ocr: Map<Long, Text> = events.filter { it.optString("k", "") == "ocr" }.associate { it.getLong("crc") to text(it) }
    val log: List<String> = events.filter { it.optString("k", "") == "log" }.map { it.getString("m") }

    private fun rect(a: JSONArray?): Rect? = a?.let { Rect(it.getInt(0), it.getInt(1), it.getInt(2), it.getInt(3)) }

    private fun text(o: JSONObject): Text {
        val blocks = o.getJSONArray("blocks")
        return Text(o.getString("text"), (0 until blocks.length()).map { i ->
            val lines = blocks.getJSONArray(i)
            val ls = (0 until lines.length()).map { j ->
                val l = lines.getJSONObject(j); val es = l.getJSONArray("e")
                Text.Line(l.getString("t"), rect(l.optJSONArray("r")), (0 until es.length()).map { k -> es.getJSONObject(k).let { Text.Element(it.getString("t"), rect(it.optJSONArray("r"))) } })
            }
            Text.TextBlock(ls.joinToString("\n") { it.text }, null, ls)
        })
    }

    /** Gives back the recorded answer to each question, in order, and notes any question that was not asked on the phone. */
    inner class Answers : EngineScript {
        private inner class Ask(val position: String, val go: String, val replies: MutableList<Pair<Long, String>>)
        private val asks = mutableListOf<Ask>()
        private var next = 0
        val strangers = mutableListOf<String>()

        init {
            var position = ""; var t0 = 0L; var cur: Ask? = null
            for (e in events) {
                if (e.optString("k", "") != "log") continue
                val m = e.getString("m")
                when {
                    m.startsWith(">>> position ") -> position = m.drop(4)
                    m.startsWith(">>> go ") -> { t0 = e.getLong("t"); cur = Ask(position, m.drop(4), mutableListOf()).also { asks.add(it) } }
                    m.startsWith("<<< ") && cur != null -> {
                        cur.replies.add(e.getLong("t") - t0 to m.drop(4))
                        if (m.startsWith("<<< bestmove")) cur = null
                    }
                }
            }
        }

        override fun onGo(position: String, go: String): List<Pair<Long, String>> {
            val i = (next until asks.size).firstOrNull { asks[it].position == position && asks[it].go == go }
            if (i == null) {
                strangers.add("$position / $go (phone asked: ${asks.getOrNull(next)?.let { it.position + " / " + it.go }})")
                return listOf(1000L to "bestmove 0000")
            }
            next = i + 1
            val r = asks[i].replies
            return if (r.isEmpty() || !r.last().second.startsWith("bestmove")) r + (600_000L to "bestmove 0000") else r
        }
    }

    /** Plays the folder through one version of the app. */
    fun play(classes: File, files: File, flags: List<String>, assets: File): Played {
        Sim.reset(startMs)
        files.deleteRecursively()
        files.mkdirs()
        if (session.has("savedGame")) File(files, "active_game.json").writeText(session.getString("savedGame"))
        val answers = Answers()
        FakeEngine.script = answers
        val prefs = mapOf("moodfish_elo" to session.getInt("elo"), "moodfish_full_power" to session.optBoolean("fullPower", false), "moodfish_mode" to session.getString("mode"))
        val v = Variant("recording", classes, files, w, h, dpi, flags, assets, prefs)
        v.ocr.recorded = ocr
        val trace = mutableListOf<String>()
        var last = ""
        var ticks = 0
        val stride = w * 4
        val buf = SimImage.alloc(w, h, stride)
        val frames = DataInputStream(File(dir, "frames.bin").inputStream().buffered(1 shl 20))
        val master = ByteArray(stride * h)
        var have = -1

        fun load(index: Int): Boolean {
            while (have < index) {
                try {
                    check(frames.readInt() == 0x4D464652) { "frames.bin is damaged" }
                    val i = frames.readInt(); val rows = IntArray(frames.readInt()); val len = frames.readInt()
                    for (r in rows.indices) rows[r] = frames.readUnsignedShort()
                    val z = ByteArray(len).also { frames.readFully(it) }
                    val inf = Inflater().apply { setInput(z) }
                    for (r in rows) { var n = 0; while (n < stride) n += inf.inflate(master, r * stride + n, stride - n) }
                    inf.end()
                    have = i
                } catch (_: EOFException) { return false }
            }
            buf.clear(); buf.put(master); buf.clear()
            return true
        }

        val offset = Sim.now - startMs
        for (e in events) {
            when (e.optString("k", "")) {
                "config" -> {
                    Sim.advanceTo(e.getLong("t") + offset)
                    android.content.Context.phone.prefs.putAll(mapOf("moodfish_elo" to e.getInt("elo"), "moodfish_full_power" to e.optBoolean("fullPower", false), "moodfish_mode" to e.getString("mode")))
                    v.call(v.service, "onPendingConfigChanged")
                }
                "log" -> if (e.getString("m") == "USER_RETRY_NEEDS_NEW_GAME") { Sim.advanceTo(e.getLong("t") + offset); v.call(v.service, "retryNeedsNewGame"); Sim.drain() }
                "tick" -> {
                    if (!load(e.getInt("f"))) break
                    Sim.advanceTo(e.getLong("t") + offset)
                    force(v, e)
                    ticks++
                    v.tick(SimImage(buf, w, h, stride, poison = false))
                    val s = v.state()
                    if (s != last) { trace.add("tick $ticks frame ${e.getInt("f")} $s"); last = s }
                }
            }
        }
        Sim.advanceTo(Sim.now + 3000)
        v.finish()
        frames.close()
        return Played(v, trace, ticks, answers.strangers)
    }

    /** The app's own bubble, arrow and message box sat where the phone had them, not where the stand-in would put them. */
    private fun force(v: Variant, e: JSONObject) {
        v.set(v.service, "isAssistanceActive", e.optBoolean("assist", true))
        place(v.bubble, rect(e.optJSONArray("bubble")), maxOf(4, (2 * dpi / 160f).toInt()))
        val pill = v.get(v.service, "statusPillView") as android.view.View
        val banner = v.get(v.service, "resultBannerView") as android.view.View
        place(pill, rect(e.optJSONArray("pill")), maxOf(6, (4 * dpi / 160f).toInt()))
        place(banner, null, 0)
        val a = e.optJSONArray("arrow")
        val now = v.call(v.service, "getArrowMask")
        val hl = v.highlight
        if (a == null) {
            if (now != null) v.set(hl, "screenArrowMask", null)
        } else {
            val f = (0 until 7).map { a.getDouble(it).toFloat() } + 4f
            val c = hl.javaClass.classLoader.loadClass("com.chess.overlay.OverlayArrowMask").constructors.first { it.parameterCount == 8 }
            val m = c.newInstance(*f.toTypedArray())
            if (now.toString() != m.toString()) { v.set(hl, "screenArrowMask", m); v.set(hl, "hasHighlight", true) }
        }
    }

    private fun place(view: android.view.View, r: Rect?, pad: Int) {
        val f = android.view.View::class.java.getDeclaredField("visibility").apply { isAccessible = true }
        if (r == null) { f.setInt(view, 8); return }
        f.setInt(view, 0)
        view.screenX = r.left + pad; view.screenY = r.top + pad
        view.laidOutW = r.width() - 2 * pad; view.laidOutH = r.height() - 2 * pad
    }

    class Played(val v: Variant, val trace: List<String>, val ticks: Int, val strangers: List<String>) {
        val engine = FakeEngine.trace.toList()
        val uci = v.uciLog()
        val games = v.gameLog()
        val ocrMisses = v.ocr.unknown.toList()
        val fullReads = v.ocr.fullCalls
        val reads = v.ocr.calls
        val pixels = v.ocr.pixels
        val failures = Sim.failures.map { it.toString() }
    }

    companion object {
        private val KEY = listOf("MOVE_", ">>> position", ">>> go", "GAME_LOG_ADDED", "NEW_GAME", "NEEDS_NEW_GAME", "UNDO", "SHOW_MOVE", "RESUMED", "STASHED", "STARTPOS", "CLOCK_ZERO", "TERMINAL")
        private fun keys(l: List<String>) = l.filter { m -> KEY.any { m.startsWith(it) } }

        /** True when every version agrees with 1.3.0 on this recording. */
        fun check(dir: File, base: File, new: File, work: File, assets: File, sets: List<Pair<String, List<String>>>): Boolean {
            val r = Recording(dir)
            println("${dir.name}: ${r.w}x${r.h}, ${r.events.count { it.optString("k", "") == "tick" }} frames, ${r.ocr.size} text reads, ${r.log.count { it.startsWith(">>> go ") }} go lines")
            var ok = true
            fun first(a: List<String>, b: List<String>): Int = a.zip(b).indexOfFirst { it.first != it.second }.let { if (it < 0) minOf(a.size, b.size) else it }
            fun same(what: String, a: List<String>, b: List<String>, must: Boolean) {
                if (a == b) { println("  same: $what (${a.size})"); return }
                val i = first(a, b)
                println("  ${if (must) "DIFFERENT" else "NOTE, differs"}: $what at $i of ${a.size}/${b.size}\n    1: ${a.getOrNull(i)?.take(700)}\n    2: ${b.getOrNull(i)?.take(700)}")
                if (must) ok = false
            }
            val old = r.play(base, File(work, "rec-old"), emptyList(), assets)
            println("1.3.0 on this computer against the phone:")
            same("moves, go lines and results", keys(r.log), keys(old.uci), must = false)
            println("  text reads not in the recording: ${old.ocrMisses.size}, engine questions not in the recording: ${old.strangers.size}")
            old.strangers.take(2).forEach { println("    $it") }
            for ((name, flags) in sets) {
                val p = r.play(new, File(work, "rec-$name"), flags, assets)
                println("new code, switches $name, against 1.3.0:")
                same("position, clocks and overlay per tick", old.trace, p.trace, true)
                same("commands to the engine", old.engine, p.engine, true)
                same("game results", listOf(old.games), listOf(p.games), true)
                same("errors", old.failures, p.failures, true)
                if (p.ocrMisses.size > old.ocrMisses.size) { println("  DIFFERENT: ${p.ocrMisses.size} text reads of pictures 1.3.0 never read: ${p.ocrMisses.take(3)}"); ok = false }
                println("  whole-screen reads ${old.fullReads} -> ${p.fullReads}, all reads ${old.reads} -> ${p.reads}, megapixels read ${old.pixels / 1_000_000} -> ${p.pixels / 1_000_000}")
            }
            // Record the replay itself and compare board by board with the phone: the numbers behind every square, and the clock pictures.
            val echo = r.play(new, File(work, "rec-echo"), listOf("replay_record"), assets)
            val again = Recording(File(echo.v.filesDir, "replay").listFiles()!!.first())
            fun boards(x: Recording) = x.events.filter { it.optString("k", "") == "board" }.map { "${it.optLong("crc", -1)} ${it.optString("sig", "-")}" }
            println("every board on this computer against the phone:")
            same("boards, bit for bit", boards(r), boards(again).take(boards(r).size), true)
            return ok
        }
    }
}
