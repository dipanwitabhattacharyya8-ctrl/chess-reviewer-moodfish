package com.chess.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The words of the owner's own site, Moodfish Online (online/static/game.js: resultText, statusText), as a phone shows them:
 * the whole page line by line, the result box under the status line and above the two buttons. The line breaks are the ones
 * Chrome makes at the Xiaomi's width (407 CSS pixels, a box of 349).
 */
class OwnWebsiteResultTest {
    private fun page(status: String, vararg result: String, opp: String = "Harbor 472", tag: String = "computer: Moodfish, level 1600") = listOf(
        "Moodfish", "against", "Moodfish,", "Theme: as device", "Online", "clock 5+0", "$opp $tag".trim(), "0:12.4", "8", "7", "a", "b",
        "CalmOtter42 (you)", "3:07", status, *result, "Resign", "New game", "1. e4 e5", "2. Nf3 Nc6",
        "Moodfish plays at \"Club player: about 1600\". Drag a", "piece or click it, then click where it goes.",
        "Moodfish is a chess engine (a computer program), not a person. No", "engine help on this site: no evaluations, no hints, no analysis."
    )

    private fun read(lines: List<String>, white: Boolean = true) = GameResultReader.parseResultLines(lines, white)?.let { "${it.resultLabel}/${it.endedBy}" }
    private fun over(vararg result: String, opp: String = "Harbor 472", tag: String = "computer: Moodfish, level 1600") =
        listOf(true, false).map { read(page("Game over", *result, opp = opp, tag = tag), it) }.distinct().joinToString(" and ")

    // OW-1: the draws the site declares by itself. None of them shows on the board.
    @Test fun theSitesOwnDrawsAreResults() {
        assertEquals("Draw/repetition", over("The same position came up three times: draw."))
        assertEquals("Draw/repetition", over("The same position came up three", "times: draw."))
        assertEquals("Draw/insufficient material", over("Neither side can checkmate: draw."))
        assertEquals("Draw/insufficient material", over("Neither side can checkmate:", "draw."))
        assertEquals("Draw/draw", over("Fifty moves without a capture or pawn move: draw."))
        assertEquals("Draw/draw", over("Fifty moves without a capture or", "pawn move: draw."))
        assertEquals("Draw/time out", over("Time ran out, but the other side can't checkmate: draw."))
        assertEquals("Draw/time out", over("Time ran out, but the other side can't", "checkmate: draw."))
        assertEquals("Draw/time out", over("Time ran out, but the other side can\u2019t", "checkmate: draw."))
        assertEquals("Draw/repetition", read(listOf("The same position came up three", "times: draw")))
    }

    // OW-3: the word "Resign" on the button under the box is not why the game ended.
    @Test fun aWinOnTimeIsNotAResignation() {
        assertEquals("Moodfish won/time out", over("Harbor 472 ran out of time. You win!"))
        assertEquals("Moodfish won/time out", over("Anne-Marie Dupont ran out of time.", "You win!", opp = "Anne-Marie Dupont", tag = ""))
    }

    // OW-4: "You win!" broken after "You", as Chrome breaks it for these names.
    @Test fun youWinBrokenInTwo() {
        assertEquals("Moodfish won/resignation", over("Wilhelmina-Josephine resigned. You", "win!", opp = "Wilhelmina-Josephine", tag = ""))
        assertEquals("Moodfish won/resignation", over("Subramanian K. Iyer resigned. You", "win!", opp = "Subramanian K. Iyer", tag = ""))
        assertEquals("Moodfish won/time out", over("CleverPenguin42 ran out of time. You", "win!", opp = "CleverPenguin42", tag = ""))
    }

    @Test fun whatWasReadBeforeIsReadAsBefore() {
        assertEquals("Moodfish won/checkmate", over("Checkmate. You win!"))
        assertEquals("Moodfish won/resignation", over("Harbor 472 resigned. You win!"))
        assertEquals("Moodfish won/resignation", over("WWWWWWWWWWWWWWWWWWWW", "resigned. You win!", opp = "WWWWWWWWWWWWWWWWWWWW", tag = ""))
        assertEquals("Opponent won/resignation", over("You resigned."))
        assertEquals("Moodfish won/resignation", listOf(true, false).map { read(page("Moodfish resigns", "Moodfish resigns. You win."), it) }.distinct().single())
        assertEquals("Opponent won/checkmate", over("Checkmate. Your friend wins.", opp = "Your friend", tag = ""))
    }

    // Left as they are, on purpose: the board shows a mate and the clock shows 0:00.0, and a stopped game has no result.
    @Test fun whatTheBoardAndTheClockSayIsNotTakenFromTheWords() {
        assertEquals("null", over("Checkmate. Harbor 472 wins."))
        assertEquals("null", over("Your time ran out. Harbor 472 wins."))
        assertEquals("null", over("Stalemate: draw."))
        assertEquals("null", over("Draw."))
        assertEquals("null", over("The game was stopped because", "nobody was playing."))
        assertEquals("null", over("The game was cancelled."))
        assertEquals("null", over("The game was stopped."))
    }

    @Test fun nothingElseOnThePageBecomesAResult() {
        for (status in listOf("Your move", "Moodfish is thinking...", "Stockfish is thinking...", "Full power is thinking...", "Harbor 472 is thinking...",
            "Your friend to move", "White to move", "Black to move", "Draw to move", "Draw is thinking...", "Winner to move", "Waiting for your friend to join...",
            "Waiting for the game to start...", "Moodfish is getting ready...", "Stockfish is getting ready (this can take half a", "minute)...",
            "Connection problem, retrying...", "That move isn't legal.", "It isn't your turn.", "The game isn't in progress.", "Loading...", "This game can't be found.")) {
            for (white in listOf(true, false)) assertNull(status, read(page(status), white))
        }
        for (name in listOf("White", "Black", "Draw", "You", "Winner", "Time", "Fifty", "Resigned", "J. Smith", "Mate-in-1", "Checkmate")) {
            assertNull(name, read(page("$name to move", opp = name, tag = "")))
            assertNull(name, read(page("Your move", opp = name, tag = "")))
        }
        // the lines of a chat or of a commentary, with the page around them
        for (chat in listOf("you win a piece", "White wins a piece", "that position came up three times, draw?", "the same position came up three times: draw offered",
            "Time ran out, but I can still draw", "fifty moves without a capture or pawn move: draw soon", "he resigned. you win some, you lose some",
            "ran out of time. you win nothing", "neither side can checkmate: draw is likely", "Click again to resign", "Send this link to your friend",
            "Only one friend can join with this link. Send it privately.", "(the site link isn't ready yet: start Moodfish Online first)")) {
            assertNull(chat, read(page("Your move", chat)))
            assertNull(chat, read(page("Harbor 472 is thinking...", chat), white = false))
        }
        // a sentence of the site with more words after it on its last line is somebody quoting it
        assertNull(read(listOf("The same position came up three", "times: draw. Really?")))
        assertNull(read(listOf("Wilhelmina-Josephine resigned. You", "win! Or so they say")))
    }
}
