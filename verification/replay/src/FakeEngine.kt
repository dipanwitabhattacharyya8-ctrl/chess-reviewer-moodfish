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

/** In positions with [plies] moves it answers nothing at all, not even a "stop". */
class DeafEngine(seed: Long, quick: Boolean, private val plies: Int) : EngineScript {
    private val inner = ThinkingEngine(seed, quick)
    override fun onGo(position: String, go: String): List<Pair<Long, String>> {
        val n = position.substringAfter("moves ", "").split(" ").count { it.isNotEmpty() }
        return if (n == plies) listOf(86_400_000L to "info string still thinking") else inner.onGo(position, go)
    }
}

/** Thinks for ever in positions with [plies] moves, but answers a "stop". */
class HangingEngine(seed: Long, quick: Boolean, private val plies: Int) : EngineScript {
    private val inner = ThinkingEngine(seed, quick)
    override fun onGo(position: String, go: String): List<Pair<Long, String>> {
        val n = position.substringAfter("moves ", "").split(" ").count { it.isNotEmpty() }
        val out = inner.onGo(position, go)
        return if (n == plies) listOf(1_000_000_000L to out.last().second) else out
    }
}

/** Dies on every position with [plies] moves. */
class DyingEngine(seed: Long, quick: Boolean, private val plies: Int) : EngineScript {
    private val inner = ThinkingEngine(seed, quick)
    override fun onGo(position: String, go: String): List<Pair<Long, String>> {
        val n = position.substringAfter("moves ", "").split(" ").count { it.isNotEmpty() }
        if (n == plies) Sim.at(Sim.now + 500, Runnable { SimProcessBuilder.last?.destroy() })
        val out = inner.onGo(position, go)
        return if (n == plies) listOf(1_000_000_000L to out.last().second) else out
    }
}

class FakeEngine : Process() {
    companion object {
        lateinit var script: EngineScript
        val trace = mutableListOf<String>()
        /** Set by a test for an engine that knows moods. */
        var moreOptions = ""
        const val OPTIONS = "id name Moodfish\noption name UCI_LimitStrength type check default true\n" +
            "option name UCI_Elo type spin default 1500 min 400 max 3000\noption name Mode type combo default Calm var Calm var Persistent\n" +
            "option name Board Delay type spin default 0 min 0 max 5000\nuciok\n"
    }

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
        when {
            c == "uci" -> say(moreOptions + OPTIONS)
            c == "isready" -> say("readyok\n")
            c.startsWith("position ") -> position = c
            c.startsWith("go ") -> {
                val replies = script.onGo(position, c)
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
    override fun destroy() { stopSearch(); end() }
    override fun destroyForcibly(): Process { destroy(); return this }
}
