package com.chess.overlay

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** GE-1: THIRD_PARTY_NOTICES.md must match what Moodfish 2.0.1 ships and what the Licences card names. */
class NoticesConsistencyTest {
    private val main = generateSequence(File("").absoluteFile) { it.parentFile }
        .flatMap { d -> sequenceOf("src/main", "app/src/main", "overlay-reviewer/app/src/main").map { File(d, it) } }
        .first { it.isDirectory }

    @Test
    fun noticesDescribeMoodfish200Components() {
        val notices = File(main, "assets/licenses/THIRD_PARTY_NOTICES.md").readText()
        val layout = File(main, "res/layout/activity_main.xml").readText()
        val qnn = File(main, "java/com/chess/overlay/MaiaQnnServer.kt").readText()

        assertTrue("activity_main.xml names Maia-3 79M", "Maia-3 79M" in layout)
        assertTrue("MaiaQnnServer loads libmaia3_79m.so", "libmaia3_79m.so" in qnn)
        assertTrue("THIRD_PARTY_NOTICES.md must mention Maia-3 79M", "79M" in notices || "libmaia3_79m.so" in notices)
        assertTrue("THIRD_PARTY_NOTICES.md must mention libmaia_qnn_jni.so", "libmaia_qnn_jni.so" in notices)
        assertFalse("THIRD_PARTY_NOTICES.md still calls itself Engine v3", "Moodfish Android Engine v3" in notices)
        assertFalse(
            "THIRD_PARTY_NOTICES.md falsely claims PC tables are excluded from APK 2.0.1",
            "are **not** included in this package" in notices
        )
    }
}
