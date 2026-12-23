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
        val specs = Scenarios.pick(o["what"] ?: "all").filterIndexed { i, s -> i % part[1] == part[0] && (o["only"] == null || s.name.contains(o["only"]!!)) }
        var bad = 0
        val sum = LinkedHashMap<String, LongArray>()
        fun add(name: String, r: Result) {
            val a = sum.getOrPut(name) { LongArray(7) }
            a[0] += r.fullReads.toLong(); a[1] += r.calls.toLong(); a[2] += r.ocrPixels; a[3] += r.bytes; a[4] += r.ticks.toLong(); a[5] += r.goLines.toLong(); a[6] += r.frames.toLong()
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
            add("1.3.0", old)
            for (f in old.failures) { println("ERROR in 1.3.0 ${spec.name}: $f"); bad++ }
            val notes = mutableListOf<String>()
            for ((name, flags) in sets) {
                val r = one(new, flags, "new")
                add(name, r)
                val d = Compare.diff(old, r, strictLog = name == "off", sameReads = "battery_c1" !in flags, arrowMayRound = "battery_c10" in flags)
                if (d.isNotEmpty()) { bad++; notes.add("DIFFERENT with $name:"); d.forEach { notes.add("  $it") } }
            }
            println("${if (notes.isEmpty()) "same" else "DIFF"}  ${spec.name}: ${old.ticks} ticks, ${old.goLines} go lines, results [${old.games}], ${System.currentTimeMillis() - t0} ms")
            notes.forEach { println(it) }
        }
        for ((n, a) in sum) println("TOTAL $n fullReads=${a[0]} reads=${a[1]} readMP=${a[2] / 1_000_000} copiedMB=${a[3] / 1_000_000} ticks=${a[4]} go=${a[5]} frames=${a[6]}")
        println("CASES ${specs.size} BAD $bad")
        exitProcess(if (bad == 0) 0 else 1)
    }
}
