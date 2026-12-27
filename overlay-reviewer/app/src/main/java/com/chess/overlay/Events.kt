package com.chess.overlay

import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The app's memory of what it did: the last [MAX] events, in memory only. A move, a position or a result never gets into
 * [Event.text]: [scrub] takes them out first. Only the debug mode (set over adb, see [OverlayService.dump]) also keeps the
 * whole line, in [Event.raw], which is shown over adb and never written to a file.
 */
object Events {
    const val MAX = 2000

    class Event(val seq: Long, val atMs: Long, val text: String, val raw: String?, val durationMs: Long?) {
        val name: String get() = nameOf(text)
        val reason: String? get() = REASON.find(text)?.groupValues?.get(1)

        fun json(): JSONObject = JSONObject().apply {
            put("n", seq)
            put("at", time(atMs))
            put("name", name)
            reason?.let { put("reason", it) }
            durationMs?.let { put("ms", it) }
            put("text", text)
        }
    }

    private val lock = Any()
    private val ring = ArrayDeque<Event>()
    private var seq = 0L

    /** Keeps the moves in the events too. Lives as long as the app's process; no file says it is on. */
    @Volatile
    var debug = false
        set(on) {
            field = on
            // Switched off, it also forgets the moves it kept.
            if (!on) synchronized(lock) { for (i in ring.indices) ring[i].let { if (it.raw != null) ring[i] = Event(it.seq, it.atMs, it.text, null, it.durationMs) } }
        }

    fun add(line: String, durationMs: Long? = null) {
        if (isEngineChatter(line)) return // about a hundred lines a move, which would push everything else out
        val e = scrub(line)
        synchronized(lock) {
            // Read inside the lock: debug off forgets the kept moves under it, so none can slip in afterwards.
            val raw = if (debug) line else null
            ring.addLast(Event(++seq, System.currentTimeMillis(), e, raw, durationMs))
            while (ring.size > MAX) ring.removeFirst()
        }
    }

    fun since(after: Long = 0L): List<Event> = synchronized(lock) { ring.filter { it.seq > after } }

    /** Stopping the overlay forgets everything. The numbers go on, so a script that is reading along notices. */
    fun clear() = synchronized(lock) { ring.clear() }

    fun isEngineChatter(line: String): Boolean =
        (line.startsWith("<<< info ") && !line.startsWith("<<< info string")) || line.startsWith("<<< option ") || line.startsWith("<<< id ")

    private val REASON = Regex("""\b(?:reason|why|what)=(\[[^\]]*]|\S+)""")
    private val FEN = Regex("""(?:[pnbrqkPNBRQK1-8]{1,8}/){7}[pnbrqkPNBRQK1-8]{1,8}(?: [wb] \S+ \S+(?: \d+ \d+)?)?""")
    private val MOVE = Regex("""(?<![A-Za-z0-9])(?:[a-h][1-8][a-h][1-8][qrbnQRBN]?|[a-h][1-8]|[KQRBN](?:[a-h][1-8]|[a-h1-8])?x?[a-h][1-8]|[a-h]x[a-h][1-8]|O-O(?:-O)?|(?<!-)0-0(?:-0)?(?!-))(?:=[QRBNqrbn])?(?![A-Za-z0-9])""")
    private val QUOTED = Regex("""'[^']*'|"[^"]*\"""")
    // The engine's own lines that are known. Anything else it might say could hold a name, which no pattern finds.
    private val KNOWN_SAYS = Regex("""<<< info string (?:(?:build|app|moodfish) |error:|Allie:|resign\b).*""")
    private val COUNTS = Regex("""\b(?:plies|trigger|count|ranOn)=\S+""")
    private val ENDINGS = listOf("RESIGN_SHOWN", "CLOCK_ZERO_TIMEOUT", "TERMINAL_BOARD", "RESIGNATION_PLAYED_ON", "GAME_OVER_CLEARED")

    private fun nameOf(line: String): String = when {
        line.startsWith(">>> ") || line.startsWith("<<< ") -> line.split(" ").take(2).joinToString(" ")
        else -> line.substringBefore(' ')
    }

    /** [line] without any move, square, position or result, and without anything in quotes. */
    fun scrub(line: String): String {
        val name = nameOf(line)
        fun counts() = COUNTS.findAll(line).joinToString("") { " " + it.value }
        return when {
            name == ">>> position" -> ">>> position plies=" + line.substringAfter(" moves ", "").split(" ").count { it.isNotEmpty() }
            name == "<<< bestmove" -> name
            line.startsWith("<<< info string ") && !KNOWN_SAYS.matches(line) -> "<<< info string *"
            line.startsWith("<<< info string resign") -> "GAME_END_SEEN"
            ENDINGS.any { it == name } -> "GAME_END_SEEN" + counts()
            name.startsWith("RESULT_") && !name.startsWith("RESULT_SCAN") || name.startsWith("GAME_LOG_") -> name + counts()
            else -> MOVE.replace(FEN.replace(QUOTED.replace(line) { "${it.value.first()}*${it.value.first()}" }, "*"), "*")
        }
    }

    private val format = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
    fun time(ms: Long): String = synchronized(format) { format.format(Date(ms)) }
}

/**
 * files/fault-N.jsonl: the state and the events at the moment something failed, or when "That was wrong" was tapped. The
 * newest [KEEP] stay. Without moves, results or names, also in the debug mode.
 */
object FaultFiles {
    const val KEEP = 5
    private const val SAME_AGAIN_MS = 60_000L
    private val NAME = Regex("""fault-(\d+)\.jsonl""")
    private val lock = Any()
    private val lastAt = HashMap<String, Long>()

    fun list(dir: File): List<File> =
        dir.listFiles().orEmpty().mapNotNull { f -> NAME.matchEntire(f.name)?.let { it.groupValues[1].toLong() to f } }.sortedBy { it.first }.map { it.second }

    /** The same fault at another move is the same fault, or an engine that keeps dying would push the other files out. */
    private fun kind(reason: String) = reason.split(' ').filterIndexed { i, w -> i == 0 || w.startsWith("what=") || w.startsWith("why=") }.joinToString(" ")

    /** Null when the same kind of fault was saved less than a minute ago, or the file could not be written. */
    fun save(dir: File, reason: String, state: JSONObject, events: List<Events.Event>, nowMs: Long = System.currentTimeMillis()): File? = synchronized(lock) {
        if (reason != "USER_SAID_WRONG") { // a tap always counts
            lastAt[kind(reason)]?.let { if (nowMs - it in 0 until SAME_AGAIN_MS) return null }
            lastAt[kind(reason)] = nowMs
        }
        try {
            val next = (list(dir).lastOrNull()?.let { NAME.matchEntire(it.name)!!.groupValues[1].toLong() } ?: 0L) + 1
            val out = File(dir, "fault-$next.jsonl")
            val head = JSONObject().apply {
                put("fault", Events.scrub(reason))
                put("at", Events.time(nowMs))
                put("state", state)
            }
            out.writeText(buildString {
                append(head).append('\n')
                for (e in events) append(e.json()).append('\n')
            })
            list(dir).dropLast(KEEP).forEach { it.delete() }
            out
        } catch (_: Exception) {
            null
        }
    }

    /** For tests. */
    fun forgetTimes() = synchronized(lock) { lastAt.clear() }
}
