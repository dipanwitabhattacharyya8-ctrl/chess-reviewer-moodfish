package com.chess.overlay

import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

class EventsTest {
    private val dir = File(System.getProperty("java.io.tmpdir"), "events-test-${System.nanoTime()}").apply { mkdirs() }

    @Before fun start() { Events.clear(); Events.debug = false; FaultFiles.forgetTimes() }
    @After fun end() { start(); UciLogger.tap = null; dir.deleteRecursively() }

    /** Every kind of line the app logs with something private in it, and what is left of it. */
    private val private = mapOf(
        ">>> position startpos moves e2e4 e7e5 g1f3" to ">>> position plies=3",
        ">>> position startpos" to ">>> position plies=0",
        "<<< bestmove e7e8q ponder a2a1n" to "<<< bestmove",
        "<<< info string resign" to "GAME_END_SEEN",
        "MOVE_OPP e2e4 (ply=1)" to "MOVE_OPP * (ply=1)",
        "MOVE_PAIR g1f3 b8c6 (plies=4)" to "MOVE_PAIR * * (plies=4)",
        "SHOW_MOVE e7e8q plies=61 clock=true" to "SHOW_MOVE * plies=61 clock=true",
        "OVERLAY_REVIEW move=e2e4 from=e2 to=e4 resigned=false autoShow=true" to "OVERLAY_REVIEW move=* from=* to=* resigned=false autoShow=true",
        "RESUME_MISMATCH bounds=Rect(0, 1 - 2, 3) diffs=2 [e2:WHITE!=EMPTY, e4:EMPTY!=WHITE]" to "RESUME_MISMATCH bounds=Rect(0, 1 - 2, 3) diffs=2 [*:WHITE!=EMPTY, *:EMPTY!=WHITE]",
        "GAME_LOG_ADDED result='Moodfish won' endedBy='checkmate' level='Level 1 (400)' mode='Calm'" to "GAME_LOG_ADDED",
        "RESULT_OCR_READ trigger=periodic_3s match='white won' label='Moodfish won: resignation'" to "RESULT_OCR_READ trigger=periodic_3s",
        "RESULT_NOT_CONFIRMED text gone plies=12" to "RESULT_NOT_CONFIRMED plies=12",
        "CLOCK_ZERO_TIMEOUT side=OPP raw='0:00' my='1:12' trigger=turn_clock" to "GAME_END_SEEN trigger=turn_clock",
        "TERMINAL_BOARD outcome=WHITE_CHECKMATE plies=7" to "GAME_END_SEEN plies=7",
        "RESIGN_SHOWN plies=40" to "GAME_END_SEEN plies=40",
        "<<< info string error: illegal uci: 'e2e5' in rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1" to "<<< info string error: illegal uci: '*' in *",
        "<<< ValueError: Nf3 Rad1 Qxe7 exd5 O-O-O e8=Q" to "<<< ValueError: * * * * * *",
    )

    @Test fun movesPositionsAndResultsAreTakenOut() {
        for ((line, left) in private) assertEquals(left, Events.scrub(line))
    }

    @Test fun whatADebuggerNeedsStays() {
        for (l in listOf(
            "AI_CHIP_OFF backend=cpu model=maia3-79m,maia3-23m-ponder", ">>> go wtime 598000 btime 600000 winc 0 binc 0", ">>> setoption name Mood value -45 94",
            "NEEDS_NEW_GAME reason=[Board changed by 9 squares (lost move order) []]", "ENGINE_UPDATE on=true commit=229f27c", "ENGINE_ENDED what=died exit_code=137 signal=9 step=[thinking, ply 12]",
            "CLOCK_ESTIMATED unread=my my=598000 opp=600000"
        )) assertEquals(l, Events.scrub(l))
    }

    @Test fun theLast2000StayWithNameReasonAndDuration() {
        for (i in 1..2100) UciLogger.log("STARTPOS_GUARD why=flipped plies=$i")
        Events.add("ENGINE_ANSWERED", 640)
        UciLogger.log("<<< info depth 12 score cp 10 pv e2e4") // the engine's thinking isn't an event
        val all = Events.since()
        assertEquals(2000, all.size)
        assertEquals(640L, all.last().durationMs)
        assertEquals(Triple("STARTPOS_GUARD", "flipped", "STARTPOS_GUARD why=flipped plies=2100"), all[1998].let { Triple(it.name, it.reason, it.text) })
        assertEquals(1, Events.since(all[1998].seq).size)
        Events.clear()
        assertTrue(Events.since().isEmpty())
    }

    @Test fun onlyTheDebugModeKeepsMoves() {
        UciLogger.log("MOVE_OPP e2e4 (ply=1)")
        Events.debug = true
        UciLogger.log("MOVE_OPP e7e5 (ply=2)")
        assertEquals(listOf(null, "MOVE_OPP e7e5 (ply=2)"), Events.since().map { it.raw })
        assertTrue(Events.since().all { it.text.startsWith("MOVE_OPP * ") })
        Events.debug = false // forgets them again
        assertEquals(listOf(null, null), Events.since().map { it.raw })
    }

    @Test fun faultFilesHoldNoMoveEvenInDebugModeAndFiveStay() {
        Events.debug = true
        private.keys.forEach { UciLogger.log(it) }
        for (i in 1..7) assertNotNull(FaultFiles.save(dir, "FAULT_$i move=e2e4", JSONObject().put("plies", i), Events.since()))
        assertEquals((3..7).map { "fault-$it.jsonl" }, FaultFiles.list(dir).map { it.name })
        for (f in dir.listFiles()!!) {
            val text = f.readText()
            assertFalse(text, Regex("""\b[a-h][1-8][a-h][1-8]""").containsMatchIn(text))
            for (word in listOf("won", "checkmate", "CHECKMATE", "resign_", "PPPP")) assertFalse(word, text.contains(word))
            assertEquals(private.size + 1, text.trim().lines().size)
            text.trim().lines().forEach { JSONObject(it) }
        }
    }

    @Test fun theSameFaultIsSavedOnceAMinute() {
        val t = 1_000_000L
        assertNotNull(FaultFiles.save(dir, "A what=died step=[ply 4]", JSONObject(), emptyList(), t))
        assertNull(FaultFiles.save(dir, "A what=died step=[ply 6]", JSONObject(), emptyList(), t + 59_000))
        assertNotNull(FaultFiles.save(dir, "A what=hung step=[ply 6]", JSONObject(), emptyList(), t + 59_000))
        repeat(2) { assertNotNull(FaultFiles.save(dir, "USER_SAID_WRONG", JSONObject(), emptyList(), t)) }
        assertNotNull(FaultFiles.save(dir, "B", JSONObject(), emptyList(), t + 59_000))
        assertNotNull(FaultFiles.save(dir, "A what=died step=[ply 8]", JSONObject(), emptyList(), t + 60_000))
    }

    @Test fun nothingGoesToAndroidsLog() {
        val seen = mutableListOf<String>()
        android.util.Log.sink = java.util.function.BiConsumer { _, m -> seen.add(m) }
        try { private.keys.forEach { UciLogger.log(it) } } finally { android.util.Log.sink = null }
        assertTrue(seen.toString(), seen.isEmpty())
    }

    @Test fun theGameListIsInMemoryAndTheOldFilesGo() {
        val context = android.content.Context.Phone().apply { filesDir = dir }.let { android.content.Context.phone = it; android.content.Context() }
        for (n in listOf("active_game.json", "game_log.json", "moodfish_uci.log", "game_log.json.tmp", "battery_c1")) File(dir, n).writeText("x")
        OldGameFiles.remove(context)
        assertEquals(listOf("battery_c1"), dir.list()!!.toList())
        GameLog.clear()
        val first = GameLog.add(EngineConfig(1500), "New brain", "Draw", "agreement")
        GameLog.add(EngineConfig(1500), "New brain", "Moodfish won", "checkmate")
        GameLog.update(first.id, "Opponent won", "manual fix")
        assertEquals(listOf("Moodfish won/checkmate", "Opponent won/manual fix"), GameLog.all().map { "${it.result}/${it.endedBy}" })
        GameLog.clear()
        assertTrue(GameLog.all().isEmpty())
        assertEquals(listOf("battery_c1"), dir.list()!!.toList())
    }
}
