package com.chess.overlay

import com.chess.overlay.AppContract.BrainState
import com.chess.overlay.AppContract.FromEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class AppContractTest {
    private val json = """
        {"app": 1, "name": "Moodfish 4.1", "new_thing": 3,
         "options": [
          {"name": "Brain", "kind": "choice", "label": "Brain", "choices": [["Allie", "New"], ["Classic", "Old"]],
           "default": "Allie", "needs_brain": ["Allie"]},
          {"name": "Colour", "kind": "colour picker", "default": "red"},
          {"name": "Moods", "kind": "switch", "label": "Moods", "default": true},
          {"name": "Mode", "kind": "choice", "label": "Style", "choices": [["Calm", "Calm"], ["Persistent", "Persistent"]],
           "default": "Calm", "only_if": {"Brain": "Classic"}},
          {"name": "Sharpness", "kind": "number", "min": 0, "max": 100, "step": 10, "default": 50}],
         "limits": {"start_s": 5, "ready_s": 1000}}
    """
    private val spec = AppContract.parse(json)
    private val advertised = listOf("UCI_LimitStrength", "UCI_Elo", "Board Delay", "brain", "Moods", "Mode", "Sharpness")

    @Test
    fun appJsonIsReadAndUnknownKindsAreSkipped() {
        assertEquals("Moodfish 4.1", spec.name)
        assertTrue(spec.speaksApp)
        assertEquals(listOf("Brain", "Moods", "Mode", "Sharpness"), spec.options.map { it.name })
        assertEquals("limits are held between 10 and 300 s", AppContract.Limits(10, 300), spec.limits)
    }

    @Test
    fun noneOrBrokenMeansTheBuiltInList() {
        assertSame(AppContract.BUILT_IN, AppContract.parse(null))
        assertSame(AppContract.BUILT_IN, AppContract.parse("{\"options\": [{"))
        assertSame(AppContract.BUILT_IN, AppContract.parse("nonsense"))
        assertFalse(AppContract.BUILT_IN.speaksApp)
        assertEquals(listOf("Brain", "Mode"), AppContract.BUILT_IN.options.map { it.name })
    }

    @Test
    fun aKeptValueThatIsGoneBecomesTheDefaultAndNumbersAreHeld() {
        val v = AppContract.values(spec, mapOf("Mode" to "Wild", "Sharpness" to "977", "Moods" to "perhaps", "Gone" to "x"), true)
        assertEquals("Calm", v.getValue("Mode").value)
        assertEquals("100", v.getValue("Sharpness").value)
        assertEquals("true", v.getValue("Moods").value)
        assertNull(v["Gone"])
        assertEquals("30", AppContract.values(spec, mapOf("Sharpness" to "34"), true).getValue("Sharpness").value)
        assertEquals("0", AppContract.values(spec, mapOf("Sharpness" to "-3"), true).getValue("Sharpness").value)
    }

    @Test
    fun withoutABrainTheStandInCountsEverywhereAndHisChoiceStays() {
        val kept = mapOf("Brain" to "Allie")
        val without = AppContract.values(spec, kept, brainThere = false)
        assertEquals("Classic", without.getValue("Brain").value)
        assertTrue(without.getValue("Brain").heldBackForBrain)
        assertTrue("only_if follows", without.getValue("Mode").shown)
        assertTrue(AppContract.classicBrain(without, advertised))
        assertFalse(AppContract.sendsBrainValue(spec, without, advertised))
        val with = AppContract.values(spec, kept, brainThere = true)
        assertFalse(with.getValue("Mode").shown)
        assertFalse(AppContract.classicBrain(with, advertised))
        assertTrue(AppContract.sendsBrainValue(spec, with, advertised))
        assertTrue("an engine that offers no brain", AppContract.classicBrain(with, listOf("Mode")))
        assertEquals("Allie", kept["Brain"])
    }

    @Test
    fun setOptionLinesForWhatTheEngineListsInItsSpelling() {
        val v = AppContract.values(spec, mapOf("Moods" to "false"), true)
        assertEquals(
            listOf(
                "setoption name UCI_LimitStrength value true", "setoption name UCI_Elo value 1200",
                "setoption name brain value Allie", "setoption name Moods value false",
                "setoption name Sharpness value 50", "setoption name Board Delay value 2300"
            ),
            AppContract.setOptions(spec, v, advertised, 1200, false, 2300)
        )
        assertEquals(
            listOf("setoption name UCI_LimitStrength value false"),
            AppContract.setOptions(spec, v, listOf("UCI_LimitStrength", "UCI_Elo"), 1200, true, 2300)
        )
    }

    @Test
    fun theEnginesAppLines() {
        assertEquals(FromEngine.Brain(BrainState.OK, ""), AppContract.read("info string app brain ok"))
        assertEquals(FromEngine.Brain(BrainState.FAILED, "no weights"), AppContract.read("info string app brain failed no weights"))
        assertEquals(FromEngine.Status("calm"), AppContract.read("info string app status calm"))
        assertEquals(120, (AppContract.read("info string app status " + "x".repeat(500)) as FromEngine.Status).text.length)
        assertEquals(FromEngine.Keep("a b c"), AppContract.read("info string app keep a b c"))
        assertNull(AppContract.read("info string app keep " + "x".repeat(8001)))
        assertNull(AppContract.read("info string app dance now"))
        assertNull(AppContract.read("info string app brain perhaps"))
        assertNull(AppContract.read("info string resign"))
        assertNull(AppContract.read("app brain ok"))
    }

    @Test
    fun theAppsLines() {
        assertEquals("app result win checkmate", AppContract.resultLine(AppContract.Outcome.WIN, "checkmate"))
        assertEquals("app result loss unknown", AppContract.resultLine(AppContract.Outcome.LOSS, "boredom"))
        assertEquals("app restore {1 2}", AppContract.restoreLine("{1 2}"))
        assertNull(AppContract.restoreLine(null))
        assertNull(AppContract.restoreLine("a\nb"))
        assertNull(AppContract.restoreLine("x".repeat(8001)))
    }

    @Test
    fun resultsAndMemoryAreCutToTheirNamesForEvents() {
        assertEquals(">>> app result", AppContract.forEvents(">>> app result win time"))
        assertEquals(">>> app result", AppContract.forEvents(">>> app result none"))
        assertEquals(">>> app restore", AppContract.forEvents(">>> app restore secret"))
        assertEquals("<<< info string app keep", AppContract.forEvents("<<< info string app keep secret"))
        assertEquals("app restore", AppContract.forEvents("app restore secret"))
        assertEquals(">>> app resumed", AppContract.forEvents(">>> app resumed"))
        assertEquals("<<< info string app status tired", AppContract.forEvents("<<< info string app status tired"))
    }

    @Test
    fun theSettingsOf16() {
        val old = mapOf<String, Any?>(
            "moodfish_mode" to "Persistent", "moodfish_new_brain" to false, "moodfish_moods" to false,
            "moodfish_elo" to 1500, "moodfish_ai_chip" to true
        )
        assertEquals(mapOf("Mode" to "Persistent", "Brain" to "Classic", "Moods" to "false"), AppContract.settingsFrom16(old))
        assertEquals("the new brain wanted is the default anyway", emptyMap<String, String>(), AppContract.settingsFrom16(mapOf("moodfish_new_brain" to true)))
        assertEquals(emptyMap<String, String>(), AppContract.settingsFrom16(emptyMap()))
    }
}
