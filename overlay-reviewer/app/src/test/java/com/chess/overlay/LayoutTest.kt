package com.chess.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Widgets of Material 3 get no look and no touch under a Material 2 theme: up to 1.5.0 the AI chip's switch was neither drawn nor tappable. */
class LayoutTest {
    /** Gradle runs the tests in app/, verification/replay/run_replay.py --unit in the repo's folder. */
    private val res = generateSequence(File("").absoluteFile) { it.parentFile }
        .flatMap { d -> sequenceOf("src/main/res", "app/src/main/res", "overlay-reviewer/app/src/main/res").map { File(d, it) } }
        .first { it.isDirectory }

    @Test
    fun noMaterial3WidgetsUnderTheMaterial2Theme() {
        val theme = File(res, "values/themes.xml").readText()
        assertTrue("the theme changed: look at this test again", "parent=\"Theme.MaterialComponents" in theme)
        val bad = File(res, "layout").listFiles()!!.filter { f -> listOf("materialswitch.", "Widget.Material3", "Theme.Material3").any { it in f.readText() } }
        assertEquals(emptyList<String>(), bad.map { it.name })
    }

    @Test
    fun theColoursOfTheSettingsExist() {
        val used = Regex("@color/((?:setting|switch)_\\w+)").findAll(File(res, "layout/activity_main.xml").readText()).map { it.groupValues[1] }.toSet() +
            // The engine's settings are drawn in code.
            Regex("R\\.color\\.((?:setting|switch)_\\w+)").findAll(File("src/main/java/com/chess/overlay/MainActivity.kt").let { if (it.exists()) it else File(res.parentFile, "java/com/chess/overlay/MainActivity.kt") }.readText()).map { it.groupValues[1] }
        assertEquals(setOf("setting_text", "setting_button", "switch_thumb", "switch_track"), used)
        for (name in used) assertTrue(name, "state_enabled=\"false\"" in File(res, "color/$name.xml").readText())
    }
}
