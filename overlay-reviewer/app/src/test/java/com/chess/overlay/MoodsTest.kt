package com.chess.overlay

import com.chess.overlay.Moods.Result.DRAW
import com.chess.overlay.Moods.Result.LOSS
import com.chess.overlay.Moods.Result.WIN
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class MoodsTest {
    private val minute = 60_000L

    /** An ordinary day, usual tiring and usual anger, so that the numbers are the plain ones. */
    private class Plain : Random() {
        override fun nextGaussian() = 0.0
        override fun nextDouble() = 0.5
    }

    /** Elo of each game without the balance, for games with these results, a minute apart. */
    private fun sitting(vararg results: Moods.Result?, breaks: Map<Int, Long> = emptyMap()): List<Int> {
        val m = Moods(Plain())
        var t = 1_000_000L
        return results.mapIndexed { i, r ->
            t += (breaks[i + 1] ?: 1L) * minute
            val now = m.startGame(t)
            t += 10 * minute
            m.ended(r, t)
            now.elo - Moods.BALANCE.toInt()
        }
    }

    @Test fun startingValues() {
        assertEquals(listOf(-20, 0, -10, -20, -30, -40), sitting(DRAW, DRAW, DRAW, DRAW, DRAW, DRAW))
        assertEquals(listOf(-20, -25, -60, -70, -30, -30), sitting(LOSS, LOSS, LOSS, DRAW, WIN, DRAW))
        assertEquals(listOf(-20, 10, 0), sitting(WIN, WIN, DRAW))
    }

    @Test fun anUnfinishedGameChangesNoFeelings() = assertEquals(listOf(-20, -25, -35), sitting(LOSS, null, DRAW))

    @Test fun breaks() {
        // Before game 5: tired 20, annoyed 50. Five minutes halve both, then game 5 tires by 10.
        assertEquals(-45, sitting(DRAW, DRAW, LOSS, LOSS, DRAW, breaks = mapOf(5 to 5L)).last())
        assertEquals(-80, sitting(DRAW, DRAW, LOSS, LOSS, DRAW, breaks = mapOf(5 to 4L)).last())
        assertEquals(-20, sitting(DRAW, DRAW, LOSS, LOSS, DRAW, breaks = mapOf(5 to 30L)).last())
    }

    @Test fun aLongGameIsNoBreak() {
        val m = Moods(Plain())
        m.startGame(minute)
        for (i in 2..90) m.touch(i * minute)
        m.ended(LOSS, 90 * minute)
        assertEquals(-25, m.startGame(91 * minute).elo - Moods.BALANCE.toInt())
    }

    @Test fun neverBeyondTheLimits() {
        for (seed in 1L..3000L) {
            val r = Random(seed)
            val m = Moods(r)
            for (g in 1..15) {
                val now = m.startGame(g * minute)
                assertTrue("$now", now.elo in -200..150 && now.pacePercent in 90..100)
                m.ended(if (seed % 2 == 0L) LOSS else WIN, g * minute)
            }
        }
    }

    @Test fun fasterOnlyWhenTiredOrAnnoyed() {
        val m = Moods(Plain())
        assertEquals(100, m.startGame(minute).pacePercent)
        m.ended(LOSS, minute)
        assertEquals(98, m.startGame(minute).pacePercent) // 25 of 100: 2.5 %
        repeat(9) { m.ended(LOSS, minute); m.startGame(minute) }
        assertEquals(90, m.now().pacePercent)
    }

    @Test fun aUsualSittingAveragesZero() {
        val r = Random(20261227)
        var sum = 0.0
        val sittings = 200_000
        repeat(sittings) {
            val m = Moods(r)
            for (g in 1..6) {
                sum += m.startGame(g * minute).elo
                val x = r.nextDouble()
                m.ended(if (x < 0.45) WIN else if (x < 0.55) DRAW else LOSS, g * minute)
            }
        }
        assertEquals(0.0, sum / (6 * sittings), 1.5)
    }

    @Test fun everyStartDrawsAnotherCharacter() {
        val r = Random(1)
        val forms = (1..2000).map { Moods(r).startGame(minute).elo }
        assertTrue(forms.toSet().size > 200)
        assertNotEquals(Moods().startGame(1).uci() + Moods().startGame(1).uci(), Moods().startGame(1).uci() + Moods().startGame(1).uci())
    }

    @Test fun aCorrectedResultCountsAndAStartWithoutMovesDoesNot() {
        val m = Moods(Plain())
        m.startGame(minute)
        m.ended(LOSS, minute)
        m.ended(WIN, minute) // the fix button
        assertEquals(10, m.startGame(minute).elo - Moods.BALANCE.toInt())
        assertEquals(10, m.startGame(minute, barelyPlayed = true).elo - Moods.BALANCE.toInt()) // still the second game
        m.ended(DRAW, minute)
        assertEquals(-10, m.startGame(minute).elo - Moods.BALANCE.toInt()) // the third
        assertEquals(10, m.gameGoesOn(minute).elo - Moods.BALANCE.toInt()) // it was only a glimpse: the second goes on
        // Its result isn't known any more, so the win before it still pleases: -10 + 10.
        assertEquals(0, m.startGame(minute).elo - Moods.BALANCE.toInt())
    }

    @Test fun theLineForTheScreen() {
        val m = Moods(Plain())
        m.startGame(minute)
        assertEquals("an ordinary day, not warm yet. Plays 12 Elo above the level.", m.words())
        m.ended(LOSS, minute); m.startGame(minute); m.ended(LOSS, minute); m.startGame(minute)
        assertEquals("an ordinary day, a little tired, annoyed. Plays 28 Elo below the level, 6% faster.", m.words())
        assertEquals("elo=-28 pace=94% game=3", m.summary())
    }
}
