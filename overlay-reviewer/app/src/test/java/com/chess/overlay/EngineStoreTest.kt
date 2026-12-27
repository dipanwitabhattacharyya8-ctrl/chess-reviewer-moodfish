package com.chess.overlay

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

class EngineStoreTest {
    private val dir = createTempDirectory("store").toFile()
    private val phone = Phone(dir)
    private val store = phone.store

    @After
    fun end() {
        dir.deleteRecursively()
    }

    private fun install(commit: String, at: Long, brain: String? = null): String {
        assertTrue(phone.install(Phone.engine(commit, at, brain = brain)).ok)
        return store.currentName()
    }

    private fun line(lost: Set<String> = emptySet()) = store.line(lost).map { it.name }

    @Test
    fun aNewPhonePlaysItsOwn() {
        assertEquals("own", store.currentName())
        assertEquals(listOf("own", "own"), line())
        assertEquals("own0000", store.inUse().commit)
        assertNull(store.previous())
    }

    @Test
    fun theLineIsCurrentTwicePreviousOwn() {
        val a = install("aaaaaaa", 2000)
        val b = install("bbbbbbb", 3000)
        assertEquals(listOf(b, b, a, "own"), line())
        assertEquals(listOf(a, a, "own"), line(setOf(b)))
        assertEquals(listOf("own", "own"), line(setOf(b, a)))
        assertEquals("own stays as the last resort", listOf("own", "own"), line(setOf(b, a, "own")))
        assertEquals("Moodfish bbbbbbb", store.inUse().title)
        assertEquals(a, store.previous()!!.name)
    }

    @Test
    fun twoSwapsUndoEachOther() {
        val a = install("aaaaaaa", 2000)
        val b = install("bbbbbbb", 3000)
        store.swap()
        assertEquals(a to b, store.currentName() to store.previousName())
        store.swap()
        assertEquals(b to a, store.currentName() to store.previousName())
    }

    @Test
    fun withoutAPreviousTheButtonGoesToOwnAndBack() {
        val a = install("aaaaaaa", 2000)
        File(phone.engines, "previous").delete()
        store.swap()
        assertEquals("own", store.currentName())
        assertEquals(listOf("own", "own", a), line())
        store.swap()
        assertEquals(a, store.currentName())
    }

    @Test
    fun threeStrikesPutItAsideForGood() {
        val a = install("aaaaaaa", 2000)
        val b = install("bbbbbbb", 3000)
        assertEquals(1, store.strike(b))
        assertEquals(2, store.strike(b))
        assertEquals("kept in its folder", 2, EngineStore(phone.engines, phone.brain, phone.ownZip).strikes(b))
        assertEquals(b, store.currentName())
        assertEquals(3, store.strike(b))
        assertEquals(a, store.currentName())
        assertNull("not offered any more", store.previousName())
        assertTrue(store.isAside(b))
        assertEquals(listOf(a, a, "own"), line())
        assertEquals("own gets none", 0, store.strike("own"))
    }

    @Test
    fun strikesClear() {
        val a = install("aaaaaaa", 2000)
        store.strike(a)
        store.clearStrikes(a)
        assertEquals(0, store.strikes(a))
    }

    @Test
    fun anEngineWhoseBrainIsGoneIsSkipped() {
        phone.pushBrain()
        val a = install("aaaaaaa", 2000, brain = "allie-2.2")
        val b = install("bbbbbbb", 3000)
        assertEquals(listOf(b, b, a, "own"), line())
        phone.brain.deleteRecursively()
        assertEquals(listOf(b, b, "own"), line())
        assertEquals("own", store.previous()!!.name)
    }

    @Test
    fun damagedFilesFallBackToOwn() {
        val a = install("aaaaaaa", 2000)
        File(phone.engines, "current").writeText("../../x\n")
        assertEquals("own", store.currentName())
        File(phone.engines, "current").writeText("$a\n")
        File(phone.engines, "$a/engine.zip").apply { setWritable(true); writeText("short") }
        assertEquals("own", store.inUse().name)
        File(phone.engines, "current").apply { delete(); mkdirs() }
        assertEquals("own", store.inUse().name)
        File(phone.engines, "last.json").writeText("{broken")
        assertNull(store.last())
    }

    @Test
    fun cleanUpTakesWhat16AndACutOffInstallationLeft() {
        val a = install("aaaaaaa", 2000)
        listOf("engine.zip", "engine.zip.bad", "strikes", "in.part", "in.zip").forEach { File(phone.engines, it).writeText("x") }
        File(phone.engines, "123-abc-000000.part").mkdirs()
        File(phone.engines, "123-abc-000000").mkdirs()
        store.cleanUp()
        assertEquals(listOf(a, "current", "in.zip", "last.json", "previous").sorted(), phone.engines.list()!!.sorted())
    }

    @Test
    fun aBrainExchangeCutOffBetweenTheRenamesKeepsTheOldOne() {
        phone.pushBrain()
        assertTrue(phone.brain.renameTo(File(phone.brain.path + ".old")))
        File(phone.brain.path + ".part").mkdirs()
        assertEquals("allie-2.2", store.brainId())
        store.cleanUp()
        assertEquals("allie-2.2", store.brainId())
        assertTrue(phone.brain.isDirectory)
        assertFalse(File(phone.brain.path + ".part").exists())
    }

    @Test
    fun twoFailuresWithinTwentyMovesLoseTheEngineForTheRun() {
        val run = RunFailures()
        assertFalse(run.failed("a"))
        repeat(19) { run.moved("a") }
        assertTrue(run.failed("a"))
        assertEquals(setOf("a"), run.lost)
        assertFalse("told once", run.failed("a"))
    }

    @Test
    fun failuresFarApartDoNot() {
        val run = RunFailures()
        assertFalse(run.failed("a"))
        repeat(20) { run.moved("a") }
        assertFalse(run.failed("a"))
        assertFalse("another engine's failure is its own", run.failed("b"))
        assertTrue("a failed start twice in one turn", run.failed("b"))
        assertEquals(setOf("b"), run.lost)
    }

    @Test
    fun twentyGoodMovesInARowClearTheStrikes() {
        val run = RunFailures()
        repeat(19) { assertFalse(run.moved("a")) }
        run.failed("a")
        repeat(19) { assertFalse(run.moved("a")) }
        assertTrue(run.moved("a"))
        assertFalse(run.moved("a"))
    }
}
