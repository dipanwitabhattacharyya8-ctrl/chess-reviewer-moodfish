package com.chess.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenTextTest {
    private fun status(
        state: EngineState = EngineState.READY, game: String = "Waiting for opponent (ply 4)", needs: Boolean = false,
        over: Boolean = false, noBoard: Boolean = false, mood: String? = null, standIn: String? = null
    ) = TrackerStatus(state, EngineConfig(), EngineConfig(), 4, game, "", needs, over, false, noBoard, mood, null, standIn)

    private fun card(overlay: Boolean = true, notes: Boolean = true, failed: String? = null, status: TrackerStatus? = null) =
        ScreenText.problem(overlay, notes, failed, status, status?.boardNotFound == true)?.card

    @Test
    fun noEngineCardWhileAnEngineInstalls() {
        assertEquals(null, card(status = status(EngineState.NOT_RUNNING, game = "Installing the new engine\u2026")))
    }

    /** FP-3: the shade he reads the notification in hides the board. */
    @Test
    fun theNotificationKeepsTheGameWhileTheShadeHidesTheBoard() {
        val hidden = status(noBoard = true)
        assertEquals("Moodfish's move is ready", ScreenText.notice(hidden, paused = false, moveReady = true).title)
        assertEquals("Moodfish needs a new game", ScreenText.notice(hidden.copy(needsNewGame = true), paused = false, moveReady = false).title)
        assertEquals(ScreenText.NO_BOARD, ScreenText.notice(hidden.copy(moveCount = 0), paused = false, moveReady = false).title)
        assertEquals(ScreenText.NO_BOARD, ScreenText.doing(hidden, paused = false, moveReady = true))
    }

    @Test
    fun theMostPressingProblemWins() {
        val lost = status(needs = true, noBoard = true)
        assertEquals(ScreenText.Card.OVERLAY_PERMISSION, card(overlay = false, notes = false, failed = "x", status = lost))
        assertEquals(ScreenText.Card.NOTIFICATION_PERMISSION, card(notes = false, failed = "x", status = lost))
        assertEquals(ScreenText.Card.UPDATE_FAILED, card(failed = "x", status = lost))
        assertEquals(ScreenText.Card.NEW_GAME, card(status = lost))
        assertEquals(ScreenText.Card.NO_BOARD, card(status = status(noBoard = true)))
        assertNull(card(status = status()))
        assertNull(card())
    }

    @Test
    fun anEngineThatGaveNoMoveOrDidNotStartCanBeAskedAgain() {
        for (game in listOf("Moodfish did not return a move", "Moodfish failed to start")) {
            assertEquals(ScreenText.Card.NO_MOVE, card(status = status(EngineState.NOT_RUNNING, game)))
        }
        assertNull(card(status = status(EngineState.NOT_RUNNING, "Waiting for a new game")))
        assertNull(card(status = status(EngineState.NOT_RUNNING, "Game over", over = true)))
        assertEquals(ScreenText.Card.STAND_IN, card(status = status(standIn = "The engine in use failed twice.")))
    }

    @Test
    fun theNotificationSaysWhatGoesOnAndTheMoodButNoMove() {
        val thinking = ScreenText.notice(status(EngineState.THINKING, mood = "calm"), paused = false, moveReady = false)
        assertEquals("Moodfish is thinking", thinking.title)
        assertEquals("Mood: calm", thinking.text)
        val ready = ScreenText.notice(status(game = "Moodfish's move: e2e4"), paused = false, moveReady = true)
        assertEquals("Moodfish's move is ready", ready.title)
        assertTrue("e2e4" !in ready.title + ready.text)
        // before the first move; in a game the shade hides the board (FP-3, below)
        assertEquals("No board found on the screen", ScreenText.notice(status(noBoard = true).copy(moveCount = 0), false, true).title)
        assertEquals("Moodfish is paused", ScreenText.notice(status(), paused = true, moveReady = false).title)
        assertEquals("Installing the new engine",
            ScreenText.notice(status(EngineState.LOADING, "Installing the new engine…"), false, false).title)
        assertEquals("Moodfish has a problem",
            ScreenText.notice(status(EngineState.NOT_RUNNING, "Moodfish failed to start"), false, false).title)
        assertEquals("Moodfish is starting", ScreenText.notice(null, false, false).title)
    }

    @Test
    fun theMoodLineSaysNothingAboutMoodsTheEngineDoesNotHave() {
        assertNull(ScreenText.moodLine(null, status()))
        assertEquals("Mood: from the next game.", ScreenText.moodLine(true, status()))
        assertEquals("Mood: tired", ScreenText.moodLine(true, status(mood = "tired")))
        assertTrue(ScreenText.moodLine(false, status(mood = "tired"))!!.startsWith("Moods are off"))
    }

    @Test
    fun theBrainLine() {
        fun said(state: AppContract.BrainState, why: String = "") = AppContract.FromEngine.Brain(state, why)
        assertNull(ScreenText.brainLine(null, true, null))
        assertEquals("New brain: plays", ScreenText.brainLine("Allie", true, said(AppContract.BrainState.OK)))
        assertEquals("New brain: the stand-in plays (out of memory)",
            ScreenText.brainLine("Allie", true, said(AppContract.BrainState.FAILED, "out of memory")))
        assertEquals("New brain: missing, so the stand-in plays", ScreenText.brainLine("Classic", false, null))
        assertEquals("New brain: switched off, the old one plays", ScreenText.brainLine("Classic", true, null))
        assertEquals("New brain: on this phone", ScreenText.brainLine("Allie", true, null))
        // what the running engine says when the old brain is chosen (APP-CONTRACT.md)
        assertEquals("New brain: switched off, the old one plays",
            ScreenText.brainLine("Classic", true, said(AppContract.BrainState.FAILED, "the old brain is chosen")))
    }

    @Test
    fun onlyARealFailureThatWasNotTappedAwayIsOne() {
        fun last(ok: Boolean, why: String) = LastInstall(5L, "Moodfish 4.1", ok, why)
        assertEquals(EngineInstaller.DAMAGED, ScreenText.failedUpdate(last(false, EngineInstaller.DAMAGED), 0L))
        assertNull(ScreenText.failedUpdate(last(false, EngineInstaller.DAMAGED), 5L))
        assertNull(ScreenText.failedUpdate(last(true, "installed"), 0L))
        for (no in listOf(EngineInstaller.NOT_WANTED, EngineInstaller.ALREADY, EngineInstaller.OLDER)) {
            assertNull(ScreenText.failedUpdate(last(false, no), 0L))
        }
        assertNull(ScreenText.failedUpdate(null, 0L))
    }

    @Test
    fun noCountingOfHalfMoves() {
        assertEquals("Waiting for opponent", ScreenText.gameLine("Waiting for opponent (ply 12)"))
        assertEquals("Move undone", ScreenText.gameLine("Move undone (3 plies)"))
        assertEquals("New game (White) - thinking...", ScreenText.gameLine("New game (White) - thinking..."))
    }

    @Test
    fun theQuestionNamesTheEngineAndItsDay() {
        val noon = 1_799_064_000L // 4 January 2027, 12:00 UTC
        val offer = EngineInstaller.Offer("Moodfish 4.1", noon, listOf("Moods"), brain = false, older = true)
        assertEquals("Install Moodfish 4.1 of 4 January?", ScreenText.question(offer))
        assertEquals("This is older than what is on the phone.\n\n• Moods", ScreenText.details(offer))
        assertEquals("Install New brain?", ScreenText.question(EngineInstaller.Offer("New brain", 0L, emptyList(), true, false)))
    }
}
