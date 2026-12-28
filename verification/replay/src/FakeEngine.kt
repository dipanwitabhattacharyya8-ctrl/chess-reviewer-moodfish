package replay

import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.TimeUnit

/** What the engine answers. The drawn games use [ThinkingEngine]; recorded games answer with the recorded lines. */
interface EngineScript {
    /** Lines to say after `go`, as (delay in ms, line). The last one is the bestmove. */
    fun onGo(position: String, go: String): List<Pair<Long, String>>
}

/** Thinks a time and plays a legal move that depend only on what it was asked, so equal questions get equal answers. */
class ThinkingEngine(private val seed: Long, private val quick: Boolean) : EngineScript {
    override fun onGo(position: String, go: String): List<Pair<Long, String>> {
        val h = java.util.Random(seed * 31 + (position + go).hashCode())
        val moves = position.substringAfter("moves ", "").split(" ").filter { it.isNotEmpty() }
        val legal = Chess.replay(moves).legalMoves()
        val best = if (legal.isEmpty()) "(none)" else legal[h.nextInt(legal.size)]
        val think = if (quick) 150L + h.nextInt(900) else 300L + h.nextInt(6000)
        val out = mutableListOf<Pair<Long, String>>()
        val n = 12 + h.nextInt(20)
        for (i in 0 until n) out.add(think * i / n to "info depth ${i + 1} seldepth ${i + 3} score cp ${h.nextInt(200) - 100} nodes ${i * 91234} nps 800000 pv $best")
        if (best != "(none)" && moves.size > 30 && h.nextInt(400) == 0) out.add(think to "info string resign")
        out.add(think to "bestmove $best")
        return out
    }
}

/** Thinks like [ThinkingEngine] but plays the first of [wishes] that is legal, so that positions come back. For fix tests. */
class ShuttleEngine(seed: Long, quick: Boolean, private vararg val wishes: String) : EngineScript {
    private val inner = ThinkingEngine(seed, quick)
    override fun onGo(position: String, go: String): List<Pair<Long, String>> {
        val out = inner.onGo(position, go)
        val legal = Chess.replay(position.substringAfter("moves ", "").split(" ").filter { it.isNotEmpty() }).legalMoves()
        return out.dropLast(1) + (out.last().first to "bestmove ${wishes.firstOrNull { it in legal } ?: return out}")
    }
}

/** Thinks like [ThinkingEngine] but resigns (with its move) in positions with [plies] moves. For fix tests. */
class ResigningEngine(seed: Long, quick: Boolean, private val plies: Int) : EngineScript {
    private val inner = ThinkingEngine(seed, quick)
    override fun onGo(position: String, go: String): List<Pair<Long, String>> {
        val out = inner.onGo(position, go).toMutableList()
        val n = position.substringAfter("moves ", "").split(" ").count { it.isNotEmpty() }
        if (n == plies) out.add(out.size - 1, out.last().first to "info string resign")
        return out
    }
}

/** Answers [move], which isn't legal there, the first [times] times it is asked about a position with [plies] moves; otherwise it plays. */
class IllegalMoveEngine(seed: Long, quick: Boolean, private val plies: Int, private val move: String, private var times: Int = 1) : EngineScript {
    private val inner = ThinkingEngine(seed, quick)
    override fun onGo(position: String, go: String): List<Pair<Long, String>> {
        val n = position.substringAfter("moves ", "").split(" ").count { it.isNotEmpty() }
        val out = inner.onGo(position, go)
        if (n != plies || times-- <= 0) return out
        return out.dropLast(1) + (out.last().first to "bestmove $move")
    }
}

/** In positions with [plies] moves it answers nothing at all, not even a "stop". */
class DeafEngine(seed: Long, quick: Boolean, private val plies: Int) : EngineScript {
    private val inner = ThinkingEngine(seed, quick)
    override fun onGo(position: String, go: String): List<Pair<Long, String>> {
        val n = position.substringAfter("moves ", "").split(" ").count { it.isNotEmpty() }
        return if (n == plies) listOf(86_400_000L to "info string still thinking") else inner.onGo(position, go)
    }
}

/** Thinks for ever in positions with [plies] moves, but answers a "stop". */
class HangingEngine(seed: Long, quick: Boolean, private val plies: Int, private val deaf: Boolean = false) : EngineScript {
    private val inner = ThinkingEngine(seed, quick)
    override fun onGo(position: String, go: String): List<Pair<Long, String>> {
        val n = position.substringAfter("moves ", "").split(" ").count { it.isNotEmpty() }
        val out = inner.onGo(position, go)
        if (n == plies && deaf) return listOf(1_000_000_000L to "info string still thinking") // really hung: no answer to a stop either
        return if (n == plies) listOf(1_000_000_000L to out.last().second) else out
    }
}

/** Dies on every position with [plies] moves. */
class DyingEngine(seed: Long, quick: Boolean, private val plies: Int, private var times: Int = Int.MAX_VALUE) : EngineScript {
    private val inner = ThinkingEngine(seed, quick)
    override fun onGo(position: String, go: String): List<Pair<Long, String>> {
        val n = position.substringAfter("moves ", "").split(" ").count { it.isNotEmpty() }
        if (n == plies && times-- <= 0) return inner.onGo(position, go)
        if (n == plies) Sim.at(Sim.now + 500, Runnable { SimProcessBuilder.last?.destroy() })
        val out = inner.onGo(position, go)
        return if (n == plies) listOf(1_000_000_000L to out.last().second) else out
    }
}

/** An engine file on the replay's phone: what it names as its commit, how it plays, and what it says besides. */
class Installed(val commit: String, val script: EngineScript, val names: String = commit, val alsoSays: String = "",
    /** From this start on (1 = the first) it never says a word: it hangs as it starts. */
    val silentFromStart: Int = Int.MAX_VALUE,
    /** It says an `app keep` line, as it is at its start, before `uciok` too (LAST-APP.md section 5 allows that moment). */
    val keepBeforeUciok: Boolean = false,
    /** It goes on running after `quit` and after a first, polite end, until it is killed. */
    val staysAfterQuit: Boolean = false) { var starts = 0 }

class FakeEngine(env: Map<String, String> = emptyMap()) : Process() {
    companion object {
        lateinit var script: EngineScript
        /** How long an engine loads before its first `readyok`. */
        var loadMs = 0L
        val trace = mutableListOf<String>()
        /** The engines in files/engine, for the tests of the store; see [install]. They speak "app 1", the app's own doesn't. */
        var installed: Map<String, Installed> = emptyMap()

        /** Puts engines into files/engine as the installer leaves them: the first is the current one, the second the previous. */
        fun install(files: java.io.File, vararg engines: Installed) {
            installed = engines.associateBy { it.commit }
            val root = java.io.File(files, "engine").apply { mkdirs() }
            for (e in engines) {
                val dir = java.io.File(root, "1-${e.commit}-000000").apply { mkdirs() }
                val zip = java.io.File(dir, "engine.zip")
                java.util.zip.ZipOutputStream(zip.outputStream()).use { z ->
                    z.putNextEntry(java.util.zip.ZipEntry("APP.json"))
                    z.write("""{"app": 1, "name": "Engine ${e.commit}", "options": [], "limits": {}}""".toByteArray())
                    z.closeEntry()
                }
                java.io.File(dir, "manifest.json").writeText("""{"moodfish": "engine", "format": 1, "app": 1, "commit": "${e.commit}", "at": 1, "name": "Engine ${e.commit}", "files": {"engine.zip": [${zip.length()}, "00"]}}""")
            }
            java.io.File(root, "current").writeText("1-${engines[0].commit}-000000\n")
            java.io.File(root, "previous").writeText(engines.getOrNull(1)?.let { "1-${it.commit}-000000\n" } ?: "own\n")
        }
        const val OPTIONS = "id name Moodfish\noption name UCI_LimitStrength type check default true\n" +
            "option name UCI_Elo type spin default 1500 min 400 max 3000\noption name Mode type combo default Calm var Calm var Persistent\n" +
            "option name Board Delay type spin default 0 min 0 max 5000\nuciok\n"
    }

    /** null: the app's own engine. */
    private val me: Installed? = env["MOODFISH_UPDATE_DIR"]?.let { dir -> installed.values.first { dir.contains("-${it.commit}-") } }
    private val silent = me != null && ++me.starts >= me.silentFromStart
    private var loaded = false
    private val play: EngineScript get() = me?.script ?: script
    /** What this engine remembers of the sitting, and gives the app to keep. */
    private var memory = ""

    private val pending = ArrayDeque<Byte>()
    private var waiter: Sim.Worker? = null
    private var ended = false
    private var position = ""
    private val searching = mutableListOf<Runnable>()
    private var searchBest: String? = null

    private fun say(text: String) {
        for (b in text.toByteArray()) pending.addLast(b)
        waiter?.let { waiter = null; Sim.wake(it) }
    }

    private fun end() {
        ended = true
        waiter?.let { waiter = null; Sim.runNow(it) }
    }

    private val input = object : InputStream() {
        override fun read(): Int { val b = ByteArray(1); return if (read(b, 0, 1) < 0) -1 else b[0].toInt() and 255 }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            while (pending.isEmpty()) {
                if (ended) return -1
                waiter = Thread.currentThread() as Sim.Worker
                Sim.block()
            }
            var n = 0
            while (n < len && pending.isNotEmpty()) b[off + n++] = pending.removeFirst()
            return n
        }
        override fun available(): Int = pending.size
    }

    private val output = object : OutputStream() {
        private val line = StringBuilder()
        override fun write(b: Int) {
            if (b.toChar() == '\n') { command(line.toString()); line.clear() } else line.append(b.toChar())
        }
    }

    private fun stopSearch() {
        searching.forEach { Sim.remove(it) }
        searching.clear()
    }

    private fun command(c: String) {
        trace.add("${Sim.now} $c")
        if (c == "quit" && me?.staysAfterQuit == true) return
        if (silent) { if (c == "quit") end(); return }
        if (c == "isready" && !loaded) { loaded = true; if (loadMs > 0) { Sim.at(Sim.now + loadMs, Runnable { if (!ended) command(c) }); return } }
        if (me != null) {
            when {
                c == "uci" -> { say("info string build ${me.names} of 2026-12-28\n" + (if (me.keepBeforeUciok) "info string app keep fresh\n" else "") + OPTIONS); return }
                c == "ucinewgame" -> memory += " game"
                c == "app resumed" -> memory = memory.removeSuffix(" game")
                c.startsWith("app result ") -> memory += " " + c.split(" ")[2]
                c.startsWith("app restore ") -> memory = " " + c.removePrefix("app restore ").trim()
                c == "isready" -> { say("info string app brain missing\ninfo string app status after$memory\n" + me.alsoSays + (if (memory.isBlank()) "" else "info string app keep$memory\n") + "readyok\n"); return }
            }
        }
        when {
            c == "uci" -> say(OPTIONS)
            c == "isready" -> say("readyok\n")
            c.startsWith("position ") -> position = c
            c.startsWith("go ") -> {
                val replies = play.onGo(position, c)
                searchBest = replies.last().second
                for ((d, text) in replies) {
                    val r = Runnable {
                        if (text.startsWith("bestmove")) { searchBest = null; searching.clear() }
                        say(text + "\n")
                    }
                    searching.add(r)
                    Sim.at(Sim.now + d, r)
                }
            }
            c == "stop" -> searchBest?.let { stopSearch(); searchBest = null; say(it + "\n") }
            c == "quit" -> { stopSearch(); end() }
        }
    }

    override fun toString() = "FakeEngine"
    override fun getOutputStream(): OutputStream = output
    override fun getInputStream(): InputStream = input
    override fun getErrorStream(): InputStream = InputStream.nullInputStream()
    override fun waitFor(): Int = 0
    override fun waitFor(t: Long, u: TimeUnit): Boolean = ended
    override fun exitValue(): Int = 0
    override fun isAlive(): Boolean = !ended
    override fun destroy() { if (me?.staysAfterQuit != true) destroyForcibly() }
    override fun destroyForcibly(): Process { stopSearch(); end(); return this }
}
