package com.chess.overlay

import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.util.Random
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/** Fable's bug check, 27/28 December 2026. */
class FableBugCheckTest {
    private val dir = File(System.getProperty("java.io.tmpdir"), "fable-test-${System.nanoTime()}").apply { mkdirs() }

    @Before fun start() { Events.clear(); Events.debug = false; FaultFiles.forgetTimes() }
    @After fun end() { start(); dir.deleteRecursively() }

    /** Sound: eight threads log moves while others read, clear and save faults. Nothing throws, the list stays in order and within 2,000. */
    @Test fun eventsHoldUnderEightThreads() {
        val failed = AtomicReference<Throwable?>(null)
        var stop = false
        val writers = (1..8).map { w -> thread { try { for (i in 1..20_000) UciLogger.log("MOVE_OPP e2e4 (ply=$i) w=$w") } catch (t: Throwable) { failed.set(t) } } }
        val readers = (1..3).map { r -> thread { try {
            var n = 0
            while (!stop) {
                val all = Events.since()
                assertTrue("more than 2,000 events: ${all.size}", all.size <= Events.MAX)
                assertTrue("out of order", all.zipWithNext().all { (a, b) -> a.seq < b.seq })
                assertTrue("a move in an event", all.none { it.text.contains("e2e4") })
                if (r == 1 && ++n % 50 == 0) Events.clear()
                if (r == 2) FaultFiles.save(dir, "ENGINE_ENDED what=died n=${n++ % 7}", JSONObject(), all, nowMs = n * 61_000L)
            }
        } catch (t: Throwable) { failed.set(t) } } }
        writers.forEach { it.join() }; stop = true; readers.forEach { it.join() }
        failed.get()?.let { throw AssertionError("under load: $it", it) }
        val files = FaultFiles.list(dir)
        assertTrue("more than 5 fault files: ${files.size}", files.size <= FaultFiles.KEEP)
        for (f in files) for (l in f.readLines()) JSONObject(l)
    }

    /** "Turning debug off forgets the moves": lines logged at that very moment. */
    @Test fun debugOffForgetsEveryMove() {
        var kept = 0
        repeat(300) {
            Events.clear(); Events.debug = true
            val writers = (1..4).map { thread { for (i in 1..400) UciLogger.log("MOVE_OPP e2e4 (ply=$i)") } }
            Thread.sleep(0, 200_000); Events.debug = false
            writers.forEach { it.join() }
            kept += Events.since().count { it.raw != null }
        }
        assertEquals("events that still hold their move after debug mode was switched off (300 tries)", 0, kept)
    }

    /** A long evening: games one after the other, a minute apart, no break of five minutes. Usual character, no result read. */
    @Test fun aLongEveningStaysNearTheLevel() {
        val plain = object : Random() { override fun nextGaussian() = 0.0; override fun nextDouble() = 0.5 }
        val m = Moods(plain)
        var t = 1_000_000L
        val elo = (1..30).map { t += 60_000L; val now = m.startGame(t); t += 4 * 60_000L; m.touch(t); now }
        val line = elo.mapIndexed { i, n -> "${i + 1}:${n.elo}/${n.pacePercent}%" }.joinToString(" ")
        assertTrue("game:Elo against the level/thinking time: $line", elo.all { it.elo >= -50 })
    }

    /** A checkmate, with the word "Resign" somewhere else on the page (a button, a menu). */
    @Test fun aCheckmateIsNotCalledAResignation() {
        val r = GameResultReader.parseResultLines(listOf("White wins by checkmate", "Rematch", "Resign"), true)
        assertEquals("checkmate", r?.endedBy)
    }
}
