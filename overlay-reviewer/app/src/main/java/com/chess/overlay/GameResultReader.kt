package com.chess.overlay

import android.graphics.Bitmap
import android.graphics.Rect
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognizer
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

data class DetectedGameResult(
    val resultLabel: String, // "Moodfish won", "Friend won", "Draw", "Aborted"
    val aborted: Boolean = false,
    val endedBy: String,     // "resignation", "time out", "checkmate", "stalemate", "agreement", ...
    val displayLabel: String,
    val matchedText: String  // the words of the result, nothing around them
)

class GameResultReader(
    private val recognizer: TextRecognizer
) {
    /**
     * True when the last [scanFullScreen] gave no answer at all, as opposed to finding no result: the read failed, or one of
     * our windows touched a line of what would be a result. The picture then doesn't count as read.
     */
    @Volatile
    var lastReadFailed = false
        private set

    suspend fun scanFullScreen(
        bitmapCopy: Bitmap,
        excludeRects: List<Rect>,
        userIsWhite: Boolean,
        recycleAfter: Boolean = true
    ): DetectedGameResult? = try {
        lastReadFailed = false
        // The text of the page (names, chat) never leaves the listener below: only the result it holds does.
        val (found, bareScore) = suspendCancellableCoroutine<Pair<DetectedGameResult?, String?>> { cont ->
            val input = InputImage.fromBitmap(bitmapCopy, 0)
            val recordCrc = if (ReplayRecorder.active) ReplayRecorder.bitmapCrc(bitmapCopy) else 0L
            recognizer.process(input)
                .addOnSuccessListener { result ->
                    if (!cont.isActive) return@addOnSuccessListener
                    if (ReplayRecorder.active) ReplayRecorder.onOcr(recordCrc, bitmapCopy.width, bitmapCopy.height, result)
                    val kept = mutableListOf<String>()
                    val withTouched = mutableListOf<String>() // SC-4: also the lines that one of our windows only touches
                    for (block in result.textBlocks) {
                        for (line in block.lines) {
                            val box = line.boundingBox
                            val txt = line.text.trim()
                            if (txt.isEmpty() || box != null && excludeRects.any { it.contains(box) }) continue
                            withTouched.add(txt)
                            if (box == null || excludeRects.none { Rect.intersects(box, it) }) kept.add(txt)
                        }
                    }
                    // OW-5: on the owner's page the app's own button, where the app first puts it, reaches into the result box
                    // (Xiaomi, when the page sits a row lower). A line it only touches was read to its end when one of the
                    // page's own whole sentences is in it, so that one counts; everything else is still never taken from it.
                    val read = (if (kept.isEmpty()) null else parseResultLines(kept, userIsWhite))
                        ?: if (withTouched.size > kept.size) ownPageSentenceIn(withTouched) else null
                    lastReadFailed = read == null && withTouched.size > kept.size && parseResultLines(withTouched, userIsWhite) != null
                    cont.resume(read to if (read == null) bareScoreIgnored(kept) else null)
                }
                .addOnFailureListener { e ->
                    if (!cont.isActive) return@addOnFailureListener
                    lastReadFailed = true
                    UciLogger.log("RESULT_OCR_ERROR ${e.javaClass.simpleName}")
                    cont.resume(null to null)
                }
        }
        bareScore?.let { UciLogger.log("RESULT_BARE_SCORE_IGNORED score='$it'") }
        found
    } finally {
        if (recycleAfter) bitmapCopy.recycle()
    }

    companion object {
        private val scoreWhiteWin = Regex("""(?<!\d)1\s*[-–—]\s*0(?!\d)""")
        private val scoreBlackWin = Regex("""(?<!\d)0\s*[-–—]\s*1(?!\d)""")
        private val scoreDraw = Regex("""(½\s*[-–—]\s*½|1\s*/\s*2\s*[-–—]\s*1\s*/\s*2)""")

        // G5: a result is a clause of its own, not words inside a sentence. "You won't get away with that", "White wins a
        // piece" or "Stalemate trap" say nothing about this game. These may follow the phrase; anything else makes it prose.
        private const val AFTER_RESULT = """(?:\s+by\s+(?:resignation|resigning|checkmate|mate|time\s*out|time|repetition|threefold\s+repetition|""" +
            """agreement|abandonment|stalemate|insufficient\s+material|(?:the\s+)?50[- ]move\s+rule|adjudication|forfeit)""" +
            """(?:\s+vs\.?\s+insufficient\s+material)?|\s+on\s+time|\s+the\s+(?:game|match)|\s+[+-]\d+)*"""

        private fun clause(phrase: String) = Regex("($phrase)$AFTER_RESULT")

        private const val OTHERS = """(?:your\s+)?(?:opponent|friend|computer|engine)"""
        private const val ENDED = """(?:resigned|resigns|timed\s+out|timeout|abandoned|flagged|forfeited)"""

        private val youWonRegex = clause("""you\s+won|you\s+win""")
        private val youLostRegex = clause("""you\s+lost|you\s+lose""")
        private val oppWonRegex = clause("""$OTHERS\s+(?:won|wins)""")
        private val oppLostRegex = clause("""$OTHERS\s+lost""")
        private val whiteWonRegex = clause("""white\s+(?:won|wins|is\s+victorious)""")
        private val blackWonRegex = clause("""black\s+(?:won|wins|is\s+victorious)""")
        private val whiteLostRegex = clause("""white\s+(?:lost|$ENDED)""")
        private val blackLostRegex = clause("""black\s+(?:lost|$ENDED)""")
        private val youResignedRegex = clause("""you\s+(?:resigned|timed\s+out|abandoned|flagged|forfeited)""")
        private val oppResignedRegex = clause("""$OTHERS\s+$ENDED""")

        private val drawPhraseRegex = clause(
            """draw\s+by\s+agreement|drawn\s+by\s+agreement|agreed\s+draw|(?:by\s+)?mutual\s+agreement|""" +
                """draw\s+by\s+repetition|threefold\s+repetition|repetition\s+draw|(?:draw\s+by\s+)?insufficient\s+material|""" +
                """draw\s+by\s+(?:the\s+)?50[- ]move\s+rule|draw\s+by\s+stalemate|stalemate|game\s+drawn|it'?s\s+a\s+draw|match\s+drawn|""" +
                """draw\s+agreed|(?:the\s+)?game\s+is\s+a\s+draw|(?:the\s+)?game\s+ended\s+in\s+a\s+draw|by\s+repetition"""
        )
        private val abortedRegex = clause("""(?:(?:the\s+)?(?:game|match)\s+(?:was\s+)?)?aborted""")
        private val abandonedRegex = clause("""(?:the\s+)?(?:game|match)\s+(?:was\s+)?abandoned""")
        /** What may stand beside a bare score to make it a result, besides the phrases above. */
        private val scoreContextRegex = clause(
            """game\s+over|checkmate|checkmated|by\s+mate|resignation|by\s+resignation|on\s+time|time\s*out|draw|by\s+checkmate|by\s+time\s*out"""
        )
        private val abandonedGenericRegex = Regex("""\b(game\s+abandoned|abandoned|abandonment)\b""")
        private val clauseBreak = Regex("""[•·|!?.,;()\[\]]|\s[-–—]\s""")
        private val leadIn = Regex("""^(?:game\s+over|checkmate)\s*:?\s+""")

        private fun clauses(text: String): List<String> = text.split(clauseBreak).map { c ->
            c.trim { !it.isLetterOrDigit() }.replace(leadIn, "")
        }.filter { it.isNotEmpty() }

        private val statements by lazy {
            listOf(youWonRegex, youLostRegex, oppWonRegex, oppLostRegex, whiteWonRegex, blackWonRegex, whiteLostRegex, blackLostRegex,
                youResignedRegex, oppResignedRegex, drawPhraseRegex, scoreContextRegex)
        }

        /** Whether [text] says that a game ended, rather than merely using such words. */
        private fun isStatement(text: String) = clauses(text).any { c ->
            statements.any { it.matches(c) } || (c.startsWith("game over") || c == "checkmate")
        }

        // OW-3: not the bare word: "Resign" is what the button beside a result says, on any page.
        private val reasonResignRegex = Regex("""\b(resigned|resignation|resigns)\b""")
        private val reasonTimeRegex = Regex("""\b(on\s+time|time\s*out|timed\s+out|flagged|ran\s+out\s+of\s+time)\b""")
        private val reasonMateRegex = Regex("""\b(checkmate|checkmated|by\s+mate)\b""")
        private val reasonStalemateRegex = Regex("""\bstalemate\b""")
        private val reasonAgreementRegex = Regex("""\b(agreement|agreed)\b""")
        private val reasonRepetitionRegex = Regex("""\b(repetition|threefold)\b""")
        private val reasonInsufficientRegex = Regex("""\binsufficient\s+material\b""")

        // OW-1: Moodfish Online, the owner's own site, says how a game ended in sentences of its own (online/static/game.js,
        // resultText), and a phone breaks the longer ones in two. So these are looked for in the lines taken as one text; the
        // sentence has to end its line. Each stands with the label and the reason it means.
        private fun sentence(words: String) = Regex(words.replace(" ", """\s+""") + """\b(?=[^\w\n]*(?:\n|$))""")
        private val ownPageSentences = listOf(
            Triple(sentence("""the same position came up three times\W{0,2} draw"""), "Draw", "repetition"),
            Triple(sentence("""neither side can checkmate\W{0,2} draw"""), "Draw", "insufficient material"),
            Triple(sentence("""fifty moves without a capture or pawn move\W{0,2} draw"""), "Draw", ""),
            Triple(sentence("""time ran out\W{0,2} but the other side can.?t checkmate\W{0,2} draw"""), "Draw", "time out"),
            Triple(sentence("""(?:resigned|resigns)\. you win"""), "Moodfish won", "resignation"),
            Triple(sentence("""ran out of time\. you win"""), "Moodfish won", "time out")
        )

        /** "you" always refers to Moodfish (the bottom side of the board). */
        fun parseResultLines(lines: List<String>, userIsWhite: Boolean): DetectedGameResult? {
            val joined = lines.joinToString(" \n ")
            val norm = joined.lowercase()
                .replace('\u2019', '\'')
                .replace('\u00bd', '½')

            // R9: why the game ended is read from the result's own line, then the lines beside it. A "Resign" button
            // elsewhere on the page says nothing.
            val normLines = norm.split('\n')
            fun reasonAt(from: Int, to: Int): String {
                fun at(a: Int, b: Int) = detectReason(normLines.subList(a.coerceAtLeast(0), (b + 1).coerceAtMost(normLines.size)).joinToString(" \n "))
                return at(from, to).ifEmpty { at(from - 1, to + 1) }
            }
            val spoken = normLines.indices.flatMap { i ->
                val withoutScore = listOf(scoreDraw, scoreWhiteWin, scoreBlackWin).fold(normLines[i]) { l, r -> r.replace(l, " | ") }
                clauses(withoutScore).map { i to it }
            }
            /** The first clause that [regex] describes: its line and the phrase itself. */
            fun said(regex: Regex): Pair<Int, String>? = spoken.firstNotNullOfOrNull { (i, c) -> regex.matchEntire(c)?.let { i to it.groupValues[1] } }

            val whiteWinLbl = if (userIsWhite) "Moodfish won" else "Opponent won"
            val blackWinLbl = if (userIsWhite) "Opponent won" else "Moodfish won"

            fun buildWin(who: String, match: String, reason: String): DetectedGameResult {
                val lbl = if (reason.isNotEmpty()) "$who: $reason" else who
                return DetectedGameResult(who, false, reason.ifEmpty { "result" }, lbl, match)
            }

            fun buildDraw(match: String, reason: String): DetectedGameResult {
                val lbl = if (reason.isNotEmpty()) "Draw: $reason" else "Draw"
                return DetectedGameResult("Draw", false, reason.ifEmpty { "draw" }, lbl, match)
            }

            /** A score nearby that says otherwise makes the whole reading doubtful. */
            fun unless(line: Int, winner: String, result: DetectedGameResult): DetectedGameResult? {
                val near = lines.subList((line - 1).coerceAtLeast(0), (line + 2).coerceAtMost(lines.size))
                val other = listOf(scoreDraw to "Draw", scoreWhiteWin to whiteWinLbl, scoreBlackWin to blackWinLbl)
                    .any { (score, means) -> means != winner && scoreOfResult(near, score) != null }
                return if (other) null else result
            }
            fun win(who: String, at: Pair<Int, String>) = unless(at.first, who, buildWin(who, at.second, reasonAt(at.first, at.first)))

            said(abortedRegex)?.let { (_, phrase) ->
                return DetectedGameResult(
                    resultLabel = "Aborted",
                    aborted = true,
                    endedBy = "aborted",
                    displayLabel = "Game aborted",
                    matchedText = phrase
                )
            }

            said(youWonRegex)?.let { return win("Moodfish won", it) }
            said(youLostRegex)?.let { return win("Opponent won", it) }
            said(oppWonRegex)?.let { return win("Opponent won", it) }
            said(oppLostRegex)?.let { return win("Moodfish won", it) }

            said(whiteWonRegex)?.let { return win(whiteWinLbl, it) }
            said(blackWonRegex)?.let { return win(blackWinLbl, it) }
            said(whiteLostRegex)?.let { return win(blackWinLbl, it) }
            said(blackLostRegex)?.let { return win(whiteWinLbl, it) }

            said(youResignedRegex)?.let { return win("Opponent won", it) }
            said(oppResignedRegex)?.let { return win("Moodfish won", it) }

            said(drawPhraseRegex)?.let { return unless(it.first, "Draw", buildDraw(it.second, reasonAt(it.first, it.first))) }
            // F8: a bare score ("Friend 1 - 0 You" is a series score) counts only with a result beside it.
            fun reasonForScore(score: String): String {
                val i = normLines.indexOfFirst { score in it }
                return reasonAt(i, i)
            }
            scoreOfResult(lines, scoreDraw)?.let { return buildDraw(it, reasonForScore(it)) }
            scoreOfResult(lines, scoreWhiteWin)?.let { return buildWin(whiteWinLbl, it, reasonForScore(it)) }
            scoreOfResult(lines, scoreBlackWin)?.let { return buildWin(blackWinLbl, it, reasonForScore(it)) }

            said(abandonedRegex)?.let {
                return DetectedGameResult(
                    resultLabel = "Abandoned",
                    aborted = false,
                    endedBy = "abandonment",
                    displayLabel = "Game abandoned",
                    matchedText = "game abandoned"
                )
            }

            return ownPageSentence(norm)
        }

        private fun ownPageSentence(norm: String): DetectedGameResult? {
            for ((words, label, reason) in ownPageSentences) {
                val phrase = words.find(norm)?.value?.replace(Regex("""\s+"""), " ") ?: continue
                val lbl = if (reason.isNotEmpty()) "$label: $reason" else label
                return DetectedGameResult(label, false, reason.ifEmpty { if (label == "Draw") "draw" else "result" }, lbl, phrase)
            }
            return null
        }

        /** OW-5: only the owner's page's own sentences, each there to its end. */
        fun ownPageSentenceIn(lines: List<String>): DetectedGameResult? =
            ownPageSentence(lines.joinToString(" \n ").lowercase().replace('\u2019', '\''))

        private fun normLine(l: String) = l.lowercase().replace('\u2019', '\'').replace('\u00bd', '½')

        /**
         * F8: the score [regex] finds, if it is the game's result: the rest of its line says a game ended, or the score
         * stands alone and the line before or after it does.
         */
        private fun scoreOfResult(lines: List<String>, regex: Regex): String? {
            val norm = lines.map { normLine(it) }
            for ((i, l) in norm.withIndex()) {
                val m = regex.find(l) ?: continue
                val rest = l.removeRange(m.range).trim { !it.isLetterOrDigit() }
                val counts = if (rest.isNotEmpty()) isStatement(rest)
                else listOfNotNull(norm.getOrNull(i - 1), norm.getOrNull(i + 1)).any { isStatement(it) }
                if (counts) return m.value
            }
            return null
        }

        /** F8: a score that was found but left out because no result word was near it. */
        fun bareScoreIgnored(lines: List<String>): String? {
            val norm = lines.map { normLine(it) }
            for (r in listOf(scoreDraw, scoreWhiteWin, scoreBlackWin)) {
                if (scoreOfResult(lines, r) != null) continue
                norm.firstNotNullOfOrNull { r.find(it)?.value }?.let { return it }
            }
            return null
        }

        private fun detectReason(norm: String): String {
            return when {
                reasonResignRegex.containsMatchIn(norm) -> "resignation"
                reasonTimeRegex.containsMatchIn(norm) -> "time out"
                reasonMateRegex.containsMatchIn(norm) -> "checkmate"
                reasonStalemateRegex.containsMatchIn(norm) -> "stalemate"
                reasonAgreementRegex.containsMatchIn(norm) -> "agreement"
                reasonRepetitionRegex.containsMatchIn(norm) -> "repetition"
                reasonInsufficientRegex.containsMatchIn(norm) -> "insufficient material"
                abandonedGenericRegex.containsMatchIn(norm) -> "abandonment"
                else -> ""
            }
        }
    }
}
