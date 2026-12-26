package com.chess.overlay

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

class NewBrainTest {
    private val tiny: (Long) -> Long = { if (it > 1000) 8L else it }   // the real files are 0.8 GB

    @Test
    fun allThreeFilesWholeOrTheOldBrainPlays() {
        val dir = createTempDirectory("allie").toFile()
        try {
            assertFalse(NewBrain.filesOk(dir, tiny))
            File(dir, "model.safetensors").writeText("weights of the model")
            File(dir, "look.safetensors").writeText("weights of the lookahead")
            assertFalse("strength.json is missing", NewBrain.filesOk(dir, tiny))
            File(dir, "strength.json").writeText("{\"levels\": []}")
            assertTrue(NewBrain.filesOk(dir, tiny))
            assertFalse("files far too small to be the real ones", NewBrain.filesOk(dir))
            File(dir, "look.safetensors").writeText("cut")
            assertFalse("a copy that was cut short", NewBrain.filesOk(dir, tiny))
            File(dir, "look.safetensors").delete()
            File(dir, "look.safetensors").mkdir()
            assertFalse("a folder of that name", NewBrain.filesOk(dir, tiny))
        } finally {
            dir.deleteRecursively()
        }
    }
}
