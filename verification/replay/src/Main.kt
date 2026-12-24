package replay

import java.io.File
import kotlin.system.exitProcess

/** The switch sets the check runs. "off" must equal 1.3.0 line for line; the others may only read text less often. */
val SETS = linkedMapOf("off" to emptyList(), "c1" to listOf("battery_c1"), "c9" to listOf("battery_c9"), "c10" to listOf("battery_c10"), "c2c3" to listOf("battery_c2c3"),
    "all" to listOf("battery_c1", "battery_c9", "battery_c10", "battery_c2c3"))

object Main {
    @JvmStatic
    fun main(args: Array<String>) {
        val o = args.toList().windowed(2, 2).associate { it[0].removePrefix("--") to it[1] }
        val base = File(o.getValue("base")); val new = File(o.getValue("new")); val work = File(o.getValue("work")); val assets = File(o.getValue("assets"))
        val sets = o["sets"]?.split(",")?.map { it to SETS.getValue(it) } ?: SETS.toList()
        val part = o["part"]?.split("/")?.map { it.toInt() } ?: listOf(0, 1)
        o["recording"]?.let { exitProcess(if (Recording.check(File(it), base, new, work, assets, sets)) 0 else 1) }
        o["maia-stub"]?.let { VariantLoader.maiaStub = File(it) }
        System.setProperty("replay.assets", assets.path)
        if (o["what"] == "fixes") exitProcess(fixTests(o, base, new, work, assets, part))
        val specs = Scenarios.pick(o["what"] ?: "all").filterIndexed { i, s -> i % part[1] == part[0] && (o["only"] == null || s.name.contains(o["only"]!!)) }
        var bad = 0
        var explained = 0
        val sum = LinkedHashMap<String, LongArray>()
        fun add(name: String, r: Result) {
            val a = sum.getOrPut(name) { LongArray(11) }
            a[0] += r.fullReads.toLong(); a[1] += r.calls.toLong(); a[2] += r.ocrPixels; a[3] += r.bytes; a[4] += r.ticks.toLong(); a[5] += r.goLines.toLong(); a[6] += r.frames.toLong()
            // How the games went, to see whether a fix that changes them makes them better or worse.
            a[7] += r.timed.count { it.second.startsWith("NEEDS_NEW_GAME ") }.toLong()
            a[8] += r.timed.count { it.second.startsWith("NEW_GAME ") }.toLong()
            a[9] += r.timed.count { it.second.startsWith("SHOW_MOVE ") }.toLong()
            a[10] += (if (r.games.isEmpty()) 0 else r.games.split(" | ").size).toLong()
        }
        for (spec in specs) {
            if (o["record"] != null) {
                // Makes a recording the way a phone would, so the recorder and the playback can be tested here.
                val dir = File(work, "recorded"); Game(spec, new, dir, listOf("replay_record"), assets).run()
                println("RECORDED ${File(dir, "replay").listFiles()!!.first()}"); exitProcess(0)
            }
            val t0 = System.currentTimeMillis()
            fun one(classes: File, flags: List<String>, tag: String) = Result(Game(spec, classes, File(work, "${part[0]}/$tag"), flags, assets).run())
            val old = one(base, emptyList(), "old")
            add("base", old)
            for (f in old.failures) { println("ERROR in base ${spec.name}: $f"); bad++ }
            val notes = mutableListOf<String>()
            var fixedBy = sortedSetOf<String>()
            val counts = mutableListOf<String>()
            fun count(r: Result) = listOf(r.timed.count { it.second.startsWith("NEEDS_NEW_GAME ") }, r.timed.count { it.second.startsWith("NEW_GAME ") },
                if (r.games.isEmpty()) 0 else r.games.split(" | ").size)
            for ((name, flags) in sets) {
                val r = one(new, flags, "new")
                add(name, r)
                if (System.getenv("REPLAY_DUMP") != null) r.timed.filter { !it.second.startsWith(">>> setoption") }.forEach { println("  log ${it.first} ${it.second.take(200)}") }
                val d = Compare.diff(old, r, strictLog = name == "off", sameReads = "battery_c1" !in flags, arrowMayRound = "battery_c10" in flags)
                if (d.isEmpty()) continue
                val why = Compare.explainedBy(old, r, d, strictLog = name == "off")
                if (why != null) {
                    fixedBy.add(why.first)
                    val (x, y) = count(old) to count(r)
                    if (x != y && counts.isEmpty()) counts.add(" [lost games ${x[0]}->${y[0]}, new games ${x[1]}->${y[1]}, results ${x[2]}->${y[2]}: ${old.games} -> ${r.games}]")
                    if (o["show-fixed"] != null) { notes.add("CHANGED BY ${why.first} with $name, from ${why.second}:"); d.forEach { notes.add("  $it") } }
                } else {
                    bad++; notes.add("DIFFERENT with $name:"); d.forEach { notes.add("  $it") }
                }
            }
            if (fixedBy.isNotEmpty()) explained++
            val tag = when { notes.any { it.startsWith("DIFFERENT") } -> "DIFF"; fixedBy.isNotEmpty() -> "fix "; else -> "same" }
            println("$tag  ${spec.name}: ${old.ticks} ticks, ${old.goLines} go lines, results [${old.games}], ${System.currentTimeMillis() - t0} ms" +
                if (fixedBy.isNotEmpty()) ", changed on purpose by ${fixedBy.joinToString(" ")}${counts.joinToString("")}" else "")
            notes.forEach { println(it) }
        }
        for ((n, a) in sum) println("TOTAL $n fullReads=${a[0]} reads=${a[1]} readMP=${a[2] / 1_000_000} copiedMB=${a[3] / 1_000_000} ticks=${a[4]} go=${a[5]} frames=${a[6]} " +
            "needsNewGame=${a[7]} newGames=${a[8]} arrows=${a[9]} results=${a[10]}")
        println("CASES ${specs.size} BAD $bad FIXED $explained")
        exitProcess(if (bad == 0) 0 else 1)
    }

    /**
     * Each 1.5 fix has a test game with a condition that must hold at the end. It must fail on the base version (the bug is
     * there) and pass on the new code (the fix works).
     */
    private fun fixTests(o: Map<String, String>, base: File, new: File, work: File, assets: File, part: List<Int>): Int {
        val specs = Fixes.all().filterIndexed { i, s -> i % part[1] == part[0] && (o["only"] == null || s.name.contains(o["only"]!!) || s.fix == o["only"]) }
        var bad = 0
        for (spec in specs) {
            fun one(classes: File, tag: String): String? {
                val g = Game(spec, classes, File(work, "${part[0]}/fix-$tag"), emptyList(), assets)
                return try {
                    g.run()
                    if (System.getenv("FIX_DEBUG") != null) {
                        println("---- $tag ${spec.name}"); g.trace.forEach { println("  $it") }
                        synchronized(g.v.timedLog) { g.v.timedLog.filter { !it.second.startsWith("<<< info") }.forEach { println("  log ${it.first} ${it.second}") } }
                    }
                    val failures = Sim.failures.map { it.toString() }
                    if (failures.isNotEmpty()) "app error: ${failures.first().take(300)}" else spec.check!!.invoke(g)
                } catch (e: IllegalStateException) {
                    e.message ?: e.toString() // error() in a test script: the condition failed part way
                } catch (e: Throwable) {
                    "test could not run: $e"
                }
            }
            val onBase = if (spec.noBase != null) null else one(base, "old")
            val onNew = one(new, "new")
            val ok = (onBase != null || spec.noBase != null) && onNew == null
            if (!ok) bad++
            val baseText = when { spec.noBase != null -> "not run (${spec.noBase})"; onBase != null -> "fails ($onBase)"; else -> "PASSES (the test does not catch the bug)" }
            println("FIX ${spec.fix} ${spec.name}: base $baseText; " +
                "new ${if (onNew == null) "passes" else "FAILS ($onNew)"}${if (ok) "" else "  <-- BAD"}")
        }
        println("FIXCASES ${specs.size} BAD $bad")
        return if (bad == 0) 0 else 1
    }
}
