package com.chess.overlay

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

/** Each of these catches a mistake that was planted into the app and that no test noticed: verification/planted-mistakes.md. */
class PlantedMistakesTest {
    private val dirs = ArrayList<File>()
    private fun tmp() = createTempDirectory("planted").toFile().also { dirs.add(it) }
    private fun phone() = Phone(tmp())

    @After
    fun end() {
        KeptGame.forget()
        dirs.forEach { it.deleteRecursively() }
    }

    private fun Phone.put(commit: String, at: Long, files: Map<String, ByteArray> = emptyMap(), brain: String? = null, appJson: String? = null): String {
        val outcome = install(Phone.engine(commit, at, files, brain, appJson = appJson)) { true }
        assertTrue(outcome.sentence, outcome.ok)
        return store.currentName()
    }

    // ----- the store ---------------------------------------------------------------------------------------------

    @Test
    fun m001_aDamagedCurrentDoesNotCostTheEngines() {
        val p = phone()
        val a = p.put("aaaaaaa", 2000)
        val b = p.put("bbbbbbb", 3000)
        File(p.engines, "current").writeText("../x\n")
        p.store.cleanUp()
        assertTrue("the clean-up deleted an engine", p.store.entry(a) != null && p.store.entry(b) != null)
    }

    @Test
    fun m002_aBrainWithAnEmptyFileIsNone() {
        val p = phone()
        p.pushBrain()
        File(p.brain, "model.safetensors").writeText("")
        assertNull(p.store.brainId())
    }

    @Test
    fun m011_goodMovesClearTheStrikesAgainAndAgain() {
        val run = RunFailures()
        assertEquals("at every 20th good move", listOf(20, 40, 60), (1..60).filter { run.moved("a") })
    }

    // ----- the installer -----------------------------------------------------------------------------------------

    /** Any zip tool may add entries for the folders themselves. */
    @Test
    fun m003_aZipWithEntriesForItsFoldersIsInstalled() {
        val p = phone()
        val entries = LinkedHashMap<String, ByteArray>()
        java.util.zip.ZipInputStream(Phone.engine("aaaaaaa", 2000, mapOf("bin/start" to "s".toByteArray(), "data/libbook.so" to "b".toByteArray())).inputStream()).use { z ->
            while (true) { val e = z.nextEntry ?: break; entries[e.name] = z.readBytes() }
        }
        val outcome = p.install(Phone.zip(linkedMapOf("bin/" to ByteArray(0), "data/" to ByteArray(0)) + entries))
        assertTrue("${outcome.sentence} ${outcome.detail}", outcome.ok)
    }

    /** A file on the phone can go bad without changing its size; the same engine file, installed again, repairs it. */
    @Test
    fun m004_aFolderThatIsThereButDamagedIsReplaced() {
        val p = phone()
        val file = Phone.engine("aaaaaaa", 2000, mapOf("data/libbook.so" to "book".toByteArray()))
        assertTrue(p.install(file).ok)
        val a = p.store.currentName()
        p.put("bbbbbbb", 3000)
        File(p.engines, "$a/data/libbook.so").apply { setWritable(true); writeText("boOk") }
        assertTrue(p.install(file) { true }.ok)
        assertEquals(a, p.store.currentName())
        assertEquals("book", File(p.engines, "$a/data/libbook.so").readText())
    }

    // ----- the trial ---------------------------------------------------------------------------------------------

    /** The trial against a UCI engine in shell that answers `go` with [go]. */
    private fun trial(go: String, commit: String = "abc1234"): TrialResult {
        val script = File(tmp(), "engine.sh")
        script.writeText("""
            while read -r line; do case "${'$'}line" in
              uci) echo "info string build abc1234 of 2026-12-28"; echo uciok ;;
              isready) echo readyok ;;
              go*) $go ;;
              quit) exit 0 ;;
            esac; done
        """.trimIndent() + "\n")
        val kill = { pid: Int -> ProcessHandle.of(pid.toLong()).ifPresent { it.destroyForcibly() } }
        return EngineTrial(EngineTrial.Timing(2_000, 2_000, 1_500, 1_500, 1_000), kill).run(EngineLaunch.Command(listOf("/bin/sh", script.path), emptyMap()), commit)
    }

    @Test
    fun m014_anEngineThatCannotPlayOnAClockFailsTheTrial() {
        val result = trial("case \"${'$'}line\" in *wtime*) ;; *) echo bestmove e7e5 ;; esac")
        assertTrue("$result", !result.ok && result.why.contains("no bestmove"))
    }

    // ----- app and engine ----------------------------------------------------------------------------------------

    @Test
    fun m006_aSettingBehindAHiddenSettingIsHiddenInAnyOrder() {
        val spec = AppContract.parse(
            """{"app": 1, "options": [
              {"name": "C", "kind": "switch", "only_if": {"B": true}},
              {"name": "B", "kind": "switch", "default": true, "only_if": {"A": true}},
              {"name": "A", "kind": "switch"}]}"""
        )
        assertEquals(mapOf("C" to false, "B" to false, "A" to true), AppContract.values(spec, emptyMap(), true).mapValues { it.value.shown })
    }

    /** What the text on the screen says about the end reaches the engine as one of its words. */
    @Test
    fun m015_everyEndOfAGameHasAWordForTheEngine() {
        val said = mapOf("resignation" to "resignation", "time out" to "time", "checkmate" to "checkmate", "stalemate" to "stalemate", "agreement" to "agreement",
            "repetition" to "repetition", "insufficient material" to "material", "abandonment" to "abandoned", "result" to "unknown")
        assertEquals(said, said.mapValues { AppContract.reason(it.key) })
    }

    @Test
    fun m016_anAppJsonCannotSetTheLevel() {
        val names = listOf("UCI_LimitStrength", "UCI_Elo", "Board Delay")
        val spec = AppContract.parse("""{"app": 1, "options": [{"name": "uci_elo", "kind": "number", "min": 400, "max": 3000, "default": 3000},
            {"name": "UCI_LimitStrength", "kind": "switch"}, {"name": "Board Delay", "kind": "number", "min": 0, "max": 9000, "default": 9000}]}""")
        assertEquals(listOf("setoption name UCI_LimitStrength value true", "setoption name UCI_Elo value 900", "setoption name Board Delay value 300"),
            AppContract.setOptions(spec, AppContract.values(spec, emptyMap(), true), names, 900, false, 300))
    }

    // ----- a game kept, and results ---------------------------------------------------------------------------------

    @Test
    fun m007_aGameIsKeptForAQuarterOfAnHour() {
        KeptGame.keep(KeptGame.Kept(null, null, "1 a", 0L))
        assertTrue(KeptGame.isThere(14 * 60_000L))
        assertFalse(KeptGame.isThere(16 * 60_000L))
    }

    /** Every way a page says who won, read as either side. */
    @Test
    fun m008_whoWonInEveryWording() {
        fun read(line: String, white: Boolean) = GameResultReader.parseResultLines(listOf(line), white)?.resultLabel
        for (white in listOf(true, false)) {
            for (l in listOf("You won", "Opponent lost", "Opponent resigned", "Your friend resigned")) assertEquals(l, "Moodfish won", read(l, white))
            for (l in listOf("You lost", "Opponent won", "You resigned", "You timed out")) assertEquals(l, "Opponent won", read(l, white))
            for (l in listOf("White won", "Black lost", "Black resigned", "Black timed out")) assertEquals(l, if (white) "Moodfish won" else "Opponent won", read(l, white))
            for (l in listOf("Black won", "White lost", "White resigned", "White timed out")) assertEquals(l, if (white) "Opponent won" else "Moodfish won", read(l, white))
        }
    }
}
