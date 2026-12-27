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
    /** True when the last [scanFullScreen] gave no answer at all, as opposed to finding no result. */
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
                    for (block in result.textBlocks) {
                        for (line in block.lines) {
                            val box = line.boundingBox
                            if (box != null && excludeRects.any { Rect.intersects(box, it) }) {
                                continue
                            }
                            val txt = line.text.trim()
                            if (txt.isNotEmpty()) kept.add(txt)
                        }
                    }
                    val read = if (kept.isEmpty()) null else parseResultLines(kept, userIsWhite)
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

        private val youWonRegex = Regex("""\b(you\s+won|you\s+win)\b""")
        private val youLostRegex = Regex("""\b(you\s+lost|you\s+lose)\b""")
        private val oppWonRegex = Regex("""\b(opponent\s+won|opponent\s+wins|friend\s+won|friend\s+wins|computer\s+won|computer\s+wins|engine\s+won|engine\s+wins)\b""")
        private val oppLostRegex = Regex("""\b(opponent\s+lost|friend\s+lost|computer\s+lost|engine\s+lost)\b""")
        private val whiteWonRegex = Regex("""\b(white\s+won|white\s+wins|white\s+is\s+victorious)\b""")
        private val blackWonRegex = Regex("""\b(black\s+won|black\s+wins|black\s+is\s+victorious)\b""")
        private val whiteLostRegex = Regex("""\bwhite\s+(resigned|timed\s+out|timeout|lost|abandoned|flagged|forfeited)\b""")
        private val blackLostRegex = Regex("""\bblack\s+(resigned|timed\s+out|timeout|lost|abandoned|flagged|forfeited)\b""")
        private val youResignedRegex = Regex("""\byou\s+(resigned|timed\s+out|abandoned|flagged|forfeited)\b""")
        private val oppResignedRegex = Regex("""\b(opponent|friend|computer|engine)\s+(resigned|timed\s+out|abandoned|flagged|forfeited)\b""")

        private val drawPhraseRegex = Regex(
            """\b(draw\s+by\s+agreement|drawn\s+by\s+agreement|agreed\s+draw|mutual\s+agreement|""" +
                """draw\s+by\s+repetition|threefold\s+repetition|repetition\s+draw|""" +
                """insufficient\s+material|stalemate|game\s+drawn|it'?s\s+a\s+draw|match\s+drawn|draw\s+agreed|""" +
                """game\s+is\s+a\s+draw|ended\s+in\s+a\s+draw|by\s+repetition)\b"""
        )
        private val abortedRegex = Regex("""\b(game\s+aborted|match\s+aborted|aborted)\b""")
        private val abandonedGenericRegex = Regex("""\b(game\s+abandoned|abandoned|abandonment)\b""")
        private val reasonResignRegex = Regex("""\b(resign|resigned|resignation|resigns)\b""")
        private val reasonTimeRegex = Regex("""\b(on\s+time|time\s*out|timed\s+out|flagged)\b""")
        private val reasonMateRegex = Regex("""\b(checkmate|checkmated|by\s+mate)\b""")
        private val reasonStalemateRegex = Regex("""\bstalemate\b""")
        private val reasonAgreementRegex = Regex("""\b(agreement|agreed)\b""")
        private val reasonRepetitionRegex = Regex("""\b(repetition|threefold)\b""")
        private val reasonInsufficientRegex = Regex("""\binsufficient\s+material\b""")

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
            fun lineOf(offset: Int) = norm.substring(0, offset).count { it == '\n' }
            fun reasonFor(m: MatchResult) = reasonAt(lineOf(m.range.first), lineOf(m.range.last))

            if (abortedRegex.containsMatchIn(norm)) {
                return DetectedGameResult(
                    resultLabel = "Aborted",
                    aborted = true,
                    endedBy = "aborted",
                    displayLabel = "Game aborted",
                    matchedText = abortedRegex.find(norm)?.value ?: "aborted"
                )
            }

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

            youWonRegex.find(norm)?.let { return buildWin("Moodfish won", it.value, reasonFor(it)) }
            youLostRegex.find(norm)?.let { return buildWin("Opponent won", it.value, reasonFor(it)) }
            oppWonRegex.find(norm)?.let { return buildWin("Opponent won", it.value, reasonFor(it)) }
            oppLostRegex.find(norm)?.let { return buildWin("Moodfish won", it.value, reasonFor(it)) }

            whiteWonRegex.find(norm)?.let { return buildWin(whiteWinLbl, it.value, reasonFor(it)) }
            blackWonRegex.find(norm)?.let { return buildWin(blackWinLbl, it.value, reasonFor(it)) }
            whiteLostRegex.find(norm)?.let { return buildWin(blackWinLbl, it.value, reasonFor(it)) }
            blackLostRegex.find(norm)?.let { return buildWin(whiteWinLbl, it.value, reasonFor(it)) }

            youResignedRegex.find(norm)?.let { return buildWin("Opponent won", it.value, reasonFor(it)) }
            oppResignedRegex.find(norm)?.let { return buildWin("Moodfish won", it.value, reasonFor(it)) }

            drawPhraseRegex.find(norm)?.let { return buildDraw(it.value, reasonFor(it)) }
            // F8: a bare score ("Friend 1 - 0 You" is a series score) counts only with a result word on its line or next to it.
            fun reasonForScore(score: String): String {
                val i = normLines.indexOfFirst { score in it }
                return reasonAt(i, i)
            }
            scoreNearResultWord(lines, scoreDraw)?.let { return buildDraw(it, reasonForScore(it)) }
            scoreNearResultWord(lines, scoreWhiteWin)?.let { return buildWin(whiteWinLbl, it, reasonForScore(it)) }
            scoreNearResultWord(lines, scoreBlackWin)?.let { return buildWin(blackWinLbl, it, reasonForScore(it)) }

            if (norm.contains("game abandoned")) {
                return DetectedGameResult(
                    resultLabel = "Abandoned",
                    aborted = false,
                    endedBy = "abandonment",
                    displayLabel = "Game abandoned",
                    matchedText = "game abandoned"
                )
            }

            return null
        }

        private val resultWordRegex = Regex(
            """\b(won|wins|win|victorious|victory|resign|resigns|resigned|resignation|checkmate|checkmated|mate|time|timeout|""" +
                """flagged|draw|drawn|agreement|stalemate|repetition|abandoned|aborted|game\s+over)\b"""
        )

        private fun normLine(l: String) = l.lowercase().replace('\u2019', '\'').replace('\u00bd', '½')

        /** F8: the score [regex] finds, if a line with it or the line before or after it has a result word. */
        private fun scoreNearResultWord(lines: List<String>, regex: Regex): String? {
            val norm = lines.map { normLine(it) }
            for ((i, l) in norm.withIndex()) {
                val m = regex.find(l) ?: continue
                val near = (maxOf(0, i - 1)..minOf(norm.lastIndex, i + 1)).any { resultWordRegex.containsMatchIn(norm[it]) }
                if (near) return m.value
            }
            return null
        }

        /** F8: a score that was found but left out because no result word was near it. */
        fun bareScoreIgnored(lines: List<String>): String? {
            val norm = lines.map { normLine(it) }
            for (r in listOf(scoreDraw, scoreWhiteWin, scoreBlackWin)) {
                if (scoreNearResultWord(lines, r) != null) continue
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
