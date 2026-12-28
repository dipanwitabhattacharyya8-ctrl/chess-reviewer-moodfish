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
}
