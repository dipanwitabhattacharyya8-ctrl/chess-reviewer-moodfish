package com.chess.overlay

import android.graphics.Bitmap
import android.graphics.Rect
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

data class ClockReading(
    val myClockMs: Long?,
    val oppClockMs: Long?,
    /** The clocks as they were written ("9:58"). Any other text near them is thrown away as it is read. */
    val myRawText: String,
    val oppRawText: String,
    /** Where the two clocks stood on the screen, and when that screen was captured (used by [ResultScanGate]). */
    val topClockBox: Rect? = null,
    val botClockBox: Rect? = null,
    val capturedAtMs: Long = 0L
) {
    val bothFound: Boolean
        get() = myClockMs != null && oppClockMs != null
}

data class ClockGoArgs(
    val wtimeMs: Long,
    val btimeMs: Long,
    val wincMs: Long,
    val bincMs: Long,
    val myActualClockMs: Long,
    val myReportedClockMs: Long,
    val oppClockMs: Long,
    val userIsWhite: Boolean = true,
    val readAtMs: Long = System.currentTimeMillis()
) {
    /**
     * Subtracts wall time elapsed since this clock reading was captured (used on timeout retries).
     * Returns null if less than 3 s of real clock remains, signalling the caller to skip retrying.
     */
    fun remainingAfterElapsed(elapsedMs: Long): ClockGoArgs? {
        val elapsed = elapsedMs.coerceAtLeast(0L)
        val remainingActual = myActualClockMs - elapsed
        if (remainingActual < ClockReader.MIN_RETRY_REMAINING_MS) return null
        val newReported = ClockReader.computeReportedClockMs(remainingActual)
        return if (userIsWhite) {
            copy(wtimeMs = newReported, myActualClockMs = remainingActual, myReportedClockMs = newReported)
        } else {
            copy(btimeMs = newReported, myActualClockMs = remainingActual, myReportedClockMs = newReported)
        }
    }
}

data class ClockStrips(
    val topStrip: Bitmap?,
    val botStrip: Bitmap?,
    val topBubbleLocal: Rect?,
    val botBubbleLocal: Rect?,
    val topRange: IntRange,
    val botRange: IntRange,
    val capturedAtMs: Long = System.currentTimeMillis()
)

class ClockReader {
    internal val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    // Matches H:MM:SS, MM:SS.d, M:SS, MM:SS (tolerant to spaces around ':')
    private val hmsRegex = Regex("""(?<!\d)(\d{1,2})\s*:\s*([0-5]\d)\s*:\s*([0-5]\d)(?!\d)""")
    // Not a part of a longer row of numbers: "0:00:000" is not 0:00.
    private val msRegex = Regex("""(?<!\d)(?<!\d:)(\d{1,2})\s*:\s*([0-5]\d)(?:\s*\.\s*(\d{1,2}))?(?!\d|:\d)""")
    /** A 1 read as a small L or a capital i, as in "l0:00": read as 0:00 it would end the game on time. */
    private val oneReadAsLetter = Regex("""(?<![A-Za-z])[Il|](?=[0-9:])|(?<=[0-9:])[Il|](?![A-Za-z])""")

    /**
     * Synchronously crops only the narrow top and bottom strips around the board so the caller
     * can release/reuse the full-screen bitmap immediately before async ML Kit OCR runs.
     */
    fun captureStrips(frame: ScreenFrame, boardBounds: Rect, bubbleRect: Rect?): ClockStrips = cutStrips(frame, boardBounds, bubbleRect)

    private class StripRead(val ms: Long?, val matched: String, val box: Rect? = null) {
        operator fun component1() = ms
        operator fun component2() = matched
        operator fun component3() = box
    }

    suspend fun readStrips(strips: ClockStrips): ClockReading {
        val (oppMs, oppMatched, topBox) = try {
            if (strips.topStrip != null) {
                ocrStrip(strips.topStrip, strips.topBubbleLocal, preferBottom = true)
            } else StripRead(null, "")
        } finally {
            strips.topStrip?.recycle()
        }

        val (myMs, myMatched, botBox) = try {
            if (strips.botStrip != null) {
                ocrStrip(strips.botStrip, strips.botBubbleLocal, preferBottom = false)
            } else StripRead(null, "")
        } finally {
            strips.botStrip?.recycle()
        }

        val reading = ClockReading(
            myClockMs = myMs,
            oppClockMs = oppMs,
            myRawText = myMatched,
            oppRawText = oppMatched,
            topClockBox = topBox?.let { Rect(it.left, it.top + strips.topRange.first, it.right, it.bottom + strips.topRange.first) },
            botClockBox = botBox?.let { Rect(it.left, it.top + strips.botRange.first, it.right, it.bottom + strips.botRange.first) },
            capturedAtMs = strips.capturedAtMs
        )
        UciLogger.log(
            "CLOCK_OCR opp=${oppMs}ms('$oppMatched') | " +
                "my=${myMs}ms('$myMatched') | " +
                "strips=top(${strips.topRange.first}..${strips.topRange.last}) bot(${strips.botRange.first}..${strips.botRange.last})"
        )
        return reading
    }

    suspend fun readClocks(
        frame: ScreenFrame,
        boardBounds: Rect,
        bubbleRect: Rect?
    ): ClockReading {
        return readStrips(captureStrips(frame, boardBounds, bubbleRect))
    }

    private suspend fun ocrStrip(
        strip: Bitmap,
        excludeRect: Rect?,
        preferBottom: Boolean
    ): StripRead = suspendCancellableCoroutine { cont ->
        val input = InputImage.fromBitmap(strip, 0)
        val recordCrc = if (ReplayRecorder.active) ReplayRecorder.bitmapCrc(strip) else 0L
        recognizer.process(input)
            .addOnSuccessListener { result ->
                if (!cont.isActive) return@addOnSuccessListener
                if (ReplayRecorder.active) ReplayRecorder.onOcr(recordCrc, strip.width, strip.height, result)
                data class Candidate(val ms: Long, val text: String, val centerY: Int, val hasTenths: Boolean, val box: Rect?)
                val cands = mutableListOf<Candidate>()

                for (block in result.textBlocks) {
                    for (line in block.lines) {
                        val box = line.boundingBox
                        if (box != null && excludeRect != null && Rect.intersects(box, excludeRect)) {
                            continue
                        }
                        val norm = normalizeClockText(line.text)
                        val cy = box?.centerY() ?: (strip.height / 2)

                        val hms = hmsRegex.find(norm)
                        if (hms != null) {
                            val hh = hms.groupValues[1].toLong()
                            val mm = hms.groupValues[2].toLong()
                            val ss = hms.groupValues[3].toLong()
                            if (hh <= 24 && mm < 60 && ss < 60) {
                                val ms = ((hh * 3600L) + (mm * 60L) + ss) * 1000L
                                cands.add(Candidate(ms, hms.value, cy, false, box))
                                continue
                            }
                        }

                        // Check elements first in case two clocks or eval + clock share a line
                        var lineMatched = false
                        for (elem in line.elements) {
                            val eBox = elem.boundingBox
                            if (eBox != null && excludeRect != null && Rect.intersects(eBox, excludeRect)) continue
                            val eNorm = normalizeClockText(elem.text)
                            val m = msRegex.find(eNorm)
                            if (m != null) {
                                val parsed = parseMsMatch(m)
                                if (parsed != null) {
                                    cands.add(Candidate(parsed.first, m.value, eBox?.centerY() ?: cy, parsed.second, eBox ?: box))
                                    lineMatched = true
                                }
                            }
                        }
                        if (!lineMatched) {
                            val m = msRegex.find(norm)
                            if (m != null) {
                                val parsed = parseMsMatch(m)
                                if (parsed != null) {
                                    cands.add(Candidate(parsed.first, m.value, cy, parsed.second, box))
                                }
                            }
                        }
                    }
                }

                // Prefer the candidate closest to the board edge (top strip -> max Y, bottom strip -> min Y)
                val best = if (preferBottom) {
                    cands.maxByOrNull { it.centerY }
                } else {
                    cands.minByOrNull { it.centerY }
                }
                cont.resume(StripRead(best?.ms, best?.text ?: "", best?.box))
            }
            .addOnFailureListener { e ->
                if (!cont.isActive) return@addOnFailureListener
                UciLogger.log("CLOCK_OCR_ERROR ${e.javaClass.simpleName}")
                cont.resume(StripRead(null, ""))
            }
    }

    private fun normalizeClockText(raw: String): String {
        // Only apply gentle character fixes for OCR confusion around digits/colons
        return raw.trim()
            .replace('O', '0')
            .replace('o', '0')
            .replace(';', ':')
            .replace('；', ':')
            .replace('：', ':')
            .replace(oneReadAsLetter, "1")
    }

    private fun parseMsMatch(m: MatchResult): Pair<Long, Boolean>? {
        val mm = m.groupValues[1].toLongOrNull() ?: return null
        val ss = m.groupValues[2].toLongOrNull() ?: return null
        if (mm > 180 || ss >= 60) return null
        val fracStr = m.groupValues[3]
        var ms = (mm * 60L + ss) * 1000L
        val hasTenths = fracStr.isNotEmpty()
        if (hasTenths) {
            ms += if (fracStr.length == 1) fracStr.toLong() * 100L else fracStr.toLong() * 10L
        }
        return Pair(ms, hasTenths)
    }

    fun close() {
        try {
            recognizer.close()
        } catch (_: Exception) {}
    }

    companion object {
        fun cutStrips(
            frame: ScreenFrame,
            boardBounds: Rect,
            bubbleRect: Rect?
        ): ClockStrips {
            val w = frame.width
            val h = frame.height
            val stripH = stripHeight(boardBounds.width())

            val topY0 = max(0, boardBounds.top - stripH)
            val topY1 = max(topY0 + 1, boardBounds.top)
            val botY0 = min(h - 1, boardBounds.bottom)
            val botY1 = min(h, boardBounds.bottom + stripH)

            val topStrip = if (topY1 - topY0 >= 16) {
                frame.cutRows(topY0, topY1 - topY0)
            } else null
            val botStrip = if (botY1 - botY0 >= 16) {
                frame.cutRows(botY0, botY1 - botY0)
            } else null

            val topBubbleLocal = bubbleRect?.let {
                val r = Rect(it.left, it.top - topY0, it.right, it.bottom - topY0)
                if (r.intersects(0, 0, w, topY1 - topY0)) r else null
            }
            val botBubbleLocal = bubbleRect?.let {
                val r = Rect(it.left, it.top - botY0, it.right, it.bottom - botY0)
                if (r.intersects(0, 0, w, botY1 - botY0)) r else null
            }

            return ClockStrips(
                topStrip = topStrip,
                botStrip = botStrip,
                topBubbleLocal = topBubbleLocal,
                botBubbleLocal = botBubbleLocal,
                topRange = topY0..topY1,
                botRange = botY0..botY1
            )
        }

        fun stripHeight(boardWidth: Int): Int {
            val sq = (boardWidth / 8f).coerceAtLeast(40f)
            return (sq * 1.15f).toInt().coerceIn(80, 260)
        }

        const val MY_CLOCK_BUFFER_MS = 2000L
        const val LOW_CLOCK_THRESHOLD_MS = 2500L
        const val MIN_RETRY_REMAINING_MS = 3000L

        /**
         * Never returns 0 for a live clock (Stockfish treats time[us]==0 as uninitialized/keeps old limits).
         * Above 2.5 s subtracts the full 2 s move buffer; below 2.5 s subtracts a small margin (20 %, 50..500 ms)
         * floored at >= 1 ms.
         */
        fun computeReportedClockMs(myClockMs: Long): Long {
            if (myClockMs <= 1L) return 1L
            return if (myClockMs >= LOW_CLOCK_THRESHOLD_MS) {
                (myClockMs - MY_CLOCK_BUFFER_MS).coerceAtLeast(500L)
            } else {
                val margin = (myClockMs / 5L).coerceIn(50L, 500L)
                (myClockMs - margin).coerceAtLeast(1L)
            }
        }

        /**
         * Learns increment in ms from consecutive own-turn readings (accounting for elapsed wall time).
         * Returns updated increment in ms, or currentIncMs if no increment signal detected.
         */
        fun inferIncrementMs(
            prevMyClockMs: Long?,
            prevTurnElapsedMs: Long?,
            currMyClockMs: Long?,
            currentIncMs: Long
        ): Long {
            if (prevMyClockMs == null || currMyClockMs == null) return currentIncMs
            val elapsed = (prevTurnElapsedMs ?: 0L).coerceAtLeast(0L)
            // If clock went strictly up by itself, increment must be at least (curr - prev).
            // Otherwise require a clear >= 2.5 s elapsed-adjusted gain so 1 s MM:SS rounding and
            // detection/network lag do not invent +1/+2 s increments on 0-increment games (which skews v3.5 opp time).
            val rawGain = currMyClockMs - prevMyClockMs
            val estimatedInc = rawGain + elapsed
            if (rawGain >= 500L || (elapsed >= 500L && estimatedInc >= 2500L && currMyClockMs >= prevMyClockMs - elapsed + 2500L)) {
                val roundedSec = (estimatedInc / 1000.0).roundToLong()
                if (roundedSec in 1L..60L) {
                    val candidate = roundedSec * 1000L
                    if (currentIncMs == 0L || abs(candidate - currentIncMs) >= 1000L) {
                        return candidate
                    }
                }
            }
            return currentIncMs
        }

        fun buildGoArgs(
            userIsWhite: Boolean,
            myClockMs: Long,
            oppClockMs: Long,
            incMs: Long,
            readAtMs: Long = System.currentTimeMillis()
        ): ClockGoArgs {
            val myReported = computeReportedClockMs(myClockMs)
            return if (userIsWhite) {
                ClockGoArgs(
                    wtimeMs = myReported,
                    btimeMs = oppClockMs.coerceAtLeast(1L),
                    wincMs = incMs,
                    bincMs = incMs,
                    myActualClockMs = myClockMs,
                    myReportedClockMs = myReported,
                    oppClockMs = oppClockMs,
                    userIsWhite = true,
                    readAtMs = readAtMs
                )
            } else {
                ClockGoArgs(
                    wtimeMs = oppClockMs.coerceAtLeast(1L),
                    btimeMs = myReported,
                    wincMs = incMs,
                    bincMs = incMs,
                    myActualClockMs = myClockMs,
                    myReportedClockMs = myReported,
                    oppClockMs = oppClockMs,
                    userIsWhite = false,
                    readAtMs = readAtMs
                )
            }
        }
    }
}
