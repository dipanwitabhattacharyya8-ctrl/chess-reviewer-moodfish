package com.chess.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GameResultReaderTest {
    private fun read(vararg lines: String, white: Boolean = true) = GameResultReader.parseResultLines(lines.toList(), white)?.let { "${it.resultLabel}/${it.endedBy}" }

    @Test fun commonResults() {
        assertEquals("Moodfish won/resignation", read("White won by resignation"))
        assertEquals("Opponent won/resignation", read("White won by resignation", white = false))
        assertEquals("Moodfish won/time out", read("Opponent timed out"))
        assertEquals("Draw/agreement", read("Draw by agreement"))
        assertEquals("Draw/repetition", read("Friend 1480", "Draw by repetition", "10:00"))
        assertEquals("Moodfish won/result", read("1-0", "Game over"))
        assertEquals("Aborted/aborted", read("Game aborted"))
    }

    @Test fun ordinaryScreensHaveNoResult() {
        assertNull(read("Friend 1480", "9:58", "Me 1510", "10:00", "1. e4 e5 2. Nf3"))
        assertNull(read("Draw offered"))
        assertNull(read("Settings", "Chat with Friend"))
    }

    // F8: a bare score is not a result without a result word on its line or next to it (1.3.0 read both as results).
    @Test fun bareScoresAreNotResults() {
        assertNull(read("Friend 1 - 0 You"))
        assertNull(read("0-1"))
        assertEquals("0-1", GameResultReader.bareScoreIgnored(listOf("Last game", "0-1")))
        assertEquals("Opponent won/result", read("0-1", "Black won"))
    }

    @Test fun theReasonStandsBesideTheResult() {
        assertEquals("Moodfish won/checkmate", read("Friend", "White wins by checkmate", "Rematch", "Resign"))
        assertEquals("Moodfish won/checkmate", read("White wins", "by checkmate", "Menu", "Resign"))
        assertEquals("Opponent won/resignation", read("Black wins", "by resignation", "Rematch"))
        assertEquals("Moodfish won/time out", read("Game over", "1 - 0", "on time", "Rematch", "Resign"))
        assertEquals("Moodfish won/result", read("White wins", "Rematch", "New game", "Resign"))
    }
}
