package com.chess.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChessBoardStateTest {
    private fun after(vararg m: String) = ChessBoardState.replayMoves(m.toList())

    @Test fun checkmateAndStalemate() {
        assertEquals(GameOutcome.BLACK_CHECKMATE, ChessBoardState.getTerminalOutcome(after("f2f3", "e7e5", "g2g4", "d8h4")!!))
        assertEquals(GameOutcome.WHITE_CHECKMATE, ChessBoardState.getTerminalOutcome(after("e2e4", "e7e5", "f1c4", "b8c6", "d1h5", "g8f6", "h5f7")!!))
        assertEquals(GameOutcome.STALEMATE, ChessBoardState.getTerminalOutcome(after(
            "e2e3", "a7a5", "d1h5", "a8a6", "h5a5", "h7h5", "h2h4", "a6h6", "a5c7", "f7f6", "c7d7", "e8f7", "d7b7", "d8d3", "b7b8", "d3h7", "b8c8", "f7g6", "c8e6")!!))
        assertEquals(GameOutcome.NONE, ChessBoardState.getTerminalOutcome(after("e2e4")!!))
    }

    /** OW-6: too few pieces for a mate, by the rule of his website's server, whoever is to move. */
    @Test fun tooFewPiecesIsADraw() {
        fun outcomes(pieces: String) = listOf(true, false).map { white ->
            val board = pieces.split(" ").associate { it.drop(1) to it[0] }
            ChessBoardState.getTerminalOutcome(BoardSnapshot(board, white, CastlingRights(false, false, false, false), null, 60))
        }.distinct()
        val draw = listOf(GameOutcome.DEAD_DRAW)
        val playOn = listOf(GameOutcome.NONE)
        assertEquals(draw, outcomes("Kb3 kd3 bf4")) // his game of 29 December
        assertEquals(draw, outcomes("Kb3 kd3"))
        assertEquals(draw, outcomes("Kb3 kd3 Bf4"))
        assertEquals(draw, outcomes("Kb3 kd3 nf4")); assertEquals(draw, outcomes("Kb3 kd3 Nf4"))
        assertEquals(draw, outcomes("Kb3 kd3 bf4 Bh6")) // both on dark squares
        assertEquals(draw, outcomes("Kb3 kd3 bf4 bh6 Bd8"))
        assertEquals(draw, outcomes("Ka1 kc1 be5 bd4")) // in check too
        assertEquals(playOn, outcomes("Kb3 kd3 bf4 Bh7")) // a dark and a light one
        assertEquals(playOn, outcomes("Kb3 kd3 bf4 bh7")); assertEquals(playOn, outcomes("Kb3 kd3 nf4 nh7")); assertEquals(playOn, outcomes("Kb3 kd3 nf4 Nh7"))
        assertEquals(playOn, outcomes("Kb3 kd3 bf4 Nh7")); assertEquals(playOn, outcomes("Kb3 kd3 pf4")); assertEquals(playOn, outcomes("Kb3 kd3 bf4 Pa2"))
        assertEquals(playOn, outcomes("Kb3 kd3 rf8")); assertEquals(playOn, outcomes("Kb3 kd3 Qh8"))
        assertFalse(ChessBoardState.hasTooFewPieces(emptyMap())) // no picture of a board is no draw
        assertFalse(ChessBoardState.hasTooFewPieces(mapOf("b3" to 'K', "f4" to 'b')))
        assertFalse(ChessBoardState.hasTooFewPieces(after()!!.board))
    }

    @Test fun castlingEnPassantPromotion() {
        val b = after("e2e4", "a7a6", "e4e5", "d7d5", "e5d6", "g8f6", "d6c7", "e7e6", "c7b8q", "f8e7", "g1f3", "e8g8")!!.board
        assertEquals('Q', b["b8"]); assertNull(b["d5"]); assertEquals('k', b["g8"]); assertEquals('r', b["f8"])
    }

    @Test fun replayRejectsNonsense() {
        assertNull(after("e3e4")) // nothing stands on e3
        assertNotNull(after())
    }

    @Test fun legalMoves() {
        fun legal(uci: String, vararg m: String) = ChessBoardState.isLegalMove(after(*m)!!, uci)
        val open = arrayOf("e2e4", "e7e5", "g1f3", "b8c6")
        assertTrue(legal("f1c4", *open)); assertTrue(legal("f3e5", *open))
        assertFalse(legal("d1d3", *open)) // over its own pawn
        assertFalse(legal("f1f5", *open)) // a bishop does not go straight ahead
        assertFalse(legal("e1g1", *open)) // the bishop is still on f1
        assertFalse(legal("e1h1", *open)) // castling written as king takes rook
        assertTrue(legal("e1g1", *open, "f1c4", "g8f6"))
        assertFalse(legal("d7d6", "e2e4", "d7d5", "f1b5")) // leaves the king in check
        val pawn = arrayOf("e2e4", "a7a6", "e4e5", "d7d5")
        assertTrue(legal("e5d6", *pawn)) // en passant
        val last = arrayOf(*pawn, "e5d6", "g8f6", "d6c7", "e7e6")
        assertTrue(legal("c7b8q", *last)); assertTrue(legal("c7d8n", *last))
        assertFalse(legal("c7b8", *last)) // a promotion without its letter
    }

    @Test fun squareRectsCoverTheBoard() {
        val a1 = ChessBoardState.getSquareRect("a1", 0, 1000, 1440, 2440, true)
        val h8 = ChessBoardState.getSquareRect("h8", 0, 1000, 1440, 2440, true)
        assertEquals(listOf(0, 2260, 180, 2440), listOf(a1.left, a1.top, a1.right, a1.bottom))
        assertEquals(listOf(1260, 1000, 1440, 1180), listOf(h8.left, h8.top, h8.right, h8.bottom))
        assertEquals(h8, ChessBoardState.getSquareRect("a1", 0, 1000, 1440, 2440, false))
    }
}
