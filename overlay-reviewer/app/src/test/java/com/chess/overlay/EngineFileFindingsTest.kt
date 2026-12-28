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
}
