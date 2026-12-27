package com.chess.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch

class InstallationTest {
    private val offer = EngineInstaller.Offer("Moodfish 4.1", 1L, emptyList(), brain = false, older = false)

    private fun await(what: () -> Boolean) {
        val until = System.currentTimeMillis() + 5_000
        while (!what()) {
            assertTrue("it never happened", System.currentTimeMillis() < until)
            Thread.sleep(5)
        }
    }

    @Test
    fun onlyOneRunsAndItsOutcomeStaysUntilRead() {
        val installation = Installation()
        val go = CountDownLatch(1)
        assertTrue(installation.start { _, progress ->
            progress(0.5f)
            go.await()
            EngineInstaller.Outcome(true, "done")
        })
        await { (installation.state as? Installation.State.Running)?.percent == 50 }
        assertFalse(installation.start { _, _ -> null })
        go.countDown()
        await { installation.state is Installation.State.Done }
        assertEquals("done", (installation.state as Installation.State.Done).outcome.sentence)
        assertFalse(installation.running)
        installation.acknowledge()
        assertEquals(Installation.State.Idle, installation.state)
    }

    @Test
    fun theQuestionWaitsForTheAnswer() {
        for (yes in listOf(true, false)) {
            val installation = Installation()
            installation.start { ask, _ -> EngineInstaller.Outcome(ask(offer), "") }
            await { (installation.state as? Installation.State.Running)?.offer == offer }
            installation.answer(yes)
            await { installation.state is Installation.State.Done }
            assertEquals(yes, (installation.state as Installation.State.Done).outcome.ok)
        }
    }

    @Test
    fun aQuestionNobodyAnswersIsANo() {
        val installation = Installation(answerWaitMs = 20)
        installation.start { ask, _ -> EngineInstaller.Outcome(ask(offer), "") }
        await { installation.state is Installation.State.Done }
        assertFalse((installation.state as Installation.State.Done).outcome.ok)
    }

    @Test
    fun aJobThatThrowsOrFindsNothingLeavesNothingBusy() {
        val installation = Installation()
        installation.start { _, _ -> throw SecurityException("no access") }
        await { installation.state is Installation.State.Done }
        assertEquals(EngineInstaller.UNREADABLE, (installation.state as Installation.State.Done).outcome.sentence)
        installation.start { _, _ -> null }
        await { installation.state == Installation.State.Idle }
    }
}
