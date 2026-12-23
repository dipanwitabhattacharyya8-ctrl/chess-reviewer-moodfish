package com.chess.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BoardVisionEngineTest {
    @Test fun findsTheBoardOnBothPhones() {
        for ((w, h) in listOf(1440 to 3168, 1220 to 2656)) {
            val d = BoardVisionEngine().detectBoard(DrawnBoard.draw(DrawnBoard.START, w, h), null)!!
            assertEquals(w, d.bounds.width())
            assertEquals((h * 0.33).toInt(), d.bounds.top)
            assertEquals(DrawnBoard.expected(DrawnBoard.START), DrawnBoard.colors(d))
            assertEquals(true, BoardVisionEngine().detectStartingOrientation(d))
        }
    }

    @Test fun findsABoardWithSideMargins() {
        val d = BoardVisionEngine().detectBoard(DrawnBoard.draw(DrawnBoard.START, 1220, 2656, left = 36, size = 1148), null)!!
        assertEquals(DrawnBoard.expected(DrawnBoard.START), DrawnBoard.colors(d))
        assertTrue(kotlin.math.abs(d.bounds.left - 36) <= 2)
    }

    @Test fun noBoardNoResult() {
        assertNull(BoardVisionEngine().detectBoard(DrawnBoard.draw(".".repeat(64), 1220, 2656, light = 0xFF302E2B.toInt(), dark = 0xFF302E2B.toInt()), null))
    }

    @Test fun oneMoveIsUnderstood() {
        val v = BoardVisionEngine()
        val start = ChessBoardState.replayMoves(emptyList())!!.board
        val after = DrawnBoard.START.toCharArray().also { it[52] = '.'; it[36] = 'P' }.concatToString()
        val d = v.detectBoard(DrawnBoard.draw(after, 1220, 2656), null)!!
        val next = v.inferNextBoardForSingleMove(start, d, userIsWhite = true, moverIsWhite = true)!!
        assertEquals("e2e4", ChessBoardState.detectMove(start, next, true)!!.uci)
    }
}
