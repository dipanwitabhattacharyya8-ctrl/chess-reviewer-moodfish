package com.chess.overlay

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

/** Faults in the handling of engine files, found by helper "Gemini F" (findings GF-*). */
class EngineFileFindingsTest {
    private val dirs = ArrayList<File>()
    private fun tmp() = createTempDirectory("gf").toFile().also { dirs.add(it) }

    @After
    fun end() {
        dirs.forEach { it.deleteRecursively() }
    }

    @Test
    fun gf1_failedTrialOnReinstallKeepsStrikes() {
        val phone = Phone(tmp())
        val a = Phone.engine("aaaaaaa", 2000)
        assertTrue(phone.install(a).ok)
        val aId = phone.store.currentName()
        assertTrue(phone.install(Phone.engine("bbbbbbb", 3000)).ok)
        assertEquals(1, phone.store.strike(aId))
        assertEquals(2, phone.store.strike(aId))
        phone.trialResult = TrialResult(false, "no move")
        val out = phone.install(a, ask = { true })
        assertFalse(out.ok)
        assertEquals(EngineInstaller.FAILED_TRIAL, out.sentence)
        assertEquals("a refused reinstall must not erase strikes", 2, phone.store.strikes(aId))
    }

    /** `app` and `format` that are no whole number, or one an Int can't hold, must not wrap round to something allowed. */
    @Test
    fun gf2_gf4_anUnreadableAppOrFormatIsRefusedAsTooNew() {
        val phone = Phone(tmp())
        val zip = Phone.zip(linkedMapOf("BUILD.json" to "{}".toByteArray()))
        for (field in listOf("app", "format")) {
            for (v in listOf("2147483648", "4294967296", "4294967297", "\"2\"", "1.9", "true")) {
                val manifest = "{\"moodfish\":\"engine\",\"format\":1,\"app\":1,\"commit\":\"abc1234\",\"at\":2000,\"files\":{\"engine.zip\":[${zip.size},\"${Phone.sha(zip)}\"]}}"
                    .replace("\"$field\":1", "\"$field\":$v")
                val out = phone.install(Phone.zip(linkedMapOf(Manifest.FILE to manifest.toByteArray(), "engine.zip" to zip)))
                assertFalse("$field=$v must be refused", out.ok)
                assertEquals("$field=$v", EngineInstaller.TOO_NEW, out.sentence)
            }
        }
    }
}
