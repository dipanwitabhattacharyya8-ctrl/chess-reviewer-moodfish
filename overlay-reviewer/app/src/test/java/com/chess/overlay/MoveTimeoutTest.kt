package com.chess.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MoveTimeoutTest {
    @Test
    fun aHungEngineLeavesTimeForTheNextOne() {
        assertEquals(230_000L, ChessEngine.moveTimeoutMs(600_000L))
        assertEquals(50_000L, ChessEngine.moveTimeoutMs(60_000L))
        assertEquals(29_500L, ChessEngine.moveTimeoutMs(59_000L))
        assertEquals(6_000L, ChessEngine.moveTimeoutMs(4_000L))
        for (clock in 13_000L..3_600_000L step 1_000L) {
            val wait = ChessEngine.moveTimeoutMs(clock)
            assertTrue("clock $clock wait $wait", wait <= maxOf(30_000L, clock + 10_000L) && clock - wait >= 6_000L)
        }
    }
}
