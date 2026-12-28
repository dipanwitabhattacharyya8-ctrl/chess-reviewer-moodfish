package com.chess.overlay

import org.junit.After
import org.junit.Assert.assertEquals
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
}
