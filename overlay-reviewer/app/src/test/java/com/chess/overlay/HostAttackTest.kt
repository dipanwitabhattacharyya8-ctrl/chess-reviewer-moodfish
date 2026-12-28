package com.chess.overlay

import android.content.Context
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

/**
 * Attacks on the host of engine files (LAST-APP.md sections 4 and 5), by helper "Fable A" of 28 December 2026: states a
 * careful enemy, a dying phone or a future engine could bring about. Each test says what the plan promises there.
 */
class HostAttackTest {
    private val dirs = ArrayList<File>()
    private fun tmp() = createTempDirectory("attack").toFile().also { dirs.add(it) }
    private val phoneBefore = Context.phone

    @After
    fun end() {
        Context.phone = phoneBefore
        dirs.forEach { it.deleteRecursively() }
    }

    private fun Phone.put(commit: String, at: Long, brain: String? = null): String {
        assertTrue(install(Phone.engine(commit, at, brain = brain)).ok)
        return store.currentName()
    }

    private fun Phone.line() = store.line().map { it.name }

    // ----- the third strike ---------------------------------------------------------------------------------------

    @Test
    fun theThirdStrikeWhileThePreviousIsOwn() {
        val p = Phone(tmp())
        val a = p.put("aaaaaaa", 2000)
        assertEquals("own", p.store.previousName())
        repeat(3) { p.store.strike(a) }
        assertEquals("own", p.store.currentName())
        assertNull(p.store.previousName())
        assertEquals(listOf("own", "own"), p.line())
        assertNull("nothing to go back to", p.store.previous())
    }

    @Test
    fun theThirdStrikeWhileThePreviousIsTheSameAsTheCurrent() {
        val p = Phone(tmp())
        val a = p.put("aaaaaaa", 2000)
        File(p.engines, "previous").writeText("$a\n")
        assertEquals(listOf(a, a, "own"), p.line())
        repeat(3) { p.store.strike(a) }
        assertEquals("own", p.store.currentName())
        assertEquals(listOf("own", "own"), p.line())
    }

    @Test
    fun theThirdStrikeOfThePreviousLeavesTheCurrent() {
        val p = Phone(tmp())
        val a = p.put("aaaaaaa", 2000)
        val b = p.put("bbbbbbb", 3000)
        repeat(3) { p.store.strike(a) }
        assertEquals(b, p.store.currentName())
        assertNull(p.store.previousName())
        assertEquals(listOf(b, b, "own"), p.line())
        assertEquals("own", p.store.previous()?.name)
    }

    @Test
    fun anEnginePutAsideIsNotOfferedAndCanBeInstalledAgain() {
        val p = Phone(tmp())
        val a = p.put("aaaaaaa", 2000)
        val b = p.put("bbbbbbb", 3000)
        repeat(3) { p.store.strike(b) }
        assertEquals(a, p.store.currentName())
        assertFalse(b in p.line())
        assertEquals("own", p.store.previous()?.name)
        // He chooses the same file again: it gets a new chance, without its strikes.
        assertTrue(p.install(Phone.engine("bbbbbbb", 3000)).ok)
        assertEquals(b, p.store.currentName())
        assertEquals(a, p.store.previousName())
        assertEquals(0, p.store.strikes(b))
        assertFalse(p.store.isAside(b))
    }

    // ----- names of folders that are gone or half there --------------------------------------------------------------

    @Test
    fun aCurrentThatIsGoneOrHalfThereLetsThePreviousPlay() {
        for (half in listOf(false, true)) {
            val p = Phone(tmp())
            val a = p.put("aaaaaaa", 2000)
            val b = p.put("bbbbbbb", 3000)
            if (half) File(p.engines, "$b/engine.zip").delete() else File(p.engines, b).deleteRecursively()
            assertEquals(listOf(a, a, "own"), p.line())
            assertEquals(a, p.store.inUse().name)
            p.store.cleanUp()
            assertNotNull("the clean-up took the engine that plays", p.store.entry(a))
        }
    }

    @Test
    fun aPreviousThatIsGoneIsSkipped() {
        val p = Phone(tmp())
        val a = p.put("aaaaaaa", 2000)
        val b = p.put("bbbbbbb", 3000)
        File(p.engines, a).deleteRecursively()
        assertEquals(listOf(b, b, "own"), p.line())
        assertEquals("own", p.store.previous()?.name)
        p.store.swap()
        assertEquals("own", p.store.currentName())
        assertEquals(b, p.store.previousName())
        p.store.swap()
        assertEquals(b, p.store.currentName())
    }

    /**
     * FA-4. `current` names a folder that is half there, so the engine before plays (see above). Then a new engine is
     * installed. "`previous` = `current`" (section 4, step 5) can't mean the broken one: the engine that played until
     * now has to stay as the one to go back to, not the APK's own of 2026.
     */
    @Test
    fun installingOverABrokenCurrentKeepsTheEngineThatPlayed() {
        val p = Phone(tmp())
        val a = p.put("aaaaaaa", 2000)
        val b = p.put("bbbbbbb", 3000)
        File(p.engines, "$b/engine.zip").delete()
        assertEquals("the engine that plays before the installation", a, p.store.inUse().name)
        assertTrue(p.install(Phone.engine("ccccccc", 4000)).ok)
        val c = p.store.currentName()
        assertTrue(c.contains("ccccccc"))
        assertEquals("the engine that played until now is the one to go back to", a, p.store.previousName())
        assertNotNull(p.store.entry(a))
    }

    // ----- the brain --------------------------------------------------------------------------------------------

    @Test
    fun aBrainFileCutOffLeavesTheOldBrain() {
        val p = Phone(tmp())
        assertTrue(p.install(Phone.brainFile("allie-2.2", "weights")).ok)
        val whole = Phone.brainFile("allie-3", "new weights")
        for (cut in listOf(whole.size / 2, whole.size - 1)) {
            val outcome = p.install(whole.copyOf(cut))
            assertFalse(outcome.ok)
            assertEquals("allie-2.2", p.store.brainId())
            assertEquals("weights", File(p.brain, "model.safetensors").readText())
        }
        assertTrue(p.root.walk().none { it.name.endsWith(".part") || it.name.endsWith(".old") })
    }

    @Test
    fun aNewBrainMakesTheEngineThatNeedsTheOldOneStepAside() {
        val p = Phone(tmp())
        assertTrue(p.install(Phone.brainFile("allie-2.2", "weights")).ok)
        val a = p.put("aaaaaaa", 2000, brain = "allie-2.2")
        assertTrue(p.install(Phone.brainFile("allie-3", "new")).ok)
        assertEquals(listOf("own", "own"), p.line())
        // Its name stays, so it plays again once its brain is back.
        assertEquals(a, p.store.currentName())
        assertTrue(p.install(Phone.brainFile("allie-2.2", "weights")).ok)
        assertEquals(listOf(a, a, "own"), p.line())
    }

    // ----- two at once ------------------------------------------------------------------------------------------

    @Test
    fun twoInstallationsAtOnceEndWithOneWholeEngineEach() {
        val p = Phone(tmp())
        val a = File(p.root, "a.zip").apply { writeBytes(Phone.engine("aaaaaaa", 2000)) }
        val b = File(p.root, "b.zip").apply { writeBytes(Phone.engine("bbbbbbb", 3000)) }
        val outcomes = java.util.Collections.synchronizedList(ArrayList<EngineInstaller.Outcome>())
        val threads = listOf(a, b).map { f -> Thread { outcomes.add(p.installer.install(EngineInstaller.Way.BUTTON, f, ask = { true })) }.apply { start() } }
        threads.forEach { it.join(20_000) }
        assertEquals(2, outcomes.size)
        assertTrue("$outcomes", outcomes.all { it.ok })
        val names = listOfNotNull(p.store.currentName(), p.store.previousName())
        assertEquals(2, names.size)
        for (n in names) assertNotNull("$n isn't whole", p.store.entry(n))
        assertTrue(p.engines.list().orEmpty().none { it.endsWith(".part") || it.endsWith(".tmp") || it == "next" })
    }

    // ----- limits and settings ------------------------------------------------------------------------------------

    @Test
    fun limitsOutOfRangeAreHeldBetween10And300() {
        fun limits(json: String) = AppContract.parse("""{"app": 1, "options": [], "limits": $json}""").limits
        assertEquals(AppContract.Limits(10, 300), limits("""{"start_s": -5, "ready_s": 1000000000}"""))
        assertEquals(AppContract.Limits(10, 10), limits("""{"start_s": 0, "ready_s": 0.5}"""))
        assertEquals(AppContract.Limits(60, 120), limits("""{"start_s": "soon", "ready_s": null}"""))
        assertEquals(AppContract.Limits(60, 120), limits("""[1, 2]"""))
        assertEquals(AppContract.Limits(300, 300), limits("""{"start_s": 1e30, "ready_s": 9223372036854775807}"""))
    }

    @Test
    fun theSettingsOf16AreTakenOverOnceAndNeverOverHisNewChoice() {
        Context.phone = Context.Phone().apply { filesDir = tmp() }
        val context = Context()
        Context.phone.prefs.putAll(mapOf("moodfish_mode" to "Persistent", "moodfish_new_brain" to false, "moodfish_moods" to false, "moodfish_elo" to 1500))
        assertEquals(mapOf("Mode" to "Persistent", "Brain" to "Classic", "Moods" to "false"), PreferencesManager.getPendingConfig(context).settings)
        assertEquals(1500, PreferencesManager.getPendingConfig(context).elo)
        PreferencesManager.setEngineSetting(context, "Brain", "Allie")
        PreferencesManager.setEngineSetting(context, "Moods", "true")
        // The keys of 1.6 are still there; a second look must not bring them back.
        repeat(2) {
            assertEquals(mapOf("Mode" to "Persistent", "Brain" to "Allie", "Moods" to "true"), PreferencesManager.getPendingConfig(context).settings)
        }
        // Even if the mark that it was done got lost, his newer choice wins.
        Context.phone.prefs.remove("settings_from_1_6")
        assertEquals(mapOf("Mode" to "Persistent", "Brain" to "Allie", "Moods" to "true"), PreferencesManager.getPendingConfig(context).settings)
    }

    @Test
    fun aSettingThatNeedsTheBrainWhenThereIsNone() {
        val spec = AppContract.parse(
            """{"app": 1, "options": [
              {"name": "Brain", "kind": "choice", "choices": [["Allie", "New"], ["Classic", "Old"]], "default": "Allie", "needs_brain": ["Allie"]},
              {"name": "Deep", "kind": "switch", "default": true, "needs_brain": [true]},
              {"name": "Mode", "kind": "choice", "choices": ["Calm", "Persistent"], "only_if": {"Brain": "Classic"}}]}"""
        )
        val offered = listOf("Brain", "Deep", "Mode")
        val none = AppContract.values(spec, mapOf("Brain" to "Allie", "Deep" to "true"), brainThere = false)
        assertEquals("Classic", none.getValue("Brain").value)
        assertEquals("false", none.getValue("Deep").value)
        assertTrue(none.getValue("Mode").shown)
        assertFalse(AppContract.sendsBrainValue(spec, none, offered))
        assertTrue(AppContract.classicBrain(none, offered))
        val lines = AppContract.setOptions(spec, none, offered, 1500, false, 0)
        assertTrue("$lines", lines.containsAll(listOf("setoption name Brain value Classic", "setoption name Deep value false", "setoption name Mode value Calm")))
        val there = AppContract.values(spec, mapOf("Brain" to "Allie", "Deep" to "true"), brainThere = true)
        assertTrue(AppContract.sendsBrainValue(spec, there, offered))
        assertFalse(there.getValue("Mode").shown)
    }

    @Test
    fun anEngineWithoutAppJsonAfterOneWithItKeepsHisChoicesByName() {
        val kept = mapOf("Brain" to "Classic", "Mode" to "Persistent", "Moods" to "false", "Gone" to "7")
        val values = AppContract.values(AppContract.BUILT_IN, kept, brainThere = true)
        assertEquals(setOf("Brain", "Mode"), values.keys)
        assertEquals("Persistent", values.getValue("Mode").value)
        val lines = AppContract.setOptions(AppContract.BUILT_IN, values, listOf("Brain", "Mode", "Moods", "UCI_Elo"), 1500, false, 0)
        assertEquals(listOf("setoption name UCI_Elo value 1500", "setoption name Brain value Classic", "setoption name Mode value Persistent"), lines)
    }

    // ----- what the engine says -------------------------------------------------------------------------------------

    @Test
    fun aKeepLineOver8000CharactersIsLeftOutAndNonsenseIsIgnored() {
        assertEquals(AppContract.FromEngine.Keep("x".repeat(8000)), AppContract.read("info string app keep " + "x".repeat(8000)))
        assertNull(AppContract.read("info string app keep " + "x".repeat(8001)))
        assertNull(AppContract.restoreLine("x".repeat(8001)))
        assertNull(AppContract.restoreLine("a\nquit"))
        for (line in listOf("", "info string app", "info string app ", "info string app keep", "info string appkeep x", "INFO STRING APP KEEP x",
            "info string app brain", "info string app brain maybe", "\u0000", "x".repeat(100_000), "info string app status " + "s".repeat(100_000)).dropLast(1)) {
            assertNull(line.take(40), AppContract.read(line))
        }
        assertEquals(120, (AppContract.read("info string app status " + "s".repeat(100_000)) as AppContract.FromEngine.Status).text.length)
    }

    /** A megabyte without a line's end, bytes that are no text, empty lines: the trial reads past them. */
    @Test
    fun anEngineThatPrintsNonsenseAndAVeryLongLineStillPassesItsTrial() {
        val dir = tmp()
        val script = File(dir, "engine.sh")
        script.writeText(
            """
            head -c 1000000 /dev/zero | tr '\0' x; echo
            printf '\377\376\001 no text\n\n\n   \ninfo string app keep\ninfo string app brain\nuciok not\n'
            while read -r line; do
              case "${'$'}line" in
                uci) echo "info string build abc1234 of 2026-12-28"; echo uciok ;;
                isready) head -c 300000 /dev/zero | tr '\0' y; echo; echo readyok ;;
                go*) echo "info string app status ${'$'}(head -c 5000 /dev/zero | tr '\0' z)"; echo "bestmove e7e5 ponder e2e4" ;;
                quit) exit 0 ;;
              esac
            done
            """.trimIndent() + "\n"
        )
        val timing = EngineTrial.Timing(startMs = 5_000, readyMs = 5_000, moveMs = 3_000, clockMoveMs = 3_000, endMs = 2_000)
        val kill = { pid: Int -> ProcessHandle.of(pid.toLong()).ifPresent { it.destroyForcibly() } }
        val result = EngineTrial(timing, kill).run(EngineLaunch.Command(listOf("/bin/sh", script.path), mapOf("HOME" to dir.path)), "abc1234")
        assertTrue(result.why, result.ok)
    }

    @Test
    fun failuresAfterTwentyGoodMovesStillLoseTheEngineWhenTheyComeClose() {
        val run = RunFailures()
        repeat(25) { run.moved("a") }
        assertFalse(run.failed("a"))
        repeat(19) { run.moved("a") }
        assertTrue("two failures 19 moves apart", run.failed("a"))
        assertEquals(setOf("a"), run.lost)
    }
}
