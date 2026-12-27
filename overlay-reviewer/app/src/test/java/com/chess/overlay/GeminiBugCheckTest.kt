package com.chess.overlay

import android.graphics.Bitmap
import android.graphics.Rect
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Failing regression tests for confirmed Gemini bug-check findings (G1, G5, G6).
 * Every test here is expected to fail today until the underlying bug is repaired.
 */
class GeminiBugCheckTest {
    private var prevRecognizer: TextRecognizer? = null

    private fun readClock(rawInput: String): ClockReading {
        if (prevRecognizer == null) prevRecognizer = TextRecognition.shared
        val box = Rect(10, 10, 200, 60)
        val line = Text.Line(rawInput, box, listOf(Text.Element(rawInput, box)))
        val block = Text.TextBlock(rawInput, box, listOf(line))
        val text = Text(rawInput, listOf(block))
        TextRecognition.shared = object : TextRecognizer {
            override fun process(i: InputImage): Task<Text> = Task(text, null, 0L)
            override fun close() {}
        }
        val bmp = Bitmap.createBitmap(300, 100, Bitmap.Config.ARGB_8888)
        return runBlocking {
            ClockReader().readStrips(ClockStrips(bmp, null, null, null, 0..100, 200..300, 1000L))
        }
    }

    @After fun restore() {
        prevRecognizer?.let { TextRecognition.shared = it }
        prevRecognizer = null
    }

    // ---- G1: Clock misreads must not read as 0:00 (0 ms) ----

    @Test fun g1_lowercaseLClockNotZero() {
        val r = readClock("l0:00")
        assertNotEquals("l0:00 must not parse as 0 ms (got raw='${r.oppRawText}')", 0L, r.oppClockMs)
    }

    @Test fun g1_uppercaseIClockNotZero() {
        val r = readClock("I0:00")
        assertNotEquals("I0:00 must not parse as 0 ms (got raw='${r.oppRawText}')", 0L, r.oppClockMs)
    }

    @Test fun g1_tripleZeroFractionNotZeroClock() {
        val r = readClock("0:00:000")
        assertNotEquals("0:00:000 must not parse as 0 ms (got raw='${r.oppRawText}')", 0L, r.oppClockMs)
    }

    // ---- G5: False result phrases must return null; White/Black resigns must match ----

    @Test fun g5_falseResultPhrasesIgnored() {
        val bad = listOf(
            listOf("I think you won't play that"),
            listOf("You won't believe this move"),
            listOf("Would you win this endgame?"),
            listOf("Can you win here?"),
            listOf("If you lose the queen it's over"),
            listOf("White wins a piece"),
            listOf("Black wins the pawn"),
            listOf("White wins 54%"),
            listOf("Black wins 62% of games"),
            listOf("The previous match was aborted yesterday"),
            listOf("Not aborted yet"),
            listOf("Chat: my last game aborted"),
            listOf("Stalemate trap!"),
            listOf("Avoid stalemate here"),
            listOf("Time to play!", "1 - 0"),
            listOf("Good game, mate!", "1 - 0"),
            listOf("1 - 0 win streak"),
            listOf("Game abandoned by nobody"),
            listOf("Player Black resigned last week"),
            listOf("Friend won 3 of last 5"),
            listOf("History: White won 1-0"),
            listOf("Win rate", "1-0"),
            listOf("You abandoned your plan"),
            listOf("Opponent timed out in last game"),
            listOf("White won by checkmate", "0-1")
        )
        val wronglyMatched = bad.mapNotNull { lines ->
            GameResultReader.parseResultLines(lines, userIsWhite = true)?.let { "$lines -> ${it.resultLabel}/${it.endedBy}" }
        }
        assertEquals("Wrongly matched ${wronglyMatched.size} phrase(s): $wronglyMatched", emptyList<String>(), wronglyMatched)
    }

    @Test fun g5_whiteResignsDetected() {
        val got = GameResultReader.parseResultLines(listOf("White resigns"), userIsWhite = true)
        assertNotNull("Expected 'White resigns' to match", got)
        assertEquals("Opponent won", got!!.resultLabel)
        assertEquals("resignation", got.endedBy)
    }

    @Test fun g5_blackResignsDetected() {
        val got = GameResultReader.parseResultLines(listOf("Black resigns"), userIsWhite = true)
        assertNotNull("Expected 'Black resigns' to match", got)
        assertEquals("Moodfish won", got!!.resultLabel)
        assertEquals("resignation", got.endedBy)
    }

    // ---- G6: Events.scrub gaps (one assertion per kind) ----

    @Test fun g6_doubleDisambiguatedMoveScrubbed() {
        val out = Events.scrub("<<< info string move Qh4e1")
        assertFalse("Unscrubbed Qh4e1: $out", out.contains("Qh4e1"))
    }

    @Test fun g6_doubleDisambiguatedCaptureScrubbed() {
        val out = Events.scrub("<<< info string move Qh4xe1")
        assertFalse("Unscrubbed Qh4xe1: $out", out.contains("Qh4xe1"))
    }

    @Test fun g6_doubleDisambiguatedKnightScrubbed() {
        val out = Events.scrub("<<< info string move Nb1d2")
        assertFalse("Unscrubbed Nb1d2: $out", out.contains("Nb1d2"))
    }

    @Test fun g6_digitCastlingKingsideScrubbed() {
        val out = Events.scrub("<<< info string castled 0-0")
        assertFalse("Unscrubbed 0-0: $out", out.contains("0-0"))
    }

    @Test fun g6_digitCastlingQueensideScrubbed() {
        val out = Events.scrub("<<< info string castled 0-0-0")
        assertFalse("Unscrubbed 0-0-0: $out", out.contains("0-0-0"))
    }

    @Test fun g6_lowercasePromotionSuffixScrubbed() {
        val out = Events.scrub("<<< info string promo e7e8=q")
        assertFalse("Unscrubbed =q promo suffix: $out", out.contains("=q"))
    }

    @Test fun g6_doubleQuotedTextScrubbed() {
        val out = Events.scrub("<<< info string player \"Alice\" beat \"Bob\"")
        assertFalse("Unscrubbed double-quoted name: $out", out.contains("Alice") || out.contains("Bob"))
    }

    @Test fun g6_unquotedInfoStringNameScrubbed() {
        val out = Events.scrub("<<< info string opponent Alice played knight")
        assertFalse("Unscrubbed unquoted info string name: $out", out.contains("Alice"))
    }
}
