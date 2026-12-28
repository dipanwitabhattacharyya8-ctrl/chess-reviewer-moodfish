package com.chess.overlay

import android.graphics.Rect
import org.junit.Assert.assertEquals
import org.junit.Test

/** FP-1: king steps and castling with the bubble over g1 and h1, also when the app has no picture of the king to compare with. */
class CastlingUnderCoverTest {
    private val top = (3168 * 0.33).toInt() // where DrawnBoard puts the board; squares of 180
    private val overKing = Rect(715, top + 1250, 905, top + 1500)
    private val overG1H1 = Rect(1075, top + 1250, 1445, top + 1500)

    private fun read(after: String, atTheStart: Rect?): String? {
        val v = BoardVisionEngine()
        v.calibrateFromStartingPosition(v.detectBoard(DrawnBoard.draw(DrawnBoard.START, 1440, 3168), atTheStart)!!, true)
        val before = ChessBoardState.replayMoves("e2e4 e7e5 g1f3 b8c6 f1c4 f8c5".split(" "))!!.board
        val d = v.detectBoard(DrawnBoard.draw("r.bqk.nrpppp.ppp..n.......b.p.....B.P........N..PPPP.PPP" + after, 1440, 3168), overG1H1)!!
        return v.inferNextBoardForSingleMove(before, d, userIsWhite = true, moverIsWhite = true)?.let { ChessBoardState.detectMove(before, it, true)?.uci }
    }

    @Test fun theKingsStepStaysAStep() = assertEquals("e1f1", read("RNBQ.K.R", null))
    @Test fun castlingIsCastling() = assertEquals("e1g1", read("RNBQ.RK.", null))

    /** The bubble lay over e1 as the game began: the app knows the rook's picture and not the king's, so the picture can't say. */
    @Test fun theKingsStepStaysAStepWithoutAPictureOfTheKing() = assertEquals("e1f1", read("RNBQ.K.R", overKing))
}
