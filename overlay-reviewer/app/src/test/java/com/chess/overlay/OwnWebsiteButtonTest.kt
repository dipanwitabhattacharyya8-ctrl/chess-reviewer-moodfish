package com.chess.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** OW-5: the app's own button lies on the result box of the owner's page (Xiaomi). */
class OwnWebsiteButtonTest {
    /** OW-5: what may be taken from a line the app's own button touches: a whole sentence of the page, and nothing else. */
    @Test
    fun aLineTheButtonTouchesCountsOnlyForAWholeSentenceOfThePage() {
        fun touched(vararg lines: String) = GameResultReader.ownPageSentenceIn(lines.toList())?.let { it.resultLabel + "/" + it.endedBy }
        assertEquals("Moodfish won/resignation", touched("Game over", "Cardamom 905 resigned. You win!", "Resign", "New game"))
        assertEquals("Draw/repetition", touched("Game over", "The same position came up three", "times: draw.", "Resign", "New game"))
        assertEquals("Draw/time out", touched("Time ran out, but the other side can't", "checkmate: draw."))
        assertEquals("Draw/insufficient material", touched("Neither side can checkmate: draw."))
        // cut off under the button, or any other words: nothing
        for (cut in listOf("Cardamom 905 resigned. You", "Cardamom 905 resigned.", "The same position came up three", "Neither side can checkmate:",
            "Time ran out, but the other side can't", "White wins 54%", "White wins", "You win", "You won", "Checkmate", "Draw", "1-0", "Draw by agreement",
            "Stalemate", "Game over", "Black wins on time", "Cardamom 905 resigned. You win! Rematch?", "the same position came up three times: draw offered")) {
            assertNull(cut, touched("Your move", cut, "Resign"))
        }
    }
}
