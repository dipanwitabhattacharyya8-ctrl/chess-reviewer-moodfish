package com.chess.overlay

import android.content.Context
import android.content.res.Resources
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class UciLoggerTest {
    private val dir = File(System.getProperty("java.io.tmpdir"), "uci-log-test-${System.nanoTime()}").apply { mkdirs() }
    private val context = Context.Phone().apply { res = Resources(400, 900, 320); filesDir = dir }.let { Context.phone = it; Context() }
    private val file = File(dir, "moodfish_uci.log")
    private val lines = listOf(">>> go wtime 1000", "<<< info depth 1 score cp 10", "<<< info depth 2 score cp 12", "<<< bestmove e2e4", "MOVE x", "<<< info depth 1", "<<< readyok")

    private fun start(vararg switches: String) {
        for (s in switches) File(dir, s).writeText("")
        BatterySwitches.load(context)
        UciLogger.init(context)
    }

    @After fun reset() {
        File(dir, BatterySwitches.C9_FILE).delete()
        BatterySwitches.load(context)
        dir.deleteRecursively()
    }

    private fun written() = if (file.exists()) file.readLines() else emptyList()

    @Test fun offWritesEachLineAtOnce() {
        start()
        lines.forEachIndexed { i, l -> UciLogger.log(l); assertEquals(i + 1, written().size) }
    }

    @Test fun onKeepsEveryLineInOrder() {
        start(BatterySwitches.C9_FILE)
        lines.forEach { UciLogger.log(it) }
        assertEquals(lines, written().map { it.drop(24) })
        assertTrue(written().all { Regex("""\d{4}-\d\d-\d\d \d\d:\d\d:\d\d\.\d{3} .*""").matches(it) })
    }

    @Test fun onlyThinkingLinesWait() {
        start(BatterySwitches.C9_FILE)
        UciLogger.log("<<< info depth 1")
        assertEquals(0, written().size)
        UciLogger.log("<<< bestmove e2e4")
        assertEquals(2, written().size)
        for (l in listOf("<<< bestmove e2e4", "<<< readyok", "<<< uciok", ">>> stop", "CLOCK_OCR", "<<< info")) assertFalse(l, UciLogger.isEngineChatter(l))
    }

    @Test fun waitingLinesGoOutWithinASecondOrAt16Kb() {
        start(BatterySwitches.C9_FILE)
        UciLogger.log("<<< info depth 1")
        val end = System.nanoTime() + 5_000_000_000L
        while (written().isEmpty() && System.nanoTime() < end) Thread.sleep(20)
        assertEquals(1, written().size)
        repeat(200) { UciLogger.log("<<< info string " + "x".repeat(100)) }
        assertTrue(written().size > 100)
    }

    @Test fun aLogDeletedWhileRunningStartsAgain() {
        start(BatterySwitches.C9_FILE)
        UciLogger.log("one")
        file.delete()
        UciLogger.log("two")
        assertEquals(listOf("two"), written().map { it.drop(24) })
    }

    @Test fun aLogOver5MbKeepsItsTail() {
        start(BatterySwitches.C9_FILE)
        file.writeText("a".repeat(5 * 1024 * 1024 + 1))
        UciLogger.log("last")
        assertTrue(file.length() < 3 * 1024 * 1024)
        assertTrue(file.readText().endsWith(" last\n"))
    }

    @Test fun timesReadTheSameAsBefore() {
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
        for (ms in listOf(0L, 999L, 1_000L, 1_766_460_000_007L, 1_766_460_000_070L, 1_766_460_000_999L, 1_766_460_001_000L)) assertEquals(fmt.format(Date(ms)), UciLogger.timeText(ms))
    }
}
