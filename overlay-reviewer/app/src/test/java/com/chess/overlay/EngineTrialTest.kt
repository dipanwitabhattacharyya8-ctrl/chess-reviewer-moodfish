package com.chess.overlay

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

/** The trial against small stand-in engines in shell. */
class EngineTrialTest {
    private val dir = createTempDirectory("trial").toFile()
    private val pids = File(dir, "pids")
    private val timing = EngineTrial.Timing(startMs = 2_000, readyMs = 2_000, moveMs = 1_500, clockMoveMs = 1_500, endMs = 1_000)

    @After
    fun end() {
        dir.deleteRecursively()
    }

    private fun alive(pid: Long) = try {
        File("/proc/$pid/stat").readText().substringAfterLast(')').trim().first() != 'Z'
    } catch (_: Exception) {
        false
    }

    /** A UCI engine in shell; the named parts can be replaced. */
    private fun engine(
        start: String = "", commit: String = "abc1234", ready: String = "echo readyok", go: String = "echo bestmove e7e5",
        quit: String = "exit 0"
    ): EngineLaunch.Command {
        val script = File(dir, "engine.sh")
        script.writeText(
            """
            echo ${'$'}${'$'} >> ${pids.path}
            $start
            while read -r line; do
              case "${'$'}line" in
                uci) echo "info string build $commit of 2026-12-28"; echo "option name Brain type combo default Allie var Allie"; echo uciok ;;
                setoption*) echo "${'$'}line" >> ${File(dir, "sent").path} ;;
                isready) $ready ;;
                go*) $go ;;
                quit) $quit ;;
              esac
            done
            """.trimIndent() + "\n"
        )
        return EngineLaunch.Command(listOf("/bin/sh", script.path), mapOf("HOME" to dir.path))
    }

    private fun helper() = "sleep 60 & echo ${'$'}! >> ${pids.path}"

    private fun trial(command: EngineLaunch.Command, needsBrain: Boolean = false): TrialResult {
        val kill = { pid: Int -> ProcessHandle.of(pid.toLong()).ifPresent { it.destroyForcibly() } }
        val result = EngineTrial(timing, kill).run(command, "abc1234", { offered -> offered.map { "setoption name $it value Allie" } }, { needsBrain })
        Thread.sleep(100)
        val left = pids.takeIf { it.exists() }?.readLines().orEmpty().map { it.toLong() }.filter { alive(it) }
        assertEquals("processes left after $result", emptyList<Long>(), left)
        return result
    }

    private fun fails(why: String, command: EngineLaunch.Command, needsBrain: Boolean = false) {
        val result = trial(command, needsBrain)
        assertFalse(why, result.ok)
        assertTrue("${result.why} should say '$why'", result.why.contains(why))
    }

    @Test
    fun aGoodEnginePasses() {
        val result = trial(engine(start = helper(), quit = "kill ${'$'}!; exit 0"))
        assertTrue(result.why, result.ok)
        assertEquals("setoption name Brain value Allie", File(dir, "sent").readText().trim())
    }

    @Test
    fun aSilentOne() = fails("no uciok", engine(start = "${helper()}; sleep 30"))

    @Test
    fun oneThatDies() = fails("ended before", engine(start = helper(), ready = "exit 3"))

    @Test
    fun oneThatDiesBeforeAWord() = fails("ended before", EngineLaunch.Command(listOf("/bin/sh", "-c", "exit 1"), emptyMap()))

    @Test
    fun oneThatIsNotThere() = fails("couldn't be run", EngineLaunch.Command(listOf(File(dir, "none").path), emptyMap()))

    @Test
    fun anIllegalMove() = fails("isn't legal", engine(go = "echo bestmove e2e4"))

    @Test
    fun noMove() = fails("isn't legal", engine(go = "echo 'bestmove (none)'"))

    @Test
    fun theWrongCommit() = fails("names commit fff0000", engine(commit = "fff0000"))

    @Test
    fun tooSlow() = fails("no bestmove", engine(start = helper(), go = "sleep 4; echo bestmove e7e5"))

    @Test
    fun brainMissingThoughABrainOptionWasSent() =
        fails("says missing", engine(ready = "echo 'info string app brain missing no weights'; echo readyok"), needsBrain = true)

    @Test
    fun brainNotMentionedThoughABrainOptionWasSent() = fails("says nothing", engine(), needsBrain = true)

    @Test
    fun brainOk() {
        assertTrue(trial(engine(go = "echo 'info string app brain ok'; echo bestmove g8f6"), needsBrain = true).ok)
    }

    @Test
    fun aHelperThatStaysAfterQuitFailsAndIsKilled() = fails("stays after quit", engine(start = helper()))

    @Test
    fun theCommandForOwnAndInstalledEngines() {
        val native = File("/n")
        val own = EngineLaunch.of(native, File("/h"), null)
        assertEquals(listOf("/n/libstockfish.so"), own.command)
        assertEquals(mapOf("HOME" to "/h", "XDG_DATA_HOME" to "/h/data", "MOODFISH_APP" to "1", "MOODFISH_ENGINE_DIR" to "/n"), own.env)
        val folder = File(dir, "e")
        folder.mkdirs()
        val plain = EngineLaunch.of(native, File("/h"), folder, allieDir = File("/a"), maiaSock = "s", tasksetMask = "f")
        assertEquals(listOf("/system/bin/taskset", "f", "/n/libstockfish.so"), plain.command)
        assertEquals(File(folder, "engine.zip").path, plain.env["MOODFISH_ENGINE_ZIP"])
        assertEquals(folder.path, plain.env["MOODFISH_UPDATE_DIR"])
        assertEquals("/a", plain.env["MOODFISH_ALLIE_DIR"])
        assertEquals("s", plain.env["MOODFISH_MAIA_SOCK"])
        File(folder, "bin").mkdirs()
        File(folder, "bin/start").writeText("x")
        assertEquals(listOf("/system/bin/linker64", File(folder, "bin/start").path), EngineLaunch.of(native, File("/h"), folder).command)
    }
}
