package com.chess.overlay

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KeptGameTest {
    private fun kept(atMs: Long) = KeptGame.Kept(null, null, Moods(), atMs)

    @Test
    fun isHandedOutOnceAndOnlyForAQuarterOfAnHour() {
        KeptGame.keep(kept(1_000L))
        assertTrue(KeptGame.isThere(1_000L + KeptGame.KEEP_MS))
        assertNotNull(KeptGame.take(2_000L))
        assertNull(KeptGame.take(2_000L))
        KeptGame.keep(kept(1_000L))
        assertNull(KeptGame.take(1_001L + KeptGame.KEEP_MS))
        // A look that came too late has forgotten it, also when the phone's clock is set back afterwards.
        assertFalse(KeptGame.isThere(2_000L))
        KeptGame.keep(kept(1_000L))
        KeptGame.forget()
        assertFalse(KeptGame.isThere(1_000L))
    }
}
