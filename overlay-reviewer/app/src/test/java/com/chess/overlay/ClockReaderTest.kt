package com.chess.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pins the clock values Moodfish is told in 1.3.0. Battery work must not move any of them. */
class ClockReaderTest {
    @Test fun reportedClockAsIn130() {
        val want = mapOf(0L to 1L, 1L to 1L, 100L to 50L, 1_500L to 1_200L, 2_000L to 1_600L, 2_499L to 2_000L, 2_500L to 500L, 2_800L to 800L, 10_000L to 8_000L, 600_000L to 598_000L)
        for ((real, told) in want) assertEquals("clock $real", told, ClockReader.computeReportedClockMs(real))
    }

    @Test fun reportedClockIsNeverZeroOrMoreThanReal() {
        for (ms in 1L..20_000L) {
            val r = ClockReader.computeReportedClockMs(ms)
            assertTrue("clock $ms told $r", r in 1L..ms)
        }
    }

    @Test fun goArgsPutMyClockOnMySide() {
        val white = ClockReader.buildGoArgs(true, 60_000, 50_000, 2_000, 5)
        assertEquals(listOf(58_000L, 50_000L, 2_000L, 2_000L), listOf(white.wtimeMs, white.btimeMs, white.wincMs, white.bincMs))
        val black = ClockReader.buildGoArgs(false, 60_000, 50_000, 0, 5)
        assertEquals(listOf(50_000L, 58_000L, 0L), listOf(black.wtimeMs, black.btimeMs, black.wincMs))
    }

    @Test fun retryTakesElapsedTimeOffMyClockOnly() {
        val a = ClockReader.buildGoArgs(true, 12_000, 30_000, 0, 5)
        val b = a.remainingAfterElapsed(2_000)!!
        assertEquals(listOf(8_000L, 30_000L, 10_000L), listOf(b.wtimeMs, b.btimeMs, b.myActualClockMs))
        assertNull(a.remainingAfterElapsed(9_001))
    }

    @Test fun incrementOnlyFromAClearGain() {
        assertEquals(0L, ClockReader.inferIncrementMs(600_000, 3_000, 598_000, 0)) // one second of rounding is not an increment
        assertEquals(5_000L, ClockReader.inferIncrementMs(600_000, 2_000, 603_000, 0))
        assertEquals(3_000L, ClockReader.inferIncrementMs(600_000, 8_000, 595_000, 0))
        assertEquals(2_000L, ClockReader.inferIncrementMs(null, 8_000, 595_000, 2_000))
    }
}
