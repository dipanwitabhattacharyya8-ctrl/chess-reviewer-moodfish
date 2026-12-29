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

    /** Cut off after the new brain was in place: the old one is 0.8 GB that nothing would ever delete. */
    @Test
    fun m051_theOldBrainIsGoneOnceTheNewOneIsThere() {
        val p = phone()
        p.pushBrain()
        val old = File(p.brain.path + ".old").apply { mkdirs() }
        File(old, "model.safetensors").writeText("old")
        p.store.cleanUp()
        assertFalse(old.exists())
        assertEquals("allie-2.2", p.store.brainId())
    }

    /** `next` can't be read: the change it holds is lost, but not the engine he plays with. */
    @Test
    fun m082_anUnreadableChangeLeavesTheCurrentEngine() {
        val p = phone()
        val a = p.put("aaaaaaa", 2000)
        File(p.engines, "next").mkdirs()
        assertEquals(a, p.store.currentName())
        assertEquals("$a\n", File(p.engines, "current").readText())
    }

    /** The change is written down in `next`, but there is no space to carry it out: it counts all the same. */
    @Test
    fun m302_aChangeThatCannotBeFinishedCounts() {
        val p = phone()
        val a = p.put("aaaaaaa", 2000)
        val b = p.put("bbbbbbb", 3000)
        File(p.engines, "current.tmp").mkdirs()
        try { p.store.swap() } catch (_: java.io.IOException) {}
        assertEquals(a to b, p.store.currentName() to p.store.previousName())
    }

    // ----- the installer -----------------------------------------------------------------------------------------

    /** Any zip tool may add entries for the folders themselves. */
    @Test
    fun m322_theAppsOwnEngineAsAFileIsAlreadyThere() {
        val p = phone()
        val own = p.store.own()
        assertEquals(EngineInstaller.ALREADY, p.install(Phone.engine(own.commit, own.at)) { true }.sentence)
        val rebuilt = p.install(Phone.engine(own.commit, own.at + 1)) { true }
        assertTrue(rebuilt.sentence, rebuilt.ok)
    }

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

    /** Its folder got damaged, so he installs the same file again: the engine from before stays the one to go back to. */
    @Test
    fun m042_theCurrentEngineInstalledAgainKeepsThePreviousOne() {
        val p = phone()
        val a = p.put("aaaaaaa", 2000)
        val file = Phone.engine("bbbbbbb", 3000)
        assertTrue(p.install(file).ok)
        val b = p.store.currentName()
        File(p.engines, "$b/engine.zip").delete()
        assertTrue(p.install(file).ok)
        assertEquals(b to a, p.store.currentName() to p.store.previousName())
    }

    @Test
    fun m043_anEngineInstalledAgainBeginsWithoutStrikes() {
        val p = phone()
        val file = Phone.engine("aaaaaaa", 2000)
        assertTrue(p.install(file).ok)
        val a = p.store.currentName()
        p.put("bbbbbbb", 3000)
        repeat(2) { p.store.strike(a) }
        assertTrue(p.install(file) { true }.ok)
        assertEquals(a, p.store.currentName())
        assertEquals(0, p.store.strikes(a))
    }

    /** From the PC nothing is copied, so the look at the space before unpacking is the only one. */
    @Test
    fun m023_noSpaceToUnpackSaysSo() {
        val p = phone()
        p.engines.mkdirs()
        File(p.engines, "in.zip").writeBytes(Phone.engine("aaaaaaa", 2000, mapOf("data/zeros" to ByteArray(1 shl 20))))
        p.space = (100L shl 20) + (1L shl 19) // what is always left free, and half of what the file unpacks to
        assertEquals(EngineInstaller.NO_SPACE, p.installer.installFromPc()!!.sentence)
    }

    @Test
    fun m052_aDamagedBrainIsRepairedByItsOwnFile() {
        val p = phone()
        val file = Phone.brainFile("allie-2.2", "weights")
        assertTrue(p.install(file).ok)
        File(p.brain, "model.safetensors").apply { setWritable(true); writeText("") }
        assertNull(p.store.brainId())
        assertTrue(p.install(file).ok)
        assertEquals("allie-2.2", p.store.brainId())
    }

    /** A brain nobody could name, or one with nothing in it, must not take the place of a whole one. */
    @Test
    fun m227_aBrainWithoutNameOrFilesIsRefused() {
        val p = phone()
        assertTrue(p.install(Phone.brainFile("allie-2.2", "weights")).ok)
        assertEquals(EngineInstaller.NOT_OURS, p.install(Phone.brainFile("", "new weights")).sentence)
        val empty = """{"moodfish": "brain", "format": 1, "id": "allie-3", "files": {}}"""
        assertEquals(EngineInstaller.NOT_OURS, p.install(Phone.zip(mapOf(Manifest.FILE to empty.toByteArray()))).sentence)
        assertEquals("allie-2.2", p.store.brainId())
    }

    /** The commit becomes part of a folder's name. */
    @Test
    fun m053_aCommitThatIsNoPlainWordIsRefused() {
        val p = phone()
        for (commit in listOf("a/../../../out", "a b", "a.part", "")) assertEquals(commit, EngineInstaller.NOT_OURS, p.install(Phone.engine(commit, 2000)).sentence)
        assertEquals("own", p.store.currentName())
    }

    /** The same engine put together again with other data has the same time in it: that is not older. */
    @Test
    fun m169_anEngineOfTheSameTimeIsNotOlder() {
        val p = phone()
        p.put("aaaaaaa", 2000, mapOf("data/book" to "one".toByteArray()))
        val outcome = p.install(Phone.engine("aaaaaaa", 2000, mapOf("data/book" to "two".toByteArray())), EngineInstaller.Way.PC)
        assertTrue(outcome.sentence, outcome.ok)
        assertEquals("two", File(p.store.inUse().dir, "data/book").readText())
    }

    // ----- the trial ---------------------------------------------------------------------------------------------

    /** The trial against a UCI engine in shell that answers `go` with [go]. */
    private fun trial(go: String, start: String = "", timing: EngineTrial.Timing = EngineTrial.Timing(2_000, 2_000, 1_500, 1_500, 1_000),
                      options: (Set<String>) -> List<String> = { emptyList() }): TrialResult {
        val script = File(tmp(), "engine.sh")
        script.writeText("""
            $start
            while read -r line; do case "${'$'}line" in
              uci) echo "info string build abc1234 of 2026-12-28"; echo "option name Board Delay type spin default 0"; echo uciok ;;
              isready) echo readyok ;;
              go*) $go ;;
              quit) exit 0 ;;
            esac; done
        """.trimIndent() + "\n")
        val kill = { pid: Int -> ProcessHandle.of(pid.toLong()).ifPresent { it.destroyForcibly() } }
        return EngineTrial(timing, kill).run(EngineLaunch.Command(listOf("/bin/sh", script.path), emptyMap()), "abc1234", options)
    }

    @Test
    fun m014_anEngineThatCannotPlayOnAClockFailsTheTrial() {
        val result = trial("case \"${'$'}line\" in *wtime*) ;; *) echo bestmove e7e5 ;; esac")
        assertTrue("$result", !result.ok && result.why.contains("no bestmove"))
    }

    /** Every option a real start would send has to go out in the trial, also one with a space in its name. */
    @Test
    fun m065_theTrialKnowsOptionsByTheirWholeName() {
        val offered = ArrayList<String>()
        assertTrue(trial("echo bestmove e7e5") { offered.addAll(it); emptyList() }.ok)
        assertEquals(listOf("Board Delay"), offered)
    }

    /** Too slow for `uciok` is too slow, however long it may take to load afterwards: every real start gives up on it. */
    @Test
    fun m069_theTrialGivesUciokItsOwnLimit() {
        val result = trial("echo bestmove e7e5", start = "sleep 2", timing = EngineTrial.Timing(700, 5_000, 1_500, 1_500, 1_000))
        assertTrue("$result", !result.ok && result.why.contains("no uciok"))
    }

    /** The trial ends with "stays after quit", and none of the helpers that [start] leaves behind lives on. */
    private fun helpersAreKilled(start: (pids: File) -> String) {
        val pids = File(tmp(), "pids")
        val result = trial("echo bestmove e7e5", start = start(pids))
        assertTrue("$result", !result.ok && result.why.contains("stays after quit"))
        Thread.sleep(200)
        val left = pids.readLines().filter { pid -> try { File("/proc/$pid/stat").readText().substringAfterLast(')').trim()[0] != 'Z' } catch (_: Exception) { false } }
        left.forEach { pid -> ProcessHandle.of(pid.toLong()).ifPresent { it.destroyForcibly() } }
        assertEquals("helpers left", emptyList<String>(), left)
    }

    @Test
    fun m086_everyHelperThatStaysIsKilled() = helpersAreKilled { "for i in 1 2 3 4; do sleep 60 & echo ${'$'}! >> ${it.path}; done" }

    /** Started without the engine's environment it doesn't carry the trial's mark: only its parent gives it away. */
    @Test
    fun m122_aHelperWithAnEnvironmentOfItsOwnIsKilled() = helpersAreKilled { "env -i /bin/sleep 60 & echo ${'$'}! >> ${it.path}" }

    // ----- app and engine ----------------------------------------------------------------------------------------

    @Test
    fun m035_aStepOfZeroCostsNoSettings() {
        val spec = AppContract.parse("""{"app": 1, "options": [{"name": "N", "kind": "number", "min": 0, "max": 9, "step": 0, "default": 7}]}""")
        assertEquals("7", AppContract.values(spec, emptyMap(), true)["N"]?.value)
    }

    @Test
    fun m088_aChoiceWithoutChoicesCostsOnlyItself() {
        val spec = AppContract.parse("""{"app": 1, "options": [{"name": "A", "kind": "choice", "choices": []}, {"name": "B", "kind": "switch"}]}""")
        assertEquals(listOf("B"), spec.options.map { it.name })
        assertTrue(spec.speaksApp)
    }

    /** The settings page says "needs the new brain" of what is held back, and of nothing else. */
    @Test
    fun m197_onlyWhatNeedsAMissingBrainIsHeldBack() {
        val spec = AppContract.BUILT_IN
        assertEquals(listOf(false, false), AppContract.values(spec, emptyMap(), true).values.map { it.heldBackForBrain })
        assertEquals(listOf(true, false), AppContract.values(spec, emptyMap(), false).values.map { it.heldBackForBrain })
    }

    @Test
    fun m251_aChoiceWithoutALabelShowsItsValue() {
        val spec = AppContract.parse("""{"app": 1, "options": [{"name": "A", "kind": "choice", "choices": [["Calm"], "Wild", ["Odd", "Strange"]]}]}""")
        assertEquals(listOf("Calm" to "Calm", "Wild" to "Wild", "Odd" to "Strange"), spec.options.single().choices.map { it.value to it.label })
    }

    /** An option with a line break in it would send the engine a second command. */
    @Test
    fun m372_nothingWithALineBreakIsSentToTheEngine() {
        val spec = AppContract.parse("""{"app": 1, "options": [{"name": "A\nquit", "kind": "switch"}, {"name": "B", "kind": "choice", "choices": ["Calm", "Wild\nquit"]}]}""")
        assertEquals(listOf("B"), spec.options.map { it.name })
        assertEquals(listOf("Calm"), spec.options.single().choices.map { it.value })
    }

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

    /** Else the trial refuses a good engine: it would have to say `brain ok` for a setting it was never sent. */
    @Test
    fun m045_aHiddenSettingAsksForNoBrain() {
        val spec = AppContract.parse("""{"app": 1, "options": [{"name": "A", "kind": "switch"},
            {"name": "Deep", "kind": "switch", "default": true, "needs_brain": [true], "only_if": {"A": true}}]}""")
        assertFalse(AppContract.sendsBrainValue(spec, AppContract.values(spec, emptyMap(), true), listOf("A", "Deep")))
        assertTrue(AppContract.sendsBrainValue(spec, AppContract.values(spec, mapOf("A" to "true"), true), listOf("A", "Deep")))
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

    @Test
    fun m164_theLongestMoodAnEngineMayGiveIsGivenBack() {
        val longest = "x".repeat(AppContract.MAX_KEEP)
        assertEquals(AppContract.FromEngine.Keep(longest), AppContract.read("info string app keep $longest"))
        assertEquals("app restore $longest", AppContract.restoreLine(longest))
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

    /** The words on the score's own line decide; only a score that stands alone is judged by the lines around it. */
    @Test
    fun m047_theWordsBesideAScoreDecide() {
        fun read(vararg lines: String) = GameResultReader.parseResultLines(lines.toList(), true)?.let { "${it.resultLabel}/${it.endedBy}" }
        assertEquals("Moodfish won/checkmate", read("1-0 checkmate"))
        assertEquals("Opponent won/time out", read("Game over, 0 - 1 on time", "Rematch"))
        assertNull("a series score, and the game before ended by checkmate", read("Friend 1 - 0 You", "Checkmate"))
    }

    @Test
    fun m095_anAbandonedGameIsNotAnAbortedOne() {
        val found = GameResultReader.parseResultLines(listOf("Game abandoned", "Rematch"), true)!!
        assertEquals("Abandoned/abandonment", "${found.resultLabel}/${found.endedBy}")
        assertFalse(found.aborted)
    }
}
