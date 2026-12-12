package it.homecinema.tv.ui.player

import androidx.media3.common.C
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

    @Test fun secondsLeftRoundedUp() {
        assertEquals(32, NextUpRules.secondsLeft(8_000, 40_000))
        assertEquals(33, NextUpRules.secondsLeft(7_999, 40_000))
        assertEquals(1, NextUpRules.secondsLeft(39_999, 40_000))
        assertEquals(0, NextUpRules.secondsLeft(40_000, 40_000))
        assertEquals(0, NextUpRules.secondsLeft(41_000, 40_000))
        assertEquals(0, NextUpRules.secondsLeft(5_000, C.TIME_UNSET))
    }
}
