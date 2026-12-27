package com.chess.overlay

import android.os.Process as AndroidProcess
import java.io.File
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

data class TrialResult(val ok: Boolean, val why: String = "")

/**
 * A new engine has to show that it plays before it takes the old one's place (LAST-APP.md section 4, "Trial"). Blocks
 * for up to a few minutes: not on the main thread. No process of it is left behind, however it ends.
 */
class EngineTrial(
    private val timing: Timing = Timing(),
    private val kill: (Int) -> Unit = { AndroidProcess.sendSignal(it, 9) }
) {
    /** How long each answer may take. */
    data class Timing(
        val startMs: Long = 60_000L,
        val readyMs: Long = 120_000L,
        val moveMs: Long = 5_000L,      // `go movetime 3000`, with room for a slow moment
        val clockMoveMs: Long = 5_000L, // all of the clock it was given
        val endMs: Long = 3_000L        // after `quit`
    )

    private class Failed(why: String) : Exception(why)

    companion object {
        /** Black's answers to 1. e4. */
        private val LEGAL = ("a7a6 a7a5 b7b6 b7b5 c7c6 c7c5 d7d6 d7d5 e7e6 e7e5 f7f6 f7f5 g7g6 g7g5 h7h6 h7h5 " +
            "b8a6 b8c6 g8f6 g8h6").split(" ").toSet()
        private const val MARK = "MOODFISH_TRIAL"
    }

    /**
     * [commit]: what the engine must name in `info string build <commit> of <date>` before `uciok`. [options]: the
     * `setoption` lines of a real start, given the names it offers. [needsBrain]: whether one of them needs the brain.
     */
    fun run(
        launch: EngineLaunch.Command,
        commit: String,
        options: (Set<String>) -> List<String> = { emptyList() },
        needsBrain: (Set<String>) -> Boolean = { false }
    ): TrialResult {
        val mark = UUID.randomUUID().toString()
        val lines = LinkedBlockingQueue<String>()
        var process: java.lang.Process? = null
        var reader: Thread? = null
        val seen = HashSet<Int>()
        var result: TrialResult
        try {
            val pb = ProcessBuilder(launch.command)
            pb.environment().putAll(launch.env)
            pb.environment()[MARK] = mark
            pb.redirectErrorStream(true)
            val p = pb.start()
            process = p
            reader = Thread {
                try {
                    p.inputStream.bufferedReader().forEachLine { lines.put(it.trim()) }
                } catch (_: Exception) {
                }
                lines.put("\u0000") // the end
            }.apply { isDaemon = true; start() }
            val out = p.outputStream.bufferedWriter()
            fun send(line: String) {
                try {
                    out.write(line)
                    out.write("\n")
                    out.flush()
                } catch (_: Exception) {
                    throw Failed("the engine ended before `$line`")
                }
            }

            var brain: AppContract.BrainState? = null
            /** Reads until a line that [done] takes; [also] sees every line. */
            fun await(what: String, ms: Long, also: (String) -> Unit = {}, done: (String) -> Boolean): String {
                val end = System.nanoTime() + ms * 1_000_000
                while (true) {
                    var line = lines.poll(minOf(end - System.nanoTime(), 200_000_000L), TimeUnit.NANOSECONDS)
                    if (line == null) {
                        // A helper can hold the pipe open long after the engine itself is gone.
                        if (!p.isAlive) line = lines.poll(200, TimeUnit.MILLISECONDS) ?: "\u0000"
                        else if (System.nanoTime() < end) continue
                        else throw Failed("no $what within $ms ms")
                    }
                    if (line == "\u0000") throw Failed("the engine ended before $what")
                    if (System.nanoTime() > end) throw Failed("no $what within $ms ms")
                    (AppContract.read(line) as? AppContract.FromEngine.Brain)?.let { brain = it.state }
                    also(line)
                    if (done(line)) return line
                }
            }

            val offered = LinkedHashSet<String>()
            var named: String? = null
            send("uci")
            await("uciok", timing.startMs, { line ->
                if (line.startsWith("option name ")) offered.add(line.removePrefix("option name ").substringBefore(" type ").trim())
                if (line.startsWith("info string build ")) named = line.removePrefix("info string build ").substringBefore(' ')
            }) { it == "uciok" }
            if (commit.isNotEmpty() && named != commit) throw Failed("it names commit ${named ?: "(none)"}, not $commit")
            options(offered).forEach { send(it) }
            send("isready")
            await("readyok", timing.readyMs) { it == "readyok" }
            seen.addAll(processes(p, mark))

            fun move(go: String, ms: Long) {
                send("position startpos moves e2e4")
                send(go)
                val best = await("bestmove", ms) { it.startsWith("bestmove") }.split(" ").getOrElse(1) { "" }
                if (best !in LEGAL) throw Failed("the move '$best' isn't legal")
                seen.addAll(processes(p, mark))
            }
            move("go movetime 3000", timing.moveMs)
            move("go wtime 5000 btime 5000 winc 0 binc 0", timing.clockMoveMs)
            if (needsBrain(offered) && brain != AppContract.BrainState.OK) {
                throw Failed("it was told to use the brain and says ${brain?.name?.lowercase() ?: "nothing"}")
            }

            send("quit")
            if (left(p, mark, seen, timing.endMs).isNotEmpty()) throw Failed("a process stays after quit")
            result = TrialResult(true)
        } catch (e: Failed) {
            result = TrialResult(false, e.message ?: "failed")
        } catch (e: Exception) {
            result = TrialResult(false, "it couldn't be run: ${e.message}")
        } finally {
            process?.let { end(it, mark, seen) }
            reader?.join(1_000)
        }
        return result
    }

    private fun pid(p: java.lang.Process): Int? =
        Regex("""pid=(\d+)""").find(p.toString())?.groupValues?.get(1)?.toIntOrNull() ?: try {
            p.javaClass.getDeclaredField("pid").let { it.isAccessible = true; it.getInt(p) }
        } catch (_: Exception) {
            null
        }

    /**
     * The engine's processes: its descendants, and whatever carries this trial's mark in its environment, which also
     * finds the helpers of an engine that has died.
     */
    private fun processes(p: java.lang.Process, mark: String): Set<Int> {
        val parents = HashMap<Int, Int>()
        val marked = HashSet<Int>()
        for (dir in File("/proc").listFiles().orEmpty()) {
            val pid = dir.name.toIntOrNull() ?: continue
            try {
                val stat = File(dir, "stat").readText().substringAfterLast(')').trim().split(' ')
                if (stat[0] == "Z") continue
                parents[pid] = stat[1].toInt()
            } catch (_: Exception) {
                continue
            }
            try {
                if (File(dir, "environ").readText().contains("$MARK=$mark")) marked.add(pid)
            } catch (_: Exception) {
            }
        }
        val root = pid(p)
        if (root != null) {
            for (pid in parents.keys) {
                var up = parents[pid]
                var steps = 0
                while (up != null && up > 1 && steps++ < 32) {
                    if (up == root) { marked.add(pid); break }
                    up = parents[up]
                }
            }
        }
        return marked
    }

    private fun alive(pid: Int): Boolean = try {
        File("/proc/$pid/stat").readText().substringAfterLast(')').trim().first() != 'Z'
    } catch (_: Exception) {
        false
    }

    /** What still runs after up to [ms]. */
    private fun left(p: java.lang.Process, mark: String, seen: MutableSet<Int>, ms: Long): Set<Int> {
        val end = System.nanoTime() + ms * 1_000_000
        p.waitFor(ms, TimeUnit.MILLISECONDS)
        while (true) {
            seen.addAll(processes(p, mark))
            val still = seen.filter { alive(it) }.toMutableSet()
            if (p.isAlive) pid(p)?.let { still.add(it) }
            if (still.isEmpty() || System.nanoTime() >= end) return still
            Thread.sleep(50)
        }
    }

    private fun end(p: java.lang.Process, mark: String, seen: MutableSet<Int>) {
        seen.addAll(processes(p, mark))
        if (p.isAlive) pid(p)?.let { seen.add(it) }
        seen.filter { alive(it) }.forEach { try { kill(it) } catch (_: Exception) {} }
        p.destroyForcibly()
        p.waitFor(2, TimeUnit.SECONDS)
        // One that was started while the others were being killed.
        processes(p, mark).forEach { try { kill(it) } catch (_: Exception) {} }
        try { p.outputStream.close() } catch (_: Exception) {}
    }
}
