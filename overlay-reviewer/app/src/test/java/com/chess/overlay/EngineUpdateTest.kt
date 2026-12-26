package com.chess.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.createTempDirectory

class EngineUpdateTest {
    private val own = EngineUpdate.Build("9633549", 1_766_750_000L, "0123456789abcdef")

    private fun zip(file: File, name: String, text: String) {
        ZipOutputStream(file.outputStream()).use {
            it.putNextEntry(ZipEntry(name))
            it.write(text.toByteArray())
            it.closeEntry()
        }
    }

    private fun inFolder(test: (File) -> Unit) {
        val dir = createTempDirectory("engine").toFile()
        try {
            test(dir)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun onlyALaterEngineForTheSameNativePartsIsUsed() {
        assertTrue(EngineUpdate.usable(own, own.copy(commit = "abc1234", at = own.at + 1)))
        assertFalse("the same age", EngineUpdate.usable(own, own.copy()))
        assertFalse("older", EngineUpdate.usable(own, own.copy(at = own.at - 1)))
        assertFalse("made for another app", EngineUpdate.usable(own, own.copy(at = own.at + 1, native = "f".repeat(16))))
        assertFalse("no update", EngineUpdate.usable(own, null))
        assertFalse("the app's own says nothing", EngineUpdate.usable(null, own))
    }

    @Test
    fun buildIsReadFromTheZip() = inFolder { dir ->
        val file = File(dir, "engine.zip")
        zip(file, "BUILD.json", "{\"commit\": \"9633549\", \"at\": 1766750000, \"native\": \"0123456789abcdef\"}")
        assertEquals(own, EngineUpdate.read(file))
    }

    @Test
    fun aMissingOrDamagedFileSaysNothing() = inFolder { dir ->
        val file = File(dir, "engine.zip")
        assertNull("missing", EngineUpdate.read(file))
        file.writeText("not a zip")
        assertNull("not a zip", EngineUpdate.read(file))
        zip(file, "BUILD.json", "{\"commit\": \"9633549\", \"at\": 1766750000, \"native\": \"0123456789abcdef\"}")
        file.writeBytes(file.readBytes().copyOf(file.length().toInt() / 2))
        assertNull("cut short", EngineUpdate.read(file))
        zip(file, "other.txt", "x")
        assertNull("no BUILD.json", EngineUpdate.read(file))
        zip(file, "BUILD.json", "{\"commit\": \"9633549\", \"native\": \"0123456789abcdef\"}")
        assertNull("no time", EngineUpdate.read(file))
    }

    @Test
    fun theLabelNamesCommitAndDay() {
        val label = EngineUpdate.label(own)
        assertTrue(label, label.matches(Regex("Engine 9633549, 2[567] Dec 2025")))
    }

    @Test
    fun strikesCountUpUntilCleaned() = inFolder { dir ->
        assertEquals(1, EngineUpdate.strike(dir))
        assertEquals(2, EngineUpdate.strike(File(dir.path)))   // kept in the file, not in the object
        File(dir, "strikes").writeText("garbage")
        assertEquals("a damaged file counts as none", 1, EngineUpdate.strike(dir))
        EngineUpdate.clean(dir)
        assertEquals(1, EngineUpdate.strike(dir))
    }

    @Test
    fun rejectPutsTheZipAsideAndForgetsTheStrikes() = inFolder { dir ->
        File(dir, "engine.zip").writeText("new")
        File(dir, "engine.zip.bad").writeText("old")
        EngineUpdate.strike(dir)
        EngineUpdate.reject(dir)
        assertFalse(File(dir, "engine.zip").exists())
        assertEquals("new", File(dir, "engine.zip.bad").readText())
        assertEquals(1, EngineUpdate.strike(dir))
    }
}
