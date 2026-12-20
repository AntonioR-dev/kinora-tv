package it.homecinema.tv.ui.player

import androidx.media3.common.C
import it.homecinema.tv.segments.EndCredits
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NextUpRulesTest {
    private val min = 60_000L

    @Test fun longFileAppearsInLast40Seconds() {
        val dur = 45 * min
        assertEquals(40_000L, NextUpRules.lead(dur))
        assertFalse(NextUpRules.armed(dur - 40_001, dur))
        assertTrue(NextUpRules.armed(dur - 40_000, dur))
        assertTrue(NextUpRules.armed(dur, dur))
    }

    @Test fun shortFileUsesOneTenth() {
        val dur = 3 * min
        assertEquals(18_000L, NextUpRules.lead(dur))
        assertFalse(NextUpRules.armed(dur - 19_000, dur))
        assertTrue(NextUpRules.armed(dur - 18_000, dur))
    }

    @Test fun unknownOrZeroDurationNever() {
        assertFalse(NextUpRules.armed(0, C.TIME_UNSET))
        assertFalse(NextUpRules.armed(0, 0))
        assertFalse(NextUpRules.armed(10, -5))
    }

    @Test fun creditsBringTheCardFiveSecondsAfterTheyStart() {
        val dur = 45 * min
        for (switchEarly in listOf(true, false)) {
            val credits = EndCredits(dur - 2 * min, switchEarly)
            assertFalse(NextUpRules.armedAt(credits.startMs + 4_999, dur, credits = credits))
            assertTrue(NextUpRules.armedAt(credits.startMs + 5_000, dur, credits = credits))
        }
    }

    @Test fun withoutCreditsTheEndRules() {
        val dur = 45 * min
        assertFalse(NextUpRules.armedAt(dur - 40_001, dur))
        assertTrue(NextUpRules.armedAt(dur - 40_000, dur))
        assertFalse(NextUpRules.armedAt(0, C.TIME_UNSET, credits = EndCredits(0, true)))
    }

    @Test fun countdownRunsOnlyWhileCounting() {
        val countdown = NextUpCountdown(10_000)
        assertEquals(10, countdown.secondsRemaining)
        assertFalse(countdown.tick(500, counting = true))
        assertEquals(10, countdown.secondsRemaining)
        assertFalse(countdown.tick(500, counting = true))
        assertEquals(9, countdown.secondsRemaining)
        assertFalse(countdown.tick(1_000, counting = false))
        assertEquals(9, countdown.secondsRemaining)
    }

    @Test fun countdownIgnoresLongGaps() {
        val countdown = NextUpCountdown(10_000)
        assertFalse(countdown.tick(2_001, counting = true))
        assertEquals(10, countdown.secondsRemaining)
        assertFalse(countdown.tick(2_000, counting = true))
        assertEquals(8, countdown.secondsRemaining)
    }

    @Test fun countdownExpiresOnceAndCanBeReset() {
        val countdown = NextUpCountdown(3_000)
        assertFalse(countdown.tick(2_000, counting = true))
        assertTrue(countdown.tick(1_000, counting = true))
        assertEquals(0, countdown.secondsRemaining)
        assertFalse(countdown.tick(1_000, counting = true))
        countdown.reset()
        assertEquals(3, countdown.secondsRemaining)
        assertFalse(countdown.tick(1_000, counting = true))
    }

    @Test fun secondsLeftRoundedUp() {
        assertEquals(32, NextUpRules.secondsLeft(8_000, 40_000))
        assertEquals(33, NextUpRules.secondsLeft(7_999, 40_000))
        assertEquals(1, NextUpRules.secondsLeft(39_999, 40_000))
        assertEquals(0, NextUpRules.secondsLeft(40_000, 40_000))
        assertEquals(0, NextUpRules.secondsLeft(41_000, 40_000))
        assertEquals(0, NextUpRules.secondsLeft(5_000, C.TIME_UNSET))
    }
}
