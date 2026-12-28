package com.chess.overlay

import android.content.Context
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

/**
 * FA-2. The trial of a new engine is run "with the command, environment and options of a real start" (LAST-APP.md
 * section 4, step 4), and the engine's `limits` "replace the app's own waiting times" (section 5). So the trial has to
 * wait for `uciok` and the first `readyok` as long as every real start will, no longer and no shorter. Here the whole
 * way is run as the app runs it: [Engines.installer], with a UCI engine in shell in the launcher's place.
 */
class TrialLimitsTest {
    private val dir = createTempDirectory("limits").toFile()
    private val phoneBefore = Context.phone

    @After
    fun end() {
        Context.phone = phoneBefore
        Engines.forgetSeen()
        dir.deleteRecursively()
    }

    /** A phone whose launcher needs [seconds] before it says a word, as a slow start does. */
    private fun phoneWithASlowStart(seconds: Int): Context {
        val lib = File(dir, "lib").apply { mkdirs() }
        Context.phone = Context.Phone().apply {
            filesDir = File(dir, "files").apply { mkdirs() }
            app.nativeLibraryDir = lib.path
        }
        File(lib, "libstockfish.so").apply {
            writeText(
                """
                #!/bin/sh
                sleep $seconds
                while read -r line; do
                  case "${'$'}line" in
                    uci) echo "info string build abc1234 of 2026-12-28"; echo uciok ;;
                    isready) echo readyok ;;
                    go*) echo "bestmove e7e5" ;;
                    quit) exit 0 ;;
                  esac
                done
                """.trimIndent() + "\n"
            )
            setExecutable(true)
        }
        return Context()
    }

    private fun install(context: Context, startS: Int, readyS: Int): EngineInstaller.Outcome {
        val appJson = """{"app": 1, "name": "Slow", "options": [], "limits": {"start_s": $startS, "ready_s": $readyS}}"""
        val file = File(dir, "download.zip").apply { writeBytes(Phone.engine("abc1234", 2000, appJson = appJson)) }
        return Engines.installer(context).install(EngineInstaller.Way.BUTTON, file)
    }

    /** Its file gives it 10 s to say `uciok` at every start and it needs 13: it will never play, so it must not pass. */
    @Test
    fun anEngineSlowerThanItsOwnLimitDoesNotPassTheTrial() {
        val context = phoneWithASlowStart(13)
        val outcome = install(context, startS = 10, readyS = 10)
        assertFalse("it passed the trial and is the current engine, though every real start gives up on it after 10 s: ${outcome.sentence}", outcome.ok)
        assertEquals(EngineInstaller.FAILED_TRIAL, outcome.sentence)
        assertEquals(EngineStore.OWN, Engines.store(context).currentName())
    }

    /**
     * The other way round, and the one that blocks an update: its file says it needs up to 100 s, it needs 63, and
     * every real start would wait. Takes over a minute, so only with MOODFISH_LONG_TESTS set.
     */
    @Test
    fun anEngineThatSaysItStartsSlowlyIsGivenThatTimeInTheTrial() {
        assumeTrue(System.getenv("MOODFISH_LONG_TESTS") != null)
        val context = phoneWithASlowStart(63)
        val outcome = install(context, startS = 100, readyS = 100)
        assertTrue("refused, though its own limit of 100 s covers its 63 s: ${outcome.sentence} (${outcome.detail})", outcome.ok)
    }
}
