package com.chess.overlay

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

/** DUET-JOB.md: faults found after bd21754 that need no game. */
class AfterFreezeTest {
    private val dirs = ArrayList<File>()
    private fun phone() = Phone(createTempDirectory("freeze").toFile().also { dirs.add(it) })

    @After
    fun end() {
        dirs.forEach { it.deleteRecursively() }
    }

    /** Installs a good engine file with each of its bytes changed in turn; [wrong] says what is wrong with what came of it. */
    private fun oneByteChanged(wrong: (Phone, EngineInstaller.Outcome) -> String?) {
        val good = Phone.engine("aaaaaaa", 2000)
        val all = good.indices.mapNotNull { at ->
            val phone = phone()
            val outcome = phone.install(good.copyOf().also { it[at] = (it[at].toInt() xor 1).toByte() })
            wrong(phone, outcome)?.let { "byte $at: $it" }.also { phone.root.deleteRecursively() }
        }
        assertEquals("", all.joinToString("\n"))
    }

    @Test
    fun aDamagedManifestIsNotBelieved() = oneByteChanged { phone, outcome ->
        val e = phone.store.inUse()
        if (!outcome.ok || (e.title == "Moodfish aaaaaaa" && e.at == 2000L && e.commit == "aaaaaaa" && e.news == listOf("news"))) null
        else "installed as ${e.title}, ${e.at}, ${e.commit}, ${e.news}"
    }

    /** Else he doesn't learn that a new download helps. */
    @Test
    fun aDamagedFileIsCalledDamaged() = oneByteChanged { _, outcome ->
        outcome.takeIf { it.sentence == EngineInstaller.UNREADABLE }?.let { "'${it.sentence}' ${it.detail}" }
    }

    /** The third strike, with the app killed ([kill]) between its two changes on disk, or without space for the second. */
    private fun thirdStrike(kill: Boolean) {
        val root = createTempDirectory("freeze").toFile().also { dirs.add(it) }
        val phone = Phone(root) { if (kill && it == "put aside") throw InterruptedException("killed") }
        val b = Phone.engine("bbbbbbb", 3000)
        assertTrue(phone.install(Phone.engine("aaaaaaa", 2000)).ok && phone.install(b).ok)
        val name = phone.store.currentName()
        repeat(2) { phone.store.strike(name) }
        if (!kill) File(phone.engines, "next.tmp").mkdirs()
        try { phone.store.strike(name) } catch (_: InterruptedException) {}
        val after = Phone(root)
        assertEquals("aaaaaaa", after.store.inUse().commit)
        after.store.cleanUp()
        assertEquals("aaaaaaa", after.store.entry(after.store.currentName())!!.commit)
        assertTrue("it can be installed again", after.install(b).ok)
    }

    @Test
    fun killedBetweenTheTwoHalvesOfTheThirdStrike() = thirdStrike(kill = true)

    @Test
    fun noSpaceForTheThirdStrike() = thirdStrike(kill = false)

    // ----- with real processes: shell scripts in place of the engine's launcher ------------------------------------------

    private val events get() = File(dirs[0], "events").let { f -> if (f.exists()) f.readLines() else emptyList() }

    /** A phone whose launcher notes who starts and ends; an installed engine needs [readySeconds] for its first `readyok`. */
    private fun shellPhone(readySeconds: Int): Phone {
        val phone = phone()
        val launcher = File(phone.root, "libstockfish.so")
        launcher.writeText("""#!/bin/sh
who=own; [ -n "${'$'}MOODFISH_ENGINE_ZIP" ] && who=installed
echo "start ${'$'}who" >> ${phone.root}/events
while read -r line; do case "${'$'}line" in
  uci) [ ${'$'}who = own ] && echo "info string build own0000 of x" || echo "info string build aaaaaaa of x"; echo uciok ;;
  isready) [ ${'$'}who = installed ] && [ -z "${'$'}ready" ] && sleep $readySeconds; ready=1; echo readyok ;;
  go*) echo bestmove e7e5 ;;
  quit) echo "end ${'$'}who" >> ${phone.root}/events; exit 0 ;;
esac; done
""")
        launcher.setExecutable(true)
        android.content.Context.phone = android.content.Context.Phone().also {
            it.filesDir = File(phone.root, "files"); it.app.nativeLibraryDir = phone.root.path
            it.res = android.content.res.Resources(544, 1170, 200); it.prefs["moodfish_ai_chip"] = false
        }
        return phone
    }

    /** An engine too slow for its own limits would fail at every real start; one with longer limits has to get them here too. */
    @Test
    fun theTrialKeepsToTheEnginesOwnLimits() {
        val phone = shellPhone(readySeconds = 11)
        val file = phone.give(Phone.engine("aaaaaaa", 2000, appJson = "{\"app\": 1, \"options\": [], \"limits\": {\"ready_s\": 10}}"))
        val outcome = Engines.installer(android.content.Context()).install(EngineInstaller.Way.BUTTON, file)
        assertEquals(outcome.detail, EngineInstaller.FAILED_TRIAL, outcome.sentence)
    }

    /** The overlay's start with the PC's engine file waiting; [then] runs while that is being tried. */
    private fun whileInstalling(then: (ScreenBoardTracker) -> Unit) {
        val phone = shellPhone(readySeconds = 3)
        phone.engines.mkdirs()
        File(phone.engines, "in.zip").writeBytes(Phone.engine("aaaaaaa", 2000))
        com.google.mlkit.vision.text.TextRecognition.shared = object : com.google.mlkit.vision.text.TextRecognizer {
            override fun process(i: com.google.mlkit.vision.common.InputImage) = null
            override fun close() {}
        }
        val tracker = ScreenBoardTracker(android.content.Context(), android.media.projection.MediaProjection(), 544, 1170, 200, {}, {})
        tracker.start()
        try {
            waitFor { "start installed" in events }
            then(tracker)
        } finally {
            tracker.stop()
        }
    }

    private fun waitFor(what: () -> Boolean) {
        val until = System.currentTimeMillis() + 20_000
        while (!what() && System.currentTimeMillis() < until) Thread.sleep(50)
    }

    @Test
    fun aNewGameWaitsForTheInstallation() = whileInstalling { tracker ->
        tracker.javaClass.declaredMethods.first { it.name == "resetGameState" }.apply { isAccessible = true }
            .invoke(tracker, ChessBoardState.replayMoves(emptyList())!!.board, true, true)
        waitFor { events.count { it.startsWith("start") } >= 2 }
        assertEquals(listOf("start installed", "end installed", "start installed"), events)
    }

    @Test
    fun anInstallationIsNoProblem() = whileInstalling { tracker ->
        assertEquals(null, ScreenText.problem(true, true, null, tracker.getCurrentStatus(), false))
    }
}
